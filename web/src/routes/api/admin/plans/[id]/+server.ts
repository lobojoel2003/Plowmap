import { json } from '@sveltejs/kit';
import { api, readJson } from '#lib/server/http.js';
import { deletePlan, getPlan, renamePlan } from '#lib/server/plans.js';
import { int, obj, str } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

const planId = (v: string) => int(v, 'id', { min: 1 }) as number;

export const GET: RequestHandler = api(async ({ params }) =>
	json(await getPlan(planId(params.id)))
);

export const PATCH: RequestHandler = api(async ({ params, request }) => {
	const body = obj(await readJson(request));
	await renamePlan(planId(params.id), str(body.name, 'name', { min: 1, max: 120 }) as string);
	return json({ ok: true });
});

export const DELETE: RequestHandler = api(async ({ params }) => {
	await deletePlan(planId(params.id));
	return new Response(null, { status: 204 });
});
