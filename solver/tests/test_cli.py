from __future__ import annotations

import json
from pathlib import Path

import pytest

from plowmap_solver import __version__
from plowmap_solver.cli import main


def test_version(capsys: pytest.CaptureFixture[str]) -> None:
    with pytest.raises(SystemExit) as exc:
        main(["--version"])
    assert exc.value.code == 0
    assert __version__ in capsys.readouterr().out


def test_demo_then_solve(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    problem_file = tmp_path / "demo.json"
    assert main(["demo", "-o", str(problem_file)]) == 0
    data = json.loads(problem_file.read_text())
    assert data["trucks"] and data["streets"]

    solution_file = tmp_path / "solution.json"
    geojson_file = tmp_path / "routes.geojson"
    code = main(
        [
            "solve",
            str(problem_file),
            "-t",
            "2",
            "--method",
            "heuristic",
            "--units",
            "metric",
            "-o",
            str(solution_file),
            "--geojson",
            str(geojson_file),
        ]
    )
    assert code == 0
    solution = json.loads(solution_file.read_text())
    assert len(solution["routes"]) == len(data["trucks"])
    assert solution["stats"]["method"] == "heuristic+lns"
    assert any(
        " km" in i["text"] or " m" in i["text"] for i in solution["routes"][0]["instructions"]
    )
    geo = json.loads(geojson_file.read_text())
    kinds = {f["properties"]["kind"] for f in geo["features"]}
    assert {"plow", "deadhead", "depot", "salt_shed"} <= kinds
    err = capsys.readouterr().err
    assert "routes" in err and "balance" in err


def test_demo_payload_and_schema(tmp_path: Path) -> None:
    out = tmp_path / "payload.json"
    assert main(["demo", "--payload", "-o", str(out)]) == 0
    assert "overlays" in json.loads(out.read_text())
    schema = tmp_path / "schema.json"
    assert main(["schema", "-o", str(schema)]) == 0
    assert "problem" in json.loads(schema.read_text())


def test_import_needs_area() -> None:
    with pytest.raises(SystemExit):
        main(["import-osm"])
