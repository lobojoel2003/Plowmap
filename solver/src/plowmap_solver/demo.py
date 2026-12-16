"""Maple Falls: a fictional small town used for demos, screenshots and tests.

The town is generated procedurally and deterministically so it needs no network access and
no OpenStreetMap licence attribution. It has the features that make plow routing interesting:
a downtown grid with a one-way couplet, a state highway the town does not plow, a river with
two bridges, a hospital, a school, a steep hill road with switchbacks, a subdivision full of
cul-de-sacs, a narrow lane only the pickup fits, two salt sheds and a mixed fleet.

Coordinates are arbitrary; Maple Falls does not exist.
"""

from __future__ import annotations

import math
from typing import Any

from .geo import LocalProjection
from .schema import Depot, Problem, SaltShed, SolveOptions, Street, Truck

CENTER = (-72.9012, 44.3017)  # lon, lat of the town common
_PROJ = LocalProjection(*CENTER)

XY = tuple[float, float]


def _warp(x: float, y: float) -> XY:
    """Gentle organic distortion so the grid does not look machine-made."""
    return (
        x + 16.0 * math.sin(y / 170.0) + 6.0 * math.sin(x / 90.0),
        y + 12.0 * math.sin(x / 210.0 + 0.5),
    )


def _bezier(p0: XY, p1: XY, bulge: float, step: float = 25.0) -> list[XY]:
    dx, dy = p1[0] - p0[0], p1[1] - p0[1]
    length = math.hypot(dx, dy)
    if length == 0:
        return [p0, p1]
    nx, ny = -dy / length, dx / length
    cx, cy = (p0[0] + p1[0]) / 2 + nx * bulge, (p0[1] + p1[1]) / 2 + ny * bulge
    n = max(1, int(length / step))
    pts: list[XY] = []
    for i in range(n + 1):
        t = i / n
        x = (1 - t) ** 2 * p0[0] + 2 * (1 - t) * t * cx + t**2 * p1[0]
        y = (1 - t) ** 2 * p0[1] + 2 * (1 - t) * t * cy + t**2 * p1[1]
        pts.append((x, y))
    return pts


class _Town:
    def __init__(self) -> None:
        self.nodes: dict[tuple[int, int], str] = {}
        self.streets: list[Street] = []

    def node(self, p: XY) -> str:
        key = (round(p[0]), round(p[1]))
        if key not in self.nodes:
            self.nodes[key] = f"n{len(self.nodes) + 1}"
        return self.nodes[key]

    def road(
        self,
        name: str,
        points: list[XY],
        bulges: list[float] | None = None,
        **attrs: Any,
    ) -> None:
        bulges = bulges or [0.0] * (len(points) - 1)
        for i in range(len(points) - 1):
            a, b = points[i], points[i + 1]
            shape = _bezier(a, b, bulges[i])
            shape[0], shape[-1] = a, b
            geometry = [list(_PROJ.inverse(x, y)) for x, y in shape]
            geometry = [[round(c[0], 7), round(c[1], 7)] for c in geometry]
            self.streets.append(
                Street(
                    id=f"s{len(self.streets) + 1}",
                    u=self.node(a),
                    v=self.node(b),
                    name=name,
                    geometry=geometry,
                    **attrs,
                )
            )


COLS = ["Elm St", "Oak St", "Maple Ave", "Church St", "Court St", "Pine St", "Cedar St", "Birch St"]
ROWS = ["Spring St", "Pleasant St", "Union St", "Main St", "Center St", "High St", "North St"]
COL_X = [-700.0 + 200.0 * i for i in range(len(COLS))]
ROW_Y = [-450.0 + 150.0 * j for j in range(len(ROWS))]


def _grid(i: int, j: int) -> XY:
    return _warp(COL_X[i], ROW_Y[j])


def _river_x(y: float) -> float:
    return 1010.0 + 70.0 * math.sin(y / 320.0)


