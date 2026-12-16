import { listStorms } from '#lib/server/tracking.js';
import type { PageServerLoad } from './$types';

export const load: PageServerLoad = async () => ({ storms: await listStorms() });
