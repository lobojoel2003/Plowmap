"""Fast construction of a first solution: balanced districts, then path scanning.

Public works crews think of routes as districts ("Truck 3 has the hill section"), so the
constructive heuristic first splits the town into compact, evenly loaded districts and then
orders each district's streets with a priority-aware nearest-neighbour path scan.
"""

from __future__ import annotations

import numpy as np
from scipy.optimize import linear_sum_assignment

from .instance import INF, Instance

#: Seconds of extra "distance" given to lower-priority streets while path scanning, so a
#: truck takes the nearby priority-1 street before the equally near priority-3 street.
PRIORITY_BIAS_S = np.array([0.0, 0.0, 90.0, 240.0])


def group_work_s(inst: Instance) -> np.ndarray:
    """Approximate time each group takes (service of its cheapest variants, mean truck)."""
    mean_svc = inst.truck_svc.mean(axis=0) if inst.n_trucks else np.zeros(inst.n_arcs)
    work = np.zeros(len(inst.group_tasks))
    for g, tasks in enumerate(inst.group_tasks):
        work[g] = sum(min(mean_svc[a] for a in inst.task_arcs[t]) for t in tasks)
    return work


def _compatible(inst: Instance, truck: int, group: int) -> bool:
    return all(inst.truck_can_serve(truck, t) for t in inst.group_tasks[group])


def _reachable(inst: Instance, truck: int, group: int) -> bool:
    depot = int(inst.truck_depot[truck])
    for t in inst.group_tasks[group]:
        ok = False
        for a in inst.task_arcs[t]:
            if (
                inst.dist_s[depot, inst.arc_start[a]] < INF
                and inst.dist_s[inst.arc_end[a], depot] < INF
            ):
                ok = True
                break
        if not ok:
            return False
    return True


def allowed_trucks(inst: Instance) -> list[list[int]]:
    """For every group, the free trucks that may serve it (lock, size, reachability)."""
    free = inst.free_trucks()
    result: list[list[int]] = []
    for g in range(len(inst.group_tasks)):
        lock = int(inst.group_lock[g])
        if lock >= 0:
            result.append([lock])
            continue
        reach = [t for t in free if _reachable(inst, t, g)]
        fits = [t for t in reach if _compatible(inst, t, g)]
        result.append(fits or reach or free)
    return result


