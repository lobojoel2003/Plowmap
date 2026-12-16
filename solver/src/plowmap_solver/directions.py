"""Turn-by-turn plow directions and route geometry.

A route is expanded into *traversals* (one street driven in one direction, blade down or up),
then into a single polyline, and finally into maneuvers a driver can follow at night:
"Turn left onto Elm St and plow 0.4 mi", "Turn around at the end of Fox Run Ct",
"Refill salt at North Yard, then head east on Main St".
"""

from __future__ import annotations

import itertools
from dataclasses import dataclass, field

from .evaluate import RouteEval
from .geo import (
    cardinal,
    end_bearing,
    format_distance,
    haversine_m,
    start_bearing,
    turn_angle_deg,
)
from .instance import Instance
from .schema import Instruction, Leg

MERGE_ANGLE = 35.0  # same street & blade state: keep going without a new instruction
STRAIGHT_ANGLE = 25.0


@dataclass
class Traversal:
    street: int
    direction: int  # +1 u->v, -1 v->u
    plow: bool
    coords: list[tuple[float, float]]
    length_m: float
    start_index: int = 0
    end_index: int = 0


@dataclass
class Marker:
    """A stop on the route that is not a street: a salt reload."""

    kind: str
    name: str
    lonlat: tuple[float, float]


@dataclass
class Step:
    kind: str  # instruction type
    modifier: str | None
    traversals: list[Traversal] = field(default_factory=list)
    marker: Marker | None = None
    at_dead_end: bool = False

    @property
    def plow(self) -> bool:
        return bool(self.traversals) and self.traversals[0].plow

    @property
    def length_m(self) -> float:
        return sum(t.length_m for t in self.traversals)


@dataclass
class RouteDirections:
    path: list[list[float]]
    legs: list[Leg]
    instructions: list[Instruction]
    deadhead_m: float
    plow_m: float


def _street_name(inst: Instance, street: int) -> str:
    s = inst.problem.streets[street]
    if s.name:
        return s.name
    return {
        "service": "service road",
        "track": "track",
        "living_street": "lane",
    }.get(s.highway, "unnamed road")


def _traversal(inst: Instance, street: int, direction: int, plow: bool) -> Traversal:
    coords = inst.street_coords[street]
    if direction < 0:
        coords = list(reversed(coords))
    return Traversal(street, direction, plow, list(coords), float(inst.street_len_m[street]))


def _deadhead(inst: Instance, from_key: int, to_key: int) -> list[Traversal]:
    nodes = inst.path_nodes(from_key, to_key)
    out: list[Traversal] = []
    for a, b in itertools.pairwise(nodes):
        street, direction = inst.edge_best[(a, b)]
        out.append(_traversal(inst, street, direction, plow=False))
    return out


def expand_route(
    inst: Instance, truck: int, arcs: list[int], ev: RouteEval
) -> list[Traversal | Marker]:
    """The full drive: deadheads, plowed streets and reload stops in order."""
    items: list[Traversal | Marker] = []
    cur = int(inst.truck_depot[truck])
    refill = dict(ev.refill_at)
    for pos, a in enumerate(arcs):
        start = int(inst.arc_start[a])
        if pos in refill:
            shed = refill[pos]
            items.extend(_deadhead(inst, cur, shed))
            shed_idx = [int(k) for k in inst.shed_keys].index(shed)
            node = int(inst.key_nodes[shed])
            lonlat = (float(inst.node_lonlat[node, 0]), float(inst.node_lonlat[node, 1]))
            items.append(Marker("refill", inst.shed_names[shed_idx], lonlat))
            cur = shed
        items.extend(_deadhead(inst, cur, start))
        items.append(_traversal(inst, int(inst.arc_street[a]), int(inst.arc_dir[a]), plow=True))
        cur = int(inst.arc_end[a])
    items.extend(_deadhead(inst, cur, int(inst.truck_depot[truck])))
    return items


def _modifier(angle: float) -> tuple[str, str | None]:
    a = abs(angle)
    side = "right" if angle > 0 else "left"
    if a < STRAIGHT_ANGLE:
        return "continue", "straight"
    if a < 60:
        return "turn", f"slight {side}"
    if a < 135:
        return "turn", side
    if a < 170:
        return "turn", f"sharp {side}"
    return "uturn", "uturn"


def node_degrees(inst: Instance) -> dict[int, int]:
    """Number of distinct neighbouring intersections of every node."""
    nbrs: dict[int, set[int]] = {}
    for u, v in inst.street_nodes.tolist():
        if u != v:
            nbrs.setdefault(u, set()).add(v)
            nbrs.setdefault(v, set()).add(u)
    return {n: len(s) for n, s in nbrs.items()}


