import type { Facility, FeatureCollection, Settings, StreetProps, Truck } from '#lib/types.js';
import { hashPin } from './auth';
import { db, type Sql } from './db';
import { fail } from './http';

// --------------------------------------------------------------------------- settings ------

interface SettingsRow {
	town_name: string;
	units: 'imperial' | 'metric';
	center_lon: number;
	center_lat: number;
	zoom: number;
	basemap_style_url: string;
	data_attribution: string;
	public_show_trucks: boolean;
	max_shift_min: number;
	time_limit_s: number;
	salt_rate_kg_per_lane_km: number;
}

export async function getSettings(sql: Sql = db()): Promise<Settings> {
	const [row] = await sql<SettingsRow[]>`SELECT * FROM settings WHERE id`;
	return {
		townName: row.town_name,
		units: row.units,
		center: [row.center_lon, row.center_lat],
		zoom: row.zoom,
		basemapStyleUrl: row.basemap_style_url,
		dataAttribution: row.data_attribution,
		publicShowTrucks: row.public_show_trucks,
		maxShiftMin: row.max_shift_min,
		timeLimitS: row.time_limit_s,
		saltRateKgPerLaneKm: row.salt_rate_kg_per_lane_km
	};
}

export async function updateSettings(patch: Partial<Settings>, sql: Sql = db()): Promise<Settings> {
	const cur = await getSettings(sql);
	const next = { ...cur, ...patch };
	await sql`
		UPDATE settings SET
			town_name = ${next.townName},
			units = ${next.units},
			center_lon = ${next.center[0]},
			center_lat = ${next.center[1]},
			zoom = ${next.zoom},
			basemap_style_url = ${next.basemapStyleUrl},
			data_attribution = ${next.dataAttribution},
			public_show_trucks = ${next.publicShowTrucks},
			max_shift_min = ${next.maxShiftMin},
			time_limit_s = ${next.timeLimitS},
			salt_rate_kg_per_lane_km = ${next.saltRateKgPerLaneKm},
			updated_at = now()
		WHERE id`;
	return next;
}

// ---------------------------------------------------------------------------- streets ------

export const STREET_COLUMNS = `id, name, highway, priority, tags, required, oneway, cul_de_sac,
	lanes, passes, max_truck, speed_kph, round(length_m::numeric, 1)::float8 AS length_m, notes`;

export async function streetsGeoJSON(sql: Sql = db()): Promise<FeatureCollection> {
	const [row] = await sql<{ fc: FeatureCollection }[]>`
		SELECT json_build_object(
			'type', 'FeatureCollection',
			'features', coalesce(json_agg(json_build_object(
				'type', 'Feature',
				'id', s.id,
				'geometry', ST_AsGeoJSON(s.geom, 6)::json,
				'properties', json_build_object(
					'id', s.id, 'name', s.name, 'highway', s.highway, 'priority', s.priority,
					'tags', s.tags, 'required', s.required, 'oneway', s.oneway,
					'cul_de_sac', s.cul_de_sac, 'lanes', s.lanes, 'passes', s.passes,
					'max_truck', s.max_truck, 'speed_kph', s.speed_kph,
					'length_m', round(s.length_m::numeric, 1), 'notes', s.notes
				)
			) ORDER BY s.id), '[]'::json)
		) AS fc
		FROM streets s`;
	return row.fc;
}

export async function streetCount(sql: Sql = db()): Promise<number> {
	const [row] = await sql<{ n: number }[]>`SELECT count(*)::int AS n FROM streets`;
	return row.n;
}

export interface StreetPatch {
	name?: string;
	priority?: 1 | 2 | 3;
	tags?: string[];
	addTags?: string[];
	removeTags?: string[];
	required?: boolean;
	oneway?: boolean;
	cul_de_sac?: boolean;
	lanes?: number;
	passes?: 1 | 2 | null;
	max_truck?: 'small' | 'medium' | 'large' | null;
	notes?: string;
}

