"""Improvement phase: large neighbourhood search plus local search, under a time limit.

* **Ruin and recreate** (LNS): remove a handful of streets that are near each other, a slice
  of one route, or a corner of the longest route, then reinsert them greedily with a cost that
  sees the makespan, total time, priority deadlines and truck sizes. Simulated-annealing
  acceptance lets the search walk through slightly worse solutions to escape local optima.
* **Local search**: within a route, move chains of 1-3 streets (or-opt) and choose the better
  direction of streets that one pass in either direction clears; between routes, move streets
  off the longest route to rebalance.

Locked streets only move within their truck's route, and fully locked routes are never
touched.
"""

from __future__ import annotations

import math
import time
from collections.abc import Callable

import numpy as np
from scipy.spatial import cKDTree

from .construct import allowed_trucks
from .evaluate import (
    W_INCOMPATIBLE,
    W_MAKESPAN,
    W_OVER_SHIFT,
    W_TOTAL,
    RouteEval,
    evaluate_route,
    objective,
)
from .instance import INF, Instance

ProgressFn = Callable[[float, float], None]


class Search:
    def __init__(
        self,
        inst: Instance,
        routes: list[list[int]],
        rng: np.random.Generator,
        deadline: float,
        progress: ProgressFn | None = None,
    ) -> None:
        self.inst = inst
        self.rng = rng
        self.deadline = deadline
        self.progress = progress
        self.routes = [list(r) for r in routes]
        self.movable = [t not in inst.fixed_routes for t in range(inst.n_trucks)]
        self.evals = [evaluate_route(inst, t, r) for t, r in enumerate(self.routes)]
        self.obj = objective(self.evals)
        self.allowed = allowed_trucks(inst)
        self.iterations = 0
        n_tasks = len(inst.task_arcs)
        self.task_route = np.full(n_tasks, -1, dtype=np.int64)
        self.task_arc = np.full(n_tasks, -1, dtype=np.int64)
        self._index_routes()
        n_groups = len(inst.group_tasks)
        if n_groups > 1:
            tree = cKDTree(inst.group_xy)
            k = min(n_groups, 40)
            _, idx = tree.query(inst.group_xy, k=k)
            self.neighbours = np.atleast_2d(idx)
        else:
            self.neighbours = np.zeros((n_groups, 1), dtype=np.int64)
        self.start_obj = self.obj

    # ------------------------------------------------------------------ bookkeeping ------
    def _index_routes(self) -> None:
        self.task_route[:] = -1
        for t, seq in enumerate(self.routes):
            for a in seq:
                task = int(self.inst.arc_task[a])
                self.task_route[task] = t
                self.task_arc[task] = a

    def _set_route(self, t: int, seq: list[int]) -> None:
        self.routes[t] = seq
        self.evals[t] = evaluate_route(self.inst, t, seq)
        for a in seq:
            task = int(self.inst.arc_task[a])
            self.task_route[task] = t
            self.task_arc[task] = a

    def time_left(self) -> float:
        return self.deadline - time.perf_counter()

    def makespan(self) -> float:
        return max((e.duration_s for e in self.evals), default=0.0)

    # --------------------------------------------------------------------- insertion -----
    def _best_insertion(self, t: int, seq: list[int], task: int) -> tuple[float, int, int]:
        """Cheapest (travel + service) way to add ``task`` to ``seq``: (delta, position, arc)."""
        inst = self.inst
        depot = int(inst.truck_depot[t])
        factor = float(inst.truck_dh_factor[t])
        n = len(seq)
        prev_end = np.empty(n + 1, dtype=np.int64)
        next_start = np.empty(n + 1, dtype=np.int64)
        prev_end[0] = depot
        next_start[n] = depot
        if n:
            arr = np.fromiter(seq, dtype=np.int64, count=n)
            prev_end[1:] = inst.arc_end[arr]
            next_start[:n] = inst.arc_start[arr]
        base = inst.dist_s[prev_end, next_start]
        best = (INF, -1, -1)
        for v in inst.task_arcs[task]:
            delta = (
                inst.dist_s[prev_end, inst.arc_start[v]]
                + inst.dist_s[inst.arc_end[v], next_start]
                - base
            ) * factor + inst.truck_svc[t, v]
            p = int(np.argmin(delta))
            if delta[p] < best[0]:
                best = (float(delta[p]), p, int(v))
        return best

    def _group_insertion(self, t: int, group: int) -> tuple[float, list[int], int, int]:
        """Insert ``group`` into route ``t``: (delta, new sequence, first position, first arc)."""
        seq = list(self.routes[t])
        total = 0.0
        first_pos, first_arc = -1, -1
        for task in self.inst.group_tasks[group]:
            delta, pos, arc = self._best_insertion(t, seq, task)
            if pos < 0 or delta == INF:
                return INF, seq, -1, -1
            seq.insert(pos, arc)
            total += delta
            if first_pos < 0:
                first_pos, first_arc = pos, arc
        return total, seq, first_pos, first_arc

    def _insertion_cost(
        self, t: int, delta: float, pos: int, arc: int, group: int, span: float
    ) -> float:
        inst = self.inst
        ev = self.evals[t]
        new_dur = ev.duration_s + delta
        cost = W_TOTAL * delta + W_MAKESPAN * max(0.0, new_dur - span)
        shift = float(inst.truck_shift_s[t])
        cost += W_OVER_SHIFT * (max(0.0, new_dur - shift) - ev.over_shift_s)
        prio = int(inst.arc_prio[arc])
        target = float(inst.prio_target_s[prio])
        if target < INF and inst.prio_weight[prio] > 0:
            before = float(ev.completion[pos - 1]) if pos > 0 and len(ev.completion) else 0.0
            cost += inst.prio_weight[prio] * max(0.0, before + delta - target)
        if len(ev.completion) and inst.prio_early[prio] > 0:
            before = float(ev.completion[pos - 1]) if pos > 0 else 0.0
            cost += inst.prio_early[prio] * (before + delta)
        if len(ev.completion) and pos < len(ev.completion):
            # streets after the insertion point are delayed by delta
            seq = self.routes[t]
            tail = np.fromiter(seq[pos:], dtype=np.int64, count=len(seq) - pos)
            tail_prio = inst.arc_prio[tail]
            late_soon = ev.completion[pos:] + delta > inst.prio_target_s[tail_prio]
            cost += delta * float((inst.prio_weight[tail_prio] * late_soon).sum())
            cost += delta * float(inst.prio_early[tail_prio].sum())
        for task in inst.group_tasks[group]:
            if not inst.truck_can_serve(t, task):
                cost += W_INCOMPATIBLE
        return cost

    def _reinsert(self, groups: list[int]) -> None:
        span = self.makespan()
        for g in groups:
            best_cost = INF
            best: tuple[int, list[int]] | None = None
            for t in self.allowed[g]:
                if not self.movable[t]:
                    continue
                delta, seq, pos, arc = self._group_insertion(t, g)
                if delta == INF:
                    continue
                cost = self._insertion_cost(t, delta, pos, arc, g, span)
                if cost < best_cost:
                    best_cost = cost
                    best = (t, seq)
            if best is None:  # pragma: no cover - allowed lists always hold a reachable truck
                t = next(
                    (t for t in self.allowed[g] if self.movable[t]),
                    next(t for t in range(self.inst.n_trucks) if self.movable[t]),
                )
                tail = [self.inst.task_arcs[task][0] for task in self.inst.group_tasks[g]]
                best = (t, self.routes[t] + tail)
            t, seq = best
            self._set_route(t, seq)
            span = max(span, self.evals[t].duration_s)

    # -------------------------------------------------------------------------- ruin -----
    def _remove_groups(self, groups: list[int]) -> list[int]:
        removed: list[int] = []
        touched: dict[int, set[int]] = {}
        for g in groups:
            tasks = self.inst.group_tasks[g]
            t = int(self.task_route[tasks[0]])
            if t < 0 or not self.movable[t]:
                continue
            removed.append(g)
            arcs = touched.setdefault(t, set())
            for task in tasks:
                arcs.add(int(self.task_arc[task]))
                self.task_route[task] = -1
        for t, arcs in touched.items():
            self._set_route(t, [a for a in self.routes[t] if a not in arcs])
        return removed

    def _assigned_groups(self, route: int | None = None) -> list[int]:
        routes = (
            [route]
            if route is not None
            else [t for t in range(len(self.routes)) if self.movable[t]]
        )
        groups: list[int] = []
        seen: set[int] = set()
        for t in routes:
            for a in self.routes[t]:
                g = int(self.inst.task_group[self.inst.arc_task[a]])
                if g >= 0 and g not in seen:
                    seen.add(g)
                    groups.append(g)
        return groups

    def _ruin(self) -> list[int]:
        n_groups = len(self.inst.group_tasks)
        k_max = max(3, min(40, n_groups // 8))
        k = int(self.rng.integers(3, k_max + 1)) if k_max > 3 else 3
        op = self.rng.random()
        if op < 0.5:
            pool = self._assigned_groups()
            if not pool:
                return []
            seed = int(pool[self.rng.integers(len(pool))])
            near = [int(g) for g in self.neighbours[seed][1 : k + 4]]
            self.rng.shuffle(near)
            return self._remove_groups([seed, *near[: k - 1]])
        if op < 0.75:
            movable = [t for t in range(len(self.routes)) if self.movable[t] and self.routes[t]]
            if not movable:
                return []
            t = movable[int(self.rng.integers(len(movable)))]
            seq = self.routes[t]
            start = int(self.rng.integers(len(seq)))
            seg = seq[start : start + k]
            groups = list(
                dict.fromkeys(int(self.inst.task_group[self.inst.arc_task[a]]) for a in seg)
            )
            return self._remove_groups(groups)
        # shave the longest route at a random spot, taking neighbours from adjacent routes too
        longest = max(
            (t for t in range(len(self.routes)) if self.movable[t]),
            key=lambda t: self.evals[t].duration_s,
            default=None,
        )
        if longest is None or not self.routes[longest]:
            return []
        pool = self._assigned_groups(longest)
        seed = int(pool[self.rng.integers(len(pool))])
        cand = [int(g) for g in self.neighbours[seed][: k + 2]]
        return self._remove_groups(cand[:k])

    # ------------------------------------------------------------------- local search ----
    def _route_obj_delta(self, t: int, new_eval: RouteEval) -> float:
        old = self.evals[t]
        others = max((e.duration_s for i, e in enumerate(self.evals) if i != t), default=0.0)
        old_span = max(others, old.duration_s)
        new_span = max(others, new_eval.duration_s)
        return (
            W_MAKESPAN * (new_span - old_span)
            + W_TOTAL * (new_eval.duration_s - old.duration_s)
            + new_eval.penalty()
            - old.penalty()
        )

    def _try_route(self, t: int, seq: list[int]) -> bool:
        new_eval = evaluate_route(self.inst, t, seq)
        if self._route_obj_delta(t, new_eval) < -1e-6:
            self.routes[t] = seq
            self.evals[t] = new_eval
            for a in seq:
                task = int(self.inst.arc_task[a])
                self.task_arc[task] = a
            self.obj = objective(self.evals)
            return True
        return False

    def or_opt(self, t: int, max_seconds: float = 2.0) -> bool:
        """Move chains of 1-3 tasks to better places in the same route."""
        inst = self.inst
        stop = min(self.deadline, time.perf_counter() + max_seconds)
        improved_any = False
        depot = int(inst.truck_depot[t])
        dist = inst.dist_s
        improved = True
        while improved and time.perf_counter() < stop:
            improved = False
            seq = self.routes[t]
            n = len(seq)
            if n < 3:
                break
            arr = np.fromiter(seq, dtype=np.int64, count=n)
            starts = np.concatenate([[depot], inst.arc_start[arr], [depot]])
            ends = np.concatenate([[depot], inst.arc_end[arr], [depot]])
            for length in (1, 2, 3):
                for i in range(1, n - length + 2):
                    j = i + length - 1  # segment = positions i..j in padded arrays
                    if j > n:
                        break
                    gain = (
                        dist[ends[i - 1], starts[i]]
                        + dist[ends[j], starts[j + 1]]
                        - dist[ends[i - 1], starts[j + 1]]
                    )
                    if gain <= 1.0 or not np.isfinite(gain):
                        continue
                    rest_s = np.concatenate([starts[:i], starts[j + 1 :]])
                    rest_e = np.concatenate([ends[:i], ends[j + 1 :]])
                    add = (
                        dist[rest_e[:-1], starts[i]]
                        + dist[ends[j], rest_s[1:]]
                        - dist[rest_e[:-1], rest_s[1:]]
                    )
                    p = int(np.argmin(add))
                    if add[p] < gain - 1.0:
                        seg = seq[i - 1 : j]
                        rest = seq[: i - 1] + seq[j:]
                        new_seq = rest[:p] + seg + rest[p:]
                        if new_seq != seq and self._try_route(t, new_seq):
                            improved = improved_any = True
                            break
                if improved or time.perf_counter() >= stop:
                    break
        if self.flip(t):
            improved_any = True
        return improved_any

    def flip(self, t: int) -> bool:
        """Plow single-pass streets in whichever direction fits the route better."""
        inst = self.inst
        seq = self.routes[t]
        n = len(seq)
        if n == 0:
            return False
        depot = int(inst.truck_depot[t])
        arr = np.fromiter(seq, dtype=np.int64, count=n)
        alt = np.array(
            [next((v for v in inst.task_arcs[int(inst.arc_task[a])] if v != a), -1) for a in arr],
            dtype=np.int64,
        )
        has_alt = alt >= 0
        if not has_alt.any():
            return False
        prev_end = np.concatenate([[depot], inst.arc_end[arr][:-1]])
        next_start = np.concatenate([inst.arc_start[arr][1:], [depot]])
        alt_safe = np.where(has_alt, alt, arr)
        dist = inst.dist_s
        old = dist[prev_end, inst.arc_start[arr]] + dist[inst.arc_end[arr], next_start]
        new = dist[prev_end, inst.arc_start[alt_safe]] + dist[inst.arc_end[alt_safe], next_start]
        better = has_alt & (new < old - 1.0)
        if not better.any():
            return False
        new_seq = [int(alt[i]) if better[i] else seq[i] for i in range(n)]
        changed = self._try_route(t, new_seq)
        if not changed:
            # adjacent flips can interfere; fall back to the single best flip
            i = int(np.argmax(np.where(better, old - new, -INF)))
            single = list(seq)
            single[i] = int(alt[i])
            changed = self._try_route(t, single)
        return changed

    def rebalance(self, max_seconds: float = 2.0) -> bool:
        """Move whole streets off the longest route when that lowers the objective."""
        stop = min(self.deadline, time.perf_counter() + max_seconds)
        improved_any = False
        for _ in range(200):
            if time.perf_counter() >= stop:
                break
            order = sorted(
                (t for t in range(len(self.routes)) if self.movable[t]),
                key=lambda t: -self.evals[t].duration_s,
            )
            if len(order) < 2:
                break
            src = order[0]
            groups = self._assigned_groups(src)
            self.rng.shuffle(groups)
            moved = False
            for g in groups[:80]:
                if time.perf_counter() >= stop:
                    break
                targets = [t for t in self.allowed[g] if t != src and self.movable[t]]
                if not targets:
                    continue
                task_arcs = {int(self.task_arc[task]) for task in self.inst.group_tasks[g]}
                src_seq = [a for a in self.routes[src] if a not in task_arcs]
                src_eval = evaluate_route(self.inst, src, src_seq)
                best: tuple[float, int, list[int], RouteEval] | None = None
                for t in targets:
                    delta, seq, _, _ = self._group_insertion(t, g)
                    if delta == INF:
                        continue
                    est = self.evals[t].duration_s + delta
                    if est >= self.evals[src].duration_s:
                        continue
                    ev = evaluate_route(self.inst, t, seq)
                    trial = list(self.evals)
                    trial[src] = src_eval
                    trial[t] = ev
                    val = objective(trial)
                    if val < self.obj - 1e-6 and (best is None or val < best[0]):
                        best = (val, t, seq, ev)
                if best is not None:
                    _, t, seq, ev = best
                    self.routes[src] = src_seq
                    self.evals[src] = src_eval
                    self.routes[t] = seq
                    self.evals[t] = ev
                    self._index_routes()
                    self.obj = objective(self.evals)
                    moved = improved_any = True
                    break
            if not moved:
                break
        return improved_any

    def local_search(self, max_seconds: float = 3.0) -> None:
        stop = min(self.deadline, time.perf_counter() + max_seconds)
        for _ in range(3):
            changed = self.rebalance(max_seconds=max(0.0, stop - time.perf_counter()) / 2)
            for t in range(len(self.routes)):
                if time.perf_counter() >= stop:
                    return
                if self.movable[t]:
                    per_route = max(0.05, (stop - time.perf_counter()) / max(1, len(self.routes)))
                    changed |= self.or_opt(t, max_seconds=per_route)
            if not changed:
                return

    # --------------------------------------------------------------------------- LNS -----
    def run(self) -> tuple[list[list[int]], list[RouteEval]]:
        inst = self.inst
        if not inst.group_tasks or not any(self.movable):
            return self.routes, self.evals
        budget = self.time_left()
        self.local_search(max_seconds=max(0.1, budget * 0.15))
        best_routes = [list(r) for r in self.routes]
        best_evals = list(self.evals)
        best_obj = self.obj
        cur_obj = self.obj
        start = time.perf_counter()
        total = max(1e-3, self.deadline - start)
        t0 = 0.004 * max(cur_obj, 1.0) / max(1, len(self.routes))
        last_report = start
        polish_reserve = min(2.0, total * 0.1)
        while time.perf_counter() < self.deadline - polish_reserve:
            self.iterations += 1
            frac = (time.perf_counter() - start) / total
            temp = t0 * (1.0 - frac) ** 2 + 1e-9
            snap_routes = [list(r) for r in self.routes]
            snap_evals = list(self.evals)
            snap_tr = self.task_route.copy()
            snap_ta = self.task_arc.copy()

            removed = self._ruin()
            if not removed:
                continue
            order = self.rng.permutation(len(removed))
            if self.rng.random() < 0.5:
                # place the busiest / highest-priority streets first
                prio = [
                    min(int(inst.arc_prio[inst.task_arcs[t][0]]) for t in inst.group_tasks[g])
                    for g in removed
                ]
                order = np.argsort(prio, kind="stable")
            self._reinsert([removed[int(i)] for i in order])
            new_obj = objective(self.evals)
            if new_obj < cur_obj - 1e-9 or self.rng.random() < math.exp(
                -(new_obj - cur_obj) / temp
            ):
                cur_obj = new_obj
                self.obj = new_obj
                if new_obj < best_obj - 1e-9:
                    best_obj = new_obj
                    best_routes = [list(r) for r in self.routes]
                    best_evals = list(self.evals)
            else:
                self.routes = snap_routes
                self.evals = snap_evals
                self.task_route = snap_tr
                self.task_arc = snap_ta
                self.obj = cur_obj
            if self.iterations % 250 == 0:
                self.local_search(max_seconds=0.3)
                cur_obj = self.obj
                if cur_obj < best_obj - 1e-9:
                    best_obj = cur_obj
                    best_routes = [list(r) for r in self.routes]
                    best_evals = list(self.evals)
            now = time.perf_counter()
            if self.progress and now - last_report > 0.5:
                last_report = now
                self.progress(min(1.0, frac), best_obj)

        self.routes = best_routes
        self.evals = best_evals
        self.obj = best_obj
        self._index_routes()
        self.local_search(max_seconds=max(0.05, self.time_left()))
        return self.routes, self.evals
