import { describe, expect, it } from 'vitest';
import { RateLimiter } from './ratelimit.js';
import { bool, ids, int, lonLat, num, obj, oneOf, str, ValidationError } from './validate.js';

describe('validate', () => {
	it('accepts good input', () => {
		expect(str('  Elm St ', 'name')).toBe('Elm St');
		expect(num('3.5', 'x')).toBe(3.5);
		expect(int(4, 'n', { min: 1 })).toBe(4);
		expect(bool(false, 'b')).toBe(false);
		expect(oneOf('small', 'size', ['small', 'large'] as const)).toBe('small');
		expect(ids([1, 2], 'ids')).toEqual([1, 2]);
		expect(lonLat([-72, 44], 'c')).toEqual([-72, 44]);
		expect(str(undefined, 'x', { optional: true })).toBeUndefined();
		expect(obj({ a: 1 })).toEqual({ a: 1 });
	});

	it('rejects bad input with a readable message', () => {
		expect(() => str(undefined, 'name')).toThrow('name is required');
		expect(() => num('abc', 'speed')).toThrow('speed must be a number');
		expect(() => int(1.5, 'lanes')).toThrow(ValidationError);
		expect(() => num(5, 'p', { max: 3 })).toThrow('p must be ≤ 3');
		expect(() => oneOf('huge', 'size', ['small'] as const)).toThrow('size must be one of small');
		expect(() => ids('1', 'ids')).toThrow('ids must be a list');
		expect(() => lonLat([200, 0], 'c')).toThrow();
		expect(() => obj([])).toThrow('body must be an object');
		expect(() => str('x'.repeat(600), 'n')).toThrow('n is too long');
	});
});

describe('RateLimiter', () => {
	it('blocks after the limit and forgets old hits', () => {
		const rl = new RateLimiter(2, 1000);
		rl.hit('a', 0);
		rl.hit('a', 10);
		expect(rl.blocked('a', 20)).toBe(true);
		expect(rl.blocked('a', 2000)).toBe(false);
		rl.hit('b', 0);
		rl.reset('b');
		expect(rl.blocked('b', 1)).toBe(false);
	});
});
