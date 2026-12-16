#!/usr/bin/env node
/**
 * Demo and smoke test for a running Plowmap server, using only its public HTTP APIs.
 *
 *   node scripts/demo.js seed       load Maple Falls, plan routes and publish them
 *   node scripts/demo.js simulate   drive every truck part of its route during a storm
 *   node scripts/demo.js all        both
 *
 * Environment: PLOWMAP_URL (default http://localhost:3000), ADMIN_PASSWORD (required for seed),
 * DEMO_TIME_LIMIT_S (default 10).
 */

const BASE = (process.env.PLOWMAP_URL ?? 'http://localhost:3000').replace(/\/+$/, '');
const PASSWORD = process.env.ADMIN_PASSWORD ?? '';
const TIME_LIMIT = Number(process.env.DEMO_TIME_LIMIT_S ?? 10);
const DEMO_PINS = ['1111', '2222', '3333', '4444', '5555', '6666'];

function fail(message) {
	console.error(`✖ ${message}`);
	process.exit(1);
}

async function request(path, { method = 'GET', body, headers = {} } = {}) {
	const res = await fetch(BASE + path, {
		method,
		redirect: 'manual',
		headers: { ...(body ? { 'content-type': 'application/json' } : {}), ...headers },
		body: body ? JSON.stringify(body) : undefined
	});
	const text = await res.text();
	let data = null;
	try {
		data = text ? JSON.parse(text) : null;
	} catch {
		data = text;
	}
	return { res, data };
}

async function expectOk(promise, what) {
	const { res, data } = await promise;
	if (!res.ok) fail(`${what}: HTTP ${res.status} ${data?.message ?? JSON.stringify(data)}`);
	return data;
}

async function adminLogin() {
	if (!PASSWORD) fail('Set ADMIN_PASSWORD to seed the demo.');
	const res = await fetch(`${BASE}/admin/login`, {
		method: 'POST',
		redirect: 'manual',
		headers: {
			'content-type': 'application/x-www-form-urlencoded',
			accept: 'text/html',
			origin: BASE
		},
		body: new URLSearchParams({ password: PASSWORD })
	});
	const cookie = res.headers.get('set-cookie')?.split(';')[0];
	if (!cookie?.startsWith('pm_admin=')) fail(`admin sign-in failed (HTTP ${res.status})`);
	return { cookie };
}

async function seed() {
	const health = await expectOk(request('/health'), 'health check');
	console.log(
		`• Plowmap ${health.version} (build ${health.build}), solver ${health.solver.status}`
	);
	const headers = await adminLogin();
	const imported = await expectOk(
		request('/api/admin/import', { method: 'POST', body: { demo: true }, headers }),
		'demo import'
	);
	console.log(`• ${imported.message}`);
	const started = Date.now();
	const { id } = await expectOk(
		request('/api/admin/plans', {
			method: 'POST',
			body: { name: 'Winter routes', time_limit_s: TIME_LIMIT },
			headers
		}),
		'planning'
	);
	const plan = await expectOk(request(`/api/admin/plans/${id}`, { headers }), 'plan');
	console.log(
		`• Planned ${plan.routes.length} routes in ${((Date.now() - started) / 1000).toFixed(1)} s, ` +
			`balance ${(plan.stats.balance * 100).toFixed(0)}%`
	);
	for (const r of plan.routes) {
		console.log(
			`    route ${r.number}  ${r.truck_name.padEnd(9)} ${r.stats.duration_min.toFixed(0).padStart(4)} min  ` +
				`${String(r.stats.streets).padStart(3)} streets  ${r.instructions.length} steps`
		);
	}
	await expectOk(
		request(`/api/admin/plans/${id}/publish`, { method: 'POST', body: {}, headers }),
		'publish'
	);
	console.log('• Published');
}

const rad = (d) => (d * Math.PI) / 180;
function haversine(a, b) {
	const dLat = rad(b[1] - a[1]);
	const dLon = rad(b[0] - a[0]);
	const h =
		Math.sin(dLat / 2) ** 2 + Math.cos(rad(a[1])) * Math.cos(rad(b[1])) * Math.sin(dLon / 2) ** 2;
	return 2 * 6371008.8 * Math.asin(Math.min(1, Math.sqrt(h)));
}
function bearing(a, b) {
	const y = Math.sin(rad(b[0] - a[0])) * Math.cos(rad(b[1]));
	const x =
		Math.cos(rad(a[1])) * Math.sin(rad(b[1])) -
		Math.sin(rad(a[1])) * Math.cos(rad(b[1])) * Math.cos(rad(b[0] - a[0]));
	return ((Math.atan2(y, x) * 180) / Math.PI + 360) % 360;
}

