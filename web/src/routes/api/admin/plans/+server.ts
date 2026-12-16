import { json } from '@sveltejs/kit';
import { api, readJson } from '#lib/server/http.js';
import { createPlan, listPlans } from '#lib/server/plans.js';
import { num, obj, str } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

export const GET: RequestHandler = api(async () => json(await listPlans()));

export const POST: RequestHandler = api(async ({ request }) => {
	const body = obj(await readJson(request));
	const name =
		str(body.name, 'name', { optional: true, max: 120 }) ||
		`Plan ${new Date().toLocaleDateString('en-US', { month: 'short', day: 'numeric' })}`;
	const limit = num(body.time_limit_s, 'time_limit_s', { optional: true, min: 1, max: 300 });
	const id = await createPlan(name, limit);
	return json({ id }, { status: 201 });
});
