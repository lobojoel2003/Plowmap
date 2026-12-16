from __future__ import annotations

import math

import pytest

from plowmap_solver.evaluate import balance, evaluate_route, objective
from plowmap_solver.instance import build_instance
from plowmap_solver.schema import Truck

from .conftest import street


def _arcs_for(inst, sid: str) -> list[int]:  # type: ignore[no-untyped-def]
    idx = inst.street_index[sid]
    return [a for a in range(inst.n_arcs) if inst.arc_street[a] == idx]


def test_out_and_back_duration(make_problem) -> None:  # type: ignore[no-untyped-def]
    truck = Truck(id="t1", depot="d1", plow_speed_kph=18, deadhead_speed_kph=45)
    problem = make_problem(
        [street("a", (0, 0), (360, 0), speed_kph=40)], trucks=[truck], uturn_penalty_s=0
    )
    inst = build_instance(problem)
    fwd, back = _arcs_for(inst, "a")
    ev = evaluate_route(inst, 0, [fwd, back])
    plow = 360 / (18 / 3.6)
    assert math.isclose(ev.service_s, 2 * plow, rel_tol=1e-6)
    assert math.isclose(ev.duration_s, 2 * plow, rel_tol=1e-6)  # depot at both ends
    assert ev.refills == 0 and ev.late_s == 0


def test_uturn_penalty_only_mid_block(make_problem) -> None:  # type: ignore[no-untyped-def]
    streets = [
        street("a", (0, 0), (300, 0)),
        street("b", (300, 0), (600, 0)),
        street("c", (300, 0), (300, 300)),
    ]
    inst = build_instance(make_problem(streets, uturn_penalty_s=100))
    a_f, a_b = _arcs_for(inst, "a")
    with_uturn = evaluate_route(inst, 0, [a_f, a_b])
    inst0 = build_instance(make_problem(streets, uturn_penalty_s=0))
    without = evaluate_route(inst0, 0, [a_f, a_b])
    assert math.isclose(with_uturn.duration_s - without.duration_s, 100)
    # turning around at a dead end (end of b) costs nothing extra
    b_f, b_b = _arcs_for(inst, "b")
    assert math.isclose(
        evaluate_route(inst, 0, [a_f, b_f, b_b, a_b]).duration_s,
        evaluate_route(inst0, 0, [a_f, b_f, b_b, a_b]).duration_s,
    )


def test_salt_reload_inserted(make_problem) -> None:  # type: ignore[no-untyped-def]
    truck = Truck(id="t1", depot="d1", salt_capacity_kg=100)
    streets = [street(f"s{i}", (i * 500, 0), ((i + 1) * 500, 0)) for i in range(4)]
    problem = make_problem(streets, trucks=[truck], sheds=[(0, 0)], salt_rate_kg_per_lane_km=120)
    inst = build_instance(problem)
    arcs = [a for sid in ("s0", "s1", "s2", "s3") for a in _arcs_for(inst, sid)[:1]]
    ev = evaluate_route(inst, 0, arcs)
    # each side is 0.5 km x 1 lane x 120 kg = 60 kg; capacity 100 kg -> reload every task
    assert ev.refills == 3
    assert [pos for pos, _ in ev.refill_at] == [1, 2, 3]
    no_sheds = build_instance(make_problem(streets, trucks=[truck], salt_rate_kg_per_lane_km=120))
    assert evaluate_route(no_sheds, 0, arcs).refills == 0
    assert any("No salt sheds" in w for w in no_sheds.warnings)


def test_priority_lateness(make_problem) -> None:  # type: ignore[no-untyped-def]
    streets = [street("far", (0, 0), (5000, 0), priority=1)]
    problem = make_problem(streets, priority_targets_min={1: 1.0})
    inst = build_instance(problem)
    ev = evaluate_route(inst, 0, _arcs_for(inst, "far"))
    assert ev.late_s > 0 and ev.late_cost == pytest.approx(ev.late_s * 3.0)


def test_incompatible_and_over_shift(make_problem) -> None:  # type: ignore[no-untyped-def]
    streets = [street("ct", (0, 0), (3000, 0), max_truck="small")]
    problem = make_problem(
        streets, trucks=[Truck(id="t1", depot="d1", size="large", max_shift_min=1)]
    )
    inst = build_instance(problem)
    ev = evaluate_route(inst, 0, _arcs_for(inst, "ct"))
    assert ev.incompatible == 2
    assert ev.over_shift_s > 0


def test_objective_and_balance() -> None:
    from plowmap_solver.evaluate import RouteEval

    evals = [RouteEval(duration_s=100), RouteEval(duration_s=50), RouteEval()]
    assert objective(evals) == pytest.approx(100 + 0.25 * 150)
    assert balance(evals) == pytest.approx(0.75)
    assert balance([]) == 1.0
    assert objective([]) == 0.0
