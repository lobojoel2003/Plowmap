import { overlaysGeoJSON } from '#lib/server/network.js';
import { publicStatus } from '#lib/server/tracking.js';
import type { PageServerLoad } from './$types';

export const load: PageServerLoad = async ({ locals }) => {
	const [status, overlays] = await Promise.all([publicStatus(), overlaysGeoJSON()]);
	return { status, overlays, admin: locals.admin };
};
