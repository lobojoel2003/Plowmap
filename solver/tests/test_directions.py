from __future__ import annotations

import pytest

from plowmap_solver.directions import route_directions
from plowmap_solver.evaluate import evaluate_route
from plowmap_solver.geo import (
    bearing_deg,
    cardinal,
    format_distance,
    haversine_m,
    turn_angle_deg,
)
from plowmap_solver.instance import build_instance

from .conftest import ll, street


@pytest.mark.parametrize(
    ("meters", "units", "text"),
    [
        (30, "imperial", "100 ft"),
        (100, "imperial", "350 ft"),
        (1609.344 * 0.42, "imperial", "0.4 mi"),
        (5, "metric", "10 m"),
        (444, "metric", "440 m"),
        (1260, "metric", "1.3 km"),
    ],
)
def test_format_distance(meters: float, units: str, text: str) -> None:
    assert format_distance(meters, units) == text


def test_angles_and_cardinals() -> None:
    assert turn_angle_deg(0, 90) == 90
    assert turn_angle_deg(0, 270) == -90
    assert turn_angle_deg(10, 190) == 180
    assert cardinal(0) == "north" and cardinal(91) == "east" and cardinal(225) == "southwest"
    assert round(bearing_deg(ll(0, 0), ll(0, 100))) == 0
    assert round(bearing_deg(ll(0, 0), ll(100, 0))) == 90
    assert 99 < haversine_m(ll(0, 0), ll(100, 0)) < 101


def _arc(inst, sid: str, direction: int) -> int:  # type: ignore[no-untyped-def]
    idx = inst.street_index[sid]
    return next(
        a for a in range(inst.n_arcs) if inst.arc_street[a] == idx and inst.arc_dir[a] == direction
    )


def test_turns_uturns_and_blade_changes(make_problem) -> None:  # type: ignore[no-untyped-def]
    # Garage at the west end of Main St; Oak St goes north from the middle, Elm Ct is a dead end.
    streets = [
        street("m1", (0, 0), (300, 0), name="Main St"),
        street("m2", (300, 0), (600, 0), name="Main St"),
        street("oak", (300, 0), (300, 400), name="Oak St"),
        street("elm", (300, 400), (100, 400), name="Elm Ct"),
    ]
    problem = make_problem(streets, trucks=1)
    inst = build_instance(problem)
    route = [
        _arc(inst, "m1", 1),
        _arc(inst, "oak", 1),  # left turn onto Oak St
        _arc(inst, "elm", 1),  # left turn onto Elm Ct
        _arc(inst, "elm", -1),  # turn around at the dead end
        _arc(inst, "oak", -1),
        _arc(inst, "m2", 1),  # left onto Main St heading east
    ]
    ev = evaluate_route(inst, 0, route)
    d = route_directions(inst, 0, route, ev)
    kinds = [(i.type, i.modifier) for i in d.instructions]
    assert kinds[0] == ("depart", None)
    assert ("turn", "left") in kinds
    assert ("uturn", "uturn") in kinds
    assert kinds[-1] == ("arrive", None)
    texts = [i.text for i in d.instructions]
    assert texts[0].startswith("Leave Garage heading east on Main St and plow")
    assert any(t.startswith("Turn around at the end of Elm Ct") for t in texts)
    assert any(t.startswith("Turn left onto Oak St and plow") for t in texts)
    # the way home is deadheading
    assert d.deadhead_m > 0 and not d.instructions[-2].plow
    assert sum(i.distance_m for i in d.instructions) == pytest.approx(
        d.plow_m + d.deadhead_m, rel=1e-3
    )


def test_metric_units(make_problem) -> None:  # type: ignore[no-untyped-def]
    problem = make_problem(
        [street("a", (0, 0), (800, 0), name="Long Rd")], trucks=1, units="metric"
    )
    inst = build_instance(problem)
    route = [_arc(inst, "a", 1), _arc(inst, "a", -1)]
    d = route_directions(inst, 0, route, evaluate_route(inst, 0, route))
    assert d.instructions[0].text.endswith("plow 800 m")


def test_refill_instruction(make_problem) -> None:  # type: ignore[no-untyped-def]
    from plowmap_solver.schema import Truck

    streets = [
        street(f"s{i}", (i * 500, 0), ((i + 1) * 500, 0), name=f"Road {i}") for i in range(3)
    ]
    problem = make_problem(
        streets,
        trucks=[Truck(id="t1", depot="d1", salt_capacity_kg=70)],
        sheds=[(0, 0)],
        salt_rate_kg_per_lane_km=120,
    )
    inst = build_instance(problem)
    route = [_arc(inst, f"s{i}", 1) for i in range(3)]
    ev = evaluate_route(inst, 0, route)
    d = route_directions(inst, 0, route, ev)
    refills = [i for i in d.instructions if i.type == "refill"]
    assert len(refills) == ev.refills == 2
    assert refills[0].text.startswith("Refill salt at Shed 0, then head east on Road 0")


def test_empty_route() -> None:
    from plowmap_solver.directions import RouteDirections

    empty = RouteDirections([], [], [], 0.0, 0.0)
    assert empty.instructions == []
