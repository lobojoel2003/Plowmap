import type { Coverage, FeatureCollection, PublicStatus, Storm } from '#lib/types.js';
import { db, type Sql } from './db';
import { fail } from './http';
import {
	coverageFromTrack,
	isPlowed,
	matchTrack,
	MAX_GAP_S,
	type Candidate,
	type GpsPoint
} from './matching';
import { getSettings } from './network';

// ----------------------------------------------------------------------------- storms -----

export async function activeStorm(sql: Sql = db()): Promise<Storm | null> {
	const [row] = await sql<Storm[]>`SELECT * FROM storms WHERE ended_at IS NULL`;
	return row ?? null;
}

/** The storm the public map describes: the one in progress, else the most recent. */
export async function referenceStorm(sql: Sql = db()): Promise<Storm | null> {
	const [row] = await sql<Storm[]>`
		SELECT * FROM storms ORDER BY (ended_at IS NULL) DESC, started_at DESC LIMIT 1`;
	return row ?? null;
}

export async function listStorms(sql: Sql = db()): Promise<Storm[]> {
	return sql<Storm[]>`SELECT * FROM storms ORDER BY started_at DESC LIMIT 50`;
}

function defaultStormName(at: Date): string {
	return `Storm of ${at.toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric' })}`;
}

export async function startStorm(name: string | undefined, at = new Date(), sql: Sql = db()) {
	const current = await activeStorm(sql);
	if (current) fail(409, `${current.name} is still in progress. End it first.`);
	const [row] = await sql<Storm[]>`
		INSERT INTO storms (name, started_at) VALUES (${name || defaultStormName(at)}, ${at})
		ON CONFLICT DO NOTHING RETURNING *`;
	if (!row) fail(409, 'A storm is already in progress.');
	return row;
}

export async function endStorm(id: number, sql: Sql = db()): Promise<Storm> {
	const [row] = await sql<Storm[]>`
		UPDATE storms SET ended_at = now() WHERE id = ${id} AND ended_at IS NULL RETURNING *`;
	if (!row) fail(404, 'No such storm in progress');
	return row;
}

async function stormForPlowing(at: Date, sql: Sql): Promise<Storm> {
	const current = await activeStorm(sql);
	if (current) return current;
	const [row] = await sql<Storm[]>`
		INSERT INTO storms (name, started_at) VALUES (${defaultStormName(at)}, ${at})
		ON CONFLICT DO NOTHING RETURNING *`;
	return row ?? ((await activeStorm(sql)) as Storm);
}

// --------------------------------------------------------------------------- positions ----

async function candidatesFor(points: GpsPoint[], sql: Sql): Promise<Map<number, Candidate[]>> {
	const rows = await sql<
		{
			i: number;
			street_id: number;
			oneway: boolean;
			length_m: number;
			frac: number;
			dist: number;
			bearing: number | null;
			sx: number;
			sy: number;
			ex: number;
			ey: number;
		}[]
	>`
		WITH p AS (
			SELECT (u.i - 1)::int AS i, ST_SetSRID(ST_MakePoint(u.lon, u.lat), 4326) AS pt
			FROM unnest(${points.map((p) => p.lon)}::float8[], ${points.map((p) => p.lat)}::float8[])
				WITH ORDINALITY AS u(lon, lat, i)
		)
		SELECT p.i, s.id AS street_id, s.oneway, s.length_m, s.frac, s.dist,
			degrees(ST_Azimuth(
				ST_LineInterpolatePoint(s.geom, greatest(0, s.frac - 0.02)),
				ST_LineInterpolatePoint(s.geom, least(1, s.frac + 0.02))
			)) AS bearing,
			ST_X(ST_StartPoint(s.geom)) AS sx, ST_Y(ST_StartPoint(s.geom)) AS sy,
			ST_X(ST_EndPoint(s.geom)) AS ex, ST_Y(ST_EndPoint(s.geom)) AS ey
		FROM p CROSS JOIN LATERAL (
			SELECT st.id, st.oneway, st.length_m, st.geom,
				ST_LineLocatePoint(st.geom, p.pt) AS frac,
				ST_Distance(st.geom::geography, p.pt::geography) AS dist
			FROM streets st
			WHERE ST_DWithin(st.geom::geography, p.pt::geography, 25)
			ORDER BY st.geom <-> p.pt
			LIMIT 4
		) s`;
	const map = new Map<number, Candidate[]>();
	for (const r of rows) {
		const list = map.get(r.i) ?? [];
		list.push({
			street_id: r.street_id,
			frac: r.frac,
			dist: r.dist,
			bearing: r.bearing,
			oneway: r.oneway,
			length_m: r.length_m,
			start: [r.sx, r.sy],
			end: [r.ex, r.ey]
		});
		map.set(r.i, list);
	}
	return map;
}

