import { json } from '@sveltejs/kit';
import { driverFromRequest } from '#lib/server/auth.js';
import { api, fail } from '#lib/server/http.js';
import { getSettings } from '#lib/server/network.js';
import { publishedRouteForTruck } from '#lib/server/plans.js';
import { referenceStorm } from '#lib/server/tracking.js';
import type { RequestHandler } from './$types';

export const GET: RequestHandler = api(async ({ request }) => {
	const truck = await driverFromRequest(request);
	if (!truck) fail(401, 'Sign in again');
	const found = await publishedRouteForTruck(truck.id);
	if (!found) fail(404, 'No published route for this truck');
	const settings = await getSettings();
	const storm = await referenceStorm();
	const path = found.route.path;
	let bbox: [number, number, number, number] | null = null;
	if (path.length) {
		const lons = path.map((p) => p[0]);
		const lats = path.map((p) => p[1]);
		const pad = 0.004;
		bbox = [
			Math.min(...lons) - pad,
			Math.min(...lats) - pad,
			Math.max(...lons) + pad,
			Math.max(...lats) + pad
		];
	}
	return json({
		plan: { id: found.plan_id, name: found.plan_name, published_at: found.published_at },
		truck,
		route: {
			id: found.route.id,
			number: found.route.number,
			color: found.route.color,
			stats: found.route.stats,
			path,
			instructions: found.route.instructions
		},
		bbox,
		style_url: settings.basemapStyleUrl || null,
		storm: storm && !storm.ended_at ? storm : null,
		units: settings.units
	});
});
