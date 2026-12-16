-- Plowmap schema v1
CREATE EXTENSION IF NOT EXISTS postgis;

-- One row of town-wide settings.
CREATE TABLE settings (
	id boolean PRIMARY KEY DEFAULT true CHECK (id),
	town_name text NOT NULL DEFAULT 'My Town',
	units text NOT NULL DEFAULT 'imperial' CHECK (units IN ('imperial', 'metric')),
	center_lon double precision NOT NULL DEFAULT -72.9012,
	center_lat double precision NOT NULL DEFAULT 44.3017,
	zoom real NOT NULL DEFAULT 13.5,
	basemap_style_url text NOT NULL DEFAULT '',
	data_attribution text NOT NULL DEFAULT '',
	public_show_trucks boolean NOT NULL DEFAULT false,
	max_shift_min real NOT NULL DEFAULT 300 CHECK (max_shift_min > 0),
	time_limit_s real NOT NULL DEFAULT 20 CHECK (time_limit_s > 0),
	salt_rate_kg_per_lane_km real NOT NULL DEFAULT 120 CHECK (salt_rate_kg_per_lane_km >= 0),
	updated_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO settings DEFAULT VALUES;

CREATE TABLE streets (
	id bigserial PRIMARY KEY,
	ext_id text NOT NULL UNIQUE,
	u text NOT NULL,
	v text NOT NULL,
	name text NOT NULL DEFAULT '',
	highway text NOT NULL DEFAULT 'residential',
	geom geometry(LineString, 4326) NOT NULL,
	length_m real NOT NULL CHECK (length_m >= 0),
	oneway boolean NOT NULL DEFAULT false,
	lanes smallint NOT NULL DEFAULT 2 CHECK (lanes BETWEEN 1 AND 12),
	passes smallint CHECK (passes IN (1, 2)),
	priority smallint NOT NULL DEFAULT 3 CHECK (priority BETWEEN 1 AND 3),
	tags text[] NOT NULL DEFAULT '{}',
	required boolean NOT NULL DEFAULT true,
	cul_de_sac boolean NOT NULL DEFAULT false,
	speed_kph real CHECK (speed_kph > 0),
	max_truck text CHECK (max_truck IN ('small', 'medium', 'large')),
	notes text NOT NULL DEFAULT '',
	updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX streets_geom_idx ON streets USING gist (geom);
CREATE INDEX streets_geog_idx ON streets USING gist ((geom::geography));
CREATE INDEX streets_name_idx ON streets (lower(name));

CREATE TABLE depots (
	id bigserial PRIMARY KEY,
	name text NOT NULL,
	geom geometry(Point, 4326) NOT NULL
);

CREATE TABLE salt_sheds (
	id bigserial PRIMARY KEY,
	name text NOT NULL,
	geom geometry(Point, 4326) NOT NULL
);

CREATE TABLE trucks (
	id bigserial PRIMARY KEY,
	name text NOT NULL,
	size text NOT NULL DEFAULT 'large' CHECK (size IN ('small', 'medium', 'large')),
	depot_id bigint REFERENCES depots (id) ON DELETE SET NULL,
	salt_capacity_kg real NOT NULL DEFAULT 8000 CHECK (salt_capacity_kg > 0),
	plow_speed_kph real NOT NULL DEFAULT 22 CHECK (plow_speed_kph > 0),
	deadhead_speed_kph real NOT NULL DEFAULT 45 CHECK (deadhead_speed_kph > 0),
	max_shift_min real CHECK (max_shift_min > 0),
	pin_hash text,
	active boolean NOT NULL DEFAULT true,
	created_at timestamptz NOT NULL DEFAULT now()
);

-- Context shapes drawn under the streets: town line, water, parks, landmarks.
CREATE TABLE overlays (
	id bigserial PRIMARY KEY,
	kind text NOT NULL,
	name text NOT NULL DEFAULT '',
	props jsonb NOT NULL DEFAULT '{}',
	geom geometry(Geometry, 4326) NOT NULL
);

CREATE TABLE plans (
	id bigserial PRIMARY KEY,
	name text NOT NULL,
	status text NOT NULL DEFAULT 'draft' CHECK (status IN ('draft', 'published', 'archived')),
	options jsonb NOT NULL DEFAULT '{}',
	stats jsonb NOT NULL DEFAULT '{}',
	warnings jsonb NOT NULL DEFAULT '[]',
	unassigned jsonb NOT NULL DEFAULT '[]',
	stale boolean NOT NULL DEFAULT false,
	created_at timestamptz NOT NULL DEFAULT now(),
	updated_at timestamptz NOT NULL DEFAULT now(),
	published_at timestamptz
);
CREATE UNIQUE INDEX plans_one_published ON plans ((true)) WHERE status = 'published';

CREATE TABLE plan_routes (
	id bigserial PRIMARY KEY,
	plan_id bigint NOT NULL REFERENCES plans (id) ON DELETE CASCADE,
	number int NOT NULL,
	truck_id bigint REFERENCES trucks (id) ON DELETE SET NULL,
	color text NOT NULL,
	locked boolean NOT NULL DEFAULT false,
	stats jsonb NOT NULL DEFAULT '{}',
	path jsonb NOT NULL DEFAULT '[]',
	legs jsonb NOT NULL DEFAULT '[]',
	instructions jsonb NOT NULL DEFAULT '[]',
	UNIQUE (plan_id, number)
);

CREATE TABLE plan_tasks (
	plan_id bigint NOT NULL REFERENCES plans (id) ON DELETE CASCADE,
	route_id bigint NOT NULL REFERENCES plan_routes (id) ON DELETE CASCADE,
	street_id bigint NOT NULL REFERENCES streets (id) ON DELETE CASCADE,
	dir text NOT NULL CHECK (dir IN ('forward', 'backward')),
	seq int NOT NULL,
	start_min real,
	end_min real,
	PRIMARY KEY (plan_id, street_id, dir)
);
CREATE INDEX plan_tasks_route_idx ON plan_tasks (route_id, seq);

-- Streets the director pinned to their current route in a plan.
CREATE TABLE plan_locks (
	plan_id bigint NOT NULL REFERENCES plans (id) ON DELETE CASCADE,
	street_id bigint NOT NULL REFERENCES streets (id) ON DELETE CASCADE,
	PRIMARY KEY (plan_id, street_id)
);

CREATE TABLE storms (
	id bigserial PRIMARY KEY,
	name text NOT NULL,
	started_at timestamptz NOT NULL DEFAULT now(),
	ended_at timestamptz
);
CREATE UNIQUE INDEX storms_one_active ON storms ((true)) WHERE ended_at IS NULL;

CREATE TABLE admin_sessions (
	token_hash text PRIMARY KEY,
	created_at timestamptz NOT NULL DEFAULT now(),
	expires_at timestamptz NOT NULL
);

CREATE TABLE driver_sessions (
	token_hash text PRIMARY KEY,
	truck_id bigint NOT NULL REFERENCES trucks (id) ON DELETE CASCADE,
	created_at timestamptz NOT NULL DEFAULT now(),
	expires_at timestamptz NOT NULL
);

CREATE TABLE gps_points (
	id bigserial PRIMARY KEY,
	truck_id bigint NOT NULL REFERENCES trucks (id) ON DELETE CASCADE,
	storm_id bigint REFERENCES storms (id) ON DELETE SET NULL,
	ts timestamptz NOT NULL,
	geom geometry(Point, 4326) NOT NULL,
	speed_mps real,
	heading_deg real,
	accuracy_m real,
	plow_down boolean NOT NULL DEFAULT false,
	received_at timestamptz NOT NULL DEFAULT now(),
	UNIQUE (truck_id, ts)
);
CREATE INDEX gps_points_truck_ts_idx ON gps_points (truck_id, ts DESC);

-- Blade-down coverage of a street during a storm, as a 10-bin bitmask along its length.
CREATE TABLE street_coverage (
	storm_id bigint NOT NULL REFERENCES storms (id) ON DELETE CASCADE,
	street_id bigint NOT NULL REFERENCES streets (id) ON DELETE CASCADE,
	bins integer NOT NULL DEFAULT 0,
	updated_at timestamptz NOT NULL DEFAULT now(),
	PRIMARY KEY (storm_id, street_id)
);

CREATE TABLE street_passes (
	id bigserial PRIMARY KEY,
	storm_id bigint NOT NULL REFERENCES storms (id) ON DELETE CASCADE,
	street_id bigint NOT NULL REFERENCES streets (id) ON DELETE CASCADE,
	truck_id bigint REFERENCES trucks (id) ON DELETE SET NULL,
	passed_at timestamptz NOT NULL
);
CREATE INDEX street_passes_storm_street_idx ON street_passes (storm_id, street_id, passed_at DESC);
