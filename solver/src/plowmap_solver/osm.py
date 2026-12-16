"""Import a town's streets from OpenStreetMap with `osmnx <https://osmnx.readthedocs.io>`_.

The import produces solver-ready :class:`~plowmap_solver.schema.Street` objects with sensible
defaults that the public works director then reviews:

* priority from road class (arterials 1, collectors 2, local streets 3),
* priority 1 and a ``hospital`` / ``emergency`` tag near hospitals, fire and police stations,
* priority 2 and a ``school`` tag near schools,
* a ``hill`` tag where OSM has an ``incline`` tag,
* ``cul_de_sac`` for dead-end streets,
* motorways and trunk roads kept for driving but marked as not plowed by the town (state roads),
* driveways, parking aisles and private roads left out.

``osmnx`` is an optional dependency: ``pip install "plowmap-solver[osm]"``.
"""

from __future__ import annotations

import itertools
import math
from collections.abc import Iterable, Sequence
from typing import Any

from .geo import LocalProjection, polyline_length_m
from .schema import Street

ARTERIAL = {"motorway", "trunk", "primary", "secondary"}
COLLECTOR = {"tertiary", "primary_link", "secondary_link", "tertiary_link"}
STATE_ROADS = {"motorway", "motorway_link", "trunk", "trunk_link"}
SKIP_SERVICE = {"driveway", "parking_aisle", "drive-through", "emergency_access", "parking"}
DRIVE_HIGHWAYS = {
    "motorway",
    "motorway_link",
    "trunk",
    "trunk_link",
    "primary",
    "primary_link",
    "secondary",
    "secondary_link",
    "tertiary",
    "tertiary_link",
    "unclassified",
    "residential",
    "living_street",
    "service",
    "road",
}

#: (OSM tag value, tag added to streets, priority, radius in metres)
POI_RULES: dict[str, tuple[str, int, float]] = {
    "hospital": ("hospital", 1, 350.0),
    "fire_station": ("emergency", 1, 250.0),
    "police": ("emergency", 1, 200.0),
    "ambulance_station": ("emergency", 1, 250.0),
    "school": ("school", 2, 250.0),
    "kindergarten": ("school", 2, 150.0),
}


class OsmUnavailableError(RuntimeError):
    """Raised when osmnx is not installed."""


def _first(value: Any) -> Any:
    if isinstance(value, list):
        return value[0] if value else None
    return value


def _as_int(value: Any, default: int) -> int:
    value = _first(value)
    try:
        return max(1, int(float(str(value).split(";")[0])))
    except (TypeError, ValueError):
        return default


def _speed(value: Any) -> float | None:
    value = _first(value)
    if value is None:
        return None
    text = str(value).strip().lower()
    try:
        if text.endswith("mph"):
            return float(text[:-3].strip()) * 1.609344
        return float(text.split()[0])
    except (ValueError, IndexError):
        return None


def _name(data: dict[str, Any]) -> str:
    name = _first(data.get("name"))
    if name:
        return str(name)
    ref = _first(data.get("ref"))
    return str(ref) if ref else ""


def _priority(highway: str) -> int:
    if highway in ARTERIAL:
        return 1
    if highway in COLLECTOR:
        return 2
    return 3


def _bool(value: Any) -> bool:
    value = _first(value)
    if isinstance(value, bool):
        return value
    return str(value).lower() in {"yes", "true", "1", "-1"}


def network_from_graph(
    graph: Any,
    pois: Iterable[dict[str, Any]] = (),
    id_prefix: str = "",
) -> list[Street]:
    """Convert an osmnx ``MultiDiGraph`` (projected or not) into streets.

    osmnx stores a two-way street as two opposite edges; they are merged into one
    :class:`Street`. ``pois`` are ``{"kind": "hospital", "lon": .., "lat": ..}`` dicts.
    """
    nodes = graph.nodes
    seen: set[tuple[Any, ...]] = set()
    streets: list[Street] = []
    degree: dict[Any, set[Any]] = {}
    for u, v in graph.edges():
        if u != v:
            degree.setdefault(u, set()).add(v)
            degree.setdefault(v, set()).add(u)

    for u, v, key, data in graph.edges(keys=True, data=True):
        highway = str(_first(data.get("highway")) or "road")
        if highway not in DRIVE_HIGHWAYS:
            continue
        if highway == "service" and str(_first(data.get("service")) or "") in SKIP_SERVICE:
            continue
        if str(_first(data.get("access")) or "") in {"private", "no"}:
            continue
        oneway = _bool(data.get("oneway", False)) or _first(data.get("junction")) == "roundabout"
        geom = data.get("geometry")
        if geom is not None:
            coords = [(float(x), float(y)) for x, y in geom.coords]
        else:
            coords = [
                (float(nodes[u]["x"]), float(nodes[u]["y"])),
                (float(nodes[v]["x"]), float(nodes[v]["y"])),
            ]
        length = data.get("length")
        length_m = float(length) if length is not None else polyline_length_m(coords)
        if not oneway:
            sig = (
                min(str(u), str(v)),
                max(str(u), str(v)),
                round(length_m, 1),
                str(_first(data.get("osmid"))),
            )
            if sig in seen:
                continue
            seen.add(sig)
        lanes = _as_int(data.get("lanes"), 1 if oneway else 2)
        tags: list[str] = []
        required = True
        if highway in STATE_ROADS:
            required = False
            tags.append("state")
        if data.get("incline") is not None:
            tags.append("hill")
        cul = (len(degree.get(u, ())) <= 1 or len(degree.get(v, ())) <= 1) and u != v
        streets.append(
            Street(
                id=f"{id_prefix}{u}-{v}-{key}",
                u=str(u),
                v=str(v),
                name=_name(data),
                geometry=[[round(x, 7), round(y, 7)] for x, y in coords],
                length_m=round(length_m, 2),
                highway=highway,
                oneway=oneway,
                lanes=min(lanes, 12),
                priority=_priority(highway),
                tags=tags,
                required=required,
                cul_de_sac=cul,
                speed_kph=_speed(data.get("maxspeed")),
            )
        )
    apply_poi_priorities(streets, pois)
    return streets


