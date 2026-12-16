/** Browser-side JSON client for the Plowmap API. */
export class ApiError extends Error {
	constructor(
		readonly status: number,
		message: string
	) {
		super(message);
	}
}

export async function api<T = unknown>(
	path: string,
	init: { method?: string; body?: unknown } = {}
): Promise<T> {
	const res = await fetch(path, {
		method: init.method ?? (init.body === undefined ? 'GET' : 'POST'),
		headers: init.body === undefined ? undefined : { 'content-type': 'application/json' },
		body: init.body === undefined ? undefined : JSON.stringify(init.body)
	});
	if (res.status === 204) return undefined as T;
	const data = (await res.json().catch(() => ({}))) as { message?: string };
	if (!res.ok) throw new ApiError(res.status, data.message ?? res.statusText);
	return data as T;
}
