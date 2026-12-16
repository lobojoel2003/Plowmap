"""Public data model for solver input (:class:`Problem`) and output (:class:`Solution`).

The same models are used by the Python API, the command line and the HTTP service, and are
documented in ``docs/api.md``. Coordinates are ``[longitude, latitude]`` in WGS 84.
"""

from __future__ import annotations

from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

TruckSize = Literal["small", "medium", "large"]
Direction = Literal["forward", "backward"]
Units = Literal["imperial", "metric"]
Method = Literal["auto", "ortools", "heuristic"]

#: Order of truck sizes; a street with ``max_truck="medium"`` accepts small and medium trucks.
SIZE_RANK: dict[str, int] = {"small": 0, "medium": 1, "large": 2}

Coordinate = Annotated[list[float], Field(min_length=2, max_length=3)]


class _Model(BaseModel):
    model_config = ConfigDict(extra="ignore", populate_by_name=True)


class Street(_Model):
    """One street segment between two intersections (an edge of the street graph).

    ``geometry`` runs from node ``u`` to node ``v``. A two-way street is a single
    :class:`Street`; the solver creates one plow pass per direction when needed.
    """

    id: str
    u: str
    v: str
    geometry: list[Coordinate] = Field(min_length=2)
    name: str = ""
    length_m: float | None = Field(default=None, ge=0)
    highway: str = "residential"
    oneway: bool = False
    lanes: int = Field(default=2, ge=1, le=12)
    passes: Literal[1, 2] | None = None
    priority: int = Field(default=3, ge=1, le=3)
    tags: list[str] = Field(default_factory=list)
    required: bool = True
    cul_de_sac: bool = False
    speed_kph: float | None = Field(default=None, gt=0)
    max_truck: TruckSize | None = None

    @field_validator("tags")
    @classmethod
    def _normalise_tags(cls, tags: list[str]) -> list[str]:
        seen: list[str] = []
        for tag in tags:
            t = tag.strip().lower()
            if t and t not in seen:
                seen.append(t)
        return seen


class Facility(_Model):
    id: str
    name: str = ""
    lon: float = Field(ge=-180, le=180)
    lat: float = Field(ge=-90, le=90)


class Depot(Facility):
    """Where trucks start and end their shift."""


class SaltShed(Facility):
    """Where trucks reload salt or sand."""


class Truck(_Model):
    id: str
    name: str = ""
    depot: str
    size: TruckSize = "large"
    salt_capacity_kg: float = Field(default=8000.0, gt=0)
    plow_speed_kph: float = Field(default=22.0, gt=0, le=90)
    deadhead_speed_kph: float = Field(default=45.0, gt=0, le=130)
    max_shift_min: float | None = Field(default=None, gt=0)


class LockedTask(_Model):
    street: str
    dir: Direction = "forward"


class Locks(_Model):
    """Decisions the public works director made by hand that the solver must keep."""

    #: street id -> truck id. The street stays on that truck's route (order may change).
    streets: dict[str, str] = Field(default_factory=dict)
    #: truck id -> exact sequence. The whole route is kept as is.
    routes: dict[str, list[LockedTask]] = Field(default_factory=dict)


class SolveOptions(_Model):
    time_limit_s: float = Field(default=20.0, gt=0, le=3600)
    max_shift_min: float = Field(default=300.0, gt=0)
    method: Method = "auto"
    salt_rate_kg_per_lane_km: float = Field(default=120.0, ge=0)
    refill_min: float = Field(default=8.0, ge=0)
    uturn_penalty_s: float = Field(default=45.0, ge=0)
    priority_targets_min: dict[int, float] = Field(default_factory=lambda: {1: 90.0, 2: 180.0})
    priority_weights: dict[int, float] = Field(default_factory=lambda: {1: 3.0, 2: 1.0, 3: 0.0})
    #: Objective seconds per second a street waits, by priority. Small values put main roads,
    #: hills and emergency routes at the front of each route even when every deadline is met.
    priority_early_weights: dict[int, float] = Field(
        default_factory=lambda: {1: 0.008, 2: 0.003, 3: 0.0}
    )
    same_route_both_sides: bool = True
    units: Units = "imperial"
    seed: int = 1
    #: Directions and geometry can be skipped for quick what-if solves.
    include_directions: bool = True


class Problem(_Model):
    streets: list[Street]
    depots: list[Depot] = Field(min_length=1)
    salt_sheds: list[SaltShed] = Field(default_factory=list)
    trucks: list[Truck] = Field(min_length=1)
    locks: Locks = Field(default_factory=Locks)
    options: SolveOptions = Field(default_factory=SolveOptions)

    @model_validator(mode="after")
    def _check_references(self) -> Problem:
        depot_ids = {d.id for d in self.depots}
        truck_ids = [t.id for t in self.trucks]
        if len(set(truck_ids)) != len(truck_ids):
            raise ValueError("truck ids must be unique")
        street_ids = [s.id for s in self.streets]
        if len(set(street_ids)) != len(street_ids):
            raise ValueError("street ids must be unique")
        for truck in self.trucks:
            if truck.depot not in depot_ids:
                raise ValueError(f"truck {truck.id!r} refers to unknown depot {truck.depot!r}")
        known_streets = set(street_ids)
        for sid, tid in self.locks.streets.items():
            if tid not in truck_ids:
                raise ValueError(f"lock on street {sid!r} refers to unknown truck {tid!r}")
            if sid not in known_streets:
                raise ValueError(f"lock refers to unknown street {sid!r}")
        for tid, seq in self.locks.routes.items():
            if tid not in truck_ids:
                raise ValueError(f"locked route refers to unknown truck {tid!r}")
            for task in seq:
                if task.street not in known_streets:
                    raise ValueError(
                        f"locked route {tid!r} refers to unknown street {task.street!r}"
                    )
        return self


# --------------------------------------------------------------------------------------------
# Output
# --------------------------------------------------------------------------------------------


class TaskOut(_Model):
    street: str
    dir: Direction
    start_min: float
    end_min: float


class RouteStats(_Model):
    duration_min: float
    plow_km: float
    deadhead_km: float
    salt_kg: float
    refills: int
    streets: int
    priority_late_min: float
    over_shift_min: float = 0.0


class Leg(_Model):
    kind: Literal["plow", "deadhead"]
    street: str
    name: str
    #: Index range into the route ``path`` (inclusive).
    from_: int = Field(alias="from", serialization_alias="from")
    to: int


ManeuverType = Literal[
    "depart", "turn", "continue", "uturn", "blade_down", "blade_up", "refill", "arrive"
]


class Instruction(_Model):
    index: int
    type: ManeuverType
    modifier: str | None
    text: str
    name: str
    distance_m: float
    plow: bool
    path_index: int
    location: list[float]
    street_ids: list[str] = Field(default_factory=list)


class RouteOut(_Model):
    truck: str
    tasks: list[TaskOut]
    stats: RouteStats
    path: list[list[float]] = Field(default_factory=list)
    legs: list[Leg] = Field(default_factory=list)
    instructions: list[Instruction] = Field(default_factory=list)


class Unassigned(_Model):
    street: str
    reason: str


class SolutionStats(_Model):
    makespan_min: float
    total_min: float
    balance: float
    method: str
    iterations: int
    solve_s: float
    objective: float


class Solution(_Model):
    routes: list[RouteOut]
    unassigned: list[Unassigned] = Field(default_factory=list)
    warnings: list[str] = Field(default_factory=list)
    stats: SolutionStats

    def to_json(self) -> str:
        return self.model_dump_json(by_alias=True, indent=2)
