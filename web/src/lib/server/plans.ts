import { routeColor } from '#lib/colors.js';
import type {
	Instruction,
	Leg,
	LonLat,
	PlanDetail,
	PlanRoute,
	PlanStats,
	PlanSummary,
	RouteStats
} from '#lib/types.js';
import { db, type Sql } from './db';
import { fail } from './http';
import { buildProblem, type ProblemLocks } from './network';
import { solver } from './solver';

interface SolverTask {
	street: string;
	dir: 'forward' | 'backward';
	start_min: number;
	end_min: number;
}

interface SolverRoute {
	truck: string;
	tasks: SolverTask[];
	stats: RouteStats;
	path: LonLat[];
	legs: Leg[];
	instructions: Instruction[];
}

export interface SolverSolution {
	routes: SolverRoute[];
	unassigned: { street: string; reason: string }[];
	warnings: string[];
	stats: PlanStats & { objective?: number };
}

export type OptimizeMode = 'full' | 'resequence';

const truckId = (solverId: string) => Number(solverId.replace(/^t/, ''));

async function runSolver(locks: ProblemLocks, options: Record<string, unknown>, sql: Sql) {
	const problem = await buildProblem(locks, options, sql);
	const limit = Number(problem.options.time_limit_s ?? 20);
	return solver<SolverSolution>('/v1/solve', problem, (limit + 90) * 1000);
}

interface RouteMeta {
	number: number;
	color: string;
	locked: boolean;
}

async function storeRoutes(
	tx: Sql,
	planId: number,
	solution: SolverSolution,
	keep: Map<number, RouteMeta>
): Promise<void> {
	await tx`DELETE FROM plan_routes WHERE plan_id = ${planId}`;
	const used = new Set([...keep.values()].map((m) => m.number));
	let next = 1;
	const ordered = [...solution.routes].sort((a, b) => truckId(a.truck) - truckId(b.truck));
	const tasks: {
		route_id: number;
		street_id: number;
		dir: string;
		seq: number;
		s: number;
		e: number;
	}[] = [];
	for (const route of ordered) {
		const tid = truckId(route.truck);
		let meta = keep.get(tid);
		if (!meta) {
			while (used.has(next)) next++;
			meta = { number: next, color: routeColor(next), locked: false };
			used.add(next);
		}
		const [row] = await tx<{ id: number }[]>`
			INSERT INTO plan_routes (plan_id, number, truck_id, color, locked, stats, path, legs, instructions)
			VALUES (${planId}, ${meta.number}, ${tid}, ${meta.color}, ${meta.locked},
				${tx.json(route.stats)}, ${tx.json(route.path)},
				${tx.json(route.legs)}, ${tx.json(route.instructions)})
			RETURNING id`;
		route.tasks.forEach((t, seq) =>
			tasks.push({
				route_id: row.id,
				street_id: Number(t.street),
				dir: t.dir,
				seq,
				s: t.start_min,
				e: t.end_min
			})
		);
	}
	if (tasks.length) {
		await tx`
			INSERT INTO plan_tasks (plan_id, route_id, street_id, dir, seq, start_min, end_min)
			SELECT ${planId}, x.route_id, x.street_id, x.dir, x.seq, x.s, x.e
			FROM jsonb_to_recordset(${tx.json(tasks)}::jsonb)
				AS x(route_id bigint, street_id bigint, dir text, seq int, s real, e real)`;
	}
	await tx`
		UPDATE plans SET
			stats = ${tx.json(solution.stats)},
			warnings = ${tx.json(solution.warnings)},
			unassigned = ${tx.json(solution.unassigned)},
			stale = false,
			updated_at = now()
		WHERE id = ${planId}`;
}

export async function createPlan(
	name: string,
	timeLimitS: number | undefined,
	sql: Sql = db()
): Promise<number> {
	const options = timeLimitS ? { time_limit_s: timeLimitS } : {};
	const solution = await runSolver({}, options, sql);
	return sql.begin(async (tx) => {
		const [plan] = await tx<{ id: number }[]>`
			INSERT INTO plans (name, options) VALUES (${name}, ${tx.json(options)}) RETURNING id`;
		await storeRoutes(tx as unknown as Sql, plan.id, solution, new Map());
		return plan.id;
	});
}

export async function listPlans(sql: Sql = db()): Promise<PlanSummary[]> {
	return sql<PlanSummary[]>`
		SELECT id, name, status, stale, stats, created_at, updated_at, published_at
		FROM plans ORDER BY (status = 'published') DESC, updated_at DESC`;
}

