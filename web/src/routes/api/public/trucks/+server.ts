import { json } from '@sveltejs/kit';
import { api } from '#lib/server/http.js';
import { getSettings } from '#lib/server/network.js';
import { liveTrucks } from '#lib/server/tracking.js';
import type { RequestHandler } from './$types';

export const GET: RequestHandler = api(async () => {
	const settings = await getSettings();
	const fc = settings.publicShowTrucks
		? await liveTrucks()
		: { type: 'FeatureCollection', features: [] };
	return json(fc, { headers: { 'cache-control': 'public, max-age=10' } });
});
