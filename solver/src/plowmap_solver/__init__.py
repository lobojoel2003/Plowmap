"""Plowmap solver: balanced snowplow routes for small towns.

The solver turns a street network (usually imported from OpenStreetMap) plus a fleet of
trucks, depots and salt sheds into balanced plow routes with turn-by-turn directions.

Typical use::

    from plowmap_solver import Problem, solve

    problem = Problem.model_validate_json(open("town.json").read())
    solution = solve(problem)
    for route in solution.routes:
        print(route.truck, route.stats.duration_min)
"""

from __future__ import annotations

import os

__version__ = "1.0.0"
#: CI build number baked into container images and release artifacts ("0" for local builds).
BUILD_NUMBER = os.environ.get("PLOWMAP_BUILD_NUMBER", "0")

from .schema import (  # noqa: E402
    Depot,
    Locks,
    Problem,
    SaltShed,
    Solution,
    SolveOptions,
    Street,
    Truck,
)
from .solve import solve  # noqa: E402

__all__ = [
    "BUILD_NUMBER",
    "Depot",
    "Locks",
    "Problem",
    "SaltShed",
    "Solution",
    "SolveOptions",
    "Street",
    "Truck",
    "__version__",
    "solve",
]