export async function getPlan(id: number, sql: Sql = db()): Promise<PlanDetail> {
	const [plan] = await sql<
		(PlanSummary & { warnings: string[]; unassigned: PlanDetail['unassigned'] })[]
	>`
		SELECT id, name, status, stale, stats, warnings, unassigned, created_at, updated_at, published_at
		FROM plans WHERE id = ${id}`;
	if (!plan) fail(404, 'Plan not found');
	const routes = await sql<PlanRoute[]>`
		SELECT r.id, r.number, r.truck_id, coalesce(t.name, 'Removed truck') AS truck_name,
			t.size AS truck_size, r.color, r.locked, r.stats, r.path, r.legs, r.instructions
		FROM plan_routes r LEFT JOIN trucks t ON t.id = r.truck_id
		WHERE r.plan_id = ${id} ORDER BY r.number`;
	const tasks = await sql<{ street_id: number; number: number }[]>`
		SELECT DISTINCT ON (pt.street_id) pt.street_id, r.number
		FROM plan_tasks pt JOIN plan_routes r ON r.id = pt.route_id
		WHERE pt.plan_id = ${id} ORDER BY pt.street_id, pt.seq`;
	const locks = await sql<{ street_id: number }[]>`
		SELECT street_id FROM plan_locks WHERE plan_id = ${id} ORDER BY street_id`;
	const assignments: Record<string, number> = {};
	for (const t of tasks) assignments[String(t.street_id)] = t.number;
	return { ...plan, routes, assignments, locks: locks.map((l) => l.street_id) };
}

async function routeIdForNumber(planId: number, number: number, sql: Sql): Promise<number> {
	const [row] = await sql<{ id: number }[]>`
		SELECT id FROM plan_routes WHERE plan_id = ${planId} AND number = ${number}`;
	if (!row) fail(404, `Route ${number} does not exist in this plan`);
	return row.id;
}

/** Move streets (both sides) to another route. Directions become stale until re-sequenced. */
export async function assignStreets(
	planId: number,
	streetIds: number[],
	routeNumber: number,
	sql: Sql = db()
): Promise<number> {
	const routeId = await routeIdForNumber(planId, routeNumber, sql);
	const [locked] = await sql<
		{ locked: boolean }[]
	>`SELECT locked FROM plan_routes WHERE id = ${routeId}`;
	if (locked.locked) fail(409, `Route ${routeNumber} is locked. Unlock it to add streets.`);
	const fromLocked = await sql`
		SELECT 1 FROM plan_tasks pt JOIN plan_routes r ON r.id = pt.route_id
		WHERE pt.plan_id = ${planId} AND pt.street_id = ANY(${streetIds}::bigint[]) AND r.locked
		LIMIT 1`;
	if (fromLocked.length) fail(409, 'Some of these streets are on a locked route.');
	const moved = await sql`
		UPDATE plan_tasks SET route_id = ${routeId}, seq = 1000000 + seq
		WHERE plan_id = ${planId} AND street_id = ANY(${streetIds}::bigint[]) AND route_id <> ${routeId}
		RETURNING street_id`;
	if (moved.length) {
		await sql`UPDATE plans SET stale = true, updated_at = now() WHERE id = ${planId}`;
	}
	return new Set(moved.map((m) => m.street_id as number)).size;
}

export async function lockStreets(
	planId: number,
	streetIds: number[],
	locked: boolean,
	sql: Sql = db()
): Promise<void> {
	if (locked) {
		await sql`
			INSERT INTO plan_locks (plan_id, street_id)
			SELECT ${planId}, unnest(${streetIds}::bigint[])
			ON CONFLICT DO NOTHING`;
	} else {
		await sql`DELETE FROM plan_locks WHERE plan_id = ${planId} AND street_id = ANY(${streetIds}::bigint[])`;
	}
	await sql`UPDATE plans SET updated_at = now() WHERE id = ${planId}`;
}

export async function lockRoute(planId: number, number: number, locked: boolean, sql: Sql = db()) {
	const rows = await sql`
		UPDATE plan_routes SET locked = ${locked} WHERE plan_id = ${planId} AND number = ${number}
		RETURNING id`;
	if (!rows.length) fail(404, `Route ${number} does not exist in this plan`);
	await sql`UPDATE plans SET updated_at = now() WHERE id = ${planId}`;
}

