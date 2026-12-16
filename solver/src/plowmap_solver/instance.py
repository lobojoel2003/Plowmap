"""Compile a :class:`~plowmap_solver.schema.Problem` into dense arrays for the optimiser.

Vocabulary used throughout the solver:

* **node** - a street intersection or dead end.
* **street** - a segment between two nodes (input).
* **arc** - one way of plowing a street in one direction. Arcs are what routes are made of.
* **task** - a unit of work that must be done exactly once. A task has one arc (a one-way
  street, or one side of a two-way street) or two alternative arcs (a narrow two-way street
  that one pass in either direction clears).
* **group** - tasks that must share a route. With ``same_route_both_sides`` all tasks of a
  street form a group, so every street belongs to exactly one route, which is how public works
  crews think about routes.
* **key node** - a node where an arc starts or ends, or a depot / salt shed. Shortest-path
  times are precomputed between all key nodes.
"""

from __future__ import annotations

import math
from dataclasses import dataclass, field

import numpy as np
from numpy.typing import NDArray
from scipy.sparse import csr_matrix
from scipy.sparse.csgraph import connected_components, dijkstra

from .geo import LocalProjection, haversine_m, polyline_length_m
from .schema import SIZE_RANK, Problem, Street

#: Free-flow speeds by OSM highway class, km/h, used when a street has no ``speed_kph``.
DEFAULT_SPEED_KPH: dict[str, float] = {
    "motorway": 90.0,
    "motorway_link": 60.0,
    "trunk": 70.0,
    "trunk_link": 50.0,
    "primary": 55.0,
    "primary_link": 45.0,
    "secondary": 50.0,
    "secondary_link": 40.0,
    "tertiary": 45.0,
    "tertiary_link": 35.0,
    "unclassified": 40.0,
    "residential": 35.0,
    "living_street": 15.0,
    "service": 20.0,
    "track": 20.0,
    "road": 35.0,
}
#: Reference deadhead speed cap (km/h). Plow trucks rarely exceed it in town.
REF_DEADHEAD_KPH = 45.0
SINGLE_PASS_HIGHWAYS = frozenset({"service", "track", "living_street", "alley", "path"})

INF = math.inf
FloatArray = NDArray[np.float64]
IntArray = NDArray[np.int64]


def street_speed_kph(street: Street) -> float:
    if street.speed_kph:
        return float(street.speed_kph)
    return DEFAULT_SPEED_KPH.get(street.highway, 35.0)


def derive_passes(street: Street) -> int:
    """Number of directional passes a street needs (1 = either direction, 2 = each side)."""
    if street.passes is not None:
        return street.passes
    if street.oneway:
        return 1
    if street.lanes <= 1 or street.highway in SINGLE_PASS_HIGHWAYS:
        return 1
    return 2


