from __future__ import annotations

import itertools
from collections import Counter

import pytest

from plowmap_solver import solve
from plowmap_solver.demo import demo_problem
from plowmap_solver.instance import derive_passes
from plowmap_solver.schema import Locks, Problem, Solution, SolveOptions, Truck

from .conftest import grid_streets, street


def assert_complete(problem: Problem, solution: Solution) -> None:
    """Every required, reachable street is plowed the right number of times, once per side."""
    unassigned = {u.street for u in solution.unassigned}
    plowed: Counter[tuple[str, str]] = Counter()
    for route in solution.routes:
        for task in route.tasks:
            plowed[(task.street, task.dir)] += 1
    for s in problem.streets:
        if not s.required or s.id in unassigned:
            assert not any(k[0] == s.id for k in plowed), f"{s.id} should not be plowed"
            continue
        sides = plowed[(s.id, "forward")] + plowed[(s.id, "backward")]
        if s.oneway:
            assert plowed[(s.id, "forward")] == 1 and plowed[(s.id, "backward")] == 0, s.id
        elif derive_passes(s) == 2:
            assert plowed[(s.id, "forward")] == 1 and plowed[(s.id, "backward")] == 1, s.id
        else:
            assert sides == 1, s.id


def street_routes(solution: Solution) -> dict[str, set[str]]:
    owner: dict[str, set[str]] = {}
    for route in solution.routes:
        for task in route.tasks:
            owner.setdefault(task.street, set()).add(route.truck)
    return owner


@pytest.fixture(scope="module")
def demo_solution() -> tuple[Problem, Solution]:
    problem = demo_problem(SolveOptions(time_limit_s=6, max_shift_min=240))
    return problem, solve(problem)


def test_demo_town_is_fully_covered_and_balanced(demo_solution: tuple[Problem, Solution]) -> None:
    problem, solution = demo_solution
    assert_complete(problem, solution)
    assert not solution.unassigned
    assert solution.stats.balance > 0.9
    assert all(len(owners) == 1 for owners in street_routes(solution).values())
    assert all(r.stats.streets > 0 for r in solution.routes)


def test_demo_respects_truck_sizes(demo_solution: tuple[Problem, Solution]) -> None:
    problem, solution = demo_solution
    size = {t.id: t.size for t in problem.trucks}
    limits = {s.id: s.max_truck for s in problem.streets if s.max_truck}
    rank = {"small": 0, "medium": 1, "large": 2}
    for route in solution.routes:
        for task in route.tasks:
            if task.street in limits:
                assert rank[size[route.truck]] <= rank[limits[task.street]], (
                    route.truck,
                    task.street,
                )


def test_demo_directions_are_consistent(demo_solution: tuple[Problem, Solution]) -> None:
    _, solution = demo_solution
    for route in solution.routes:
        ins = route.instructions
        assert ins[0].type == "depart" and ins[-1].type == "arrive"
        indices = [i.path_index for i in ins]
        assert indices == sorted(indices)
        assert ins[-1].path_index == len(route.path) - 1
        assert all(i.location == route.path[i.path_index] for i in ins)
        assert [i.index for i in ins] == list(range(len(ins)))
        legs = route.legs
        assert legs[0].from_ == 0 and legs[-1].to == len(route.path) - 1
        assert all(a.to == b.from_ for a, b in itertools.pairwise(legs))
        plowed_legs = {leg.street for leg in legs if leg.kind == "plow"}
        assert plowed_legs == {t.street for t in route.tasks}
    refills = [i for r in solution.routes for i in r.instructions if i.type == "refill"]
    assert sum(r.stats.refills for r in solution.routes) == len(refills)


def test_task_times_are_increasing(demo_solution: tuple[Problem, Solution]) -> None:
    _, solution = demo_solution
    for route in solution.routes:
        ends = [t.end_min for t in route.tasks]
        assert ends == sorted(ends)
        assert all(t.start_min <= t.end_min for t in route.tasks)
        assert ends[-1] <= route.stats.duration_min


@pytest.mark.parametrize("method", ["heuristic", "ortools"])
def test_methods_on_grid(make_problem, method: str) -> None:  # type: ignore[no-untyped-def]
    problem = make_problem(grid_streets(5, 4), trucks=3, method=method, time_limit_s=2)
    solution = solve(problem)
    assert_complete(problem, solution)
    assert solution.stats.method.startswith(method)
    assert solution.stats.balance > 0.8


