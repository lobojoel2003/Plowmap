import { json } from '@sveltejs/kit';
import { driverFromRequest } from '#lib/server/auth.js';
import { api, fail, readJson } from '#lib/server/http.js';
import type { GpsPoint } from '#lib/server/matching.js';
import { ingestPositions } from '#lib/server/tracking.js';
import { bool, num, obj, ValidationError } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

const MAX_POINTS = 500;

function parseTs(v: unknown, i: number): Date {
	const d = typeof v === 'number' ? new Date(v) : typeof v === 'string' ? new Date(v) : null;
	if (!d || Number.isNaN(d.getTime())) throw new ValidationError(`points[${i}].ts is not a time`);
	if (d.getTime() > Date.now() + 5 * 60_000) {
		throw new ValidationError(`points[${i}].ts is in the future`);
	}
	return d;
}

export const POST: RequestHandler = api(async ({ request }) => {
	const truck = await driverFromRequest(request);
	if (!truck) fail(401, 'Sign in again');
	const body = obj(await readJson(request, 2_000_000));
	if (!Array.isArray(body.points)) throw new ValidationError('points must be a list');
	if (body.points.length > MAX_POINTS) fail(413, `Send at most ${MAX_POINTS} points per request`);
	const points: GpsPoint[] = body.points.map((raw: unknown, i: number) => {
		const p = obj(raw, `points[${i}]`);
		return {
			lat: num(p.lat, `points[${i}].lat`, { min: -90, max: 90 }) as number,
			lon: num(p.lon, `points[${i}].lon`, { min: -180, max: 180 }) as number,
			ts: parseTs(p.ts, i),
			speed_mps: num(p.speed_mps, 'speed_mps', { optional: true, min: 0, max: 100 }) ?? null,
			heading_deg: num(p.heading_deg, 'heading_deg', { optional: true, min: 0, max: 360 }) ?? null,
			accuracy_m: num(p.accuracy_m, 'accuracy_m', { optional: true, min: 0 }) ?? null,
			plow_down: bool(p.plow_down, 'plow_down', { optional: true }) ?? false
		};
	});
	const result = await ingestPositions(truck.id, points);
	return json(result);
});