export interface IngestResult {
	accepted: number;
	plowed: { street_id: number; name: string }[];
}

export async function ingestPositions(
	truckId: number,
	points: GpsPoint[],
	sql: Sql = db()
): Promise<IngestResult> {
	if (!points.length) return { accepted: 0, plowed: [] };
	const sorted = [...points].sort((a, b) => a.ts.getTime() - b.ts.getTime());
	const plowing = sorted.some((p) => p.plow_down);
	const storm = plowing ? await stormForPlowing(sorted[0].ts, sql) : await activeStorm(sql);
	const stormId = storm?.id ?? null;

	const inserted = await sql<{ ts: Date }[]>`
		INSERT INTO gps_points (truck_id, storm_id, ts, geom, speed_mps, heading_deg, accuracy_m, plow_down)
		SELECT ${truckId}, ${stormId}, u.ts, ST_SetSRID(ST_MakePoint(u.lon, u.lat), 4326),
			u.speed, u.heading, u.accuracy, u.plow
		FROM unnest(
			${sorted.map((p) => p.ts.toISOString())}::timestamptz[],
			${sorted.map((p) => p.lon)}::float8[],
			${sorted.map((p) => p.lat)}::float8[],
			${sorted.map((p) => p.speed_mps ?? null)}::real[],
			${sorted.map((p) => p.heading_deg ?? null)}::real[],
			${sorted.map((p) => p.accuracy_m ?? null)}::real[],
			${sorted.map((p) => p.plow_down)}::boolean[]
		) AS u(ts, lon, lat, speed, heading, accuracy, plow)
		ON CONFLICT (truck_id, ts) DO NOTHING
		RETURNING ts`;
	const fresh = new Set(inserted.map((r) => new Date(r.ts).getTime()));
	const track = sorted.filter((p) => fresh.has(p.ts.getTime()));
	if (!stormId || !track.some((p) => p.plow_down)) return { accepted: inserted.length, plowed: [] };

	// Continue from the fix just before this batch, so batch boundaries leave no gaps.
	const [before] = await sql<
		{
			lon: number;
			lat: number;
			ts: Date;
			speed_mps: number | null;
			heading_deg: number | null;
			accuracy_m: number | null;
			plow_down: boolean;
		}[]
	>`
		SELECT ST_X(geom) AS lon, ST_Y(geom) AS lat, ts, speed_mps, heading_deg, accuracy_m, plow_down
		FROM gps_points
		WHERE truck_id = ${truckId} AND ts < ${track[0].ts}
			AND ts > ${new Date(track[0].ts.getTime() - MAX_GAP_S * 1000)}
		ORDER BY ts DESC LIMIT 1`;
	const full: GpsPoint[] = before ? [{ ...before, ts: new Date(before.ts) }, ...track] : track;
	const candidates = await candidatesFor(full, sql);
	const coverage = coverageFromTrack(matchTrack(full, candidates));
	if (!coverage.size) return { accepted: inserted.length, plowed: [] };

	const ids = [...coverage.keys()];
	const updated = await sql<{ street_id: number; bins: number; length_m: number; name: string }[]>`
		INSERT INTO street_coverage (storm_id, street_id, bins)
		SELECT ${stormId}, u.street_id, u.bins
		FROM unnest(${ids}::bigint[], ${ids.map((id) => coverage.get(id)!.bins)}::int[]) AS u(street_id, bins)
		ON CONFLICT (storm_id, street_id) DO UPDATE
			SET bins = street_coverage.bins | EXCLUDED.bins, updated_at = now()
		RETURNING street_id, bins,
			(SELECT length_m FROM streets WHERE id = street_coverage.street_id) AS length_m,
			(SELECT name FROM streets WHERE id = street_coverage.street_id) AS name`;
	const done = updated.filter((u) => isPlowed(u.bins, u.length_m));
	if (done.length) {
		const doneIds = done.map((d) => d.street_id);
		await sql`
			INSERT INTO street_passes (storm_id, street_id, truck_id, passed_at)
			SELECT ${stormId}, u.street_id, ${truckId}, u.ts
			FROM unnest(${doneIds}::bigint[], ${doneIds.map((id) => coverage.get(id)!.lastTs.toISOString())}::timestamptz[])
				AS u(street_id, ts)`;
		await sql`
			UPDATE street_coverage SET bins = 0
			WHERE storm_id = ${stormId} AND street_id = ANY(${doneIds}::bigint[])`;
	}
	return {
		accepted: inserted.length,
		plowed: done.map((d) => ({ street_id: d.street_id, name: d.name }))
	};
}

