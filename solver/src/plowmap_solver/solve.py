"""Top-level solve: compile, construct, optimise, and report."""

from __future__ import annotations

import time

import numpy as np

from . import ortools_solver
from .construct import construct
from .directions import route_directions
from .evaluate import RouteEval, balance, evaluate_route, objective
from .instance import Instance, build_instance
from .schema import (
    Problem,
    RouteOut,
    RouteStats,
    Solution,
    SolutionStats,
    TaskOut,
    Unassigned,
)
from .search import ProgressFn, Search

#: Share of the time budget OR-Tools may use before the improvement phase takes over.
ORTOOLS_SHARE = 0.45


def _pick_method(inst: Instance, requested: str) -> str:
    if requested == "heuristic" or not ortools_solver.available():
        return "heuristic"
    n_nodes = sum(len(inst.task_arcs[t]) for g in inst.group_tasks for t in g)
    if requested == "ortools":
        return "ortools"
    return "ortools" if n_nodes <= 1200 else "heuristic"


def solve(problem: Problem, progress: ProgressFn | None = None) -> Solution:
    """Plan balanced plow routes for ``problem`` within ``problem.options.time_limit_s``."""
    started = time.perf_counter()
    opts = problem.options
    deadline = started + opts.time_limit_s
    rng = np.random.default_rng(opts.seed)

    inst = build_instance(problem)
    warnings = list(inst.warnings)

    routes = construct(inst, rng)
    best_obj = objective([evaluate_route(inst, t, r) for t, r in enumerate(routes)])
    method = _pick_method(inst, opts.method)
    label = "heuristic"
    if method == "ortools" and inst.group_tasks:
        budget = max(0.5, (deadline - time.perf_counter()) * ORTOOLS_SHARE)
        or_routes = ortools_solver.solve_ortools(inst, budget)
        if or_routes is not None:
            or_obj = objective([evaluate_route(inst, t, r) for t, r in enumerate(or_routes)])
            label = "ortools"
            if or_obj < best_obj:
                routes, best_obj = or_routes, or_obj
        elif opts.method == "ortools":
            warnings.append("OR-Tools found no solution in time; used the built-in heuristic.")

    search = Search(inst, routes, rng, deadline, progress)
    routes, evals = search.run()
    label += "+lns"

    return _report(inst, routes, evals, warnings, label, search.iterations, started)


def _report(
    inst: Instance,
    routes: list[list[int]],
    evals: list[RouteEval],
    warnings: list[str],
    method: str,
    iterations: int,
    started: float,
) -> Solution:
    problem = inst.problem
    include = problem.options.include_directions
    out: list[RouteOut] = []
    for t, seq in enumerate(routes):
        ev = evals[t]
        tasks: list[TaskOut] = []
        prev_done = 0.0
        for pos, a in enumerate(seq):
            done = float(ev.completion[pos])
            begin = done - float(inst.truck_svc[t, a])
            tasks.append(
                TaskOut(
                    street=problem.streets[int(inst.arc_street[a])].id,
                    dir="forward" if inst.arc_dir[a] > 0 else "backward",
                    start_min=round(max(begin, prev_done) / 60.0, 2),
                    end_min=round(done / 60.0, 2),
                )
            )
            prev_done = done
        plow_m = float(inst.arc_plow_m[seq].sum()) if seq else 0.0
        deadhead_m = 0.0
        path: list[list[float]] = []
        legs = []
        instructions = []
        if include and seq:
            directions = route_directions(inst, t, seq, ev)
            path, legs, instructions = directions.path, directions.legs, directions.instructions
            deadhead_m = directions.deadhead_m
        elif seq:
            deadhead_m = ev.travel_s * 45 / 3.6 / float(inst.truck_dh_factor[t])
        streets = len({int(inst.arc_street[a]) for a in seq})
        out.append(
            RouteOut(
                truck=problem.trucks[t].id,
                tasks=tasks,
                stats=RouteStats(
                    duration_min=round(ev.duration_s / 60.0, 2),
                    plow_km=round(plow_m / 1000.0, 3),
                    deadhead_km=round(deadhead_m / 1000.0, 3),
                    salt_kg=round(ev.salt_kg, 1),
                    refills=ev.refills,
                    streets=streets,
                    priority_late_min=round(ev.late_s / 60.0, 2),
                    over_shift_min=round(ev.over_shift_s / 60.0, 2),
                ),
                path=path,
                legs=legs,
                instructions=instructions,
            )
        )
        truck_name = problem.trucks[t].name or problem.trucks[t].id
        if ev.over_shift_s > 60:
            warnings.append(
                f"{truck_name} needs {ev.duration_s / 60:.0f} min, "
                f"{ev.over_shift_s / 60:.0f} min over the shift limit."
            )
        if ev.incompatible:
            warnings.append(
                f"{truck_name} plows {ev.incompatible} street(s) marked for smaller trucks; "
                "add a smaller truck or relax the size limit."
            )

    durations = [e.duration_s for e in evals]
    return Solution(
        routes=out,
        unassigned=[Unassigned(street=s, reason=r) for s, r in inst.unassigned],
        warnings=warnings,
        stats=SolutionStats(
            makespan_min=round(max(durations, default=0.0) / 60.0, 2),
            total_min=round(sum(durations) / 60.0, 2),
            balance=round(balance(evals), 4),
            method=method,
            iterations=iterations,
            solve_s=round(time.perf_counter() - started, 3),
            objective=round(objective(evals), 2),
        ),
    )