def build_town() -> _Town:
    town = _Town()
    hospital_access = {2}  # Maple Ave column leads to the hospital
    skip_rows = {(0, 0), (6, 2), (2, 6)}  # (row, col) segments that do not exist
    skip_cols = {(7, 5), (0, 1)}  # (col, row) segments that do not exist

    # Downtown rows (east-west). Main St is row 3.
    for j, name in enumerate(ROWS):
        for i in range(len(COLS) - 1):
            if (j, i) in skip_rows:
                continue
            if name == "Center St" and i == 3:
                continue  # the Town Common block
            attrs: dict[str, Any] = {"highway": "residential", "priority": 3}
            if name == "Main St":
                attrs = {"highway": "secondary", "priority": 1, "tags": ["main"], "speed_kph": 40}
            elif name in {"Spring St", "High St"}:
                attrs = {"highway": "tertiary", "priority": 2}
            if name == "High St" and i >= 5:
                attrs["tags"] = ["school"]
            town.road(name, [_grid(i, j), _grid(i + 1, j)], **attrs)

    # Downtown columns (north-south) with the one-way couplet on Church and Court.
    for i, name in enumerate(COLS):
        for j in range(len(ROWS) - 1):
            if (i, j) in skip_cols:
                continue
            attrs = {"highway": "residential", "priority": 3}
            a, b = _grid(i, j), _grid(i, j + 1)
            if name == "Church St" and 1 <= j <= 4:
                attrs = {"highway": "tertiary", "priority": 2, "oneway": True, "lanes": 1}
            elif name == "Court St" and 1 <= j <= 4:
                attrs = {"highway": "tertiary", "priority": 2, "oneway": True, "lanes": 1}
                a, b = b, a  # southbound
            elif i in hospital_access and j <= 3:
                attrs = {"highway": "tertiary", "priority": 1, "tags": ["hospital"]}
            town.road(name, [a, b], **attrs)

    # Academy Ln: a narrow one-lane alley only the pickup fits.
    town.road(
        "Academy Ln",
        [_grid(5, 4), _warp(COL_X[5] + 100, ROW_Y[4] + 75), _grid(6, 5)],
        highway="service",
        lanes=1,
        max_truck="small",
        priority=3,
    )

    # Main St west to Route 9 and east across the river.
    west = [_grid(0, 3), _warp(-1000, 10), (-1300.0, 0.0)]
    town.road(
        "Main St", west, [8, -6], highway="secondary", priority=1, tags=["main"], speed_kph=50
    )
    river_rd_x = 1330.0
    east_pts = [
        _grid(7, 3),
        (river_rd_x, 0.0),
        (1700.0, 0.0),
        (2000.0, 10.0),
        (2300.0, 20.0),
        (2750.0, 60.0),
    ]
    town.road(
        "Main St",
        east_pts,
        [10, 0, -4, -4, 6],
        highway="secondary",
        priority=1,
        tags=["main"],
        speed_kph=50,
    )
    town.road(
        "North St", [_grid(7, 6), (river_rd_x, 470.0)], [-12], highway="residential", priority=3
    )

    # River Rd along the east bank.
    rr = [
        (river_rd_x, -900.0),
        (river_rd_x + 10, -420.0),
        (river_rd_x, 0.0),
        (river_rd_x, 470.0),
        (river_rd_x - 20, 950.0),
    ]
    town.road("River Rd", rr, [20, -15, 10, -20], highway="tertiary", priority=2)

    # DPW yard at the east end of Spring St.
    dpw = (860.0, -470.0)
    town.road(
        "Mill St", [_grid(7, 0), dpw], [6], highway="service", priority=2, lanes=2, tags=["dpw"]
    )

    # Hospital Dr south of Spring St with a turnaround loop.
    h0 = _grid(2, 0)
    h1 = (h0[0] + 20, h0[1] - 300)
    h2 = (h0[0] + 160, h0[1] - 420)
    h3 = (h0[0] - 120, h0[1] - 430)
    town.road("Hospital Dr", [h0, h1], [15], highway="tertiary", priority=1, tags=["hospital"])
    town.road(
        "Hospital Dr",
        [h1, h2, h3, h1],
        [-40, -50, -40],
        highway="service",
        priority=1,
        tags=["hospital"],
    )

    # School St: dead end up to the elementary school.
    s0 = _grid(6, 5)
    town.road(
        "School St",
        [s0, (s0[0] + 30, s0[1] + 210)],
        [12],
        highway="residential",
        priority=2,
        tags=["school"],
    )

    # Route 9: state highway, plowed by the state, used for deadheading.
    r9 = [
        (-1300.0, -2100.0),
        (-1300.0, -1150.0),
        (-1300.0, 0.0),
        (-1290.0, 1100.0),
        (-1250.0, 2100.0),
    ]
    town.road(
        "Route 9",
        r9,
        [40, -30, 25, -30],
        highway="trunk",
        required=False,
        tags=["state"],
        speed_kph=80,
    )

    # Ridge Rd: switchbacks up the hill, then Summit Ct at the top.
    rid = [
        _grid(0, 6),
        (-850.0, 700.0),
        (-760.0, 900.0),
        (-980.0, 1080.0),
        (-880.0, 1300.0),
        (-1120.0, 1480.0),
    ]
    town.road(
        "Ridge Rd",
        rid,
        [-40, 60, -60, 60, -50],
        highway="residential",
        priority=1,
        tags=["hill"],
        speed_kph=30,
    )
    town.road(
        "Ledge Rd",
        [(-980.0, 1080.0), (-1290.0, 1100.0)],
        [-30],
        highway="residential",
        priority=1,
        tags=["hill"],
    )
    town.road(
        "Summit Ct",
        [(-1120.0, 1480.0), (-1010.0, 1640.0)],
        [25],
        highway="residential",
        priority=2,
        tags=["hill"],
        cul_de_sac=True,
        max_truck="medium",
    )
    town.road(
        "Vista Way",
        [(-760.0, 900.0), (-560.0, 1010.0)],
        [-20],
        highway="residential",
        priority=3,
        cul_de_sac=True,
        max_truck="medium",
    )

    # Old County Rd and Farm Rd: rural roads to the south.
    oc = [_grid(0, 0), (-850.0, -800.0), (-1100.0, -1000.0), (-1300.0, -1150.0)]
    town.road("Old County Rd", oc, [30, -25, 15], highway="tertiary", priority=2, speed_kph=50)
    fr = [_grid(5, 0), (330.0, -850.0), (520.0, -1250.0), (450.0, -1650.0)]
    town.road("Farm Rd", fr, [-35, 40, -30], highway="residential", priority=3, speed_kph=45)
    town.road(
        "Orchard Ln",
        [(520.0, -1250.0), (780.0, -1320.0)],
        [-20],
        highway="residential",
        priority=3,
        cul_de_sac=True,
        max_truck="medium",
    )
    town.road(
        "Cider Mill Rd",
        [(-850.0, -800.0), (-420.0, -1050.0), (330.0, -850.0)],
        [-40, 30],
        highway="residential",
        priority=3,
    )

    # Meadowbrook: a subdivision of loops and cul-de-sacs east of the river.
    def arch(sign: float) -> list[XY]:
        pts = []
        for k in range(5):
            t = k / 4
            pts.append(
                (
                    1700.0 + 600.0 * t,
                    sign * 640.0 * math.sin(math.pi * t) + (20.0 * t if k == 4 else 0.0),
                )
            )
        return pts

    north = arch(1.0)
    south = arch(-1.0)
    north[0], north[-1] = (1700.0, 0.0), (2300.0, 20.0)
    south[0], south[-1] = (1700.0, 0.0), (2300.0, 20.0)
    town.road("Meadowbrook Dr", north, [30, 25, 25, 30], highway="residential", priority=2)
    town.road("Brookside Dr", south, [-30, -25, -25, -30], highway="residential", priority=2)
    culs = [
        ("Fox Run", north[1], (-260.0, 150.0)),
        ("Deer Path", north[2], (0.0, 230.0)),
        ("Quail Ct", north[3], (240.0, 170.0)),
        ("Heron Ct", south[1], (-230.0, -190.0)),
        ("Willow Ct", south[3], (220.0, -200.0)),
    ]
    for name, base, off in culs:
        end = (base[0] + off[0], base[1] + off[1])
        town.road(
            name,
            [base, end],
            [25],
            highway="residential",
            priority=3,
            cul_de_sac=True,
            max_truck="medium",
        )
    town.road(
        "Meadow Ln",
        [north[2], (2000.0, 10.0), south[2]],
        [10, -10],
        highway="residential",
        priority=3,
    )

    # Pinewood: a newer neighbourhood north of downtown on a slightly rotated grid.
    theta = math.radians(8.0)
    origin = (-450.0, 680.0)
    pw_cols = ["Spruce St", "Hemlock St", "Larch St", "Fir St", "Juniper St", "Alder St"]
    pw_rows = ["Pinewood Ave", "Needle Ln", "Cone St", "Timber Ln"]

    def pw(k: int, j: int) -> XY:
        x, y = k * 190.0, j * 160.0
        return (
            origin[0] + x * math.cos(theta) - y * math.sin(theta),
            origin[1] + x * math.sin(theta) + y * math.cos(theta),
        )

    pw_skip = {("row", 3, 0), ("row", 2, 3), ("col", 5, 2)}
    for j, name in enumerate(pw_rows):
        for k in range(len(pw_cols) - 1):
            if ("row", j, k) in pw_skip:
                continue
            town.road(
                name,
                [pw(k, j), pw(k + 1, j)],
                [4 if j % 2 else -4],
                highway="residential",
                priority=2 if name == "Pinewood Ave" else 3,
            )
    for k, name in enumerate(pw_cols):
        for j in range(len(pw_rows) - 1):
            if ("col", k, j) in pw_skip:
                continue
            town.road(name, [pw(k, j), pw(k, j + 1)], highway="residential", priority=3)
    town.road("Oak St", [_grid(1, 6), pw(0, 0)], [10], highway="residential", priority=2)
    town.road("Pine St", [_grid(5, 6), pw(4, 0)], [-12], highway="residential", priority=2)
    cone = pw(5, 2)
    town.road(
        "Cone Ct",
        [cone, (cone[0] + 170.0, cone[1] + 60.0)],
        [20],
        highway="residential",
        priority=3,
        cul_de_sac=True,
        max_truck="medium",
    )

    # Hillcrest: older streets between Route 9 and downtown.
    hc_main = _warp(-1000, 10)
    up_w, up_m = (-1000.0, 300.0), (-1190.0, 285.0)
    lo_w, lo_m = (-1000.0, -300.0), (-1190.0, -320.0)
    local: dict[str, Any] = {"highway": "residential", "priority": 3}
    court: dict[str, Any] = {**local, "cul_de_sac": True, "max_truck": "medium"}
    town.road("Upland Ave", [_grid(0, 5), up_w, up_m], [8, -6], **local)
    town.road("Lowell St", [_grid(0, 1), lo_w, lo_m], [-8, 6], **local)
    town.road(
        "Hillcrest Rd",
        [lo_w, hc_main, up_w],
        [12, -12],
        highway="residential",
        priority=2,
        tags=["hill"],
    )
    town.road("Birchwood Ct", [lo_w, (-930.0, -480.0)], [18], **court)
    town.road("Laurel Ct", [up_w, (-930.0, 470.0)], [-18], **court)
    town.road("Grove St", [up_m, (-1190.0, 0.0), lo_m], [-10, 10], **local)
    town.road("Grove St", [(-1190.0, 0.0), (-1300.0, 0.0)], **local)
    return town


