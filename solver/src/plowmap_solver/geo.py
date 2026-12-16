"""Small, dependency-free geodesy helpers (WGS 84, coordinates as ``(lon, lat)``)."""

from __future__ import annotations

import math
from collections.abc import Sequence

EARTH_RADIUS_M = 6_371_008.8

Coord = Sequence[float]


def haversine_m(a: Coord, b: Coord) -> float:
    """Great-circle distance in metres between two ``(lon, lat)`` points."""
    lon1, lat1 = math.radians(a[0]), math.radians(a[1])
    lon2, lat2 = math.radians(b[0]), math.radians(b[1])
    dlat = lat2 - lat1
    dlon = lon2 - lon1
    h = math.sin(dlat / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin(dlon / 2) ** 2
    return 2 * EARTH_RADIUS_M * math.asin(min(1.0, math.sqrt(h)))


def polyline_length_m(coords: Sequence[Coord]) -> float:
    return sum(haversine_m(coords[i], coords[i + 1]) for i in range(len(coords) - 1))


def bearing_deg(a: Coord, b: Coord) -> float:
    """Initial compass bearing from ``a`` to ``b`` in degrees, 0 = north, clockwise."""
    lon1, lat1 = math.radians(a[0]), math.radians(a[1])
    lon2, lat2 = math.radians(b[0]), math.radians(b[1])
    dlon = lon2 - lon1
    x = math.sin(dlon) * math.cos(lat2)
    y = math.cos(lat1) * math.sin(lat2) - math.sin(lat1) * math.cos(lat2) * math.cos(dlon)
    return (math.degrees(math.atan2(x, y)) + 360.0) % 360.0


def turn_angle_deg(bearing_in: float, bearing_out: float) -> float:
    """Signed turn from ``bearing_in`` to ``bearing_out`` in ``(-180, 180]``; positive = right."""
    delta = (bearing_out - bearing_in + 540.0) % 360.0 - 180.0
    return 180.0 if delta == -180.0 else delta


def _bearing_along(coords: Sequence[Coord], min_m: float, reverse: bool) -> float:
    pts = list(reversed(coords)) if reverse else list(coords)
    origin = pts[0]
    travelled = 0.0
    target = pts[1]
    for i in range(1, len(pts)):
        travelled += haversine_m(pts[i - 1], pts[i])
        target = pts[i]
        if travelled >= min_m:
            break
    b = bearing_deg(origin, target)
    return (b + 180.0) % 360.0 if reverse else b


def start_bearing(coords: Sequence[Coord], min_m: float = 12.0) -> float:
    """Heading when leaving the first point, measured over the first ``min_m`` metres."""
    return _bearing_along(coords, min_m, reverse=False)


def end_bearing(coords: Sequence[Coord], min_m: float = 12.0) -> float:
    """Heading when arriving at the last point, measured over the last ``min_m`` metres."""
    return _bearing_along(coords, min_m, reverse=True)


CARDINALS = (
    "north",
    "northeast",
    "east",
    "southeast",
    "south",
    "southwest",
    "west",
    "northwest",
)


def cardinal(bearing: float) -> str:
    return CARDINALS[int(((bearing % 360.0) + 22.5) // 45.0) % 8]


class LocalProjection:
    """Equirectangular projection to metres around a reference point.

    Accurate to well under 1 % over a town-sized area, which is all the solver needs for
    clustering and neighbourhood search.
    """

    def __init__(self, lon0: float, lat0: float) -> None:
        self.lon0 = lon0
        self.lat0 = lat0
        self.kx = math.cos(math.radians(lat0)) * math.pi * EARTH_RADIUS_M / 180.0
        self.ky = math.pi * EARTH_RADIUS_M / 180.0

    def forward(self, lon: float, lat: float) -> tuple[float, float]:
        return ((lon - self.lon0) * self.kx, (lat - self.lat0) * self.ky)

    def inverse(self, x: float, y: float) -> tuple[float, float]:
        return (self.lon0 + x / self.kx, self.lat0 + y / self.ky)


def format_distance(meters: float, units: str) -> str:
    """Human friendly distance as drivers read it: ``"350 ft"``, ``"0.4 mi"``, ``"1.2 km"``."""
    if units == "metric":
        if meters < 950:
            return f"{max(10, round(meters / 10) * 10):.0f} m"
        return f"{meters / 1000:.1f} km"
    miles = meters / 1609.344
    if miles < 0.1:
        feet = meters * 3.28084
        return f"{max(50, round(feet / 50) * 50):.0f} ft"
    return f"{miles:.1f} mi"
