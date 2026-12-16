import { json } from '@sveltejs/kit';
import { api } from '#lib/server/http.js';
import {
	getSettings,
	listDepots,
	listSaltSheds,
	listTrucks,
	overlaysGeoJSON,
	streetsGeoJSON
} from '#lib/server/network.js';
import type { RequestHandler } from './$types';

export const GET: RequestHandler = api(async () => {
	const [settings, streets, depots, saltSheds, trucks, overlays] = await Promise.all([
		getSettings(),
		streetsGeoJSON(),
		listDepots(),
		listSaltSheds(),
		listTrucks(),
		overlaysGeoJSON()
	]);
	return json({ settings, streets, depots, salt_sheds: saltSheds, trucks, overlays });
});
