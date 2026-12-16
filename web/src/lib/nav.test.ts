import { describe, expect, it } from 'vitest';
import { RouteTracker, bearing, haversine, projectOnSegment } from './nav.js';
import type { Instruction, LonLat } from './types.js';

const m = (x: number, y: number): LonLat => [-72 + x / 80_077, 44 + y / 111_143];

function ins(index: number, path_index: number, plow = true): Instruction {
	return {
		index,
		type: index === 0 ? 'depart' : 'turn',
		modifier: null,
		text: `step ${index}`,
		name: 'Main St',
		distance_m: 0,
		plow,
		path_index,
		location: [0, 0],
		street_ids: []
	};
}

describe('geometry', () => {
	it('measures and orients', () => {
		expect(haversine(m(0, 0), m(0, 100))).toBeCloseTo(100, -0.5);
		expect(bearing(m(0, 0), m(0, 100))).toBeCloseTo(0, 0);
		expect(bearing(m(0, 0), m(100, 0))).toBeCloseTo(90, 0);
		const [d, t] = projectOnSegment(m(50, 10), m(0, 0), m(100, 0));
		expect(d).toBeCloseTo(10, 0);
		expect(t).toBeCloseTo(0.5, 1);
	});
});

describe('RouteTracker', () => {
	// out along Main St (east), turn around, come back west on the same street
	const path = [m(0, 0), m(200, 0), m(400, 0), m(200, 0), m(0, 0)];
	const instructions = [ins(0, 0), ins(1, 2), ins(2, 4, false)];

	it('tracks progress and the next maneuver', () => {
		const tr = new RouteTracker(path, instructions);
		const p = tr.update(m(100, 3), 90, 8);
		expect(p.segment).toBe(0);
		expect(p.instruction).toBe(0);
		expect(p.toNext).toBeCloseTo(300, -1);
		expect(p.offRoute).toBe(false);
		expect(tr.total).toBeCloseTo(800, -1);
	});

	it('uses heading to tell the way back from the way out', () => {
		const tr = new RouteTracker(path, instructions);
		tr.update(m(300, 0), 90, 8);
		const back = tr.update(m(300, -3), 270, 8);
		expect(back.segment).toBe(2);
		expect(back.instruction).toBe(1);
		expect(back.along).toBeGreaterThan(400);
	});

	it('flags off-route after repeated misses and recovers', () => {
		const tr = new RouteTracker(path, instructions);
		tr.update(m(50, 0));
		for (let i = 0; i < 3; i++) tr.update(m(150, 300));
		expect(tr.update(m(150, 300)).offRoute).toBe(true);
		expect(tr.update(m(160, 2)).offRoute).toBe(false);
	});

	it('interpolates points along the route', () => {
		const tr = new RouteTracker(path, instructions);
		const { point, heading } = tr.pointAt(100);
		expect(haversine(point, m(100, 0))).toBeLessThan(2);
		expect(heading).toBeCloseTo(90, 0);
		expect(tr.pointAt(10_000).segment).toBe(path.length - 2);
	});
});
