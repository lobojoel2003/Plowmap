import { json } from '@sveltejs/kit';
import { api, readJson } from '#lib/server/http.js';
import { listStorms, startStorm } from '#lib/server/tracking.js';
import { obj, str } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

export const GET: RequestHandler = api(async () => json(await listStorms()));

export const POST: RequestHandler = api(async ({ request }) => {
	const body = obj(await readJson(request));
	const storm = await startStorm(str(body.name, 'name', { optional: true, max: 120 }));
	return json(storm, { status: 201 });
});
