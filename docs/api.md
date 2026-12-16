# Plowmap HTTP API

Plowmap has two HTTP services:

| Service | Default URL | Audience |
| --- | --- | --- |
| **Web app** (SvelteKit) | `http://localhost:3000` | Residents (public map), drivers (Android app, web driver view), the public works director (admin) |
| **Solver** (FastAPI) | `http://localhost:8000` | Only the web app. Not exposed to the internet. |

All bodies are JSON (`Content-Type: application/json`). Times are ISO 8601 strings in UTC
(`2026-12-16T07:31:02Z`). Coordinates are always `[longitude, latitude]` (GeoJSON order), WGS 84.
Errors return a non-2xx status with `{"message": "human readable reason"}`.

---

## 1. Driver API (Android app and `/driver` web view)

Drivers authenticate per truck with a numeric PIN set by the public works director.
The token is an opaque bearer token valid for 18 hours (a long storm shift).

### `GET /api/driver/trucks`

Public. Lists trucks for the login picker.

```json
{
  "town": { "name": "Maple Falls", "units": "imperial" },
  "trucks": [
    { "id": 1, "name": "Truck 1", "size": "large" },
    { "id": 5, "name": "Pickup 5", "size": "small" }
  ]
}
```

`units` is `"imperial"` (feet / miles) or `"metric"` (metres / kilometres).
`size` is `"small" | "medium" | "large"`.

### `POST /api/driver/login`

```json
{ "truck_id": 1, "pin": "4821" }
```

`200`:

```json
{
  "token": "pmd_3f0c…",
  "truck": { "id": 1, "name": "Truck 1", "size": "large" },
  "expires_at": "2026-12-17T01:31:02Z"
}
```

`401 {"message": "Invalid truck or PIN"}`. Repeated failures are rate limited (`429`).

All other driver endpoints require `Authorization: Bearer <token>` and answer `401` when the
token is missing, unknown or expired. Clients should then return to the login screen.

### `GET /api/driver/route`

The truck's route in the **published** plan.

```json
{
  "plan": { "id": 7, "name": "Winter plan v3", "published_at": "2026-12-01T15:02:11Z" },
  "truck": { "id": 1, "name": "Truck 1", "size": "large" },
  "route": {
    "id": 21,
    "number": 1,
    "color": "#2f80ed",
    "stats": {
      "duration_min": 182.5,
      "plow_km": 31.2,
      "deadhead_km": 6.4,
      "salt_kg": 4100,
      "refills": 1,
      "streets": 48
    },
    "path": [[-72.5301, 42.6502], [-72.5299, 42.6507]],
    "instructions": [
      {
        "index": 0,
        "type": "depart",
        "modifier": null,
        "text": "Leave DPW Garage heading north on Mill St, blade up",
        "name": "Mill St",
        "distance_m": 420.0,
        "plow": false,
        "path_index": 0,
        "location": [-72.5301, 42.6502],
        "street_ids": ["s12"]
      },
      {
        "index": 1,
        "type": "turn",
        "modifier": "left",
        "text": "Turn left onto Elm St and plow 0.4 mi",
        "name": "Elm St",
        "distance_m": 640.0,
        "plow": true,
        "path_index": 17,
        "location": [-72.5280, 42.6533],
        "street_ids": ["s40", "s41"]
      }
    ]
  },
  "bbox": [-72.56, 42.63, -72.50, 42.67],
  "style_url": null,
  "storm": { "id": 4, "name": "Dec 16 nor'easter", "started_at": "2026-12-16T05:10:00Z" },
  "units": "imperial"
}
```

`404 {"message": "No published route for this truck"}` when the plan has no route for the truck.

**Path and instructions.** `path` is the full route polyline, depot to depot, in driving order.
Each instruction is a maneuver at `path[path_index]` (`location` repeats that coordinate).
Instruction *i* covers the path from its own `path_index` up to the next instruction's
`path_index`. `distance_m` is the length of that stretch and `plow` says whether the blade is
down (plowing, `true`) or up (deadheading, `false`) along it. `street_ids` are the solver street
ids driven in that stretch.

`type` is one of:

| type | meaning |
| --- | --- |
| `depart` | Leave the depot. Always the first instruction. |
| `turn` | Turn at an intersection. `modifier` is `left`, `right`, `slight left`, `slight right`, `sharp left` or `sharp right`. |
| `continue` | Keep going straight onto a street with a different name (`modifier` `straight`). |
| `uturn` | Turn around (`modifier` `uturn`). At a cul-de-sac or dead end the text says so. |
| `blade_down` | Same street, start plowing. |
| `blade_up` | Same street, stop plowing and drive on. |
| `refill` | Stop at a salt shed to reload. `distance_m` covers the drive that follows. |
| `arrive` | Back at the depot. Always last, `distance_m` is `0`. |

