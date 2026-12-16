/**
 * Integration tests: real PostGIS and a running solver service.
 *
 *   TEST_DATABASE_URL=postgres://plowmap:plowmap@localhost:5432/plowmap_test \
 *   SOLVER_URL=http://localhost:8000 npm run test:integration
 *
 * The test database is wiped first.
 */
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { createDriverSession, driverFromRequest, hashPin, verifyPin } from './auth.js';
import { closeDb, db } from './db.js';
import { migrate } from './migrate.js';
import {
	getSettings,
	patchStreets,
	replaceNetwork,
	streetsGeoJSON,
	type ImportedNetwork
} from './network.js';
import {
	assignStreets,
	createPlan,
	getPlan,
	lockRoute,
	lockStreets,
	optimizePlan,
	publishPlan,
	publishedRouteForTruck
} from './plans.js';
import { solver } from './solver.js';
import {
	activeStorm,
	endStorm,
	ingestPositions,
	publicStatus,
	publicStreets,
	startStorm
} from './tracking.js';
import type { GpsPoint } from './matching.js';
import type { LonLat } from '#lib/types.js';

process.env.DATABASE_URL =
	process.env.TEST_DATABASE_URL ?? 'postgres://plowmap:plowmap@localhost:5432/plowmap_test';

beforeAll(async () => {
	await db().unsafe('DROP SCHEMA IF EXISTS public CASCADE; CREATE SCHEMA public;');
	await migrate();
});

afterAll(async () => {
	await closeDb();
});

let planId = 0;

describe('database', () => {
	it('migrations are idempotent', async () => {
		expect(await migrate()).toEqual([]);
	});

	it('imports the demo town', async () => {
		const demo = await solver<
			ImportedNetwork & { name: string; overlays: ImportedNetwork['overlays'] }
		>('/v1/demo');
		const result = await replaceNetwork({
			...demo,
			trucks: demo.trucks!.map((t, i) => ({ ...t, pin: `${i + 1}`.repeat(4) })),
			settings: { townName: demo.name }
		});
		expect(result.streets).toBe(demo.streets.length);
		expect((await getSettings()).townName).toBe('Maple Falls');
		const fc = await streetsGeoJSON();
		expect(fc.features.length).toBe(demo.streets.length);
	});
});

describe('plans', () => {
	it('plans balanced routes covering every street', async () => {
		planId = await createPlan('Test plan', 3);
		const plan = await getPlan(planId);
		expect(plan.routes).toHaveLength(4);
		expect(plan.stale).toBe(false);
		expect(plan.stats.balance).toBeGreaterThan(0.85);
		const [{ n }] = await db()<
			{ n: number }[]
		>`SELECT count(*)::int AS n FROM streets WHERE required`;
		expect(Object.keys(plan.assignments)).toHaveLength(n);
		expect(plan.routes.every((r) => r.instructions.length > 2 && r.path.length > 2)).toBe(true);
	});

	it('moves streets, re-sequences and keeps the move', async () => {
		const before = await getPlan(planId);
		const [streetId, route] = Object.entries(before.assignments)[0];
		const target = route === 1 ? 2 : 1;
		expect(await assignStreets(planId, [Number(streetId)], target)).toBe(1);
		expect((await getPlan(planId)).stale).toBe(true);
		await optimizePlan(planId, 'resequence', 2);
		const after = await getPlan(planId);
		expect(after.stale).toBe(false);
		expect(after.assignments[streetId]).toBe(target);
	});

	it('keeps locked streets and locked routes when re-optimizing', async () => {
		const plan = await getPlan(planId);
		const [streetId, route] = Object.entries(plan.assignments)[5];
		await lockStreets(planId, [Number(streetId)], true);
		await lockRoute(planId, 3, true);
		const lockedBefore = plan.routes.find((r) => r.number === 3)!.instructions.map((i) => i.text);
		await optimizePlan(planId, 'full', 2);
		const after = await getPlan(planId);
		expect(after.assignments[streetId]).toBe(route);
		expect(after.locks).toContain(Number(streetId));
		expect(after.routes.find((r) => r.number === 3)!.instructions.map((i) => i.text)).toEqual(
			lockedBefore
		);
		const refused: unknown = await assignStreets(planId, [Number(streetId)], 3).catch(
			(e: unknown) => e
		);
		expect(refused).toMatchObject({ status: 409 });
		expect(JSON.stringify(refused)).toMatch(/locked/);
		await lockRoute(planId, 3, false);
	});

	it('publishes one plan at a time', async () => {
		const other = await createPlan('Second', 1);
		await publishPlan(planId);
		await publishPlan(other);
		expect((await getPlan(planId)).status).toBe('archived');
		expect((await getPlan(other)).status).toBe('published');
		await publishPlan(planId);
		expect((await getPlan(other)).status).toBe('archived');
	});

	it('marks plans stale when streets change', async () => {
		const plan = await getPlan(planId);
		const id = Number(Object.keys(plan.assignments)[0]);
		expect(await patchStreets([id], { priority: 1, addTags: ['hill'] })).toBe(1);
		expect((await getPlan(planId)).stale).toBe(true);
		const fc = await streetsGeoJSON();
		const props = fc.features.find((f) => f.id === id)!.properties as {
			tags: string[];
			priority: number;
		};
		expect(props.tags).toContain('hill');
		expect(props.priority).toBe(1);
		await optimizePlan(planId, 'resequence', 2);
	});
});

