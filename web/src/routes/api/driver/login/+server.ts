import { json } from '@sveltejs/kit';
import { createDriverSession, verifyPin, type DriverTruck } from '#lib/server/auth.js';
import { db } from '#lib/server/db.js';
import { api, fail, readJson } from '#lib/server/http.js';
import { RateLimiter } from '#lib/server/ratelimit.js';
import { int, obj, str } from '#lib/server/validate.js';
import type { RequestHandler } from './$types';

const failures = new RateLimiter(8, 10 * 60_000);

export const POST: RequestHandler = api(async ({ request, getClientAddress }) => {
	const body = obj(await readJson(request));
	const truckId = int(body.truck_id, 'truck_id', { min: 1 }) as number;
	const pin = str(body.pin, 'pin', { max: 16 }) as string;
	const key = `${getClientAddress()}:${truckId}`;
	if (failures.blocked(key)) fail(429, 'Too many attempts. Wait a few minutes and try again.');
	const [truck] = await db()<(DriverTruck & { pin_hash: string | null })[]>`
		SELECT id, name, size, pin_hash FROM trucks WHERE id = ${truckId} AND active`;
	if (!truck || !verifyPin(pin, truck.pin_hash)) {
		failures.hit(key);
		fail(401, 'Invalid truck or PIN');
	}
	failures.reset(key);
	const session = await createDriverSession(truck.id);
	return json({
		token: session.token,
		truck: { id: truck.id, name: truck.name, size: truck.size },
		expires_at: session.expiresAt.toISOString()
	});
});
