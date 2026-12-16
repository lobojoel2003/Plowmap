import type { Handle, ServerInit } from '@sveltejs/kit/hooks';
import { building } from '$app/env';
import { isAdmin } from '#lib/server/auth.js';
import { env } from '#lib/server/env.js';
import { migrate } from '#lib/server/migrate.js';

export const init: ServerInit = async () => {
	if (building || !env.runMigrations) return;
	for (let attempt = 1; ; attempt++) {
		try {
			const applied = await migrate();
			if (applied.length) console.log(`[plowmap] applied migrations: ${applied.join(', ')}`);
			return;
		} catch (err) {
			if (attempt >= 15) throw err;
			console.warn(`[plowmap] database not ready (attempt ${attempt}), retrying…`);
			await new Promise((r) => setTimeout(r, 2000));
		}
	}
};

const SECURITY_HEADERS: Record<string, string> = {
	'x-content-type-options': 'nosniff',
	'referrer-policy': 'strict-origin-when-cross-origin',
	'x-frame-options': 'DENY',
	'permissions-policy': 'geolocation=(self), camera=(), microphone=()'
};

export const handle: Handle = async ({ event, resolve }) => {
	const path = event.url.pathname;
	const needsAdmin =
		(path.startsWith('/admin') && path !== '/admin/login') || path.startsWith('/api/admin');
	event.locals.admin = needsAdmin || path === '/' ? await isAdmin(event.cookies) : false;

	if (needsAdmin && !event.locals.admin) {
		if (path.startsWith('/api/')) {
			return new Response(JSON.stringify({ message: 'Sign in as the public works director' }), {
				status: 401,
				headers: { 'content-type': 'application/json' }
			});
		}
		const next = encodeURIComponent(path + event.url.search);
		return new Response(null, { status: 303, headers: { location: `/admin/login?next=${next}` } });
	}

	const response = await resolve(event);
	for (const [k, v] of Object.entries(SECURITY_HEADERS)) {
		if (!response.headers.has(k)) response.headers.set(k, v);
	}
	if (path.startsWith('/api/admin') || path.startsWith('/api/driver')) {
		response.headers.set('cache-control', 'no-store');
	}
	return response;
};
