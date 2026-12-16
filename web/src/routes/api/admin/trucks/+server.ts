import { json } from '@sveltejs/kit';
import { truckInput } from '#lib/server/fleet-input.js';
import { api, readJson } from '#lib/server/http.js';
import { listTrucks, saveTruck } from '#lib/server/network.js';
import type { RequestHandler } from './$types';

export const GET: RequestHandler = api(async () => json(await listTrucks()));

export const POST: RequestHandler = api(async ({ request }) => {
	const id = await saveTruck(null, truckInput(await readJson(request)));
	return json({ id }, { status: 201 });
});
