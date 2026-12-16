import { json } from '@sveltejs/kit';
import { truckInput } from '#lib/server/fleet-input.js';
import { api, readJson } from '#lib/server/http.js';
import { deleteTruck, saveTruck } from '#lib/server/network.js';
import { int } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

export const PATCH: RequestHandler = api(async ({ params, request }) => {
	const id = int(params.id, 'id', { min: 1 }) as number;
	await saveTruck(id, truckInput(await readJson(request)));
	return json({ id });
});

export const DELETE: RequestHandler = api(async ({ params }) => {
	await deleteTruck(int(params.id, 'id', { min: 1 }) as number);
	return new Response(null, { status: 204 });
});