/** GPS fixes every `stepS` seconds along the route, blade down where the plan says plow. */
function track(route, fraction, startMs, plowMps, travelMps, stepS = 3) {
	const { path, instructions } = route;
	const plowAt = new Array(path.length).fill(false);
	instructions.forEach((ins, i) => {
		const end = instructions[i + 1]?.path_index ?? path.length - 1;
		for (let k = ins.path_index; k < end; k++) plowAt[k] = ins.plow;
	});
	let total = 0;
	for (let i = 1; i < path.length; i++) total += haversine(path[i - 1], path[i]);
	const stop = total * fraction;
	const points = [];
	let t = startMs;
	let travelled = 0;
	for (let i = 0; i < path.length - 1 && travelled < stop; i++) {
		const a = path[i];
		const b = path[i + 1];
		const len = haversine(a, b);
		const speed = plowAt[i] ? plowMps : travelMps;
		const heading = bearing(a, b);
		const n = Math.max(1, Math.ceil(len / (speed * stepS)));
		for (let k = 0; k < n && travelled < stop; k++) {
			const f = k / n;
			points.push({
				lon: a[0] + (b[0] - a[0]) * f,
				lat: a[1] + (b[1] - a[1]) * f,
				ts: new Date(t).toISOString(),
				speed_mps: speed,
				heading_deg: heading,
				accuracy_m: 5,
				plow_down: plowAt[i]
			});
			t += (len / n / speed) * 1000;
			travelled += len / n;
		}
	}
	return { points, endMs: t };
}

async function simulate() {
	const { trucks } = await expectOk(request('/api/driver/trucks'), 'truck list');
	if (!trucks.length) fail('No trucks with a PIN. Run "seed" first.');
	const now = Date.now();
	const progress = [0.8, 0.65, 0.5, 0.4, 0.35, 0.3];
	let plowed = 0;
	for (const [i, truck] of trucks.entries()) {
		const pin = DEMO_PINS[i % DEMO_PINS.length];
		const login = await expectOk(
			request('/api/driver/login', { method: 'POST', body: { truck_id: truck.id, pin } }),
			`login ${truck.name}`
		);
		const auth = { authorization: `Bearer ${login.token}` };
		const data = await expectOk(
			request('/api/driver/route', { headers: auth }),
			`route ${truck.name}`
		);
		// Slow storm plowing: the whole route would take about 2.7 hours.
		const fraction = progress[i % progress.length];
		const plan = track(data.route, fraction, 0, 3.2, 7);
		const offset = now - 2 * 60_000 - plan.endMs;
		const points = plan.points.map((p) => ({
			...p,
			ts: new Date(Date.parse(p.ts) + offset).toISOString()
		}));
		let done = 0;
		for (let k = 0; k < points.length; k += 500) {
			const res = await expectOk(
				request('/api/driver/positions', {
					method: 'POST',
					body: { points: points.slice(k, k + 500) },
					headers: auth
				}),
				`positions ${truck.name}`
			);
			done += res.plowed.length;
		}
		plowed += done;
		console.log(
			`• ${truck.name.padEnd(9)} drove ${(fraction * 100).toFixed(0)}% of route ${data.route.number}: ${points.length} fixes, ${done} streets plowed`
		);
	}
	const status = await expectOk(request('/api/public/status'), 'status');
	console.log(
		`• Public map: ${status.coverage.plowed}/${status.coverage.total} streets plowed (${status.coverage.pct}%) during ${status.storm?.name}`
	);
	if (plowed === 0) fail('No street was marked plowed.');
}

const cmd = process.argv[2] ?? 'all';
if (cmd === 'seed') await seed();
else if (cmd === 'simulate') await simulate();
else if (cmd === 'all') {
	await seed();
	await simulate();
} else fail(`unknown command ${cmd} (use seed, simulate or all)`);
