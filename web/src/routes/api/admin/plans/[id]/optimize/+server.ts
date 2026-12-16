import { json } from '@sveltejs/kit';
import { api, readJson } from '#lib/server/http.js';
import { optimizePlan } from '#lib/server/plans.js';
import { int, num, obj, oneOf } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

export const POST: RequestHandler = api(async ({ params, request }) => {
	const body = obj(await readJson(request));
	const mode =
		oneOf(body.mode, 'mode', ['full', 'resequence'] as const, { optional: true }) ?? 'full';
	const limit = num(body.time_limit_s, 'time_limit_s', { optional: true, min: 1, max: 300 });
	await optimizePlan(int(params.id, 'id', { min: 1 }) as number, mode, limit);
	return json({ ok: true });
});
