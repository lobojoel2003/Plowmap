import type { Instruction, LonLat, RouteStats, Storm, TruckSize, Units } from './types.js';

export interface DriverTruck {
	id: number;
	name: string;
	size: TruckSize;
}

export interface DriverRoute {
	plan: { id: number; name: string; published_at: string };
	truck: DriverTruck;
	route: {
		id: number;
		number: number;
		color: string;
		stats: RouteStats;
		path: LonLat[];
		instructions: Instruction[];
	};
	bbox: [number, number, number, number] | null;
	style_url: string | null;
	storm: Storm | null;
	units: Units;
}

export interface QueuedPoint {
	lat: number;
	lon: number;
	ts: string;
	speed_mps: number | null;
	heading_deg: number | null;
	accuracy_m: number | null;
	plow_down: boolean;
}

/** Plow and deadhead stretches of a route, from its instructions. */
export function routeStretches(path: LonLat[], instructions: Instruction[]) {
	const features = [];
	for (let i = 0; i < instructions.length; i++) {
		const from = instructions[i].path_index;
		const to = instructions[i + 1]?.path_index ?? path.length - 1;
		if (to <= from) continue;
		features.push({
			type: 'Feature' as const,
			properties: { plow: instructions[i].plow, index: i },
			geometry: { type: 'LineString' as const, coordinates: path.slice(from, to + 1) }
		});
	}
	return { type: 'FeatureCollection' as const, features };
}