export async function patchStreets(
	ids: number[],
	p: StreetPatch,
	sql: Sql = db()
): Promise<number> {
	if (!ids.length) return 0;
	const has = (k: keyof StreetPatch) => Object.prototype.hasOwnProperty.call(p, k);
	const rows = await sql`
		UPDATE streets SET
			name = CASE WHEN ${has('name')} THEN ${p.name ?? ''} ELSE name END,
			priority = CASE WHEN ${has('priority')} THEN ${p.priority ?? 3}::smallint ELSE priority END,
			tags = (
				SELECT coalesce(array_agg(DISTINCT t ORDER BY t), '{}')
				FROM unnest(
					CASE WHEN ${has('tags')} THEN ${p.tags ?? []}::text[] ELSE tags END
					|| ${p.addTags ?? []}::text[]
				) AS t
				WHERE t <> ALL (${p.removeTags ?? []}::text[])
			),
			required = CASE WHEN ${has('required')} THEN ${p.required ?? true} ELSE required END,
			oneway = CASE WHEN ${has('oneway')} THEN ${p.oneway ?? false} ELSE oneway END,
			cul_de_sac = CASE WHEN ${has('cul_de_sac')} THEN ${p.cul_de_sac ?? false} ELSE cul_de_sac END,
			lanes = CASE WHEN ${has('lanes')} THEN ${p.lanes ?? 2}::smallint ELSE lanes END,
			passes = CASE WHEN ${has('passes')} THEN ${p.passes ?? null}::smallint ELSE passes END,
			max_truck = CASE WHEN ${has('max_truck')} THEN ${p.max_truck ?? null}::text ELSE max_truck END,
			notes = CASE WHEN ${has('notes')} THEN ${p.notes ?? ''} ELSE notes END,
			updated_at = now()
		WHERE id = ANY(${ids}::bigint[])
		RETURNING id`;
	if (rows.length) {
		await sql`UPDATE plans SET stale = true, updated_at = now() WHERE status <> 'archived'`;
	}
	return rows.length;
}

// ----------------------------------------------------------------------- fleet & places ----

export async function listTrucks(sql: Sql = db()): Promise<Truck[]> {
	return sql<Truck[]>`
		SELECT id, name, size, depot_id, salt_capacity_kg, plow_speed_kph, deadhead_speed_kph,
			max_shift_min, active, pin_hash IS NOT NULL AS has_pin
		FROM trucks ORDER BY id`;
}

export async function listDepots(sql: Sql = db()): Promise<Facility[]> {
	return sql<Facility[]>`
		SELECT id, name, ST_X(geom) AS lon, ST_Y(geom) AS lat FROM depots ORDER BY id`;
}

export async function listSaltSheds(sql: Sql = db()): Promise<Facility[]> {
	return sql<Facility[]>`
		SELECT id, name, ST_X(geom) AS lon, ST_Y(geom) AS lat FROM salt_sheds ORDER BY id`;
}

export async function overlaysGeoJSON(sql: Sql = db()): Promise<FeatureCollection> {
	const [row] = await sql<{ fc: FeatureCollection }[]>`
		SELECT json_build_object(
			'type', 'FeatureCollection',
			'features', coalesce(json_agg(json_build_object(
				'type', 'Feature',
				'id', o.id,
				'geometry', ST_AsGeoJSON(o.geom, 6)::json,
				'properties', o.props || jsonb_build_object('kind', o.kind, 'name', o.name)
			) ORDER BY o.id), '[]'::json)
		) AS fc
		FROM overlays o`;
	return row.fc;
}

export interface TruckInput {
	name: string;
	size: 'small' | 'medium' | 'large';
	depot_id: number | null;
	salt_capacity_kg: number;
	plow_speed_kph: number;
	deadhead_speed_kph: number;
	max_shift_min: number | null;
	active: boolean;
	pin?: string | null;
}

export async function saveTruck(
	id: number | null,
	t: TruckInput,
	sql: Sql = db()
): Promise<number> {
	const pinHash = t.pin ? hashPin(t.pin) : null;
	if (id === null) {
		const [row] = await sql<{ id: number }[]>`
			INSERT INTO trucks (name, size, depot_id, salt_capacity_kg, plow_speed_kph,
				deadhead_speed_kph, max_shift_min, active, pin_hash)
			VALUES (${t.name}, ${t.size}, ${t.depot_id}, ${t.salt_capacity_kg}, ${t.plow_speed_kph},
				${t.deadhead_speed_kph}, ${t.max_shift_min}, ${t.active}, ${pinHash})
			RETURNING id`;
		return row.id;
	}
	const rows = await sql`
		UPDATE trucks SET
			name = ${t.name}, size = ${t.size}, depot_id = ${t.depot_id},
			salt_capacity_kg = ${t.salt_capacity_kg}, plow_speed_kph = ${t.plow_speed_kph},
			deadhead_speed_kph = ${t.deadhead_speed_kph}, max_shift_min = ${t.max_shift_min},
			active = ${t.active},
			pin_hash = CASE WHEN ${pinHash !== null} THEN ${pinHash} ELSE pin_hash END
		WHERE id = ${id} RETURNING id`;
	if (!rows.length) fail(404, 'Truck not found');
	return id;
}

export async function deleteTruck(id: number, sql: Sql = db()): Promise<void> {
	await sql`DELETE FROM trucks WHERE id = ${id}`;
}

type Place = 'depots' | 'salt_sheds';

