"""GeoJSON export of solutions, for GIS tools (QGIS, ArcGIS) and quick looks at a plan."""

from __future__ import annotations

from typing import Any

from .schema import Problem, Solution

#: Colour-blind-safe route palette shared with the web app.
ROUTE_COLORS = [
    "#2f80ed",
    "#eb5757",
    "#27ae60",
    "#f2994a",
    "#9b51e0",
    "#00a6a6",
    "#d4a100",
    "#e0559b",
    "#5d6d7e",
    "#8a5a00",
]


def solution_geojson(problem: Problem, solution: Solution) -> dict[str, Any]:
    """One LineString per driven street stretch, coloured by route, plus depots and sheds."""
    trucks = {t.id: t for t in problem.trucks}
    features: list[dict[str, Any]] = []
    for number, route in enumerate(solution.routes, start=1):
        color = ROUTE_COLORS[(number - 1) % len(ROUTE_COLORS)]
        truck = trucks.get(route.truck)
        for seq, leg in enumerate(route.legs):
            coords = route.path[leg.from_ : leg.to + 1]
            if len(coords) < 2:
                continue
            features.append(
                {
                    "type": "Feature",
                    "geometry": {"type": "LineString", "coordinates": coords},
                    "properties": {
                        "route": number,
                        "truck": route.truck,
                        "truck_name": truck.name if truck else route.truck,
                        "kind": leg.kind,
                        "street": leg.street,
                        "name": leg.name,
                        "seq": seq,
                        "color": color,
                    },
                }
            )
    for depot in problem.depots:
        features.append(
            {
                "type": "Feature",
                "geometry": {"type": "Point", "coordinates": [depot.lon, depot.lat]},
                "properties": {"kind": "depot", "name": depot.name or depot.id},
            }
        )
    for shed in problem.salt_sheds:
        features.append(
            {
                "type": "Feature",
                "geometry": {"type": "Point", "coordinates": [shed.lon, shed.lat]},
                "properties": {"kind": "salt_shed", "name": shed.name or shed.id},
            }
        )
    return {"type": "FeatureCollection", "features": features}
