import { json } from '@sveltejs/kit';
import { api, readJson } from '#lib/server/http.js';
import { assignStreets } from '#lib/server/plans.js';
import { ids, int, obj } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

export const POST: RequestHandler = api(async ({ params, request }) => {
	const body = obj(await readJson(request));
	const moved = await assignStreets(
		int(params.id, 'id', { min: 1 }) as number,
		ids(body.street_ids, 'street_ids'),
		int(body.route, 'route', { min: 1 }) as number
	);
	return json({ moved });
});
