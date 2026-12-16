import { fail } from './http';
import { env } from './env';

export interface SolverHealth {
	status: string;
	version: string;
	build: string;
	ortools: boolean;
	osm: boolean;
}

/** Call the solver service. Failures become a 502 with the solver's own explanation. */
export async function solver<T>(path: string, body?: unknown, timeoutMs = 120_000): Promise<T> {
	let res: Response;
	try {
		res = await fetch(`${env.solverUrl}${path}`, {
			method: body === undefined ? 'GET' : 'POST',
			headers: body === undefined ? undefined : { 'content-type': 'application/json' },
			body: body === undefined ? undefined : JSON.stringify(body),
			signal: AbortSignal.timeout(timeoutMs)
		});
	} catch (err) {
		const reason =
			err instanceof Error && err.name === 'TimeoutError' ? 'timed out' : 'is not reachable';
		fail(502, `The route solver ${reason} (${env.solverUrl}).`);
	}
	if (!res.ok) {
		let detail = res.statusText;
		try {
			const data = (await res.json()) as { detail?: unknown };
			if (typeof data.detail === 'string') detail = data.detail;
			else if (Array.isArray(data.detail)) detail = JSON.stringify(data.detail[0]);
		} catch {
			/* keep status text */
		}
		fail(res.status >= 500 ? 502 : 422, `Solver: ${detail}`);
	}
	return (await res.json()) as T;
}

export async function solverHealth(): Promise<SolverHealth | null> {
	try {
		return await solver<SolverHealth>('/health', undefined, 3000);
	} catch {
		return null;
	}
}