def test_street_lock_is_kept(make_problem) -> None:  # type: ignore[no-untyped-def]
    problem = make_problem(grid_streets(4, 4), trucks=3)
    locked = {"h0_0": "t3", "v3_2": "t3", "h2_3": "t1"}
    problem.locks = Locks(streets=locked)
    solution = solve(problem)
    assert_complete(problem, solution)
    owners = street_routes(solution)
    for sid, tid in locked.items():
        assert owners[sid] == {tid}


def test_fixed_route_is_kept_exactly(make_problem) -> None:  # type: ignore[no-untyped-def]
    problem = make_problem(grid_streets(4, 3), trucks=2)
    sequence = [
        {"street": "h0_0", "dir": "forward"},
        {"street": "h1_0", "dir": "forward"},
        {"street": "h1_0", "dir": "backward"},
        {"street": "h0_0", "dir": "backward"},
    ]
    problem.locks = Locks.model_validate({"routes": {"t2": sequence}})
    solution = solve(problem)
    assert_complete(problem, solution)
    fixed = next(r for r in solution.routes if r.truck == "t2")
    assert [{"street": t.street, "dir": t.dir} for t in fixed.tasks] == sequence


def test_every_route_locked_reports_unassigned(make_problem) -> None:  # type: ignore[no-untyped-def]
    problem = make_problem(grid_streets(3, 2), trucks=1)
    problem.locks = Locks.model_validate({"routes": {"t1": [{"street": "h0_0", "dir": "forward"}]}})
    solution = solve(problem)
    assert solution.unassigned
    assert all(u.reason == "every route is locked" for u in solution.unassigned)


def test_resequence_mode_keeps_assignment(make_problem) -> None:  # type: ignore[no-untyped-def]
    problem = make_problem(grid_streets(4, 3), trucks=2)
    first = solve(problem)
    problem.locks = Locks(streets={s: next(iter(t)) for s, t in street_routes(first).items()})
    second = solve(problem)
    assert street_routes(second) == street_routes(first)
    assert second.stats.objective <= first.stats.objective * 1.05


def test_heterogeneous_fleet_balances_by_time(make_problem) -> None:  # type: ignore[no-untyped-def]
    trucks = [
        Truck(id="fast", depot="d1", plow_speed_kph=30),
        Truck(id="slow", depot="d1", plow_speed_kph=12),
    ]
    problem = make_problem(grid_streets(5, 4), trucks=trucks, time_limit_s=3)
    solution = solve(problem)
    by_truck = {r.truck: r.stats for r in solution.routes}
    assert by_truck["fast"].plow_km > by_truck["slow"].plow_km
    assert solution.stats.balance > 0.8


def test_single_pass_streets_choose_a_direction(make_problem) -> None:  # type: ignore[no-untyped-def]
    problem = make_problem(grid_streets(4, 3, lanes=1), trucks=2)
    solution = solve(problem)
    assert_complete(problem, solution)


def test_no_directions_mode(make_problem) -> None:  # type: ignore[no-untyped-def]
    problem = make_problem(grid_streets(3, 3), trucks=2, include_directions=False)
    solution = solve(problem)
    assert all(not r.path and not r.instructions for r in solution.routes)
    assert all(r.stats.deadhead_km >= 0 for r in solution.routes)


def test_unused_truck_has_empty_route(make_problem) -> None:  # type: ignore[no-untyped-def]
    problem = make_problem([street("a", (0, 0), (200, 0))], trucks=3)
    solution = solve(problem)
    assert sum(1 for r in solution.routes if r.tasks) == 1
    assert solution.stats.balance == 1.0
    empty = next(r for r in solution.routes if not r.tasks)
    assert empty.stats.duration_min == 0 and empty.instructions == []


def test_solution_json_round_trip(demo_solution: tuple[Problem, Solution]) -> None:
    _, solution = demo_solution
    data = solution.to_json()
    assert '"from":' in data and '"from_"' not in data
    again = Solution.model_validate_json(data)
    assert again.routes[0].legs[0].from_ == solution.routes[0].legs[0].from_


def test_priority_streets_come_first(demo_solution: tuple[Problem, Solution]) -> None:
    problem, solution = demo_solution
    priority = {s.id: s.priority for s in problem.streets}
    share: dict[int, list[float]] = {1: [], 3: []}
    for route in solution.routes:
        for task in route.tasks:
            p = priority[task.street]
            if p in share:
                share[p].append(task.end_min / route.stats.duration_min)
    mean = {p: sum(v) / len(v) for p, v in share.items()}
    assert mean[1] < 0.35 < mean[3]
