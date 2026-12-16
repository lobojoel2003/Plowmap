import { json } from '@sveltejs/kit';
import { placeInput } from '#lib/server/fleet-input.js';
import { api, readJson } from '#lib/server/http.js';
import { listDepots, savePlace } from '#lib/server/network.js';
import type { RequestHandler } from './$types';

export const GET: RequestHandler = api(async () => json(await listDepots()));

export const POST: RequestHandler = api(async ({ request }) => {
	const p = placeInput(await readJson(request));
	const id = await savePlace('depots', null, p.name, p.lon, p.lat);
	return json({ id }, { status: 201 });
});