export async function savePlace(
	table: Place,
	id: number | null,
	name: string,
	lon: number,
	lat: number,
	sql: Sql = db()
): Promise<number> {
	const geom = sql`ST_SetSRID(ST_MakePoint(${lon}, ${lat}), 4326)`;
	if (id === null) {
		const [row] = await sql<{ id: number }[]>`
			INSERT INTO ${sql(table)} (name, geom) VALUES (${name}, ${geom}) RETURNING id`;
		return row.id;
	}
	const rows = await sql`
		UPDATE ${sql(table)} SET name = ${name}, geom = ${geom} WHERE id = ${id} RETURNING id`;
	if (!rows.length) fail(404, 'Not found');
	return id;
}

export async function deletePlace(table: Place, id: number, sql: Sql = db()): Promise<void> {
	await sql`DELETE FROM ${sql(table)} WHERE id = ${id}`;
}

// --------------------------------------------------------------------------- import --------

export interface ImportedStreet {
	id: string;
	u: string;
	v: string;
	name?: string;
	geometry: [number, number][];
	length_m?: number | null;
	highway?: string;
	oneway?: boolean;
	lanes?: number;
	passes?: 1 | 2 | null;
	priority?: number;
	tags?: string[];
	required?: boolean;
	cul_de_sac?: boolean;
	speed_kph?: number | null;
	max_truck?: 'small' | 'medium' | 'large' | null;
}

export interface ImportedNetwork {
	streets: ImportedStreet[];
	depots?: { name: string; lon: number; lat: number }[];
	salt_sheds?: { name: string; lon: number; lat: number }[];
	trucks?: {
		name: string;
		size: 'small' | 'medium' | 'large';
		salt_capacity_kg: number;
		plow_speed_kph: number;
		deadhead_speed_kph: number;
		pin?: string;
	}[];
	overlays?: FeatureCollection;
	settings?: Partial<Settings>;
}

/**
 * Replace the town's street network (and, when given, facilities, fleet and overlays).
 * Plans and storm history refer to the old streets, so they are removed too.
 */
export async function replaceNetwork(
	data: ImportedNetwork,
	sql: Sql = db()
): Promise<{ streets: number }> {
	if (!data.streets.length) fail(422, 'The import contains no streets');
	return sql.begin(async (tx) => {
		await tx`DELETE FROM plans`;
		await tx`DELETE FROM street_passes`;
		await tx`DELETE FROM street_coverage`;
		await tx`DELETE FROM streets`;
		await tx`DELETE FROM overlays`;
		const rows = data.streets.map((s) => ({
			ext_id: s.id,
			u: s.u,
			v: s.v,
			name: s.name ?? '',
			highway: s.highway ?? 'residential',
			geom: { type: 'LineString', coordinates: s.geometry },
			length_m: s.length_m ?? null,
			oneway: s.oneway ?? false,
			lanes: Math.min(12, Math.max(1, Math.round(s.lanes ?? 2))),
			passes: s.passes ?? null,
			priority: Math.min(3, Math.max(1, Math.round(s.priority ?? 3))),
			tags: s.tags ?? [],
			required: s.required ?? true,
			cul_de_sac: s.cul_de_sac ?? false,
			speed_kph: s.speed_kph ?? null,
			max_truck: s.max_truck ?? null
		}));
		await tx`
			INSERT INTO streets (ext_id, u, v, name, highway, geom, length_m, oneway, lanes, passes,
				priority, tags, required, cul_de_sac, speed_kph, max_truck)
			SELECT x.ext_id, x.u, x.v, x.name, x.highway,
				ST_SetSRID(ST_GeomFromGeoJSON(x.geom), 4326),
				coalesce(x.length_m, ST_Length(ST_SetSRID(ST_GeomFromGeoJSON(x.geom), 4326)::geography)),
				x.oneway, x.lanes, x.passes, x.priority,
				ARRAY(SELECT jsonb_array_elements_text(x.tags)),
				x.required, x.cul_de_sac, x.speed_kph, x.max_truck
			FROM jsonb_to_recordset(${tx.json(rows)}::jsonb) AS x(
				ext_id text, u text, v text, name text, highway text, geom jsonb, length_m real,
				oneway boolean, lanes smallint, passes smallint, priority smallint, tags jsonb,
				required boolean, cul_de_sac boolean, speed_kph real, max_truck text)`;

		if (data.overlays?.features.length) {
			const ov = data.overlays.features.map((f) => {
				const { kind, name, ...props } = f.properties;
				return {
					kind: typeof kind === 'string' ? kind : 'other',
					name: typeof name === 'string' ? name : '',
					props,
					geom: f.geometry
				};
			});
			await tx`
				INSERT INTO overlays (kind, name, props, geom)
				SELECT x.kind, x.name, x.props, ST_SetSRID(ST_GeomFromGeoJSON(x.geom), 4326)
				FROM jsonb_to_recordset(${tx.json(ov)}::jsonb)
					AS x(kind text, name text, props jsonb, geom jsonb)`;
		}

		if (data.depots) {
			await tx`DELETE FROM trucks`;
			await tx`DELETE FROM depots`;
			await tx`DELETE FROM salt_sheds`;
			const depotIds: number[] = [];
			for (const d of data.depots) {
				const [row] = await tx<{ id: number }[]>`
					INSERT INTO depots (name, geom)
					VALUES (${d.name}, ST_SetSRID(ST_MakePoint(${d.lon}, ${d.lat}), 4326)) RETURNING id`;
				depotIds.push(row.id);
			}
			for (const s of data.salt_sheds ?? []) {
				await tx`
					INSERT INTO salt_sheds (name, geom)
					VALUES (${s.name}, ST_SetSRID(ST_MakePoint(${s.lon}, ${s.lat}), 4326))`;
			}
			for (const t of data.trucks ?? []) {
				await tx`
					INSERT INTO trucks (name, size, depot_id, salt_capacity_kg, plow_speed_kph,
						deadhead_speed_kph, pin_hash)
					VALUES (${t.name}, ${t.size}, ${depotIds[0] ?? null}, ${t.salt_capacity_kg},
						${t.plow_speed_kph}, ${t.deadhead_speed_kph}, ${t.pin ? hashPin(t.pin) : null})`;
			}
		}
		if (data.settings) await updateSettings(data.settings, tx as unknown as Sql);
		const [{ n }] = await tx<{ n: number }[]>`SELECT count(*)::int AS n FROM streets`;
		return { streets: n };
	});
}

