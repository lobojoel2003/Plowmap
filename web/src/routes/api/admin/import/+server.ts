import { json } from '@sveltejs/kit';
import { api, fail, readJson } from '#lib/server/http.js';
import { replaceNetwork, updateSettings, type ImportedNetwork } from '#lib/server/network.js';
import { solver } from '#lib/server/solver.js';
import type { FeatureCollection, LonLat } from '#lib/types.js';
import { bool, num, obj, str } from '#lib/server/validate.js';
import type { Geometry } from 'geojson';
import type { RequestHandler } from './$types';

/** Demo trucks get easy PINs so anyone can try the driver app. */
const DEMO_PINS = ['1111', '2222', '3333', '4444', '5555', '6666'];

interface DemoPayload {
	name: string;
	center: LonLat;
	zoom: number;
	units: 'imperial' | 'metric';
	streets: ImportedNetwork['streets'];
	depots: { name: string; lon: number; lat: number }[];
	salt_sheds: { name: string; lon: number; lat: number }[];
	trucks: NonNullable<ImportedNetwork['trucks']>;
	overlays: FeatureCollection;
}

interface OsmPayload {
	streets: ImportedNetwork['streets'];
	boundary: Geometry | null;
	center: LonLat;
}

export const POST: RequestHandler = api(async ({ request }) => {
	const body = obj(await readJson(request));
	if (bool(body.demo, 'demo', { optional: true })) {
		const demo = await solver<DemoPayload>('/v1/demo');
		const result = await replaceNetwork({
			streets: demo.streets,
			depots: demo.depots,
			salt_sheds: demo.salt_sheds,
			trucks: demo.trucks.map((t, i) => ({ ...t, pin: DEMO_PINS[i % DEMO_PINS.length] })),
			overlays: demo.overlays,
			settings: {
				townName: demo.name,
				center: demo.center,
				zoom: demo.zoom,
				units: demo.units,
				basemapStyleUrl: '',
				dataAttribution: ''
			}
		});
		return json({
			...result,
			message: `Loaded ${demo.name}: ${result.streets} streets and ${demo.trucks.length} trucks.`,
			pins: demo.trucks.map((t, i) => ({ truck: t.name, pin: DEMO_PINS[i % DEMO_PINS.length] }))
		});
	}

	const place = str(body.place, 'place', { optional: true, max: 200 });
	let bbox: number[] | undefined;
	if (body.bbox !== undefined) {
		if (!Array.isArray(body.bbox) || body.bbox.length !== 4)
			fail(400, 'bbox must be [west, south, east, north]');
		bbox = body.bbox.map((v, i) => num(v, `bbox[${i}]`) as number);
		const [w, s, e, n] = bbox;
		if (e - w > 0.6 || n - s > 0.6)
			fail(400, 'That area is too large for a town; zoom in and try again.');
	}
	if (!place && !bbox) fail(400, 'Give a place name or an area');
	const osm = await solver<OsmPayload>('/v1/import/osm', { place, bbox }, 300_000);
	const overlays: FeatureCollection = {
		type: 'FeatureCollection',
		features: osm.boundary
			? [
					{
						type: 'Feature',
						geometry: osm.boundary,
						properties: { kind: 'boundary', name: place ?? 'Town' }
					}
				]
			: []
	};
	const result = await replaceNetwork({ streets: osm.streets, overlays });
	await updateSettings({
		center: osm.center,
		zoom: 13.5,
		dataAttribution: '© OpenStreetMap contributors',
		...(place ? { townName: place.split(',')[0] } : {})
	});
	return json({ ...result, message: `Imported ${result.streets} streets from OpenStreetMap.` });
});
