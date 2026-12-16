import { db, type Sql } from './db';

const files = import.meta.glob<string>('/migrations/*.sql', {
	query: '?raw',
	import: 'default',
	eager: true
});

export const migrations = Object.entries(files)
	.map(([path, text]) => ({
		version: path
			.split('/')
			.pop()!
			.replace(/\.sql$/, ''),
		text
	}))
	.sort((a, b) => a.version.localeCompare(b.version));

/** Apply pending migrations in order, once, even when several app instances start together. */
export async function migrate(sql: Sql = db()): Promise<string[]> {
	await sql`
		CREATE TABLE IF NOT EXISTS schema_migrations (
			version text PRIMARY KEY,
			applied_at timestamptz NOT NULL DEFAULT now()
		)`;
	return sql.begin(async (tx) => {
		await tx`SELECT pg_advisory_xact_lock(7461322)`;
		const rows = await tx<{ version: string }[]>`SELECT version FROM schema_migrations`;
		const done = new Set(rows.map((r) => r.version));
		const applied: string[] = [];
		for (const m of migrations) {
			if (done.has(m.version)) continue;
			await tx.unsafe(m.text);
			await tx`INSERT INTO schema_migrations (version) VALUES (${m.version})`;
			applied.push(m.version);
		}
		return applied;
	});
}
