import { error, isHttpError, json, type RequestEvent } from '@sveltejs/kit';
import { ValidationError } from './validate';

/** Throw an HTTP error with a JSON `{message}` body. */
export function fail(status: number, message: string): never {
	error(status, message);
}

export async function readJson(request: Request, maxBytes = 25_000_000): Promise<unknown> {
	const type = request.headers.get('content-type') ?? '';
	if (!type.includes('application/json')) fail(415, 'Send JSON (Content-Type: application/json)');
	const length = Number(request.headers.get('content-length') ?? 0);
	if (length > maxBytes) fail(413, 'Request body is too large');
	try {
		return await request.json();
	} catch {
		fail(400, 'Request body is not valid JSON');
	}
}

type Handler<E extends RequestEvent> = (event: E) => Promise<Response> | Response;

/** Wrap an API handler so every error, expected or not, becomes a JSON `{message}` response. */
export function api<E extends RequestEvent>(handler: Handler<E>): Handler<E> {
	return async (event) => {
		try {
			return await handler(event);
		} catch (err) {
			if (isHttpError(err)) {
				return json({ message: err.body.message }, { status: err.status });
			}
			if (err instanceof ValidationError) {
				return json({ message: err.message }, { status: 400 });
			}
			console.error(`[api] ${event.request.method} ${event.url.pathname}`, err);
			return json({ message: 'Something went wrong on the server' }, { status: 500 });
		}
	};
}
