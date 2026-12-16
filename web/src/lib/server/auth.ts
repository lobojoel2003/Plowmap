import { createHash, randomBytes, scryptSync, timingSafeEqual } from 'node:crypto';
import type { Cookies } from '@sveltejs/kit';
import { db } from './db';
import { env } from './env';

export const ADMIN_COOKIE = 'pm_admin';
export const ADMIN_SESSION_DAYS = 7;
export const DRIVER_SESSION_HOURS = 18;

export function newToken(prefix: string): string {
	return prefix + randomBytes(32).toString('base64url');
}

export function hashToken(token: string): string {
	return createHash('sha256').update(token).digest('hex');
}

function safeEqual(a: string, b: string): boolean {
	const da = createHash('sha256').update(a).digest();
	const dbuf = createHash('sha256').update(b).digest();
	return timingSafeEqual(da, dbuf);
}

export function checkAdminPassword(input: string): boolean {
	const expected = env.adminPassword;
	if (!expected) return false;
	return safeEqual(input, expected);
}

export function validPin(pin: string): boolean {
	return /^\d{4,8}$/.test(pin);
}

export function hashPin(pin: string): string {
	const salt = randomBytes(16);
	const key = scryptSync(pin, salt, 32);
	return `scrypt$${salt.toString('base64url')}$${key.toString('base64url')}`;
}

export function verifyPin(pin: string, stored: string | null | undefined): boolean {
	if (!stored) return false;
	const [scheme, saltB64, keyB64] = stored.split('$');
	if (scheme !== 'scrypt' || !saltB64 || !keyB64) return false;
	const expected = Buffer.from(keyB64, 'base64url');
	const actual = scryptSync(pin, Buffer.from(saltB64, 'base64url'), expected.length);
	return timingSafeEqual(actual, expected);
}

// ------------------------------------------------------------------------ admin sessions ----

export async function createAdminSession(cookies: Cookies, secure: boolean): Promise<void> {
	const token = newToken('pma_');
	const expires = new Date(Date.now() + ADMIN_SESSION_DAYS * 86_400_000);
	await db()`INSERT INTO admin_sessions (token_hash, expires_at) VALUES (${hashToken(token)}, ${expires})`;
	cookies.set(ADMIN_COOKIE, token, {
		path: '/',
		httpOnly: true,
		sameSite: 'lax',
		secure,
		expires
	});
}

export async function isAdmin(cookies: Cookies): Promise<boolean> {
	const token = cookies.get(ADMIN_COOKIE);
	if (!token) return false;
	const rows = await db()`
		SELECT 1 FROM admin_sessions WHERE token_hash = ${hashToken(token)} AND expires_at > now()`;
	return rows.length > 0;
}

export async function destroyAdminSession(cookies: Cookies): Promise<void> {
	const token = cookies.get(ADMIN_COOKIE);
	if (token) await db()`DELETE FROM admin_sessions WHERE token_hash = ${hashToken(token)}`;
	cookies.delete(ADMIN_COOKIE, { path: '/' });
}

// ----------------------------------------------------------------------- driver sessions ----

export interface DriverTruck {
	id: number;
	name: string;
	size: 'small' | 'medium' | 'large';
}

export async function createDriverSession(truckId: number) {
	const token = newToken('pmd_');
	const expires = new Date(Date.now() + DRIVER_SESSION_HOURS * 3_600_000);
	await db()`
		INSERT INTO driver_sessions (token_hash, truck_id, expires_at)
		VALUES (${hashToken(token)}, ${truckId}, ${expires})`;
	await db()`DELETE FROM driver_sessions WHERE expires_at < now() - interval '7 days'`;
	return { token, expiresAt: expires };
}

export async function driverFromRequest(request: Request): Promise<DriverTruck | null> {
	const header = request.headers.get('authorization') ?? '';
	const match = /^Bearer\s+(\S+)$/i.exec(header);
	if (!match) return null;
	const rows = await db()<DriverTruck[]>`
		SELECT t.id, t.name, t.size
		FROM driver_sessions s JOIN trucks t ON t.id = s.truck_id
		WHERE s.token_hash = ${hashToken(match[1])} AND s.expires_at > now() AND t.active`;
	return rows[0] ?? null;
}
