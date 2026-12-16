from __future__ import annotations

from collections.abc import Callable
from typing import Any

import pytest

from plowmap_solver.geo import LocalProjection
from plowmap_solver.schema import Depot, Problem, SaltShed, SolveOptions, Street, Truck

PROJ = LocalProjection(-72.0, 42.0)


def ll(x: float, y: float) -> list[float]:
    lon, lat = PROJ.inverse(x, y)
    return [lon, lat]


def street(sid: str, a: tuple[float, float], b: tuple[float, float], **kw: Any) -> Street:
    """A straight street between two points given in local metres; node ids from coordinates."""
    u = kw.pop("u", f"{a[0]:.0f}_{a[1]:.0f}")
    v = kw.pop("v", f"{b[0]:.0f}_{b[1]:.0f}")
    return Street(id=sid, u=u, v=v, geometry=[ll(*a), ll(*b)], **kw)


def grid_streets(cols: int, rows: int, spacing: float = 200.0, **kw: Any) -> list[Street]:
    streets: list[Street] = []
    for j in range(rows):
        for i in range(cols - 1):
            streets.append(
                street(
                    f"h{i}_{j}",
                    (i * spacing, j * spacing),
                    ((i + 1) * spacing, j * spacing),
                    name=f"Row {j}",
                    **kw,
                )
            )
    for i in range(cols):
        for j in range(rows - 1):
            streets.append(
                street(
                    f"v{i}_{j}",
                    (i * spacing, j * spacing),
                    (i * spacing, (j + 1) * spacing),
                    name=f"Col {i}",
                    **kw,
                )
            )
    return streets


@pytest.fixture
def make_problem() -> Callable[..., Problem]:
    def _make(
        streets: list[Street],
        trucks: int | list[Truck] = 2,
        depot_xy: tuple[float, float] = (0.0, 0.0),
        sheds: list[tuple[float, float]] | None = None,
        **options: Any,
    ) -> Problem:
        depot = Depot(id="d1", name="Garage", lon=ll(*depot_xy)[0], lat=ll(*depot_xy)[1])
        fleet = (
            [Truck(id=f"t{i + 1}", name=f"Truck {i + 1}", depot="d1") for i in range(trucks)]
            if isinstance(trucks, int)
            else trucks
        )
        salt = [
            SaltShed(id=f"sh{i}", name=f"Shed {i}", lon=ll(*xy)[0], lat=ll(*xy)[1])
            for i, xy in enumerate(sheds or [])
        ]
        opts = {"time_limit_s": 2.0, **options}
        return Problem(
            streets=streets,
            depots=[depot],
            salt_sheds=salt,
            trucks=fleet,
            options=SolveOptions(**opts),
        )

    return _make
