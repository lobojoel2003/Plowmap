# plowmap-solver

Balanced snowplow routes for small towns. `plowmap-solver` is the routing engine of
[Plowmap](https://github.com/lobojoel2003/Plowmap): it turns a town's streets, trucks, depots
and salt sheds into balanced plow routes with turn-by-turn directions.

It solves a **mixed capacitated arc routing problem** with the details public works crews care
about:

| Real-world rule | How the solver handles it |
| --- | --- |
| Every street gets plowed, both sides of two-way streets | Each side is a task; narrow streets need one pass in either direction |
| Routes finish at about the same time | Objective minimises the longest route (makespan), then total truck time |
| Hills, hospital and school routes first | Priority deadlines (default: priority 1 within 90 min, priority 2 within 180 min) |
| One-way streets, dead ends, cul-de-sacs | Directed street graph; free turnarounds at dead ends, U-turn penalty elsewhere |
| Big trucks can't turn in small cul-de-sacs | Per-street maximum truck size, per-truck size |
| Salt runs out | Reload detours to the nearest salt shed are planned automatically |
| Shift length | Soft limit per truck |
| "Elm St is always Truck 3" | Street locks (kept on a truck) and route locks (kept exactly) |
| State highways the town doesn't plow | Driven for deadheading, never plowed |

## How it works

1. **Compile** the street network into a directed graph and precompute fastest deadhead paths
   between every street end, depot and salt shed (SciPy Dijkstra).
2. **Construct** a first solution twice: balanced districts (capacitated k-means matched to
   depots, then a priority-aware path scan), and an OR-Tools routing model (streets as nodes,
   both-direction streets as disjunctions, global span cost for balance, soft priority
   deadlines). The better one wins.
3. **Improve** until the time limit with a large neighbourhood search (ruin nearby streets, a
   route slice or a corner of the longest route, then recreate greedily) with simulated
   annealing acceptance, plus or-opt, direction flips and rebalancing moves.
4. **Report** exact route times with salt reloads, and expand each route into a polyline and
   driver instructions ("Turn left onto Elm St and plow 0.4 mi").

On a laptop the 196-street demo town solves to within a few percent of perfect balance in
about 5 seconds; a 1,500-street network with 8 trucks takes about 20 seconds.

## Install

```bash
pip install "plowmap-solver[server,osm]"
```

Extras: `server` (FastAPI service), `osm` (OpenStreetMap import with osmnx).

## Command line

```bash
plowmap-solver demo -o maple-falls.json
plowmap-solver solve maple-falls.json -t 10 -o plan.json --geojson plan.geojson
```

```text
4 routes · longest 74 min · balance 99% · ortools+lns · 9.5s
        t1    73.5 min    53 streets    23.2 km plowed  0 reload(s)
        t2    73.0 min    58 streets    20.9 km plowed  0 reload(s)
        t3    73.5 min    42 streets    26.2 km plowed  0 reload(s)
        t4    72.2 min    39 streets    14.7 km plowed  1 reload(s)
```

Import a real town from OpenStreetMap (needs internet access):

```bash
plowmap-solver import-osm "Sudbury, Massachusetts, USA" -o sudbury.json
```

Run the HTTP service the web app uses:

```bash
plowmap-solver serve --host 0.0.0.0 --port 8000
```

## Python

```python
from plowmap_solver import Problem, solve

problem = Problem.model_validate_json(open("maple-falls.json").read())
problem.options.time_limit_s = 15
solution = solve(problem)

for route in solution.routes:
    print(route.truck, route.stats.duration_min, "min")
    for step in route.instructions[:3]:
        print("  ", step.text)
```

The input and output formats are documented in [`docs/api.md`](../docs/api.md#4-solver-api-internal)
and available as JSON Schema with `plowmap-solver schema`.

## Development

```bash
pip install -e ".[dev]"
pytest --cov
ruff check src tests && ruff format --check src tests
mypy
```

## License

Apache License 2.0. See [LICENSE](LICENSE). The rest of Plowmap (web app and Android app) is
AGPL-3.0.
