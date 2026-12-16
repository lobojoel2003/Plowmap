import { json } from '@sveltejs/kit';
import { db } from '#lib/server/db.js';
import { solverHealth } from '#lib/server/solver.js';
import { version } from '#lib/version.js';
import type { RequestHandler } from './$types';

export const GET: RequestHandler = async () => {
	let database = 'ok';
	try {
		await db()`SELECT 1`;
	} catch {
		database = 'down';
	}
	const solver = await solverHealth();
	const ok = database === 'ok';
	return json(
		{
			status: ok ? 'ok' : 'degraded',
			version: version.version,
			build: version.build,
			commit: version.sha,
			database,
			solver: solver ? { status: 'ok', version: solver.version } : { status: 'down' }
		},
		{ status: ok ? 200 : 503 }
	);
};
