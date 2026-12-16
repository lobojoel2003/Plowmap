import postgres from 'postgres';
import { env } from './env';

/** int8 columns (ids, counts) as numbers: a town never gets near 2^53 rows. */
const bigintAsNumber = {
	to: 20,
	from: [20],
	serialize: (x: number) => String(x),
	parse: (x: string) => Number(x)
};

function connect() {
	return postgres(env.databaseUrl, {
		max: env.poolMax,
		idle_timeout: 30,
		connect_timeout: 10,
		onnotice: () => {},
		types: { bigint: bigintAsNumber }
	});
}

export type Sql = ReturnType<typeof connect>;

let client: Sql | null = null;

export function db(): Sql {
	client ??= connect();
	return client;
}

export async function closeDb(): Promise<void> {
	const current = client;
	client = null;
	await current?.end({ timeout: 5 });
}
