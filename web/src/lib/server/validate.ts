/** Minimal input validation for JSON request bodies. Each helper throws {@link ValidationError}. */
export class ValidationError extends Error {}

type Opts = { optional?: boolean };

function missing(name: string): never {
	throw new ValidationError(`${name} is required`);
}

export function isObject(v: unknown): v is Record<string, unknown> {
	return typeof v === 'object' && v !== null && !Array.isArray(v);
}

export function obj(v: unknown, name = 'body'): Record<string, unknown> {
	if (!isObject(v)) throw new ValidationError(`${name} must be an object`);
	return v;
}

export function str(v: unknown, name: string, o: Opts & { max?: number; min?: number } = {}) {
	if (v === undefined || v === null) return o.optional ? undefined : missing(name);
	if (typeof v !== 'string') throw new ValidationError(`${name} must be text`);
	const s = v.trim();
	if (o.min !== undefined && s.length < o.min)
		throw new ValidationError(`${name} must be at least ${o.min} characters`);
	if (s.length > (o.max ?? 500)) throw new ValidationError(`${name} is too long`);
	return s;
}

export function num(v: unknown, name: string, o: Opts & { min?: number; max?: number } = {}) {
	if (v === undefined || v === null || v === '') return o.optional ? undefined : missing(name);
	const n = typeof v === 'string' ? Number(v) : v;
	if (typeof n !== 'number' || !Number.isFinite(n))
		throw new ValidationError(`${name} must be a number`);
	if (o.min !== undefined && n < o.min) throw new ValidationError(`${name} must be ≥ ${o.min}`);
	if (o.max !== undefined && n > o.max) throw new ValidationError(`${name} must be ≤ ${o.max}`);
	return n;
}

export function int(v: unknown, name: string, o: Opts & { min?: number; max?: number } = {}) {
	const n = num(v, name, o);
	if (n !== undefined && !Number.isInteger(n))
		throw new ValidationError(`${name} must be a whole number`);
	return n;
}

export function bool(v: unknown, name: string, o: Opts = {}) {
	if (v === undefined || v === null) return o.optional ? undefined : missing(name);
	if (typeof v !== 'boolean') throw new ValidationError(`${name} must be true or false`);
	return v;
}

export function oneOf<T extends string>(
	v: unknown,
	name: string,
	values: readonly T[],
	o: Opts = {}
) {
	if (v === undefined || v === null) return o.optional ? undefined : missing(name);
	if (typeof v !== 'string' || !(values as readonly string[]).includes(v))
		throw new ValidationError(`${name} must be one of ${values.join(', ')}`);
	return v as T;
}

export function ids(v: unknown, name: string, max = 20000): number[] {
	if (!Array.isArray(v)) throw new ValidationError(`${name} must be a list`);
	if (v.length > max) throw new ValidationError(`${name} has too many entries`);
	return v.map((x, i) => int(x, `${name}[${i}]`, { min: 1 }) as number);
}

export function lonLat(v: unknown, name: string): [number, number] {
	if (!Array.isArray(v) || v.length !== 2) throw new ValidationError(`${name} must be [lon, lat]`);
	return [
		num(v[0], `${name} longitude`, { min: -180, max: 180 }) as number,
		num(v[1], `${name} latitude`, { min: -90, max: 90 }) as number
	];
}
