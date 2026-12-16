import { fail, redirect } from '@sveltejs/kit';
import { checkAdminPassword, createAdminSession, isAdmin } from '#lib/server/auth.js';
import { env } from '#lib/server/env.js';
import { RateLimiter } from '#lib/server/ratelimit.js';
import type { Actions, PageServerLoad } from './$types';

const attempts = new RateLimiter(10, 15 * 60_000);

function safeNext(next: string | null): string {
	return next && next.startsWith('/') && !next.startsWith('//') ? next : '/admin';
}

export const load: PageServerLoad = async ({ cookies, url }) => {
	if (await isAdmin(cookies)) redirect(303, safeNext(url.searchParams.get('next')));
	return { configured: env.adminPassword.length > 0 };
};

export const actions: Actions = {
	default: async ({ request, cookies, url, getClientAddress }) => {
		const ip = getClientAddress();
		if (attempts.blocked(ip))
			return fail(429, { error: 'Too many attempts. Try again in a few minutes.' });
		const form = await request.formData();
		const raw = form.get('password');
		const password = typeof raw === 'string' ? raw : '';
		if (!env.adminPassword)
			return fail(503, { error: 'Set ADMIN_PASSWORD on the server to enable sign-in.' });
		if (!checkAdminPassword(password)) {
			attempts.hit(ip);
			return fail(401, { error: 'That password is not right.' });
		}
		attempts.reset(ip);
		await createAdminSession(cookies, url.protocol === 'https:');
		redirect(303, safeNext(url.searchParams.get('next')));
	}
};
