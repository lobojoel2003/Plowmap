import { getPlan, listPlans } from '#lib/server/plans.js';
import type { PageServerLoad } from './$types';

export const load: PageServerLoad = async ({ url }) => {
	const plans = await listPlans();
	const requested = Number(url.searchParams.get('plan')) || null;
	const chosen =
		(requested && plans.some((p) => p.id === requested) ? requested : null) ??
		plans.find((p) => p.status === 'published')?.id ??
		plans[0]?.id ??
		null;
	const plan = chosen ? await getPlan(chosen) : null;
	return { plans, plan };
};
