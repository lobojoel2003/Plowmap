# Changelog

All notable changes to Plowmap are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/). One version number covers the solver, the web
app, the Android app and the container images; CI adds a build number to every build.

## [Unreleased]

## [1.0.1] - 2026-12-16

A maintenance release: an up-to-date Android toolchain and a sturdier build and release
pipeline. Route planning, the web app and the driver app work as in 1.0.0.

### Changed

- Android build: Gradle 9.9.4, Android Gradle Plugin 9.5.3 with its built-in Kotlin
  support, compileSdk 37.1, Kotlin 2.5.0, Compose BOM 2026.12.00, OkHttp 5.5.1,
  kotlinx.coroutines 1.11.0 and kotlinx.serialization 1.13.0. The app still targets
  API 35, so its behaviour on devices is unchanged.
- GitHub Actions updated to their current major versions.
- CI also runs on pushes to working branches and builds the minified release APK, so
  shrinker problems surface before a release.
- Dependabot keeps container base images on supported runtimes (Node.js LTS and a Python
  release that OR-Tools ships wheels for).

### Fixed

- Releases: the release workflow tags and publishes automatically when CI passes on
  `main` with a new `VERSION`, publishes with the GitHub CLI, downloads only release
  artifacts, and finishes a release that an earlier run left incomplete.
- `scripts/version.py` keeps the indentation of `package-lock.json` when it bumps versions.

## [1.0.0] - 2026-12-16

The first release: plan balanced plow routes, follow them in the truck, and show residents
which streets are plowed.

### Route solver (`plowmap-solver`, Apache-2.0)

- Capacitated arc routing for plow routes: every street plowed the right number of times,
  one pass per side on two-way streets, either direction on narrow streets.
- Balanced routes: minimises the longest route (when the whole town is done), then total
  truck time, under a configurable time limit.
- Priority deadlines for hills, hospital, school and emergency routes; truck size limits
  for cul-de-sacs and narrow lanes; one-way streets; free turnarounds at dead ends and a
  U-turn penalty elsewhere; salt reload trips to the nearest shed; shift limits.
- Street locks (keep a street on a truck) and route locks (keep a route exactly), so the
  public works director stays in control.
- OR-Tools model plus a large neighbourhood search with local search polishing.
- Turn-by-turn plow directions ("Turn left onto Elm St and plow 0.4 mi", "Turn around at
  the end of Fox Run", "Refill salt at North Yard").
- OpenStreetMap import with osmnx, with priorities suggested from road class and nearby
  hospitals, schools and fire stations.
- Maple Falls, a procedurally generated demo town (no data licence needed).
- FastAPI service, command line tool and GeoJSON export.

### Web app (AGPL-3.0)

- Planner: import streets, mark priorities, tags, one-way streets, cul-de-sacs and truck
  limits; manage trucks, depots and salt sheds on the map.
- Solve plans, compare route durations, drag streets between routes, lock streets and
  routes, re-optimise around the locks and publish to drivers.
- Storm dashboard with coverage by priority and live trucks.
- Public map of plowed streets ("plowed 40 minutes ago"), street search, mobile layout.
- Driver API with per-truck PIN sign-in and GPS map matching that marks streets plowed
  when the blade has been down along 70 % of them.
- Browser driver view with a demo drive mode.
- PostGIS schema with automatic migrations; Docker images and docker-compose.

### Android driver app (AGPL-3.0)

- Turn-by-turn route following on a MapLibre map, built for tablets and night storms.
- Heading-aware progress tracking for routes that drive a street in both directions.
- Voice prompts, blade up/down control, off-route warning.
- Background GPS in a foreground service with an offline upload queue.
- Cached route and streets, optional offline basemap download.

[Unreleased]: https://github.com/lobojoel2003/Plowmap/compare/v1.0.1...HEAD
[1.0.1]: https://github.com/lobojoel2003/Plowmap/compare/v1.0.0...v1.0.1
[1.0.0]: https://github.com/lobojoel2003/Plowmap/releases/tag/v1.0.0
