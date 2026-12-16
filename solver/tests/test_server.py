from __future__ import annotations

from fastapi.testclient import TestClient

from plowmap_solver import __version__
from plowmap_solver.server import create_app

from .conftest import grid_streets

client = TestClient(create_app())


def test_health() -> None:
    body = client.get("/health").json()
    assert body["status"] == "ok" and body["version"] == __version__
    assert body["ortools"] is True


def test_demo_payload() -> None:
    body = client.get("/v1/demo").json()
    assert body["name"] == "Maple Falls"
    assert len(body["streets"]) > 100 and len(body["trucks"]) >= 3
    kinds = {f["properties"]["kind"] for f in body["overlays"]["features"]}
    assert {"water", "park", "boundary", "poi"} <= kinds


def test_solve_round_trip(make_problem) -> None:  # type: ignore[no-untyped-def]
    problem = make_problem(grid_streets(3, 3), trucks=2, time_limit_s=1)
    res = client.post(
        "/v1/solve",
        content=problem.model_dump_json(),
        headers={"content-type": "application/json"},
    )
    assert res.status_code == 200, res.text
    body = res.json()
    assert len(body["routes"]) == 2
    assert "from" in body["routes"][0]["legs"][0]
    assert body["stats"]["balance"] > 0


def test_solve_validation_error() -> None:
    res = client.post("/v1/solve", json={"streets": [], "depots": [], "trucks": []})
    assert res.status_code == 422


def test_solve_empty_network_is_422(make_problem) -> None:  # type: ignore[no-untyped-def]
    problem = make_problem(grid_streets(2, 2), trucks=1)
    payload = problem.model_dump(mode="json")
    payload["streets"] = []
    res = client.post("/v1/solve", json=payload)
    assert res.status_code == 422
    assert "no streets" in res.json()["detail"]


def test_import_requires_an_area() -> None:
    assert client.post("/v1/import/osm", json={}).status_code == 422


def test_schema() -> None:
    body = client.get("/v1/schema").json()
    assert "streets" in body["problem"]["properties"]