/** Re-solve a plan, keeping locked streets and routes; "resequence" keeps every assignment. */
export async function optimizePlan(
	planId: number,
	mode: OptimizeMode,
	timeLimitS: number | undefined,
	sql: Sql = db()
): Promise<void> {
	const routes = await sql<
		{ id: number; number: number; truck_id: number | null; color: string; locked: boolean }[]
	>`
		SELECT id, number, truck_id, color, locked FROM plan_routes WHERE plan_id = ${planId}`;
	if (!routes.length) fail(404, 'Plan not found');
	const tasks = await sql<{ route_id: number; street_id: number; dir: 'forward' | 'backward' }[]>`
		SELECT route_id, street_id, dir FROM plan_tasks WHERE plan_id = ${planId} ORDER BY route_id, seq`;
	const lockedStreets = new Set(
		(
			await sql<{ street_id: number }[]>`SELECT street_id FROM plan_locks WHERE plan_id = ${planId}`
		).map((r) => r.street_id)
	);
	const activeTrucks = new Set(
		(await sql<{ id: number }[]>`SELECT id FROM trucks WHERE active`).map((r) => r.id)
	);
	const byRoute = new Map(routes.map((r) => [r.id, r]));
	const locks: Required<ProblemLocks> = { streets: {}, routes: {} };
	for (const r of routes) {
		if (r.locked && r.truck_id !== null && activeTrucks.has(r.truck_id))
			locks.routes[`t${r.truck_id}`] = [];
	}
	for (const t of tasks) {
		const r = byRoute.get(t.route_id);
		if (!r || r.truck_id === null || !activeTrucks.has(r.truck_id)) continue;
		const key = `t${r.truck_id}`;
		if (locks.routes[key]) {
			locks.routes[key].push({ street: String(t.street_id), dir: t.dir });
		} else if (mode === 'resequence' || lockedStreets.has(t.street_id)) {
			locks.streets[String(t.street_id)] = key;
		}
	}
	const [plan] = await sql<
		{ options: Record<string, unknown> }[]
	>`SELECT options FROM plans WHERE id = ${planId}`;
	const options = { ...plan.options, ...(timeLimitS ? { time_limit_s: timeLimitS } : {}) };
	if (mode === 'resequence' && !timeLimitS) options.time_limit_s = 4;
	const solution = await runSolver(locks, options, sql);
	const keep = new Map<number, RouteMeta>();
	for (const r of routes) {
		if (r.truck_id !== null)
			keep.set(r.truck_id, { number: r.number, color: r.color, locked: r.locked });
	}
	await sql.begin((tx) => storeRoutes(tx as unknown as Sql, planId, solution, keep));
}

export async function publishPlan(planId: number, sql: Sql = db()): Promise<void> {
	await sql.begin(async (tx) => {
		const [plan] = await tx<
			{ stale: boolean }[]
		>`SELECT stale FROM plans WHERE id = ${planId} FOR UPDATE`;
		if (!plan) fail(404, 'Plan not found');
		if (plan.stale) fail(409, 'Re-sequence the plan first: its directions are out of date.');
		await tx`UPDATE plans SET status = 'archived' WHERE status = 'published' AND id <> ${planId}`;
		await tx`
			UPDATE plans SET status = 'published', published_at = now(), updated_at = now()
			WHERE id = ${planId}`;
	});
}

export async function renamePlan(planId: number, name: string, sql: Sql = db()): Promise<void> {
	const rows =
		await sql`UPDATE plans SET name = ${name}, updated_at = now() WHERE id = ${planId} RETURNING id`;
	if (!rows.length) fail(404, 'Plan not found');
}

export async function deletePlan(planId: number, sql: Sql = db()): Promise<void> {
	await sql`DELETE FROM plans WHERE id = ${planId}`;
}

export async function publishedRouteForTruck(truckId: number, sql: Sql = db()) {
	const [row] = await sql<
		{
			plan_id: number;
			plan_name: string;
			published_at: string;
			route: Omit<PlanRoute, 'truck_name' | 'truck_size' | 'truck_id' | 'locked'>;
		}[]
	>`
		SELECT p.id AS plan_id, p.name AS plan_name, p.published_at,
			json_build_object('id', r.id, 'number', r.number, 'color', r.color, 'stats', r.stats,
				'path', r.path, 'legs', r.legs, 'instructions', r.instructions) AS route
		FROM plans p JOIN plan_routes r ON r.plan_id = p.id
		WHERE p.status = 'published' AND r.truck_id = ${truckId}`;
	return row ?? null;
}
