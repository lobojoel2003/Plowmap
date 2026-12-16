"""Exact evaluation of routes: time, salt reloads, priority lateness and penalties.

Every optimiser in the package (construction, OR-Tools, local search) may use approximations
to rank moves, but solutions are always compared with :func:`evaluate_route` and
:func:`objective`, so the numbers a public works director sees are the numbers the solver
optimised.
"""

from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass, field

import numpy as np

from .instance import INF, FloatArray, Instance

#: Objective weights, all in seconds-equivalent.
W_MAKESPAN = 1.0  # the longest route: the time until the whole town is plowed
W_TOTAL = 0.25  # total truck-hours (fuel, overtime)
W_OVER_SHIFT = 4.0  # each second beyond the shift limit
W_INCOMPATIBLE = 7200.0  # each street plowed by a truck too large for it


@dataclass
class RouteEval:
    duration_s: float = 0.0
    service_s: float = 0.0
    travel_s: float = 0.0
    late_s: float = 0.0  # unweighted
    late_cost: float = 0.0  # weighted by priority
    order_cost: float = 0.0  # small pull of priority streets towards the start
    salt_kg: float = 0.0
    refills: int = 0
    over_shift_s: float = 0.0
    incompatible: int = 0
    #: (position, shed key): reload before the task at ``position``
    refill_at: list[tuple[int, int]] = field(default_factory=list)
    #: completion time (s) of each task
    completion: FloatArray = field(default_factory=lambda: np.zeros(0))

    @property
    def feasible(self) -> bool:
        return self.duration_s < INF

    def penalty(self) -> float:
        return (
            self.late_cost
            + self.order_cost
            + W_OVER_SHIFT * self.over_shift_s
            + W_INCOMPATIBLE * self.incompatible
        )


EMPTY = RouteEval()


def evaluate_route(inst: Instance, truck: int, arcs: Sequence[int]) -> RouteEval:
    """Evaluate one truck's route (depot -> arcs in order -> depot)."""
    n = len(arcs)
    if n == 0:
        return RouteEval()
    a = np.fromiter(arcs, dtype=np.int64, count=n)
    starts = inst.arc_start[a]
    ends = inst.arc_end[a]
    depot = int(inst.truck_depot[truck])
    factor = float(inst.truck_dh_factor[truck])
    dist = inst.dist_s

    prev_end = np.empty(n, dtype=np.int64)
    prev_end[0] = depot
    prev_end[1:] = ends[:-1]
    travel = dist[prev_end, starts] * factor
    if n > 1 and inst.uturn_penalty_s > 0:
        uturn = (
            (ends[:-1] == starts[1:]) & (inst.arc_rev[a[:-1]] == a[1:]) & ~inst.deadend[ends[:-1]]
        )
        travel[1:] += uturn * inst.uturn_penalty_s
    service = inst.truck_svc[truck, a]
    salt = inst.arc_salt[a]

    refill_at: list[tuple[int, int]] = []
    capacity = float(inst.truck_capacity[truck])
    total_salt = float(salt.sum())
    if len(inst.shed_keys) and total_salt > capacity > 0:
        cum = np.cumsum(salt)
        used_before = 0.0
        last = 0
        sheds = inst.shed_keys
        while True:
            j = int(np.searchsorted(cum, used_before + capacity, side="right"))
            j = max(j, last + 1)
            if j >= n:
                break
            via = dist[prev_end[j], sheds] + dist[sheds, starts[j]]
            k = int(np.argmin(via))
            if via[k] == INF:
                break
            detour = via[k] * factor + inst.refill_s
            travel[j] = detour
            refill_at.append((j, int(sheds[k])))
            used_before = float(cum[j - 1])
            last = j

    steps = travel + service
    completion = np.cumsum(steps)
    back = dist[ends[-1], depot] * factor
    duration = float(completion[-1] + back)

    prio = inst.arc_prio[a]
    late = np.maximum(0.0, completion - inst.prio_target_s[prio])
    late = np.where(np.isfinite(late), late, 0.0)
    late_cost = float((late * inst.prio_weight[prio]).sum())
    order_cost = float((completion * inst.prio_early[prio]).sum())
    incompatible = int((inst.arc_max_rank[a] < inst.truck_rank[truck]).sum())
    service_total = float(service.sum())

    return RouteEval(
        duration_s=duration,
        service_s=service_total,
        travel_s=duration - service_total,
        late_s=float(late.sum()),
        late_cost=late_cost,
        order_cost=order_cost,
        salt_kg=total_salt,
        refills=len(refill_at),
        over_shift_s=max(0.0, duration - float(inst.truck_shift_s[truck])),
        incompatible=incompatible,
        refill_at=refill_at,
        completion=completion,
    )


def objective(evals: Sequence[RouteEval]) -> float:
    """Single number to minimise. Balancing comes from the makespan term."""
    if not evals:
        return 0.0
    durations = [e.duration_s for e in evals]
    return W_MAKESPAN * max(durations) + W_TOTAL * sum(durations) + sum(e.penalty() for e in evals)


def balance(evals: Sequence[RouteEval]) -> float:
    """Mean duration of the routes in use divided by the longest (1.0 = perfectly even)."""
    used = [e.duration_s for e in evals if e.duration_s > 0]
    if not used:
        return 1.0
    return float(sum(used) / len(used) / max(used))
