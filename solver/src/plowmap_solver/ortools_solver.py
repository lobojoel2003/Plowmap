"""Google OR-Tools model of the plow routing problem.

The arc routing problem is transformed into a node routing problem in the classic way: every
arc a truck may plow becomes a node; travelling from node *i* to node *j* costs plowing arc *i*
plus the fastest deadhead from the end of *i* to the start of *j*. Streets that one pass in
either direction clears become a pair of nodes in a mandatory disjunction, so OR-Tools picks
the better direction.

Balance comes from the global span cost on the time dimension (it minimises the longest
route), shift limits and priority deadlines are soft upper bounds, and locks and truck sizes
restrict which vehicles may visit a node. Salt reloads are left to the exact evaluator used by
the improvement phase.
"""

from __future__ import annotations

import itertools
from typing import Any

import numpy as np

from .construct import allowed_trucks
from .instance import INF, Instance

try:  # pragma: no cover - import guard
    from ortools.constraint_solver import pywrapcp, routing_enums_pb2

    HAVE_ORTOOLS = True
except ImportError:  # pragma: no cover
    HAVE_ORTOOLS = False

#: OR-Tools works on full matrices; above this many nodes the built-in heuristic is faster.
MAX_NODES = 1600
SPAN_COEFFICIENT = 4  # ratio of makespan weight to total time weight in the objective


def available() -> bool:
    return HAVE_ORTOOLS


def solve_ortools(inst: Instance, time_limit_s: float) -> list[list[int]] | None:
    """Return routes (arc lists per truck) or ``None`` if OR-Tools found nothing in time."""
    if not HAVE_ORTOOLS:
        return None
    free = inst.free_trucks()
    groups = inst.group_tasks
    if not free or not groups:
        return None
    allowed = allowed_trucks(inst)

    depots = sorted({int(inst.truck_depot[t]) for t in free})
    depot_node = {d: i for i, d in enumerate(depots)}
    arcs: list[int] = []
    for g in range(len(groups)):
        for task in groups[g]:
            arcs.extend(inst.task_arcs[task])
    n_dep = len(depots)
    n_nodes = n_dep + len(arcs)
    if n_nodes > MAX_NODES:
        return None
    arc_node = {a: n_dep + i for i, a in enumerate(arcs)}

    starts = np.concatenate([np.array(depots, dtype=np.int64), inst.arc_start[arcs]])
    ends = np.concatenate([np.array(depots, dtype=np.int64), inst.arc_end[arcs]])
    base = inst.dist_s[np.ix_(ends, starts)]
    finite = np.isfinite(base)
    big = float(np.nanmax(np.where(finite, base, 0.0))) * 10 + 1e5
    base = np.where(finite, base, big)
    # U-turns at intersections
    if inst.uturn_penalty_s > 0 and arcs:
        arr = np.array(arcs, dtype=np.int64)
        rev = inst.arc_rev[arr]
        for i, r in enumerate(rev):
            if r >= 0 and int(r) in arc_node and not inst.deadend[inst.arc_end[arr[i]]]:
                base[n_dep + i, arc_node[int(r)]] += inst.uturn_penalty_s

    vehicle_starts = [depot_node[int(inst.truck_depot[t])] for t in free]
    manager = pywrapcp.RoutingIndexManager(n_nodes, len(free), vehicle_starts, vehicle_starts)
    routing = pywrapcp.RoutingModel(manager)

    callbacks: list[int] = []
    profile_cb: dict[tuple[float, int], int] = {}
    keep_alive: list[Any] = []
    for t in free:
        factor = float(inst.truck_dh_factor[t])
        key = (factor, hash(inst.truck_svc[t].tobytes()))
        if key not in profile_cb:
            svc = np.concatenate([np.zeros(n_dep), inst.truck_svc[t, arcs]])
            matrix = np.rint(base * factor + svc[:, None]).astype(np.int64)
            np.fill_diagonal(matrix, 0)
            rows = matrix.tolist()
            keep_alive.append(rows)
            profile_cb[key] = routing.RegisterTransitMatrix(rows)
        callbacks.append(profile_cb[key])
    for v, cb in enumerate(callbacks):
        routing.SetArcCostEvaluatorOfVehicle(cb, v)

    horizon = int(min(2**40, float(np.max(inst.truck_svc[free].sum(axis=1))) * 4 + big * 4))
    routing.AddDimensionWithVehicleTransits(callbacks, 0, horizon, True, "time")
    time_dim = routing.GetDimensionOrDie("time")
    time_dim.SetGlobalSpanCostCoefficient(SPAN_COEFFICIENT)
    for v, t in enumerate(free):
        shift = int(inst.truck_shift_s[t])
        time_dim.SetCumulVarSoftUpperBound(routing.End(v), shift, 4)

    truck_vehicle = {t: v for v, t in enumerate(free)}
    solver = routing.solver()
    for g, tasks in enumerate(groups):
        vehicles = [truck_vehicle[t] for t in allowed[g] if t in truck_vehicle]
        directed_nodes: list[int] = []
        for task in tasks:
            variants = inst.task_arcs[task]
            indices = [manager.NodeToIndex(arc_node[a]) for a in variants]
            if len(indices) > 1:
                routing.AddDisjunction(indices)  # exactly one direction
            else:
                directed_nodes.append(indices[0])
            if len(vehicles) < len(free):
                # -1 keeps the "not visited" value legal for the unused disjunction member
                for idx in indices:
                    routing.VehicleVar(idx).SetValues([-1, *vehicles])
            for a, idx in zip(variants, indices, strict=True):
                prio = int(inst.arc_prio[a])
                target = inst.prio_target_s[prio]
                weight = inst.prio_weight[prio]
                if target < INF and weight > 0:
                    time_dim.SetCumulVarSoftUpperBound(idx, int(target), max(1, round(weight)))
        # both sides of a street on one truck
        for first, other in itertools.pairwise(directed_nodes):
            solver.Add(routing.VehicleVar(first) == routing.VehicleVar(other))

    params = pywrapcp.DefaultRoutingSearchParameters()
    params.first_solution_strategy = routing_enums_pb2.FirstSolutionStrategy.PATH_CHEAPEST_ARC
    params.local_search_metaheuristic = (
        routing_enums_pb2.LocalSearchMetaheuristic.GUIDED_LOCAL_SEARCH
    )
    params.time_limit.FromMilliseconds(max(200, int(time_limit_s * 1000)))
    params.log_search = False

    assignment = routing.SolveWithParameters(params)
    if assignment is None:
        return None
    node_arc = {node: a for a, node in arc_node.items()}
    routes: list[list[int]] = []
    for t in range(inst.n_trucks):
        if t in inst.fixed_routes:
            routes.append(list(inst.fixed_routes[t]))
            continue
        v = truck_vehicle[t]
        seq: list[int] = []
        index = routing.Start(v)
        while not routing.IsEnd(index):
            node = manager.IndexToNode(index)
            if node >= n_dep:
                seq.append(node_arc[node])
            index = assignment.Value(routing.NextVar(index))
        routes.append(seq)
    return routes