@dataclass
class Instance:
    problem: Problem

    # --- nodes -----------------------------------------------------------------------------
    node_ids: list[str]
    node_lonlat: FloatArray  # (N, 2)
    node_index: dict[str, int]

    # --- streets ---------------------------------------------------------------------------
    street_index: dict[str, int]
    street_len_m: FloatArray  # (S,)
    street_coords: list[list[tuple[float, float]]]
    street_nodes: IntArray  # (S, 2) node index of u and v
    #: best directed edge between two nodes: (a, b) -> (street index, +1 forward / -1 backward)
    edge_best: dict[tuple[int, int], tuple[int, int]]

    # --- shortest paths between key nodes --------------------------------------------------
    key_nodes: IntArray  # (K,) node index of each key node
    key_of_node: dict[int, int]
    dist_s: FloatArray  # (K, K) base deadhead seconds, inf when unreachable
    pred: NDArray[np.int32]  # (K, N) predecessor matrix from each key node
    deadend: NDArray[np.bool_]  # (K,) key node is a dead end (one neighbour)

    # --- arcs ------------------------------------------------------------------------------
    arc_street: IntArray
    arc_dir: IntArray  # +1 = u->v, -1 = v->u
    arc_task: IntArray
    arc_start: IntArray  # key node index
    arc_end: IntArray  # key node index
    arc_len_m: FloatArray
    arc_plow_m: FloatArray  # metres of blade-down driving (lanes x length)
    arc_loop_m: FloatArray  # metres of repositioning for multi-lane sides
    arc_speed_kph: FloatArray  # street speed cap
    arc_salt: FloatArray
    arc_prio: IntArray
    arc_max_rank: IntArray  # largest truck size rank allowed
    arc_rev: IntArray  # arc of the same street in the opposite direction, or -1
    arc_xy: FloatArray  # (A, 2) midpoint in local metres

    # --- tasks and groups ------------------------------------------------------------------
    task_arcs: list[list[int]]
    task_street: IntArray
    task_group: IntArray
    group_tasks: list[list[int]]
    group_street: IntArray
    group_xy: FloatArray  # (G, 2)
    group_lock: IntArray  # truck index or -1

    # --- fleet -----------------------------------------------------------------------------
    truck_ids: list[str]
    truck_rank: IntArray
    truck_depot: IntArray  # key node index
    truck_dh_factor: FloatArray
    truck_capacity: FloatArray
    truck_shift_s: FloatArray
    truck_svc: FloatArray  # (T, A) service seconds per arc per truck
    depot_key: dict[str, int]
    shed_keys: IntArray
    shed_names: list[str]

    # --- solver settings -------------------------------------------------------------------
    prio_target_s: FloatArray  # indexed by priority 0..3 (0 unused)
    prio_weight: FloatArray
    prio_early: FloatArray
    uturn_penalty_s: float
    refill_s: float

    # --- fixed (locked) routes and problems found while compiling --------------------------
    fixed_routes: dict[int, list[int]] = field(default_factory=dict)
    free_tasks: list[int] = field(default_factory=list)
    unassigned: list[tuple[str, str]] = field(default_factory=list)
    warnings: list[str] = field(default_factory=list)
    projection: LocalProjection | None = None

    @property
    def n_trucks(self) -> int:
        return len(self.truck_ids)

    @property
    def n_arcs(self) -> int:
        return len(self.arc_street)

    def free_trucks(self) -> list[int]:
        return [t for t in range(self.n_trucks) if t not in self.fixed_routes]

    def deadhead_s(self, truck: int, a: int, b: int) -> float:
        return float(self.dist_s[a, b] * self.truck_dh_factor[truck])

    def path_nodes(self, from_key: int, to_key: int) -> list[int]:
        """Node indices of the fastest path between two key nodes (inclusive)."""
        source = int(self.key_nodes[from_key])
        target = int(self.key_nodes[to_key])
        if source == target:
            return [source]
        row = self.pred[from_key]
        nodes = [target]
        cur = target
        while cur != source:
            cur = int(row[cur])
            if cur < 0:
                raise ValueError("no path between nodes")
            nodes.append(cur)
        nodes.reverse()
        return nodes

    def truck_can_serve(self, truck: int, task: int) -> bool:
        return any(self.truck_rank[truck] <= self.arc_max_rank[a] for a in self.task_arcs[task])


def _node_coords(problem: Problem) -> dict[str, tuple[float, float]]:
    coords: dict[str, tuple[float, float]] = {}
    for s in problem.streets:
        first = (float(s.geometry[0][0]), float(s.geometry[0][1]))
        last = (float(s.geometry[-1][0]), float(s.geometry[-1][1]))
        coords.setdefault(s.u, first)
        coords.setdefault(s.v, last)
    return coords


