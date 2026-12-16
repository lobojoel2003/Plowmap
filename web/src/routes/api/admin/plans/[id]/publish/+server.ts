import { json } from '@sveltejs/kit';
import { api } from '#lib/server/http.js';
import { publishPlan } from '#lib/server/plans.js';
import { int } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

export const POST: RequestHandler = api(async ({ params }) => {
	await publishPlan(int(params.id, 'id', { min: 1 }) as number);
	return json({ ok: true });
});
