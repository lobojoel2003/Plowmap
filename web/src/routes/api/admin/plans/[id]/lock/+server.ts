import { json } from '@sveltejs/kit';
import { api, readJson } from '#lib/server/http.js';
import { lockRoute, lockStreets } from '#lib/server/plans.js';
import { bool, ids, int, obj } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

export const POST: RequestHandler = api(async ({ params, request }) => {
	const id = int(params.id, 'id', { min: 1 }) as number;
	const body = obj(await readJson(request));
	const locked = bool(body.locked, 'locked') as boolean;
	if (body.route !== undefined) {
		await lockRoute(id, int(body.route, 'route', { min: 1 }) as number, locked);
	} else {
		await lockStreets(id, ids(body.street_ids, 'street_ids'), locked);
	}
	return json({ ok: true });
});