def apply_poi_priorities(streets: Sequence[Street], pois: Iterable[dict[str, Any]]) -> None:
    """Raise priority and tag streets near hospitals, schools and emergency services."""
    pois = list(pois)
    if not pois or not streets:
        return
    lon0 = sum(s.geometry[0][0] for s in streets) / len(streets)
    lat0 = sum(s.geometry[0][1] for s in streets) / len(streets)
    proj = LocalProjection(lon0, lat0)
    projected = [[proj.forward(c[0], c[1]) for c in s.geometry] for s in streets]
    for poi in pois:
        rule = POI_RULES.get(str(poi.get("kind")))
        if rule is None:
            continue
        tag, prio, radius = rule
        px, py = proj.forward(float(poi["lon"]), float(poi["lat"]))
        for street, pts in zip(streets, projected, strict=True):
            if _distance_to_polyline(px, py, pts) <= radius:
                if tag not in street.tags:
                    street.tags.append(tag)
                street.priority = min(street.priority, prio)


def _distance_to_polyline(px: float, py: float, pts: Sequence[tuple[float, float]]) -> float:
    best = math.inf
    for (ax, ay), (bx, by) in itertools.pairwise(pts):
        dx, dy = bx - ax, by - ay
        seg = dx * dx + dy * dy
        t = 0.0 if seg == 0 else max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / seg))
        cx, cy = ax + t * dx, ay + t * dy
        best = min(best, math.hypot(px - cx, py - cy))
    return best


def _require_osmnx() -> Any:
    try:
        import osmnx as ox
    except ImportError as exc:  # pragma: no cover - depends on environment
        raise OsmUnavailableError(
            'OpenStreetMap import needs osmnx: pip install "plowmap-solver[osm]"'
        ) from exc
    return ox


def osm_available() -> bool:
    try:
        import osmnx  # noqa: F401
    except ImportError:
        return False
    return True


def import_osm(
    place: str | None = None,
    bbox: Sequence[float] | None = None,
    polygon: dict[str, Any] | None = None,
    include_pois: bool = True,
) -> dict[str, Any]:  # pragma: no cover - needs network access
    """Download streets (and points of interest) for a place, bounding box or polygon.

    Returns ``{"streets": [...], "pois": [...], "boundary": GeoJSON | None, "center": [lon, lat]}``.
    """
    ox = _require_osmnx()
    from shapely.geometry import mapping, shape

    boundary_geom = None
    if place:
        gdf = ox.geocode_to_gdf(place)
        boundary_geom = gdf.geometry.iloc[0]
    elif polygon:
        boundary_geom = shape(polygon)
    elif bbox:
        west, south, east, north = (float(v) for v in bbox)
        from shapely.geometry import box

        boundary_geom = box(west, south, east, north)
    else:
        raise ValueError("give a place name, a bbox or a polygon")

    graph = ox.graph_from_polygon(
        boundary_geom, network_type="drive", simplify=True, retain_all=False, truncate_by_edge=True
    )
    pois: list[dict[str, Any]] = []
    if include_pois:
        tags = {"amenity": list(POI_RULES)}
        try:
            features = ox.features_from_polygon(boundary_geom, tags=tags)
        except Exception:
            features = None
        if features is not None and len(features):
            for _, row in features.iterrows():
                c = row.geometry.centroid
                pois.append(
                    {
                        "kind": str(row.get("amenity")),
                        "name": str(row.get("name") or ""),
                        "lon": float(c.x),
                        "lat": float(c.y),
                    }
                )
    streets = network_from_graph(graph, pois)
    center = boundary_geom.centroid
    return {
        "streets": [s.model_dump() for s in streets],
        "pois": pois,
        "boundary": mapping(boundary_geom) if boundary_geom is not None else None,
        "center": [float(center.x), float(center.y)],
    }


__all__ = [
    "OsmUnavailableError",
    "apply_poi_priorities",
    "import_osm",
    "network_from_graph",
    "osm_available",
]
