/**
 * Follow a plow route from GPS fixes: where on the route the truck is, which instruction
 * applies and how far the next maneuver is. Plow routes often drive a street twice (once per
 * side), so matching searches forward from the last position and uses the heading, instead
 * of snapping to the nearest piece of road.
 */
import type { Instruction, LonLat } from './types.js';

const R = 6_371_008.8;
const rad = (d: number) => (d * Math.PI) / 180;

export function haversine(a: LonLat, b: LonLat): number {
	const dLat = rad(b[1] - a[1]);
	const dLon = rad(b[0] - a[0]);
	const h =
		Math.sin(dLat / 2) ** 2 + Math.cos(rad(a[1])) * Math.cos(rad(b[1])) * Math.sin(dLon / 2) ** 2;
	return 2 * R * Math.asin(Math.min(1, Math.sqrt(h)));
}

export function bearing(a: LonLat, b: LonLat): number {
	const y = Math.sin(rad(b[0] - a[0])) * Math.cos(rad(b[1]));
	const x =
		Math.cos(rad(a[1])) * Math.sin(rad(b[1])) -
		Math.sin(rad(a[1])) * Math.cos(rad(b[1])) * Math.cos(rad(b[0] - a[0]));
	return ((Math.atan2(y, x) * 180) / Math.PI + 360) % 360;
}

function angleDiff(a: number, b: number): number {
	const d = Math.abs(a - b) % 360;
	return d > 180 ? 360 - d : d;
}

/** Closest point on segment a-b to p, in a local metric frame: [distance m, fraction 0..1]. */
export function projectOnSegment(p: LonLat, a: LonLat, b: LonLat): [number, number] {
	const kx = Math.cos(rad(p[1])) * 111_320;
	const ky = 110_574;
	const ax = (a[0] - p[0]) * kx;
	const ay = (a[1] - p[1]) * ky;
	const bx = (b[0] - p[0]) * kx;
	const by = (b[1] - p[1]) * ky;
	const dx = bx - ax;
	const dy = by - ay;
	const len2 = dx * dx + dy * dy;
	const t = len2 === 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2));
	return [Math.hypot(ax + t * dx, ay + t * dy), t];
}

export interface Progress {
	/** index of the path segment the truck is on (segment i joins path[i] and path[i+1]) */
	segment: number;
	/** metres driven along the route */
	along: number;
	instruction: number;
	toNext: number;
	fraction: number;
	offRoute: boolean;
	distanceFromRoute: number;
}

export class RouteTracker {
	readonly cumulative: number[];
	readonly total: number;
	private segment = 0;
	private misses = 0;

	constructor(
		readonly path: LonLat[],
		readonly instructions: Instruction[],
		readonly lookAheadM = 2000,
		readonly offRouteM = 50
	) {
		this.cumulative = [0];
		for (let i = 1; i < path.length; i++) {
			this.cumulative.push(this.cumulative[i - 1] + haversine(path[i - 1], path[i]));
		}
		this.total = this.cumulative.at(-1) ?? 0;
	}

	instructionAt(segment: number): number {
		let idx = 0;
		for (let i = 0; i < this.instructions.length; i++) {
			if (this.instructions[i].path_index <= segment) idx = i;
			else break;
		}
		return idx;
	}

	private search(p: LonLat, from: number, to: number, heading: number | null) {
		let best = { seg: -1, dist: Infinity, t: 0, score: Infinity };
		for (let i = Math.max(0, from); i < Math.min(this.path.length - 1, to); i++) {
			const [dist, t] = projectOnSegment(p, this.path[i], this.path[i + 1]);
			let score = dist + (i - this.segment) * 0.002;
			if (heading !== null) {
				const diff = angleDiff(heading, bearing(this.path[i], this.path[i + 1]));
				if (diff > 75) continue;
				score += diff * 0.2;
			}
			if (score < best.score) best = { seg: i, dist, t, score };
		}
		return best;
	}

	update(p: LonLat, heading: number | null = null, speedMps: number | null = null): Progress {
		const useHeading = heading !== null && (speedMps ?? 0) > 2 ? heading : null;
		let end = this.segment;
		while (
			end < this.path.length - 1 &&
			this.cumulative[end] - this.cumulative[this.segment] < this.lookAheadM
		)
			end++;
		let best = this.search(p, this.segment - 3, end + 1, useHeading);
		if (best.seg < 0 || best.dist > this.offRouteM) {
			this.misses++;
			// After a GPS gap or a detour, look at the whole route once.
			if (this.misses >= 3) {
				const wide = this.search(p, 0, this.path.length, useHeading);
				if (wide.seg >= 0 && wide.dist <= this.offRouteM) best = wide;
			}
		}
		if (best.seg >= 0 && best.dist <= this.offRouteM) {
			this.segment = best.seg;
			this.misses = 0;
		}
		const seg = this.segment;
		const t = best.seg === seg ? best.t : 0;
		const segLen = (this.cumulative[seg + 1] ?? this.cumulative[seg]) - this.cumulative[seg];
		const along = this.cumulative[seg] + t * segLen;
		const instruction = this.instructionAt(seg);
		const next = this.instructions[instruction + 1];
		const toNext = next ? Math.max(0, this.cumulative[next.path_index] - along) : 0;
		return {
			segment: seg,
			along,
			instruction,
			toNext,
			fraction: this.total ? along / this.total : 0,
			offRoute: this.misses >= 3,
			distanceFromRoute: best.dist
		};
	}

	/** Point at `metres` along the route, with the heading there (used by the demo drive). */
	pointAt(metres: number): { point: LonLat; heading: number; segment: number } {
		const m = Math.max(0, Math.min(this.total, metres));
		let i = 0;
		while (i < this.path.length - 2 && this.cumulative[i + 1] < m) i++;
		const a = this.path[i];
		const b = this.path[i + 1] ?? a;
		const len = this.cumulative[i + 1] - this.cumulative[i] || 1;
		const t = (m - this.cumulative[i]) / len;
		return {
			point: [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t],
			heading: bearing(a, b),
			segment: i
		};
	}
}
