import { json } from '@sveltejs/kit';
import { api } from '#lib/server/http.js';
import { publicStreets } from '#lib/server/tracking.js';
import type { RequestHandler } from './$types';

export const GET: RequestHandler = api(async () =>
	json(await publicStreets(), { headers: { 'cache-control': 'public, max-age=15' } })
);