// --------------------------------------------------------------------- solver problem ------

export interface ProblemLocks {
	streets?: Record<string, string>;
	routes?: Record<string, { street: string; dir: 'forward' | 'backward' }[]>;
}

/** Build the solver's Problem JSON from the database. Ids are prefixed by kind. */
export async function buildProblem(
	locks: ProblemLocks,
	options: Record<string, unknown>,
	sql: Sql = db()
) {
	const settings = await getSettings(sql);
	const streets = await sql<
		(Omit<StreetProps, 'id'> & { id: number; u: string; v: string; geometry: [number, number][] })[]
	>`
		SELECT id, u, v, name, highway, oneway, lanes, passes, priority, tags, required, cul_de_sac,
			speed_kph, max_truck, length_m,
			(ST_AsGeoJSON(geom, 7)::json -> 'coordinates') AS geometry
		FROM streets ORDER BY id`;
	if (!streets.length) fail(422, 'Import your streets first (Settings → Import).');
	const depots = await listDepots(sql);
	if (!depots.length) fail(422, 'Add a depot first (Fleet → Depots).');
	const sheds = await listSaltSheds(sql);
	const trucks = (await listTrucks(sql)).filter((t) => t.active);
	if (!trucks.length) fail(422, 'Add at least one active truck (Fleet).');
	const depotIds = new Set(depots.map((d) => d.id));
	return {
		streets: streets.map((s) => ({
			id: String(s.id),
			u: s.u,
			v: s.v,
			name: s.name,
			geometry: s.geometry,
			length_m: s.length_m,
			highway: s.highway,
			oneway: s.oneway,
			lanes: s.lanes,
			passes: s.passes,
			priority: s.priority,
			tags: s.tags,
			required: s.required,
			cul_de_sac: s.cul_de_sac,
			speed_kph: s.speed_kph,
			max_truck: s.max_truck
		})),
		depots: depots.map((d) => ({ id: `d${d.id}`, name: d.name, lon: d.lon, lat: d.lat })),
		salt_sheds: sheds.map((s) => ({ id: `s${s.id}`, name: s.name, lon: s.lon, lat: s.lat })),
		trucks: trucks.map((t) => ({
			id: `t${t.id}`,
			name: t.name,
			depot: `d${t.depot_id !== null && depotIds.has(t.depot_id) ? t.depot_id : depots[0].id}`,
			size: t.size,
			salt_capacity_kg: t.salt_capacity_kg,
			plow_speed_kph: t.plow_speed_kph,
			deadhead_speed_kph: t.deadhead_speed_kph,
			max_shift_min: t.max_shift_min
		})),
		locks: { streets: locks.streets ?? {}, routes: locks.routes ?? {} },
		options: {
			time_limit_s: settings.timeLimitS,
			max_shift_min: settings.maxShiftMin,
			salt_rate_kg_per_lane_km: settings.saltRateKgPerLaneKm,
			units: settings.units,
			...options
		}
	};
}
