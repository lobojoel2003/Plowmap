import { describe, expect, it } from 'vitest';
import {
	angleDiff,
	binsBetween,
	chooseCandidate,
	coverageFromTrack,
	isPlowed,
	matchTrack,
	popcount,
	type Candidate,
	type GpsPoint
} from './matching.js';

const street = (id: number, over: Partial<Candidate> = {}): Candidate => ({
	street_id: id,
	frac: 0.5,
	dist: 5,
	bearing: 90,
	oneway: false,
	length_m: 200,
	start: [0, 0],
	end: [0.0025, 0],
	...over
});

const fix = (lon: number, s: number, over: Partial<GpsPoint> = {}): GpsPoint => ({
	lat: 0,
	lon,
	ts: new Date(Date.UTC(2026, 11, 16, 7, 0, s)),
	speed_mps: 8,
	heading_deg: 90,
	accuracy_m: 5,
	plow_down: true,
	...over
});

describe('bins', () => {
	it('builds masks and counts bits', () => {
		expect(binsBetween(0, 1)).toBe(0b1111111111);
		expect(binsBetween(0.25, 0.05)).toBe(0b111);
		expect(popcount(0b1011)).toBe(3);
		expect(angleDiff(350, 10)).toBe(20);
	});

	it('decides when a street is plowed', () => {
		expect(isPlowed(0, 30)).toBe(false);
		expect(isPlowed(1, 30)).toBe(true);
		expect(isPlowed(0b111111, 200)).toBe(false);
		expect(isPlowed(0b1111111, 200)).toBe(true);
	});
});

describe('chooseCandidate', () => {
	it('prefers the street the truck is heading along', () => {
		const across = street(1, { dist: 3, bearing: 0 });
		const along = street(2, { dist: 8, bearing: 270 });
		expect(chooseCandidate(fix(0, 0), [across, along])?.street_id).toBe(2);
	});

	it('respects one-way direction and distance limits', () => {
		expect(
			chooseCandidate(fix(0, 0, { heading_deg: 270 }), [street(1, { oneway: true })])
		).toBeNull();
		expect(chooseCandidate(fix(0, 0), [street(1, { dist: 40 })])).toBeNull();
		// heading ignored when parked
		expect(
			chooseCandidate(fix(0, 0, { speed_mps: 0 }), [street(1, { bearing: 0 })])?.street_id
		).toBe(1);
	});
});

describe('coverageFromTrack', () => {
	it('fills the stretch between consecutive fixes', () => {
		const track = matchTrack(
			[fix(0.0001, 0), fix(0.0012, 10), fix(0.0024, 20)],
			new Map([
				[0, [street(7, { frac: 0.02 })]],
				[1, [street(7, { frac: 0.5 })]],
				[2, [street(7, { frac: 0.97 })]]
			])
		);
		const cov = coverageFromTrack(track);
		expect(cov.get(7)?.bins).toBe(0b1111111111);
		expect(isPlowed(cov.get(7)!.bins, 200)).toBe(true);
	});

	it('ignores blade-up fixes and long gaps', () => {
		const track = matchTrack(
			[fix(0.0001, 0), fix(0.0024, 120), fix(0.0025, 121, { plow_down: false })],
			new Map([
				[0, [street(7, { frac: 0.02 })]],
				[1, [street(7, { frac: 0.97 })]],
				[2, [street(7, { frac: 0.99 })]]
			])
		);
		expect(popcount(coverageFromTrack(track).get(7)!.bins)).toBe(2);
	});

	it('finishes a street and starts the next at an intersection', () => {
		const a = street(1, { frac: 0.6, start: [0, 0], end: [0.0025, 0] });
		const b = street(2, { frac: 0.4, start: [0.0025, 0], end: [0.0025, 0.0025], bearing: 0 });
		const track = matchTrack(
			[fix(0.0015, 0), fix(0.0025, 10, { lat: 0.001, heading_deg: 0 })],
			new Map([
				[0, [a]],
				[1, [b]]
			])
		);
		const cov = coverageFromTrack(track);
		expect(cov.get(1)?.bins).toBe(binsBetween(0.6, 1));
		expect(cov.get(2)?.bins).toBe(binsBetween(0, 0.4));
	});

	it('skips inaccurate fixes', () => {
		const track = matchTrack([fix(0, 0, { accuracy_m: 120 })], new Map([[0, [street(1)]]]));
		expect(track[0].match).toBeNull();
	});
});
