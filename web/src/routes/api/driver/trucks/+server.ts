import { json } from '@sveltejs/kit';
import { db } from '#lib/server/db.js';
import { api } from '#lib/server/http.js';
import { getSettings } from '#lib/server/network.js';
import type { RequestHandler } from './$types';

export const GET: RequestHandler = api(async () => {
	const settings = await getSettings();
	const trucks = await db()`
		SELECT id, name, size FROM trucks WHERE active AND pin_hash IS NOT NULL ORDER BY id`;
	return json({ town: { name: settings.townName, units: settings.units }, trucks });
});