def _ring(points: list[XY]) -> list[list[float]]:
    ring = [list(_PROJ.inverse(x, y)) for x, y in points]
    ring = [[round(c[0], 7), round(c[1], 7)] for c in ring]
    ring.append(ring[0])
    return ring


def overlays() -> dict[str, Any]:
    """Context polygons for the demo map: river, parks, landmarks and the town line."""
    features: list[dict[str, Any]] = []
    left, right = [], []
    for k in range(0, 53):
        y = -2600.0 + 100.0 * k
        x = _river_x(y)
        left.append((x - 22.0, y))
        right.append((x + 22.0, y))
    features.append(
        {
            "type": "Feature",
            "properties": {"kind": "water", "name": "Mill River"},
            "geometry": {"type": "Polygon", "coordinates": [_ring(left + right[::-1])]},
        }
    )
    pond = [
        (1150 + 110 * math.cos(a / 20 * 2 * math.pi), 760 + 70 * math.sin(a / 20 * 2 * math.pi))
        for a in range(20)
    ]
    features.append(
        {
            "type": "Feature",
            "properties": {"kind": "water", "name": "Mill Pond"},
            "geometry": {"type": "Polygon", "coordinates": [_ring(pond)]},
        }
    )
    common = [_grid(3, 3), _grid(4, 3), _grid(4, 5), _grid(3, 5)]
    common = [
        (x + sx * 14, y + sy * 12)
        for (x, y), (sx, sy) in zip(common, [(1, 1), (-1, 1), (-1, -1), (1, -1)], strict=True)
    ]
    features.append(
        {
            "type": "Feature",
            "properties": {"kind": "park", "name": "Town Common"},
            "geometry": {"type": "Polygon", "coordinates": [_ring(common)]},
        }
    )
    park = [(770.0, -390.0), (895.0, -380.0), (930.0, -60.0), (780.0, -70.0)]
    features.append(
        {
            "type": "Feature",
            "properties": {"kind": "park", "name": "Riverside Park"},
            "geometry": {"type": "Polygon", "coordinates": [_ring(park)]},
        }
    )
    boundary = [
        (-2000.0, -2300.0),
        (300.0, -2400.0),
        (2400.0, -2000.0),
        (3000.0, -600.0),
        (3050.0, 900.0),
        (2400.0, 2100.0),
        (300.0, 2400.0),
        (-1900.0, 2250.0),
        (-2200.0, 300.0),
    ]
    features.append(
        {
            "type": "Feature",
            "properties": {"kind": "boundary", "name": "Maple Falls"},
            "geometry": {"type": "Polygon", "coordinates": [_ring(boundary)]},
        }
    )
    h0 = _grid(2, 0)
    pois = [
        ("hospital", "Maple Falls Regional Hospital", (h0[0] + 20, h0[1] - 480)),
        ("school", "Maple Falls Elementary", (_grid(6, 5)[0] + 40, _grid(6, 5)[1] + 250)),
        ("depot", "DPW Garage", (860.0, -470.0)),
        ("townhall", "Town Hall", (_grid(3, 4)[0] + 100, _grid(3, 4)[1] - 20)),
        ("fire", "Fire Station", (_grid(5, 3)[0] + 30, _grid(5, 3)[1] - 40)),
    ]
    for kind, name, (x, y) in pois:
        lon, lat = _PROJ.inverse(x, y)
        features.append(
            {
                "type": "Feature",
                "properties": {"kind": "poi", "poi": kind, "name": name},
                "geometry": {"type": "Point", "coordinates": [round(lon, 7), round(lat, 7)]},
            }
        )
    return {"type": "FeatureCollection", "features": features}


