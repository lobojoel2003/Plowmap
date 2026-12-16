import { json } from '@sveltejs/kit';
import { placeInput } from '#lib/server/fleet-input.js';
import { api, readJson } from '#lib/server/http.js';
import { deletePlace, savePlace } from '#lib/server/network.js';
import { int } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

export const PATCH: RequestHandler = api(async ({ params, request }) => {
	const id = int(params.id, 'id', { min: 1 }) as number;
	const p = placeInput(await readJson(request));
	await savePlace('salt_sheds', id, p.name, p.lon, p.lat);
	return json({ id });
});

export const DELETE: RequestHandler = api(async ({ params }) => {
	await deletePlace('salt_sheds', int(params.id, 'id', { min: 1 }) as number);
	return new Response(null, { status: 204 });
});
