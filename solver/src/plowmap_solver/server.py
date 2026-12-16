"""HTTP service used by the Plowmap web app (``plowmap-solver serve``).

The service is stateless: every request carries the whole problem. It is meant to run next to
the web app on a private network, not on the public internet.
"""

from __future__ import annotations

import os
from typing import Any

from fastapi import FastAPI, HTTPException
from fastapi.concurrency import run_in_threadpool
from pydantic import BaseModel, Field

from . import BUILD_NUMBER, __version__, ortools_solver
from .demo import demo_payload
from .osm import OsmUnavailableError, import_osm, osm_available
from .schema import Problem, Solution
from .solve import solve

#: Hard cap on solve time so one request cannot hold a worker forever.
MAX_TIME_LIMIT_S = float(os.environ.get("PLOWMAP_MAX_TIME_LIMIT_S", "300"))


class OsmImportRequest(BaseModel):
    place: str | None = None
    bbox: list[float] | None = Field(default=None, min_length=4, max_length=4)
    polygon: dict[str, Any] | None = None
    include_pois: bool = True


def create_app() -> FastAPI:
    app = FastAPI(
        title="Plowmap solver",
        version=__version__,
        description="Balanced snowplow routes with turn-by-turn directions.",
    )

    @app.get("/health")
    def health() -> dict[str, Any]:
        return {
            "status": "ok",
            "version": __version__,
            "build": BUILD_NUMBER,
            "ortools": ortools_solver.available(),
            "osm": osm_available(),
        }

    @app.post("/v1/solve", response_model=Solution, response_model_by_alias=True)
    async def solve_endpoint(problem: Problem) -> Solution:
        problem.options.time_limit_s = min(problem.options.time_limit_s, MAX_TIME_LIMIT_S)
        try:
            return await run_in_threadpool(solve, problem)
        except ValueError as exc:
            raise HTTPException(status_code=422, detail=str(exc)) from exc

    @app.post("/v1/import/osm")
    async def import_endpoint(req: OsmImportRequest) -> dict[str, Any]:
        if not (req.place or req.bbox or req.polygon):
            raise HTTPException(status_code=422, detail="give a place, bbox or polygon")
        try:
            return await run_in_threadpool(
                import_osm, req.place, req.bbox, req.polygon, req.include_pois
            )
        except OsmUnavailableError as exc:
            raise HTTPException(status_code=501, detail=str(exc)) from exc
        except ValueError as exc:
            raise HTTPException(status_code=422, detail=str(exc)) from exc
        except Exception as exc:  # pragma: no cover - network / geocoding failures
            raise HTTPException(
                status_code=502, detail=f"OpenStreetMap import failed: {exc}"
            ) from exc

    @app.get("/v1/demo")
    def demo() -> dict[str, Any]:
        return demo_payload()

    @app.get("/v1/schema")
    def schema() -> dict[str, Any]:
        return {"problem": Problem.model_json_schema(), "solution": Solution.model_json_schema()}

    return app


app = create_app()