// ------------------------------------------------------------------------------ public -----

export async function coverage(stormId: number | null, sql: Sql = db()): Promise<Coverage> {
	const [row] = await sql<{ plowed: number; total: number }[]>`
		SELECT
			count(*) FILTER (WHERE EXISTS (
				SELECT 1 FROM street_passes p WHERE p.street_id = s.id AND p.storm_id = ${stormId}
			))::int AS plowed,
			count(*)::int AS total
		FROM streets s WHERE s.required`;
	const pct = row.total ? Math.round((row.plowed / row.total) * 1000) / 10 : 0;
	return { plowed: row.plowed, total: row.total, pct };
}

export async function publicStatus(sql: Sql = db()): Promise<PublicStatus> {
	const settings = await getSettings(sql);
	const storm = await referenceStorm(sql);
	return {
		town: {
			name: settings.townName,
			units: settings.units,
			center: settings.center,
			zoom: settings.zoom,
			basemap: settings.basemapStyleUrl,
			attribution: settings.dataAttribution
		},
		storm,
		coverage: await coverage(storm?.id ?? null, sql),
		updated_at: new Date().toISOString()
	};
}

export async function publicStreets(sql: Sql = db()): Promise<FeatureCollection> {
	const storm = await referenceStorm(sql);
	const [row] = await sql<{ fc: FeatureCollection }[]>`
		SELECT json_build_object(
			'type', 'FeatureCollection',
			'features', coalesce(json_agg(json_build_object(
				'type', 'Feature',
				'id', s.id,
				'geometry', ST_AsGeoJSON(s.geom, 6)::json,
				'properties', json_build_object(
					'id', s.id, 'name', s.name, 'priority', s.priority, 'tags', s.tags,
					'maintained', s.required, 'plowed_at', lp.passed_at, 'passes', coalesce(lp.passes, 0)
				)
			) ORDER BY s.id), '[]'::json)
		) AS fc
		FROM streets s
		LEFT JOIN LATERAL (
			SELECT max(p.passed_at) AS passed_at, count(*)::int AS passes
			FROM street_passes p WHERE p.street_id = s.id AND p.storm_id = ${storm?.id ?? null}
		) lp ON true`;
	return row.fc;
}

export async function liveTrucks(maxAgeMin = 20, sql: Sql = db()): Promise<FeatureCollection> {
	const [row] = await sql<{ fc: FeatureCollection }[]>`
		SELECT json_build_object(
			'type', 'FeatureCollection',
			'features', coalesce(json_agg(json_build_object(
				'type', 'Feature',
				'id', t.id,
				'geometry', ST_AsGeoJSON(g.geom, 6)::json,
				'properties', json_build_object(
					'id', t.id, 'name', t.name, 'ts', g.ts, 'heading', g.heading_deg,
					'speed_mps', g.speed_mps, 'plow_down', g.plow_down
				)
			)), '[]'::json)
		) AS fc
		FROM trucks t
		JOIN LATERAL (
			SELECT geom, ts, heading_deg, speed_mps, plow_down FROM gps_points
			WHERE truck_id = t.id ORDER BY ts DESC LIMIT 1
		) g ON g.ts > now() - make_interval(mins => ${maxAgeMin})`;
	return row.fc;
}
