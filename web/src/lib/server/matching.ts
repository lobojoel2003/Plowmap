/**
 * Turn GPS breadcrumbs into plowed streets.
 *
 * Each blade-down fix is matched to a nearby street (distance and heading), consecutive fixes
 * fill in the stretch between them, and a street counts as plowed once the blade has been down
 * along 70 % of its length. Coverage is stored as a 10-bin bitmask per street and storm, so
 * batches can arrive late, out of order or twice.
 */
import type { LonLat } from '#lib/types.js';

export const BINS = 10;
export const PLOWED_BINS = 7;
export const SHORT_STREET_M = 60;
export const MAX_MATCH_M = 25;
export const MAX_GAP_S = 30;
export const MAX_ACCURACY_M = 50;

export interface GpsPoint {
	lat: number;
	lon: number;
	ts: Date;
	speed_mps?: number | null;
	heading_deg?: number | null;
	accuracy_m?: number | null;
	plow_down: boolean;
}

export interface Candidate {
	street_id: number;
	frac: number;
	dist: number;
	/** bearing of the street at the matched point, degrees from north, or null if unknown */
	bearing: number | null;
	oneway: boolean;
	length_m: number;
	start: LonLat;
	end: LonLat;
}

export interface MatchedPoint {
	point: GpsPoint;
	match: Candidate | null;
}

export function angleDiff(a: number, b: number): number {
	const d = Math.abs(((a - b) % 360) + 360) % 360;
	return d > 180 ? 360 - d : d;
}

/** Pick the street a fix belongs to, or null when nothing fits. */
export function chooseCandidate(
	p: GpsPoint,
	candidates: Candidate[],
	previousStreet: number | null = null
): Candidate | null {
	let best: Candidate | null = null;
	let bestScore = Infinity;
	const moving = (p.speed_mps ?? 0) > 1.5 && p.heading_deg !== null && p.heading_deg !== undefined;
	for (const c of candidates) {
		if (c.dist > MAX_MATCH_M) continue;
		let score = c.dist;
		if (moving && c.bearing !== null) {
			const forward = angleDiff(p.heading_deg as number, c.bearing);
			const diff = c.oneway ? forward : Math.min(forward, 180 - forward);
			if (diff > 60) continue;
			score += diff * 0.25;
		}
		if (previousStreet !== null && c.street_id === previousStreet) score -= 4;
		if (score < bestScore) {
			bestScore = score;
			best = c;
		}
	}
	return best;
}

export function binOf(frac: number): number {
	return Math.min(BINS - 1, Math.max(0, Math.floor(frac * BINS)));
}

/** Bitmask of the bins between two positions along a street (inclusive). */
export function binsBetween(a: number, b: number): number {
	const lo = binOf(Math.min(a, b));
	const hi = binOf(Math.max(a, b));
	let mask = 0;
	for (let i = lo; i <= hi; i++) mask |= 1 << i;
	return mask;
}

export function popcount(mask: number): number {
	let n = 0;
	let m = mask;
	while (m) {
		m &= m - 1;
		n++;
	}
	return n;
}

export function isPlowed(bins: number, lengthM: number): boolean {
	if (bins === 0) return false;
	return lengthM < SHORT_STREET_M || popcount(bins) >= PLOWED_BINS;
}

function sq(a: LonLat, b: LonLat): number {
	const kx = Math.cos((a[1] * Math.PI) / 180);
	return ((a[0] - b[0]) * kx) ** 2 + (a[1] - b[1]) ** 2;
}

export interface StreetCoverage {
	bins: number;
	lastTs: Date;
	length_m: number;
}

/** Coverage per street from time-ordered, matched fixes. Only blade-down fixes count. */
export function coverageFromTrack(track: MatchedPoint[]): Map<number, StreetCoverage> {
	const out = new Map<number, StreetCoverage>();
	const add = (c: Candidate, mask: number, ts: Date) => {
		const cur = out.get(c.street_id);
		if (cur) {
			cur.bins |= mask;
			if (ts > cur.lastTs) cur.lastTs = ts;
		} else {
			out.set(c.street_id, { bins: mask, lastTs: ts, length_m: c.length_m });
		}
	};
	for (let i = 0; i < track.length; i++) {
		const { point, match } = track[i];
		if (!point.plow_down || !match) continue;
		add(match, binsBetween(match.frac, match.frac), point.ts);
		if (i === 0) continue;
		const prev = track[i - 1];
		if (!prev.match || !prev.point.plow_down) continue;
		const gap = (point.ts.getTime() - prev.point.ts.getTime()) / 1000;
		if (gap <= 0 || gap > MAX_GAP_S) continue;
		if (prev.match.street_id === match.street_id) {
			add(match, binsBetween(prev.match.frac, match.frac), point.ts);
			continue;
		}
		// Crossed an intersection: finish the previous street and start the new one.
		const here: LonLat = [point.lon, point.lat];
		const there: LonLat = [prev.point.lon, prev.point.lat];
		const exitFrac = sq(here, prev.match.start) < sq(here, prev.match.end) ? 0 : 1;
		add(prev.match, binsBetween(prev.match.frac, exitFrac), prev.point.ts);
		const entryFrac = sq(there, match.start) < sq(there, match.end) ? 0 : 1;
		add(match, binsBetween(entryFrac, match.frac), point.ts);
	}
	return out;
}

/** Match a whole track, preferring to stay on the street of the previous fix. */
export function matchTrack(
	points: GpsPoint[],
	candidates: Map<number, Candidate[]>
): MatchedPoint[] {
	const out: MatchedPoint[] = [];
	let prevStreet: number | null = null;
	points.forEach((point, i) => {
		const usable =
			point.accuracy_m === null ||
			point.accuracy_m === undefined ||
			point.accuracy_m <= MAX_ACCURACY_M;
		const match = usable ? chooseCandidate(point, candidates.get(i) ?? [], prevStreet) : null;
		prevStreet = match?.street_id ?? prevStreet;
		out.push({ point, match });
	});
	return out;
}
