/** Runtime configuration, read from the environment on every access so tests can change it. */
export const env = {
	get databaseUrl(): string {
		return process.env.DATABASE_URL ?? 'postgres://plowmap:plowmap@localhost:5432/plowmap';
	},
	get solverUrl(): string {
		return (process.env.SOLVER_URL ?? 'http://localhost:8000').replace(/\/+$/, '');
	},
	/** Password for the public works director. Admin sign-in is disabled while it is empty. */
	get adminPassword(): string {
		return process.env.ADMIN_PASSWORD ?? '';
	},
	get runMigrations(): boolean {
		return process.env.PLOWMAP_MIGRATE !== 'false';
	},
	get poolMax(): number {
		return Number(process.env.DATABASE_POOL_MAX ?? 10);
	}
};