def demo_problem(options: SolveOptions | None = None) -> Problem:
    town = build_town()
    dpw_lon, dpw_lat = _PROJ.inverse(860.0, -470.0)
    north_lon, north_lat = _PROJ.inverse(-1285.0, 1110.0)
    depots = [Depot(id="d1", name="DPW Garage", lon=dpw_lon, lat=dpw_lat)]
    sheds = [
        SaltShed(id="sh1", name="DPW salt shed", lon=dpw_lon, lat=dpw_lat),
        SaltShed(id="sh2", name="North Yard", lon=north_lon, lat=north_lat),
    ]
    trucks = [
        Truck(id="t1", name="Truck 1", depot="d1", size="large", salt_capacity_kg=4500),
        Truck(id="t2", name="Truck 2", depot="d1", size="large", salt_capacity_kg=4500),
        Truck(
            id="t3",
            name="Truck 3",
            depot="d1",
            size="medium",
            salt_capacity_kg=3200,
            plow_speed_kph=24,
        ),
        Truck(
            id="t4",
            name="Pickup 4",
            depot="d1",
            size="small",
            salt_capacity_kg=900,
            plow_speed_kph=20,
        ),
    ]
    return Problem(
        streets=town.streets,
        depots=depots,
        salt_sheds=sheds,
        trucks=trucks,
        options=options or SolveOptions(time_limit_s=10, max_shift_min=240),
    )


def demo_payload() -> dict[str, Any]:
    """Everything the web app needs to seed the demo town."""
    problem = demo_problem()
    return {
        "name": "Maple Falls",
        "center": list(CENTER),
        "zoom": 13.6,
        "units": "imperial",
        "streets": [s.model_dump() for s in problem.streets],
        "depots": [d.model_dump() for d in problem.depots],
        "salt_sheds": [s.model_dump() for s in problem.salt_sheds],
        "trucks": [t.model_dump() for t in problem.trucks],
        "overlays": overlays(),
    }
