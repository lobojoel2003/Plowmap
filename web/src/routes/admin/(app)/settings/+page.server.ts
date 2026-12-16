import { solverHealth } from '#lib/server/solver.js';
import type { PageServerLoad } from './$types';

export const load: PageServerLoad = async () => ({ solver: await solverHealth() });
