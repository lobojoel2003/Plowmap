import { json } from '@sveltejs/kit';
import { api } from '#lib/server/http.js';
import { coverage, liveTrucks, publicStreets, referenceStorm } from '#lib/server/tracking.js';
import type { RequestHandler } from './$types';

/** Storm dashboard feed: plowed streets, coverage and every truck seen in the last 12 hours. */
export const GET: RequestHandler = api(async () => {
	const storm = await referenceStorm();
	const [streets, trucks, cov] = await Promise.all([
		publicStreets(),
		liveTrucks(12 * 60),
		coverage(storm?.id ?? null)
	]);
	return json({ storm, coverage: cov, streets, trucks });
});
