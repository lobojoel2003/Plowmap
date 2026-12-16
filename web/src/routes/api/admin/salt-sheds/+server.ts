import { json } from '@sveltejs/kit';
import { placeInput } from '#lib/server/fleet-input.js';
import { api, readJson } from '#lib/server/http.js';
import { listSaltSheds, savePlace } from '#lib/server/network.js';
import type { RequestHandler } from './$types';

export const GET: RequestHandler = api(async () => json(await listSaltSheds()));

export const POST: RequestHandler = api(async ({ request }) => {
	const p = placeInput(await readJson(request));
	const id = await savePlace('salt_sheds', null, p.name, p.lon, p.lat);
	return json({ id }, { status: 201 });
});