describe('drivers and the public map', () => {
	it('hashes PINs', () => {
		const h = hashPin('4821');
		expect(verifyPin('4821', h)).toBe(true);
		expect(verifyPin('0000', h)).toBe(false);
		expect(verifyPin('4821', null)).toBe(false);
	});

	it('marks streets plowed from GPS breadcrumbs', async () => {
		const [truck] = await db()<{ id: number }[]>`SELECT id FROM trucks ORDER BY id LIMIT 1`;
		const { token } = await createDriverSession(truck.id);
		const who = await driverFromRequest(
			new Request('http://x', { headers: { authorization: `Bearer ${token}` } })
		);
		expect(who?.id).toBe(truck.id);
		expect(
			await driverFromRequest(
				new Request('http://x', { headers: { authorization: 'Bearer nope' } })
			)
		).toBeNull();

		const found = await publishedRouteForTruck(truck.id);
		expect(found).not.toBeNull();
		const { path, instructions } = found.route;
		const plowAt = new Array<boolean>(path.length).fill(false);
		instructions.forEach((ins, i) => {
			const end = instructions[i + 1]?.path_index ?? path.length - 1;
			for (let k = ins.path_index; k < end; k++) plowAt[k] = ins.plow;
		});
		const start = Date.now() - 60 * 60_000;
		const points: GpsPoint[] = [];
		let t = start;
		for (let i = 0; i < path.length - 1; i++) {
			const [a, b]: LonLat[] = [path[i], path[i + 1]];
			for (let k = 0; k < 4; k++) {
				const f = k / 4;
				points.push({
					lon: a[0] + (b[0] - a[0]) * f,
					lat: a[1] + (b[1] - a[1]) * f,
					ts: new Date((t += 2000)),
					speed_mps: 5,
					heading_deg: null,
					accuracy_m: 5,
					plow_down: plowAt[i]
				});
			}
		}
		let plowed = 0;
		for (let k = 0; k < points.length; k += 500) {
			plowed += (await ingestPositions(truck.id, points.slice(k, k + 500))).plowed.length;
		}
		expect(plowed).toBeGreaterThan(10);
		const again = await ingestPositions(truck.id, points.slice(0, 100));
		expect(again.accepted).toBe(0);

		const status = await publicStatus();
		expect(status.storm?.ended_at).toBeNull();
		expect(status.coverage.plowed).toBeGreaterThan(5);
		const fc = await publicStreets();
		expect(fc.features.some((f) => f.properties.plowed_at)).toBe(true);
	});

	it('starts and ends storms', async () => {
		const storm = await activeStorm();
		expect(storm).not.toBeNull();
		const refused: unknown = await startStorm('Another').catch((e: unknown) => e);
		expect(refused).toMatchObject({ status: 409 });
		expect(JSON.stringify(refused)).toMatch(/in progress/);
		await endStorm(storm!.id);
		expect(await activeStorm()).toBeNull();
		const next = await startStorm('Clipper');
		expect(next.name).toBe('Clipper');
		expect((await publicStatus()).coverage.plowed).toBe(0);
	});
});
