import { json } from '@sveltejs/kit';
import { api } from '#lib/server/http.js';
import { endStorm } from '#lib/server/tracking.js';
import { int } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

export const POST: RequestHandler = api(async ({ params }) =>
	json(await endStorm(int(params.id, 'id', { min: 1 }) as number))
);