def build_instance(problem: Problem) -> Instance:
    opts = problem.options
    warnings: list[str] = []
    unassigned: list[tuple[str, str]] = []
    if not problem.streets:
        raise ValueError("the problem has no streets")

    # ---------------------------------------------------------------- nodes and streets ----
    node_xy = _node_coords(problem)
    node_ids = list(node_xy)
    node_index = {nid: i for i, nid in enumerate(node_ids)}
    node_lonlat = np.array([node_xy[n] for n in node_ids], dtype=np.float64)
    n_nodes = len(node_ids)
    lon0, lat0 = node_lonlat.mean(axis=0)
    proj = LocalProjection(float(lon0), float(lat0))

    streets = problem.streets
    street_index = {s.id: i for i, s in enumerate(streets)}
    street_coords = [[(float(c[0]), float(c[1])) for c in s.geometry] for s in streets]
    street_len = np.array(
        [
            s.length_m if s.length_m is not None else polyline_length_m(street_coords[i])
            for i, s in enumerate(streets)
        ],
        dtype=np.float64,
    )
    street_len = np.maximum(street_len, 1.0)
    street_nodes = np.array([[node_index[s.u], node_index[s.v]] for s in streets], dtype=np.int64)

    # ------------------------------------------------------ directed graph for deadheading ---
    edge_best: dict[tuple[int, int], tuple[int, int]] = {}
    edge_time: dict[tuple[int, int], float] = {}
    neighbours: list[set[int]] = [set() for _ in range(n_nodes)]
    for i, s in enumerate(streets):
        u, v = int(street_nodes[i, 0]), int(street_nodes[i, 1])
        if u != v:
            neighbours[u].add(v)
            neighbours[v].add(u)
        t = street_len[i] / (min(street_speed_kph(s), REF_DEADHEAD_KPH) / 3.6)
        directions = [(u, v, 1)] if s.oneway else [(u, v, 1), (v, u, -1)]
        for a, b, d in directions:
            if a == b:
                continue
            if t < edge_time.get((a, b), INF):
                edge_time[(a, b)] = t
                edge_best[(a, b)] = (i, d)
    if edge_time:
        rows, cols = zip(*edge_time.keys(), strict=True)
        graph = csr_matrix(
            (list(edge_time.values()), (list(rows), list(cols))), shape=(n_nodes, n_nodes)
        )
    else:
        graph = csr_matrix((n_nodes, n_nodes))

    # Facilities snap to the nearest node of the largest strongly connected component so a
    # depot on a one-way stub cannot strand the whole fleet.
    _, labels = connected_components(graph, directed=True, connection="strong")
    main_label = int(np.argmax(np.bincount(labels)))
    main_nodes = np.flatnonzero(labels == main_label)

    def snap(lon: float, lat: float) -> int:
        cand = node_lonlat[main_nodes]
        d = (cand[:, 0] - lon) ** 2 * math.cos(math.radians(lat)) ** 2 + (cand[:, 1] - lat) ** 2
        return int(main_nodes[int(np.argmin(d))])

    depot_node = {d.id: snap(d.lon, d.lat) for d in problem.depots}
    for depot in problem.depots:
        snapped = depot_node[depot.id]
        gap = haversine_m((depot.lon, depot.lat), tuple(node_lonlat[snapped]))
        if gap > 500:
            warnings.append(
                f"Depot {depot.name or depot.id} is {gap:.0f} m from the nearest street; "
                "check its location."
            )
    shed_node = [snap(s.lon, s.lat) for s in problem.salt_sheds]

    # ----------------------------------------------------------------------- arcs/tasks ----
    rate = opts.salt_rate_kg_per_lane_km
    arc_rows: list[tuple[int, int, int, int, float, float, float, float, int, int]] = []
    task_arcs: list[list[int]] = []
    task_street: list[int] = []
    street_tasks: dict[int, list[int]] = {}
    arc_ends: list[int] = []

    def add_arc(street: int, direction: int, task: int, lane_factor: int) -> int:
        s = streets[street]
        u, v = int(street_nodes[street, 0]), int(street_nodes[street, 1])
        a, b = (u, v) if direction == 1 else (v, u)
        length = float(street_len[street])
        max_rank = SIZE_RANK[s.max_truck] if s.max_truck else 2
        arc_rows.append(
            (
                street,
                direction,
                task,
                a,
                length,
                length * lane_factor,
                length * (lane_factor - 1),
                length / 1000.0 * lane_factor * rate,
                s.priority,
                max_rank,
            )
        )
        arc_ends.append(b)
        return len(arc_rows) - 1

    for i, s in enumerate(streets):
        if not s.required:
            continue
        passes = derive_passes(s)
        tasks_here: list[int] = []
        if s.oneway:
            task = len(task_arcs)
            task_arcs.append([add_arc(i, 1, task, min(s.lanes, 3))])
            tasks_here.append(task)
        elif passes == 1:
            task = len(task_arcs)
            task_arcs.append([add_arc(i, 1, task, 1), add_arc(i, -1, task, 1)])
            tasks_here.append(task)
        else:
            lane_factor = max(1, min(3, math.ceil(s.lanes / 2)))
            for direction in (1, -1):
                task = len(task_arcs)
                task_arcs.append([add_arc(i, direction, task, lane_factor)])
                tasks_here.append(task)
        for _ in tasks_here:
            task_street.append(i)
        street_tasks[i] = tasks_here

    n_arcs = len(arc_rows)
    arc_street = np.array([r[0] for r in arc_rows], dtype=np.int64)
    arc_dir = np.array([r[1] for r in arc_rows], dtype=np.int64)
    arc_task = np.array([r[2] for r in arc_rows], dtype=np.int64)
    arc_start_node = np.array([r[3] for r in arc_rows], dtype=np.int64)
    arc_end_node = np.array(arc_ends, dtype=np.int64)
    arc_len = np.array([r[4] for r in arc_rows], dtype=np.float64)
    arc_plow = np.array([r[5] for r in arc_rows], dtype=np.float64)
    arc_loop = np.array([r[6] for r in arc_rows], dtype=np.float64)
    arc_salt = np.array([r[7] for r in arc_rows], dtype=np.float64)
    arc_prio = np.array([r[8] for r in arc_rows], dtype=np.int64)
    arc_max_rank = np.array([r[9] for r in arc_rows], dtype=np.int64)
    arc_speed = np.array([street_speed_kph(streets[s]) for s in arc_street], dtype=np.float64)

    # opposite-direction arc of the same street (for U-turn detection)
    arc_rev = np.full(n_arcs, -1, dtype=np.int64)
    by_street_dir: dict[tuple[int, int], int] = {}
    for a in range(n_arcs):
        by_street_dir[(int(arc_street[a]), int(arc_dir[a]))] = a
    for a in range(n_arcs):
        arc_rev[a] = by_street_dir.get((int(arc_street[a]), -int(arc_dir[a])), -1)

    arc_xy = np.zeros((n_arcs, 2), dtype=np.float64)
    for a in range(n_arcs):
        coords = street_coords[int(arc_street[a])]
        mid = coords[len(coords) // 2]
        if len(coords) == 2:
            mid = ((coords[0][0] + coords[1][0]) / 2, (coords[0][1] + coords[1][1]) / 2)
        arc_xy[a] = proj.forward(*mid)

    # ------------------------------------------------------------------ shortest paths -----
    key_node_list: list[int] = []
    key_of_node: dict[int, int] = {}

    def key(node: int) -> int:
        if node not in key_of_node:
            key_of_node[node] = len(key_node_list)
            key_node_list.append(node)
        return key_of_node[node]

    depot_key = {did: key(n) for did, n in depot_node.items()}
    shed_keys = np.array([key(n) for n in shed_node], dtype=np.int64)
    arc_start = np.array([key(int(n)) for n in arc_start_node], dtype=np.int64)
    arc_end = np.array([key(int(n)) for n in arc_end_node], dtype=np.int64)
    key_nodes = np.array(key_node_list, dtype=np.int64)

    dist_full, pred = dijkstra(graph, directed=True, indices=key_nodes, return_predecessors=True)
    dist_s = np.asarray(dist_full[:, key_nodes], dtype=np.float64)
    pred = pred.astype(np.int32)
    deadend = np.array([len(neighbours[int(n)]) <= 1 for n in key_nodes], dtype=bool)

    # --------------------------------------------------------------------------- fleet -----
    trucks = problem.trucks
    truck_ids = [t.id for t in trucks]
    truck_rank = np.array([SIZE_RANK[t.size] for t in trucks], dtype=np.int64)
    truck_depot = np.array([depot_key[t.depot] for t in trucks], dtype=np.int64)
    truck_dh_factor = np.array(
        [REF_DEADHEAD_KPH / min(t.deadhead_speed_kph, REF_DEADHEAD_KPH) for t in trucks],
        dtype=np.float64,
    )
    truck_capacity = np.array([t.salt_capacity_kg for t in trucks], dtype=np.float64)
    truck_shift_s = np.array(
        [(t.max_shift_min or opts.max_shift_min) * 60.0 for t in trucks], dtype=np.float64
    )
    truck_svc = np.zeros((len(trucks), n_arcs), dtype=np.float64)
    for ti, t in enumerate(trucks):
        plow_mps = np.minimum(arc_speed, t.plow_speed_kph) / 3.6
        loop_mps = np.minimum(arc_speed, min(t.deadhead_speed_kph, 35.0)) / 3.6
        truck_svc[ti] = arc_plow / plow_mps + arc_loop / loop_mps

    if not problem.salt_sheds:
        warnings.append("No salt sheds defined: routes are planned without salt reloads.")

    # ------------------------------------------------------------- reachability check ------
    reachable_task = np.zeros(len(task_arcs), dtype=bool)
    depots_used = sorted(set(truck_depot.tolist()))
    for task, arcs in enumerate(task_arcs):
        for a in arcs:
            s_k, e_k = int(arc_start[a]), int(arc_end[a])
            for d in depots_used:
                if dist_s[d, s_k] < INF and dist_s[e_k, d] < INF:
                    reachable_task[task] = True
                    break
            if reachable_task[task]:
                break

    # --------------------------------------------------------------------- groups -----------
    group_tasks: list[list[int]] = []
    group_street: list[int] = []
    task_group = np.full(len(task_arcs), -1, dtype=np.int64)
    for street, tasks in street_tasks.items():
        live = [t for t in tasks if reachable_task[t]]
        if not live:
            unassigned.append((streets[street].id, "unreachable from the depots"))
            continue
        if len(live) < len(tasks):
            unassigned.append(
                (
                    streets[street].id,
                    "one side cannot be reached; only the reachable side is routed",
                )
            )
        chunks = [live] if opts.same_route_both_sides else [[t] for t in live]
        for chunk in chunks:
            g = len(group_tasks)
            group_tasks.append(chunk)
            group_street.append(street)
            for t in chunk:
                task_group[t] = g

    group_xy = np.array(
        [arc_xy[[task_arcs[t][0] for t in g]].mean(axis=0) for g in group_tasks]
        if group_tasks
        else np.zeros((0, 2)),
        dtype=np.float64,
    ).reshape(-1, 2)

    # ------------------------------------------------------------------------ locks --------
    truck_pos = {tid: i for i, tid in enumerate(truck_ids)}
    group_lock = np.full(len(group_tasks), -1, dtype=np.int64)
    for sid, tid in problem.locks.streets.items():
        si = street_index[sid]
        ti = truck_pos[tid]
        depot_k = int(truck_depot[ti])
        for task in street_tasks.get(si, []):
            g = int(task_group[task])
            if g < 0:
                continue
            if not any(
                dist_s[depot_k, arc_start[a]] < INF and dist_s[arc_end[a], depot_k] < INF
                for a in task_arcs[task]
            ):
                warnings.append(
                    f"{streets[si].name or sid} is locked to {tid}, but that truck cannot reach "
                    "it from its depot; the lock was ignored."
                )
                continue
            if not any(truck_rank[ti] <= arc_max_rank[a] for a in task_arcs[task]):
                warnings.append(
                    f"{streets[si].name or sid} is locked to {tid} although that truck is larger "
                    "than the street allows."
                )
            group_lock[g] = ti

    fixed_routes: dict[int, list[int]] = {}
    fixed_tasks: set[int] = set()
    for tid, seq in problem.locks.routes.items():
        ti = truck_pos[tid]
        arcs_seq: list[int] = []
        for item in seq:
            si = street_index[item.street]
            want = 1 if item.dir == "forward" else -1
            chosen = -1
            for task in street_tasks.get(si, []):
                if task in fixed_tasks or task_group[task] < 0:
                    continue
                for a in task_arcs[task]:
                    if int(arc_dir[a]) == want:
                        chosen = a
                        break
                if chosen >= 0:
                    break
            if chosen < 0:
                warnings.append(
                    f"Locked route {tid}: cannot plow {streets[si].name or item.street} "
                    f"{item.dir}; that step was skipped."
                )
                continue
            fixed_tasks.add(int(arc_task[chosen]))
            arcs_seq.append(chosen)
        fixed_routes[ti] = arcs_seq

    free_tasks = [t for t in range(len(task_arcs)) if task_group[t] >= 0 and t not in fixed_tasks]
    # Groups partly covered by a fixed route lose their fixed members.
    if fixed_tasks:
        new_groups: list[list[int]] = []
        new_street: list[int] = []
        new_lock: list[int] = []
        task_group[:] = -1
        for g, tasks in enumerate(group_tasks):
            rest = [t for t in tasks if t not in fixed_tasks]
            if not rest:
                continue
            ng = len(new_groups)
            new_groups.append(rest)
            new_street.append(group_street[g])
            lock = int(group_lock[g])
            if lock in fixed_routes:
                lock = -1
            new_lock.append(lock)
            for t in rest:
                task_group[t] = ng
        group_tasks = new_groups
        group_street = new_street
        group_lock = np.array(new_lock, dtype=np.int64)
        group_xy = np.array(
            [arc_xy[[task_arcs[t][0] for t in g]].mean(axis=0) for g in group_tasks]
            if group_tasks
            else np.zeros((0, 2)),
            dtype=np.float64,
        ).reshape(-1, 2)
    else:
        for g in range(len(group_lock)):
            if int(group_lock[g]) in fixed_routes:
                group_lock[g] = -1

    free_truck_list = [t for t in range(len(trucks)) if t not in fixed_routes]
    if free_tasks and not free_truck_list:
        for t in free_tasks:
            unassigned.append((streets[task_street[t]].id, "every route is locked"))
        free_tasks = []
        group_tasks = []
        group_street = []
        group_lock = np.zeros(0, dtype=np.int64)
        group_xy = np.zeros((0, 2), dtype=np.float64)

    targets = np.full(4, INF, dtype=np.float64)
    weights = np.zeros(4, dtype=np.float64)
    early = np.zeros(4, dtype=np.float64)
    for p in (1, 2, 3):
        if p in opts.priority_targets_min:
            targets[p] = float(opts.priority_targets_min[p]) * 60.0
        weights[p] = float(opts.priority_weights.get(p, 0.0))
        early[p] = float(opts.priority_early_weights.get(p, 0.0))

    return Instance(
        problem=problem,
        node_ids=node_ids,
        node_lonlat=node_lonlat,
        node_index=node_index,
        street_index=street_index,
        street_len_m=street_len,
        street_coords=street_coords,
        street_nodes=street_nodes,
        edge_best=edge_best,
        key_nodes=key_nodes,
        key_of_node=key_of_node,
        dist_s=dist_s,
        pred=pred,
        deadend=deadend,
        arc_street=arc_street,
        arc_dir=arc_dir,
        arc_task=arc_task,
        arc_start=arc_start,
        arc_end=arc_end,
        arc_len_m=arc_len,
        arc_plow_m=arc_plow,
        arc_loop_m=arc_loop,
        arc_speed_kph=arc_speed,
        arc_salt=arc_salt,
        arc_prio=arc_prio,
        arc_max_rank=arc_max_rank,
        arc_rev=arc_rev,
        arc_xy=arc_xy,
        task_arcs=task_arcs,
        task_street=np.array(task_street, dtype=np.int64),
        task_group=task_group,
        group_tasks=group_tasks,
        group_street=np.array(group_street, dtype=np.int64),
        group_xy=group_xy,
        group_lock=group_lock,
        truck_ids=truck_ids,
        truck_rank=truck_rank,
        truck_depot=truck_depot,
        truck_dh_factor=truck_dh_factor,
        truck_capacity=truck_capacity,
        truck_shift_s=truck_shift_s,
        truck_svc=truck_svc,
        depot_key=depot_key,
        shed_keys=shed_keys,
        shed_names=[s.name or s.id for s in problem.salt_sheds],
        prio_target_s=targets,
        prio_weight=weights,
        prio_early=early,
        uturn_penalty_s=opts.uturn_penalty_s,
        refill_s=opts.refill_min * 60.0,
        fixed_routes=fixed_routes,
        free_tasks=free_tasks,
        unassigned=unassigned,
        warnings=warnings,
        projection=proj,
    )
