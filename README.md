<p align="center">
  <img src="docs/images/logo.svg" width="88" alt="Plowmap logo" />
</p>

<h1 align="center">Plowmap</h1>

<p align="center">
  <strong>Snowplow routes and a plowed-streets map for small towns.</strong><br />
  Plan balanced routes, follow them in the truck, and show residents which streets are done.
</p>

<p align="center">
  <a href="https://github.com/lobojoel2003/Plowmap/actions/workflows/ci.yml"><img alt="CI" src="https://github.com/lobojoel2003/Plowmap/actions/workflows/ci.yml/badge.svg" /></a>
  <a href="https://github.com/lobojoel2003/Plowmap/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/lobojoel2003/Plowmap?sort=semver" /></a>
  <a href="LICENSE"><img alt="License: AGPL-3.0" src="https://img.shields.io/badge/app-AGPL--3.0-blue" /></a>
  <a href="solver/LICENSE"><img alt="Solver license: Apache-2.0" src="https://img.shields.io/badge/solver-Apache--2.0-green" /></a>
  <img alt="Python 3.11+" src="https://img.shields.io/badge/python-3.11%2B-3776ab" />
  <img alt="Node.js 22+" src="https://img.shields.io/badge/node-22%2B-5fa04e" />
  <img alt="Android 8.0+" src="https://img.shields.io/badge/android-8.0%2B-3ddc84" />
</p>

![The Plowmap planner: four balanced routes for the Maple Falls demo town](docs/images/planner.png)

## Why Plowmap

Most towns still plan plow routes on paper. The routes get printed, laminated and memorised
by drivers over many winters. Paper maps are hard to read at night in a storm. Routes drift
out of balance, so one truck is out two hours after the rest. When a veteran driver
retires, the routes go with them. And every storm, residents call town hall to ask when
their street will be plowed.