Plow routes often drive the same street twice, once in each direction. Clients matching GPS
to `path` must therefore use heading and progress, not just the nearest segment.

`style_url` is the MapLibre style the town configured for basemap tiles (may be `null`, in which
case clients draw only Plowmap layers on a plain background, which works fully offline).

### `GET /api/driver/streets`

All streets of the town as a GeoJSON `FeatureCollection` of `LineString` features, used as the
context layer on the driver's map:

```json
{
  "type": "FeatureCollection",
  "features": [
    {
      "type": "Feature",
      "geometry": { "type": "LineString", "coordinates": [[-72.53, 42.65], [-72.52, 42.65]] },
      "properties": {
        "id": 101,
        "name": "Elm St",
        "route_number": 3,
        "plowed_at": "2026-12-16T06:51:40Z"
      }
    }
  ]
}
```

### `POST /api/driver/positions`

GPS breadcrumbs, sent in batches (at most 500 points). Clients should queue points while
offline and send them in order when the connection returns. Re-sending a batch is harmless.

```json
{
  "points": [
    {
      "lat": 42.65031,
      "lon": -72.53002,
      "ts": "2026-12-16T07:31:02Z",
      "speed_mps": 8.1,
      "heading_deg": 271.0,
      "accuracy_m": 6.0,
      "plow_down": true
    }
  ]
}
```

`ts` may also be a number of milliseconds since the Unix epoch. `speed_mps`, `heading_deg` and
`accuracy_m` are optional. Points with `accuracy_m > 50` are stored but not used for matching.

`200`:

```json
{ "accepted": 12, "plowed": [{ "street_id": 101, "name": "Elm St" }] }
```

`plowed` lists streets this batch completed (a street counts as plowed when the blade was down
along at least 70 % of it).

---

## 2. Public API (residents' map)

No authentication. Responses are cacheable for 15 seconds.

### `GET /api/public/status`

```json
{
  "town": { "name": "Maple Falls", "units": "imperial", "center": [-72.53, 42.65], "zoom": 13.5 },
  "storm": { "id": 4, "name": "Dec 16 nor'easter", "started_at": "2026-12-16T05:10:00Z", "ended_at": null },
  "coverage": { "plowed": 212, "total": 318, "pct": 66.7 },
  "updated_at": "2026-12-16T07:31:30Z"
}
```

### `GET /api/public/streets`

GeoJSON `FeatureCollection` of streets with `id`, `name`, `priority` (1–3), `maintained`
(`false` for roads the town does not plow, such as state highways), `plowed_at`
(last plowing in the current or most recent storm, or `null`) and `passes`.

### `GET /api/public/trucks`

Live truck positions (only when the town enables `PUBLIC_SHOW_TRUCKS`), otherwise
`{"type": "FeatureCollection", "features": []}`.

---

## 3. Admin API

Session cookie (`POST /admin/login` form). Used by the planner UI; documented for scripting.

| Method | Path | Purpose |
| --- | --- | --- |
| `GET` | `/api/admin/network` | Streets, depots, salt sheds, trucks, overlays |
| `PATCH` | `/api/admin/streets` | Bulk edit streets: `{"ids": [..], "patch": {"priority": 1, "tags": ["hill"], ...}}` |
| `POST` | `/api/admin/import` | Import from OpenStreetMap: `{"place": "Sudbury, MA"}` or `{"bbox": [w, s, e, n]}`, or the demo town `{"demo": true}` |
| `POST/PATCH/DELETE` | `/api/admin/trucks[/:id]` | Fleet |
| `POST/PATCH/DELETE` | `/api/admin/depots[/:id]`, `/api/admin/salt-sheds[/:id]` | Facilities |
| `GET/POST` | `/api/admin/plans` | List plans, create a plan by solving |
| `GET/PATCH/DELETE` | `/api/admin/plans/:id` | Read, rename, delete |
| `POST` | `/api/admin/plans/:id/assign` | Move streets to a route: `{"street_ids": [..], "route": 3}` |
| `POST` | `/api/admin/plans/:id/lock` | Lock streets or whole routes: `{"street_ids": [..], "locked": true}` or `{"route": 3, "locked": true}` |
| `POST` | `/api/admin/plans/:id/optimize` | Re-solve keeping locks (`{"mode": "resequence"}` keeps every assignment and only reorders) |
| `POST` | `/api/admin/plans/:id/publish` | Make the plan the one drivers receive |
| `POST` | `/api/admin/storms` | Start a storm (`{"name": "..."}`); `POST /api/admin/storms/:id/end` ends it |
| `GET` | `/api/admin/live` | Storm dashboard feed: storm, coverage, plowed streets and every truck seen in 12 hours |
| `GET/PATCH` | `/api/admin/settings` | Town settings (name, units, basemap, planning defaults) |