def _build_steps(
    inst: Instance, items: list[Traversal | Marker], degree: dict[int, int]
) -> list[Step]:
    steps: list[Step] = []
    prev: Traversal | None = None
    pending_marker: Marker | None = None
    for item in items:
        if isinstance(item, Marker):
            pending_marker = item
            continue
        if pending_marker is not None:
            steps.append(Step("refill", None, [item], marker=pending_marker))
            pending_marker = None
            prev = item
            continue
        if prev is None:
            steps.append(Step("depart", None, [item]))
            prev = item
            continue
        angle = turn_angle_deg(end_bearing(prev.coords), start_bearing(item.coords))
        same_name = _street_name(inst, prev.street) == _street_name(inst, item.street)
        reversed_street = item.street == prev.street and item.direction != prev.direction
        turn_node = int(inst.street_nodes[item.street, 0 if item.direction > 0 else 1])
        dead_end = degree.get(turn_node, 0) <= 1
        if reversed_street or abs(angle) >= 170:
            steps.append(Step("uturn", "uturn", [item], at_dead_end=dead_end))
        elif same_name and item.plow == prev.plow and abs(angle) < MERGE_ANGLE:
            steps[-1].traversals.append(item)
        elif same_name and item.plow != prev.plow and abs(angle) < MERGE_ANGLE:
            steps.append(Step("blade_down" if item.plow else "blade_up", None, [item]))
        else:
            kind, modifier = _modifier(angle)
            steps.append(Step(kind, modifier, [item]))
        prev = item
    return steps


def _text(step: Step, name: str, dist: str, depot_name: str, prev_name: str) -> str:
    plow = step.plow
    tail_plow = f" and plow {dist}"
    tail_up = f", blade up for {dist}"
    if step.kind == "depart":
        heading = cardinal(start_bearing(step.traversals[0].coords))
        base = f"Leave {depot_name} heading {heading} on {name}"
        return base + (tail_plow if plow else ", blade up")
    if step.kind == "refill":
        assert step.marker is not None
        heading = cardinal(start_bearing(step.traversals[0].coords))
        then = f"then head {heading} on {name}"
        return f"Refill salt at {step.marker.name}, {then}" + (tail_plow if plow else ", blade up")
    if step.kind == "uturn":
        where = (
            f"Turn around at the end of {name}" if step.at_dead_end else f"Make a U-turn on {name}"
        )
        return where + (f" and plow back {dist}" if plow else f" and return {dist}, blade up")
    if step.kind == "blade_down":
        return f"Lower the blade and plow {name} for {dist}"
    if step.kind == "blade_up":
        return f"Raise the blade and continue on {name} for {dist}"
    if step.kind == "continue":
        if name == prev_name:
            return f"Continue on {name}" + (tail_plow if plow else tail_up)
        return f"Continue onto {name}" + (tail_plow if plow else tail_up)
    assert step.modifier is not None
    verb = "Bear" if step.modifier.startswith("slight") else "Turn"
    side = step.modifier.replace("slight ", "")
    if name == prev_name:
        return f"{verb} {side} to stay on {name}" + (tail_plow if plow else tail_up)
    return f"{verb} {side} onto {name}" + (tail_plow if plow else tail_up)


def route_directions(inst: Instance, truck: int, arcs: list[int], ev: RouteEval) -> RouteDirections:
    if not arcs:
        return RouteDirections([], [], [], 0.0, 0.0)
    units = inst.problem.options.units
    items = expand_route(inst, truck, arcs, ev)

    # One continuous polyline; every traversal knows its index range.
    path: list[list[float]] = []
    legs: list[Leg] = []
    plow_m = deadhead_m = 0.0
    for item in items:
        if isinstance(item, Marker):
            continue
        coords = item.coords
        if not path:
            path.extend([list(c) for c in coords])
            item.start_index = 0
        else:
            if haversine_m(path[-1], coords[0]) > 0.5:
                path.append(list(coords[0]))
            item.start_index = len(path) - 1
            path.extend([list(c) for c in coords[1:]])
        item.end_index = len(path) - 1
        if item.plow:
            plow_m += item.length_m
        else:
            deadhead_m += item.length_m
        street_id = inst.problem.streets[item.street].id
        legs.append(
            Leg(
                kind="plow" if item.plow else "deadhead",
                street=street_id,
                name=_street_name(inst, item.street),
                **{"from": item.start_index},
                to=item.end_index,
            )
        )

    depot_id = inst.problem.trucks[truck].depot
    depot_name = next((d.name or d.id for d in inst.problem.depots if d.id == depot_id), "depot")
    steps = _build_steps(inst, items, node_degrees(inst))
    instructions: list[Instruction] = []
    prev_name = ""
    for i, step in enumerate(steps):
        first = step.traversals[0]
        name = _street_name(inst, first.street)
        dist = step.length_m
        idx = first.start_index
        instructions.append(
            Instruction(
                index=i,
                type=step.kind,
                modifier=step.modifier,
                text=_text(step, name, format_distance(dist, units), depot_name, prev_name),
                name=name,
                distance_m=round(dist, 1),
                plow=step.plow,
                path_index=idx,
                location=path[idx],
                street_ids=list(
                    dict.fromkeys(inst.problem.streets[t.street].id for t in step.traversals)
                ),
            )
        )
        prev_name = _street_name(inst, step.traversals[-1].street)
    last = len(path) - 1
    instructions.append(
        Instruction(
            index=len(instructions),
            type="arrive",
            modifier=None,
            text=f"Arrive at {depot_name}",
            name=depot_name,
            distance_m=0.0,
            plow=False,
            path_index=last,
            location=path[last],
            street_ids=[],
        )
    )
    return RouteDirections(path, legs, instructions, deadhead_m, plow_m)
