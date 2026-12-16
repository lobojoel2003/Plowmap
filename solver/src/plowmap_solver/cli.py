"""Command line interface: ``plowmap-solver {solve,demo,import-osm,serve,schema}``."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any

from . import BUILD_NUMBER, __version__


def _write(data: str, out: str | None) -> None:
    if out in (None, "-"):
        sys.stdout.write(data + "\n")
    else:
        Path(out).write_text(data + "\n", encoding="utf-8")


def _cmd_solve(args: argparse.Namespace) -> int:
    from .export import solution_geojson
    from .schema import Problem
    from .solve import solve

    raw = (
        Path(args.problem).read_text(encoding="utf-8") if args.problem != "-" else sys.stdin.read()
    )
    problem = Problem.model_validate_json(raw)
    if args.time_limit is not None:
        problem.options.time_limit_s = args.time_limit
    if args.method:
        problem.options.method = args.method
    if args.units:
        problem.options.units = args.units

    def progress(frac: float, obj: float) -> None:
        if not args.quiet:
            sys.stderr.write(f"\r  optimising {frac * 100:5.1f}%  objective {obj:,.0f}   ")
            sys.stderr.flush()

    solution = solve(problem, progress=progress)
    if not args.quiet:
        sys.stderr.write("\r" + " " * 60 + "\r")
        stats = solution.stats
        sys.stderr.write(
            f"{len(solution.routes)} routes · longest {stats.makespan_min:.0f} min · "
            f"balance {stats.balance:.0%} · {stats.method} · {stats.solve_s:.1f}s\n"
        )
        for route in solution.routes:
            s = route.stats
            sys.stderr.write(
                f"  {route.truck:>8}  {s.duration_min:6.1f} min  {s.streets:4d} streets  "
                f"{s.plow_km:6.1f} km plowed  {s.refills} reload(s)\n"
            )
        for warning in solution.warnings:
            sys.stderr.write(f"  ! {warning}\n")
    _write(solution.to_json(), args.output)
    if args.geojson:
        Path(args.geojson).write_text(
            json.dumps(solution_geojson(problem, solution)), encoding="utf-8"
        )
    return 0


def _cmd_demo(args: argparse.Namespace) -> int:
    from .demo import demo_payload, demo_problem

    data: Any = demo_payload() if args.payload else demo_problem().model_dump(mode="json")
    _write(json.dumps(data, indent=2), args.output)
    return 0


def _cmd_import(args: argparse.Namespace) -> int:  # pragma: no cover - needs network
    from .osm import import_osm

    bbox = [float(v) for v in args.bbox.split(",")] if args.bbox else None
    result = import_osm(place=args.place, bbox=bbox)
    sys.stderr.write(f"imported {len(result['streets'])} streets, {len(result['pois'])} POIs\n")
    _write(json.dumps(result), args.output)
    return 0


def _cmd_serve(args: argparse.Namespace) -> int:  # pragma: no cover - starts a server
    import uvicorn

    uvicorn.run("plowmap_solver.server:app", host=args.host, port=args.port, workers=args.workers)
    return 0


def _cmd_schema(args: argparse.Namespace) -> int:
    from .schema import Problem, Solution

    _write(
        json.dumps(
            {"problem": Problem.model_json_schema(), "solution": Solution.model_json_schema()},
            indent=2,
        ),
        args.output,
    )
    return 0


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="plowmap-solver",
        description="Balanced snowplow routes for small towns.",
    )
    parser.add_argument(
        "--version", action="version", version=f"%(prog)s {__version__} (build {BUILD_NUMBER})"
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p = sub.add_parser("solve", help="solve a problem JSON file")
    p.add_argument("problem", help="problem JSON file, or - for stdin")
    p.add_argument("-o", "--output", help="solution JSON file (default: stdout)")
    p.add_argument("--geojson", help="also write the routes as GeoJSON")
    p.add_argument("-t", "--time-limit", type=float, help="seconds to optimise")
    p.add_argument("--method", choices=["auto", "ortools", "heuristic"])
    p.add_argument("--units", choices=["imperial", "metric"])
    p.add_argument("-q", "--quiet", action="store_true")
    p.set_defaults(func=_cmd_solve)

    p = sub.add_parser("demo", help="write the Maple Falls demo problem")
    p.add_argument("-o", "--output")
    p.add_argument("--payload", action="store_true", help="web app seed format with overlays")
    p.set_defaults(func=_cmd_demo)

    p = sub.add_parser("import-osm", help="import streets from OpenStreetMap (needs [osm])")
    p.add_argument("place", nargs="?", help='e.g. "Sudbury, Massachusetts, USA"')
    p.add_argument("--bbox", help="west,south,east,north")
    p.add_argument("-o", "--output")
    p.set_defaults(func=_cmd_import)

    p = sub.add_parser("serve", help="run the HTTP service (needs [server])")
    p.add_argument("--host", default="127.0.0.1")
    p.add_argument("--port", type=int, default=8000)
    p.add_argument("--workers", type=int, default=1)
    p.set_defaults(func=_cmd_serve)

    p = sub.add_parser("schema", help="print the JSON schema of problems and solutions")
    p.add_argument("-o", "--output")
    p.set_defaults(func=_cmd_schema)
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    if args.command == "import-osm" and not (args.place or args.bbox):
        parser.error("import-osm needs a place name or --bbox")
    return int(args.func(args))


if __name__ == "__main__":  # pragma: no cover
    raise SystemExit(main())
