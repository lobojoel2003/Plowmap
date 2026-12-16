from __future__ import annotations

import math

import pytest
from pydantic import ValidationError

from plowmap_solver.instance import build_instance, derive_passes
from plowmap_solver.schema import Depot, Locks, Problem, Street, Truck

from .conftest import ll, street


@pytest.mark.parametrize(
    ("kwargs", "expected"),
    [
        ({}, 2),
        ({"oneway": True}, 1),
        ({"lanes": 1}, 1),
        ({"highway": "service"}, 1),
        ({"passes": 1}, 1),
        ({"passes": 2, "lanes": 1}, 2),
    ],
)
def test_derive_passes(kwargs: dict[str, object], expected: int) -> None:
    s = street("s", (0, 0), (100, 0), **kwargs)
    assert derive_passes(s) == expected


def test_tasks_per_street_type(make_problem) -> None:  # type: ignore[no-untyped-def]
    streets = [
        street("two", (0, 0), (100, 0)),
        street("one", (100, 0), (200, 0), oneway=True),
        street("narrow", (100, 0), (100, 100), lanes=1),
        street("back", (200, 0), (100, 100)),
    ]
    inst = build_instance(make_problem(streets))
    tasks_by_street: dict[str, list[list[int]]] = {}
    for t, arcs in enumerate(inst.task_arcs):
        sid = inst.problem.streets[int(inst.task_street[t])].id
        tasks_by_street.setdefault(sid, []).append(arcs)
    assert len(tasks_by_street["two"]) == 2
    assert all(len(a) == 1 for a in tasks_by_street["two"])
    assert len(tasks_by_street["one"]) == 1 and len(tasks_by_street["one"][0]) == 1
    assert len(tasks_by_street["narrow"]) == 1 and len(tasks_by_street["narrow"][0]) == 2
    # opposite arcs know each other
    a, b = (arcs[0] for arcs in tasks_by_street["two"])
    assert inst.arc_rev[a] == b and inst.arc_rev[b] == a


def test_both_sides_form_one_group(make_problem) -> None:  # type: ignore[no-untyped-def]
    streets = [street("a", (0, 0), (100, 0)), street("b", (100, 0), (200, 0))]
    inst = build_instance(make_problem(streets))
    assert len(inst.group_tasks) == 2
    assert all(len(g) == 2 for g in inst.group_tasks)
    split = build_instance(make_problem(streets, same_route_both_sides=False))
    assert len(split.group_tasks) == 4


def test_unrequired_streets_are_driven_not_plowed(make_problem) -> None:  # type: ignore[no-untyped-def]
    streets = [
        street("hwy", (0, 0), (1000, 0), required=False),
        street("lane", (1000, 0), (1000, 200)),
    ]
    inst = build_instance(make_problem(streets))
    plowed = {inst.problem.streets[int(s)].id for s in inst.task_street}
    assert plowed == {"lane"}
    assert not inst.unassigned


def test_unreachable_streets_are_reported(make_problem) -> None:  # type: ignore[no-untyped-def]
    streets = [
        street("home", (0, 0), (100, 0)),
        street("island", (5000, 5000), (5100, 5000)),
    ]
    inst = build_instance(make_problem(streets))
    assert [sid for sid, _ in inst.unassigned] == ["island"]
    assert "unreachable" in inst.unassigned[0][1]


def test_one_way_trap_is_unreachable(make_problem) -> None:  # type: ignore[no-untyped-def]
    # a one-way street into a dead end can be entered but never left
    streets = [
        street("main", (0, 0), (100, 0)),
        street("trap", (100, 0), (200, 0), oneway=True),
    ]
    inst = build_instance(make_problem(streets))
    assert ("trap", "unreachable from the depots") in inst.unassigned


def test_parallel_edges_use_the_fastest(make_problem) -> None:  # type: ignore[no-untyped-def]
    slow = street("slow", (0, 0), (300, 0), u="A", v="B", speed_kph=10)
    fast = street("fast", (0, 0), (300, 0), u="A", v="B", speed_kph=40)
    inst = build_instance(make_problem([slow, fast]))
    a, b = inst.node_index["A"], inst.node_index["B"]
    s_idx, direction = inst.edge_best[(a, b)]
    assert inst.problem.streets[s_idx].id == "fast" and direction == 1
    ka, kb = inst.key_of_node[a], inst.key_of_node[b]
    assert math.isclose(inst.dist_s[ka, kb], 300 / (40 / 3.6), rel_tol=0.01)


def test_depot_snaps_to_street(make_problem) -> None:  # type: ignore[no-untyped-def]
    inst = build_instance(make_problem([street("a", (0, 0), (100, 0))], depot_xy=(90, 20)))
    node = int(inst.key_nodes[inst.truck_depot[0]])
    assert inst.node_ids[node] == "100_0"


def test_far_depot_warns(make_problem) -> None:  # type: ignore[no-untyped-def]
    inst = build_instance(make_problem([street("a", (0, 0), (100, 0))], depot_xy=(3000, 0)))
    assert any("from the nearest street" in w for w in inst.warnings)


def test_validation_errors() -> None:
    depot = Depot(id="d1", lon=0, lat=0)
    s = Street(id="s", u="a", v="b", geometry=[[0, 0], [0.001, 0]])
    with pytest.raises(ValidationError, match="unknown depot"):
        Problem(streets=[s], depots=[depot], trucks=[Truck(id="t", depot="nope")])
    with pytest.raises(ValidationError, match="street ids must be unique"):
        Problem(streets=[s, s], depots=[depot], trucks=[Truck(id="t", depot="d1")])
    with pytest.raises(ValidationError, match="unknown truck"):
        Problem(
            streets=[s],
            depots=[depot],
            trucks=[Truck(id="t", depot="d1")],
            locks=Locks(streets={"s": "x"}),
        )
    with pytest.raises(ValidationError):
        Street(id="s", u="a", v="b", geometry=[[0, 0]])


def test_tags_are_normalised() -> None:
    s = Street(
        id="s", u="a", v="b", geometry=[ll(0, 0), ll(1, 1)], tags=[" Hill", "hill", "School "]
    )
    assert s.tags == ["hill", "school"]


def test_locked_route_tasks_leave_the_pool(make_problem) -> None:  # type: ignore[no-untyped-def]
    streets = [street("a", (0, 0), (100, 0)), street("b", (100, 0), (200, 0))]
    problem = make_problem(streets)
    problem.locks = Locks.model_validate({"routes": {"t1": [{"street": "a", "dir": "forward"}]}})
    inst = build_instance(problem)
    assert 0 in inst.fixed_routes and len(inst.fixed_routes[0]) == 1
    # the other side of "a" is free again, as its own group
    free_streets = sorted(
        inst.problem.streets[int(inst.task_street[t])].id for t in inst.free_tasks
    )
    assert free_streets == ["a", "b", "b"]