def balanced_districts(inst: Instance, rng: np.random.Generator) -> list[list[int]]:
    """Assign each group to a free truck so districts are compact and evenly loaded."""
    free = inst.free_trucks()
    n_groups = len(inst.group_tasks)
    districts: list[list[int]] = [[] for _ in range(inst.n_trucks)]
    if not free or n_groups == 0:
        return districts
    xy = inst.group_xy
    work = group_work_s(inst)
    allowed = allowed_trucks(inst)
    k = len(free)

    # k-means++ seeding weighted by work
    centers = np.zeros((k, 2))
    probs = work / work.sum() if work.sum() > 0 else np.full(n_groups, 1.0 / n_groups)
    centers[0] = xy[rng.choice(n_groups, p=probs)]
    for c in range(1, k):
        d2 = np.min(((xy[:, None, :] - centers[None, :c, :]) ** 2).sum(axis=2), axis=1) * work
        if d2.sum() <= 0:
            centers[c] = xy[rng.integers(n_groups)]
        else:
            centers[c] = xy[rng.choice(n_groups, p=d2 / d2.sum())]

    # Match clusters to trucks by depot distance (Hungarian), then iterate balanced k-means.
    depot_xy = np.array(
        [
            inst.projection.forward(*inst.node_lonlat[inst.key_nodes[inst.truck_depot[t]]])
            if inst.projection
            else (0.0, 0.0)
            for t in free
        ]
    )
    speed = 1.0 / inst.truck_svc[free].mean(axis=1).clip(min=1e-9)
    capacity_share = speed / speed.sum() * work.sum()

    assignment = np.full(n_groups, -1, dtype=np.int64)
    for _ in range(12):
        cost = ((centers[:, None, :] - depot_xy[None, :, :]) ** 2).sum(axis=2)
        _, col = linear_sum_assignment(cost)
        cluster_truck = [free[c] for c in col]  # cluster i -> truck
        truck_cluster = {t: i for i, t in enumerate(cluster_truck)}
        cap = np.array([capacity_share[col[i]] for i in range(k)]) * 1.04

        d = np.sqrt(((xy[:, None, :] - centers[None, :, :]) ** 2).sum(axis=2))
        # Groups with the strongest preference are placed first ("regret" ordering).
        sorted_d = np.sort(d, axis=1)
        regret = sorted_d[:, 1] - sorted_d[:, 0] if k > 1 else np.zeros(n_groups)
        order = np.argsort(-regret)
        load = np.zeros(k)
        new_assignment = np.full(n_groups, -1, dtype=np.int64)
        # locked / constrained groups first
        constrained = [g for g in order if len(allowed[g]) < len(free)]
        others = [g for g in order if len(allowed[g]) >= len(free)]
        for g in constrained + others:
            options = [truck_cluster[t] for t in allowed[g] if t in truck_cluster]
            options.sort(key=lambda c, g=g: d[g, c])  # type: ignore[misc]
            chosen = options[0]
            for c in options:
                if load[c] + work[g] <= cap[c]:
                    chosen = c
                    break
            new_assignment[g] = chosen
            load[chosen] += work[g]
        moved = int((new_assignment != assignment).sum())
        assignment = new_assignment
        for c in range(k):
            members = assignment == c
            if members.any():
                w = work[members] + 1e-9
                centers[c] = (xy[members] * w[:, None]).sum(axis=0) / w.sum()
        if moved == 0:
            break

    for g in range(n_groups):
        districts[cluster_truck[int(assignment[g])]].append(g)
    return districts


def path_scan(inst: Instance, truck: int, groups: list[int]) -> list[int]:
    """Order the tasks of ``groups`` for ``truck`` with a priority-aware nearest neighbour."""
    tasks = [t for g in groups for t in inst.group_tasks[g]]
    if not tasks:
        return []
    cand_arcs = np.array([a for t in tasks for a in inst.task_arcs[t]], dtype=np.int64)
    cand_task = inst.arc_task[cand_arcs]
    alive = np.ones(len(cand_arcs), dtype=bool)
    starts = inst.arc_start[cand_arcs]
    bias = PRIORITY_BIAS_S[inst.arc_prio[cand_arcs]]
    factor = float(inst.truck_dh_factor[truck])
    cur = int(inst.truck_depot[truck])
    route: list[int] = []
    prev_arc = -1
    remaining = len(tasks)
    while remaining:
        cost = inst.dist_s[cur, starts] * factor + bias
        if prev_arc >= 0:
            # Prefer plowing back down the other side of the street just plowed only when
            # nothing else is adjacent: avoids needless U-turns mid-block.
            uturn = (cand_arcs == inst.arc_rev[prev_arc]) & ~inst.deadend[cur]
            cost = cost + uturn * (inst.uturn_penalty_s + 1.0)
        cost = np.where(alive, cost, INF)
        i = int(np.argmin(cost))
        if cost[i] == INF:
            # unreachable leftovers: append in any order (penalised by evaluation)
            i = int(np.flatnonzero(alive)[0])
        arc = int(cand_arcs[i])
        route.append(arc)
        alive &= cand_task != cand_task[i]
        remaining -= 1
        cur = int(inst.arc_end[arc])
        prev_arc = arc
    return route


def construct(inst: Instance, rng: np.random.Generator) -> list[list[int]]:
    """Full constructive solution: fixed routes kept, free trucks get balanced districts."""
    districts = balanced_districts(inst, rng)
    routes: list[list[int]] = []
    for t in range(inst.n_trucks):
        if t in inst.fixed_routes:
            routes.append(list(inst.fixed_routes[t]))
        else:
            routes.append(path_scan(inst, t, districts[t]))
    return routes
