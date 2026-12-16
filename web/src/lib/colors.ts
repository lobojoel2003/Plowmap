/** Route palette (shared with the solver's GeoJSON export). Distinct for colour-blind viewers. */
export const ROUTE_COLORS = [
	'#2f80ed',
	'#eb5757',
	'#27ae60',
	'#f2994a',
	'#9b51e0',
	'#00a6a6',
	'#d4a100',
	'#e0559b',
	'#5d6d7e',
	'#8a5a00'
];

export function routeColor(number: number): string {
	return ROUTE_COLORS[(Math.max(1, number) - 1) % ROUTE_COLORS.length];
}

export const PRIORITY_COLORS: Record<1 | 2 | 3, string> = {
	1: '#d64545',
	2: '#e8a33d',
	3: '#5b8def'
};

export const PRIORITY_LABELS: Record<1 | 2 | 3, string> = {
	1: 'Priority 1 · first',
	2: 'Priority 2 · next',
	3: 'Priority 3 · local'
};

/** Public map buckets for "time since plowed". */
export const PLOWED_BUCKETS = [
	{ maxMin: 60, color: '#0b5cad', label: 'Plowed in the last hour' },
	{ maxMin: 180, color: '#3d8fe0', label: '1–3 hours ago' },
	{ maxMin: 360, color: '#8bbcef', label: '3–6 hours ago' },
	{ maxMin: Infinity, color: '#bccbdc', label: 'More than 6 hours ago' }
] as const;

export const NOT_PLOWED_COLOR = '#f08a24';
export const NOT_MAINTAINED_COLOR = '#9aa5b1';

export function plowedColor(minutesAgo: number | null): string {
	if (minutesAgo === null) return NOT_PLOWED_COLOR;
	return PLOWED_BUCKETS.find((b) => minutesAgo < b.maxMin)?.color ?? NOT_PLOWED_COLOR;
}