Routing software works. [The Day reported in 2023](https://www.pressreader.com/usa/the-day/20230304/281814288072481)
that Sudbury, Massachusetts, cut its routes from 52 to about 32 after adopting route
optimisation, and Centennial, Colorado, cut plow driving time by 40 percent with routing
algorithms. The same article shows why crews must stay in charge: Shrewsbury,
Massachusetts, judged its own routes better than the software's and kept them.

Commercial routing suites are priced for cities. The open-source work on GitHub is student
projects for a single place. Plowmap is a complete, self-hosted system a small town can run
on one server:

| | |
| --- | --- |
| **Plan** | Import streets from OpenStreetMap. Mark hills, school and hospital routes, one-way streets, cul-de-sacs and truck limits. The solver proposes balanced routes within a time limit; the public works director drags streets between routes and locks what must not change. |
| **Drive** | Drivers sign in on a cheap Android tablet and follow turn-by-turn plow directions with voice prompts. It works offline, and GPS breadcrumbs upload when the signal returns. |
| **Show** | GPS marks streets as plowed on a public map: *“Elm St, plowed 40 minutes ago”*. Fewer calls to town hall. |

## Screenshots

These screenshots use **Maple Falls**, a fictional demo town that ships with Plowmap: 196
streets, a river, a hill with switchbacks, a hospital, a school, a cul-de-sac subdivision,
four trucks and two salt sheds.

<table>
  <tr>
    <td width="50%"><img src="docs/images/planner-route.png" alt="A route with turn-by-turn plow directions" /><br /><sub><b>Turn-by-turn plow directions.</b> Focus a route to see its path, deadhead legs and every maneuver.</sub></td>
    <td width="50%"><img src="docs/images/planner-select.png" alt="Selecting streets to move between routes" /><br /><sub><b>The director stays in charge.</b> Shift-drag to select streets, then drop them on a route or press its number. Lock streets or whole routes, then re-optimise around them.</sub></td>
  </tr>
  <tr>
    <td><img src="docs/images/streets.png" alt="Street editor coloured by priority" /><br /><sub><b>Mark what matters.</b> Priorities, hills, school and hospital routes, one-way streets, cul-de-sacs, passes and truck size limits.</sub></td>
    <td><img src="docs/images/storm.png" alt="Storm dashboard" /><br /><sub><b>Storm dashboard.</b> Coverage by priority and live trucks. Priority 1 streets come first in every route.</sub></td>
  </tr>
  <tr>
    <td><img src="docs/images/public-map.png" alt="Public plowed-streets map" /><br /><sub><b>Public map.</b> Residents search their street and see when it was plowed.</sub></td>
    <td><img src="docs/images/driver.png" alt="Driver view" /><br /><sub><b>Driver view</b> (browser version). Big maneuver banner, blade state, progress, and confirmation when a street counts as plowed. The Android app adds voice, background GPS and offline maps.</sub></td>
  </tr>
</table>

<p align="center"><img src="docs/images/public-mobile.png" width="300" alt="Public map on a phone" /><br /><sub>The public map on a phone.</sub></p>

## How it works

```mermaid
flowchart LR
    OSM[(OpenStreetMap)] -->|osmnx import| Solver
    subgraph Server["Town server (docker compose)"]
        Web["Web app<br/>SvelteKit + MapLibre"] <-->|problem / routes| Solver["Route solver<br/>OR-Tools + LNS"]
        Web <--> DB[(PostgreSQL + PostGIS)]
    end
    Director([Public works director]) -->|plan, lock, publish| Web
    Driver([Driver tablet<br/>Android app]) -->|route ⬇ · GPS ⬆| Web
    Residents([Residents]) -->|plowed-streets map| Web
```

1. **Import.** The solver downloads the town's drivable streets with
   [osmnx](https://osmnx.readthedocs.io). It suggests priorities from the road class and
   from nearby hospitals, schools and fire stations. Motorways and trunk roads are kept for
   travel but marked as not plowed by the town.
2. **Solve.** Plowing is a *capacitated arc routing problem*: every street must be driven,
   not just visited. Plowmap builds two first solutions and keeps the better one: balanced
   districts with a priority-aware path scan, and an
   [OR-Tools](https://developers.google.com/optimization) routing model. It then improves
   the result with a large neighbourhood search until the time limit. The objective
   minimises the longest route (when the whole town is done), then total truck time,
   lateness against priority deadlines, and a small pull that puts main roads first. It
   respects one-way streets, truck size limits, salt reload trips and shift limits.
3. **Edit.** The director moves streets between routes and locks streets or whole routes.
   Re-optimising keeps every lock; "update directions" only re-sequences.
4. **Publish and drive.** Drivers get their route as a polyline with instructions. The
   Android app tracks progress with heading-aware matching, because plow routes often
   drive the same street twice, once per side.
5. **Track.** Each blade-down GPS fix is matched to a street using distance and heading.
   Consecutive fixes fill in the stretch between them, and a street counts as plowed once
   the blade has been down along 70 % of it.

## Quick start

Install Docker, then:

```bash
git clone https://github.com/lobojoel2003/Plowmap.git && cd Plowmap
```

```bash
cp .env.example .env    # set ADMIN_PASSWORD, POSTGRES_PASSWORD and PLOWMAP_ORIGIN
```

```bash
docker compose up -d
```

Open <http://localhost:3000/admin>, sign in with `ADMIN_PASSWORD`, and click **Try the demo
town**, or import your own town under **Settings → Import streets**. The public map is at
<http://localhost:3000/> and the browser driver view at <http://localhost:3000/driver>.

The images are published for `linux/amd64` and `linux/arm64`, so a small Arm server works
too:

| Image | |
| --- | --- |
| `ghcr.io/lobojoel2003/plowmap-web` | Planner, public map, driver API (port 3000) |
| `ghcr.io/lobojoel2003/plowmap-solver` | Route solver service (port 8000, keep it private) |

### See a storm in two minutes

With the stack running, this script loads Maple Falls, plans and publishes routes, then
drives every truck part of its route through the real driver API:

```bash
cd web && PLOWMAP_URL=http://localhost:3000 ADMIN_PASSWORD=your-password node scripts/demo.js all
```

Demo driver PINs are `1111`, `2222`, `3333` and `4444`, one per truck in order.

## The driver app

Download `plowmap-driver-<version>.apk` from the
[latest release](https://github.com/lobojoel2003/Plowmap/releases/latest) and install it on
any Android 8.0+ tablet or phone (no Google Play services needed). Enter the town's server
address, pick the truck and type its PIN.

- Turn-by-turn directions with voice prompts, a large blade up/down control and an
  off-route warning.
- GPS keeps recording in a foreground service with the screen off. Positions wait in an
  on-device queue while there is no signal.
- The route and the town's streets are cached on the device. If the town sets a basemap,
  the app can download map tiles for the route area before the shift.

Release APKs are signed with the project key when the repository has signing secrets, and
with a debug key otherwise. See [android/README.md](android/README.md).

## Configuration

| Variable | Service | Meaning |
| --- | --- | --- |
| `ADMIN_PASSWORD` | web | Password for the planner. Required; sign-in is disabled without it. |
| `DATABASE_URL` | web | PostgreSQL connection string. The database needs PostGIS. |
| `SOLVER_URL` | web | Where the solver service runs, e.g. `http://solver:8000`. |
| `ORIGIN` | web | Public URL of the site, e.g. `https://plowmap.mytown.gov`. |
| `PORT` | web | Listening port (default 3000). |
| `PLOWMAP_MIGRATE` | web | Set to `false` to skip automatic database migrations. |
| `PLOWMAP_MAX_TIME_LIMIT_S` | solver | Longest optimisation a request may ask for (default 300). |

Town settings live in the planner under **Settings**: units (miles or kilometres), basemap
style URL, whether live trucks appear on the public map, shift length, solve time and salt
spread rate. Without a basemap, maps use Plowmap's own layers on a plain background, which
also works offline. For real towns, one click switches to the free
[OpenFreeMap](https://openfreemap.org) basemap.

## Repository layout

| Path | What | License |
| --- | --- | --- |
| [`solver/`](solver) | `plowmap-solver` Python package: routing, OSM import, directions, CLI and HTTP service ([README](solver/README.md)) | Apache-2.0 |
| [`web/`](web) | SvelteKit web app: planner, storm dashboard, public map, driver API and browser driver view | AGPL-3.0 |
| [`android/`](android) | Kotlin + Jetpack Compose driver app with MapLibre | AGPL-3.0 |
| [`docs/api.md`](docs/api.md) | HTTP API reference: driver, public, admin and solver endpoints | |
| [`scripts/version.py`](scripts/version.py) | Keeps every version number in step | |

## Development

See [CONTRIBUTING.md](CONTRIBUTING.md) for local setup. In short:

```bash
make check            # solver: ruff, mypy, pytest · web: prettier, eslint, svelte-check, vitest, build · android
```

```bash
make web-integration  # web against real PostGIS and the solver service
```

CI runs all of this on every push and pull request. It also runs an end-to-end job that
starts PostGIS, the solver and the production web server, then drives the demo script
through the HTTP APIs. It builds the Android APK and both container images, and CodeQL
scans the Python and TypeScript code.

## Versions, builds and releases

- One [semantic version](https://semver.org/) for everything, kept in [`VERSION`](VERSION)
  and copied into the Python package, `package.json` and the Android build by
  `python scripts/version.py set X.Y.Z`. CI fails if any of them disagree.
- Every CI build carries a **build number** (the workflow run number) and the commit. They
  show up in the planner header (`v1.0.0 (build 42)`), at `/health`, on the driver sign-in
  screen and in container labels. Android's `versionCode` is derived from the version
  (`1.2.3` becomes `10203`).
- Releases are continuous: when CI passes on `main` and `VERSION` names a version that has
  no tag yet, the release workflow tags the commit `vX.Y.Z`. It checks every version number
  and that [CHANGELOG.md](CHANGELOG.md) has notes, then builds the solver wheel and sdist,
  the web bundle, the Android APK and multi-arch container images, and publishes a GitHub
  release with SHA-256 checksums. Pushing a `vX.Y.Z` tag by hand does the same.

## License

- The web app, the Android app and everything else outside `solver/`:
  [GNU Affero General Public License v3.0](LICENSE). A town or vendor that runs a modified
  Plowmap for others must share its changes.
- The route solver in [`solver/`](solver): [Apache License 2.0](solver/LICENSE), so other
  projects can reuse it freely.

Street data imported from OpenStreetMap is © OpenStreetMap contributors, available under
the [Open Database License](https://www.openstreetmap.org/copyright). Plowmap shows this
attribution on every map built from imported data. The Maple Falls demo town is generated
and fictional.
