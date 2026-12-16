import { redirect } from '@sveltejs/kit';
import { destroyAdminSession } from '#lib/server/auth.js';
import type { RequestHandler } from './$types';

export const POST: RequestHandler = async ({ cookies }) => {
	await destroyAdminSession(cookies);
	redirect(303, '/admin/login');
};