---

## 4. Solver API (internal)

### `GET /health`

```json
{ "status": "ok", "version": "1.0.0", "build": "42", "ortools": true, "osm": true }
```

### `POST /v1/solve`

Request (`Problem`):

```json
{
  "streets": [
    {
      "id": "s1", "u": "n1", "v": "n2", "name": "Main St",
      "geometry": [[-72.53, 42.65], [-72.52, 42.65]],
      "length_m": 812.4, "highway": "secondary", "oneway": false, "lanes": 2,
      "passes": null, "priority": 1, "tags": ["hospital"], "required": true,
      "cul_de_sac": false, "speed_kph": 40, "max_truck": null
    }
  ],
  "depots": [{ "id": "d1", "name": "DPW Garage", "lon": -72.531, "lat": 42.649 }],
  "salt_sheds": [{ "id": "sh1", "name": "DPW salt shed", "lon": -72.531, "lat": 42.649 }],
  "trucks": [
    { "id": "t1", "name": "Truck 1", "depot": "d1", "size": "large",
      "salt_capacity_kg": 9000, "plow_speed_kph": 22, "deadhead_speed_kph": 45 }
  ],
  "locks": {
    "streets": { "s1": "t1" },
    "routes": { "t2": [{ "street": "s7", "dir": "forward" }] }
  },
  "options": {
    "time_limit_s": 20, "max_shift_min": 300, "method": "auto",
    "salt_rate_kg_per_lane_km": 120, "refill_min": 8, "uturn_penalty_s": 45,
    "priority_targets_min": { "1": 90, "2": 180 },
    "priority_weights": { "1": 3.0, "2": 1.0, "3": 0.0 },
    "priority_early_weights": { "1": 0.008, "2": 0.003, "3": 0.0 },
    "same_route_both_sides": true,
    "units": "imperial", "seed": 1
  }
}
```

* `passes`: `1` = one pass covers the street (either direction), `2` = one pass per direction.
  `null` derives it: one-way streets and single-lane roads take one pass, others two.
* `max_truck`: the largest truck size allowed on the street (`null` = any).
* `required: false` streets are driven but never plowed (state roads, private ways).
* `locks.streets` pins a street to a truck; the solver may still reorder it within the route.
* `locks.routes` fixes a whole route: the solver keeps that truck's sequence exactly.
* `priority_weights` price each second a street finishes after its priority deadline;
  `priority_early_weights` gently pull priority streets to the front of each route even
  when every deadline is met.

Response (`Solution`):

```json
{
  "routes": [
    {
      "truck": "t1",
      "tasks": [{ "street": "s1", "dir": "forward", "start_min": 4.2, "end_min": 6.4 }],
      "stats": { "duration_min": 182.5, "plow_km": 31.2, "deadhead_km": 6.4,
                 "salt_kg": 4100, "refills": 1, "streets": 48, "priority_late_min": 0 },
      "path": [[-72.53, 42.65]],
      "legs": [{ "kind": "plow", "street": "s1", "name": "Main St", "from": 0, "to": 12 }],
      "instructions": []
    }
  ],
  "unassigned": [{ "street": "s99", "reason": "unreachable from any depot" }],
  "warnings": [],
  "stats": { "makespan_min": 190.1, "total_min": 801.7, "balance": 0.93,
             "method": "ortools+lns", "iterations": 5120, "solve_s": 19.8 }
}
```

`balance` is the mean route duration divided by the longest (1.0 = perfectly balanced).

### `POST /v1/import/osm`

`{"place": "Sudbury, Massachusetts, USA"}`, `{"bbox": [w, s, e, n]}` or
`{"polygon": <GeoJSON Polygon>}`. Returns
`{"streets": [...], "pois": [...], "boundary": <GeoJSON>|null, "center": [lon, lat]}`
with priorities suggested from road class and nearby hospitals, schools and fire stations.

### `GET /v1/demo`

The fictional demo town *Maple Falls*: streets, depots, salt sheds, trucks and map overlays.
