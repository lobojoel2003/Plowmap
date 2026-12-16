# Contributing to Plowmap

Thanks for helping towns plow smarter. Bug reports from public works crews are as valuable
as code: if a route looks wrong to someone who plows that street, it probably is.

## Project layout

| Path | What | Stack | License |
| --- | --- | --- | --- |
| `solver/` | Route optimisation, OSM import, directions, HTTP service | Python 3.11+, OR-Tools, SciPy, FastAPI | Apache-2.0 |
| `web/` | Planner, public map, driver API, browser driver view | SvelteKit 3, Svelte 5, MapLibre, PostGIS | AGPL-3.0 |
| `android/` | Driver app | Kotlin, Jetpack Compose, MapLibre Android | AGPL-3.0 |
| `docs/` | API reference | | |
| `scripts/` | Versioning | Python | |

## Development setup

You need Python 3.11+, Node.js 22+, PostgreSQL 16 with PostGIS 3, and (for the app) JDK 17
with the Android SDK.

```bash
# solver
cd solver && python -m venv .venv && . .venv/bin/activate
pip install -e ".[dev,osm]"
plowmap-solver serve --port 8000

# database
createdb plowmap && psql plowmap -c 'CREATE EXTENSION postgis'

# web (migrations run automatically on start)
cd web && cp .env.example .env && npm install && npm run dev

# android
cd android && ./gradlew assembleDebug
```

Load the demo town from the planner, or seed and simulate a storm from the command line:

```bash
cd web && PLOWMAP_URL=http://localhost:5173 ADMIN_PASSWORD=change-me node scripts/demo.js all
```

## Tests and checks

CI runs all of these on every pull request:

```bash
make check          # everything below
make solver-check   # ruff, mypy, pytest
make web-check      # prettier, eslint, svelte-check, vitest, build
make web-integration  # needs PostGIS and the solver running
make android-check  # Gradle tests, lint, debug APK
```

## Versions and releases

One version covers every component. `VERSION` is the source of truth;
`scripts/version.py` copies it into the Python package, `package.json` and the Android
build, and CI adds its run number as the build number.

1. `python scripts/version.py bump minor` (or `patch`, `major`, or `set 1.4.0`)
2. Move the *Unreleased* notes in `CHANGELOG.md` under the new version.
3. Commit and merge to `main`.

When CI passes on `main` and `VERSION` names a version without a tag, the release workflow
tags the commit `v1.4.0`. It checks that every version number matches and that the
changelog has notes, builds the wheel, the web bundle, the Android APK and multi-arch
container images, and publishes a GitHub release with checksums. Pushing the tag yourself
(`git tag -a v1.4.0 -m "Plowmap 1.4.0" && git push origin v1.4.0`) does the same.

## Style

- Python: ruff (lint and format) and strict mypy.
- TypeScript and Svelte: prettier, eslint with type-aware rules, svelte-check with warnings
  as errors.
- Kotlin: the official code style.
- Commit messages: imperative mood, a short subject line, a body that says why.
