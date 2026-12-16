import type { Geometry } from 'geojson';

export type TruckSize = 'small' | 'medium' | 'large';
export type Units = 'imperial' | 'metric';
export type LonLat = [number, number];

export interface Settings {
	townName: string;
	units: Units;
	center: LonLat;
	zoom: number;
	basemapStyleUrl: string;
	dataAttribution: string;
	publicShowTrucks: boolean;
	maxShiftMin: number;
	timeLimitS: number;
	saltRateKgPerLaneKm: number;
}

export interface StreetProps {
	id: number;
	name: string;
	highway: string;
	priority: 1 | 2 | 3;
	tags: string[];
	required: boolean;
	oneway: boolean;
	cul_de_sac: boolean;
	lanes: number;
	passes: 1 | 2 | null;
	max_truck: TruckSize | null;
	speed_kph: number | null;
	length_m: number;
	notes: string;
}

export interface Truck {
	id: number;
	name: string;
	size: TruckSize;
	depot_id: number | null;
	salt_capacity_kg: number;
	plow_speed_kph: number;
	deadhead_speed_kph: number;
	max_shift_min: number | null;
	active: boolean;
	has_pin: boolean;
}

export interface Facility {
	id: number;
	name: string;
	lon: number;
	lat: number;
}

export interface RouteStats {
	duration_min: number;
	plow_km: number;
	deadhead_km: number;
	salt_kg: number;
	refills: number;
	streets: number;
	priority_late_min: number;
	over_shift_min?: number;
}

export interface Instruction {
	index: number;
	type: 'depart' | 'turn' | 'continue' | 'uturn' | 'blade_down' | 'blade_up' | 'refill' | 'arrive';
	modifier: string | null;
	text: string;
	name: string;
	distance_m: number;
	plow: boolean;
	path_index: number;
	location: LonLat;
	street_ids: string[];
}

export interface Leg {
	kind: 'plow' | 'deadhead';
	street: string;
	name: string;
	from: number;
	to: number;
}

export interface PlanStats {
	makespan_min?: number;
	total_min?: number;
	balance?: number;
	method?: string;
	iterations?: number;
	solve_s?: number;
}

export interface PlanRoute {
	id: number;
	number: number;
	truck_id: number | null;
	truck_name: string;
	truck_size: TruckSize | null;
	color: string;
	locked: boolean;
	stats: RouteStats;
	path: LonLat[];
	legs: Leg[];
	instructions: Instruction[];
}

export interface PlanSummary {
	id: number;
	name: string;
	status: 'draft' | 'published' | 'archived';
	stale: boolean;
	stats: PlanStats;
	created_at: string;
	updated_at: string;
	published_at: string | null;
}

export interface PlanDetail extends PlanSummary {
	routes: PlanRoute[];
	/** street id -> route number */
	assignments: Record<string, number>;
	locks: number[];
	warnings: string[];
	unassigned: { street: string; reason: string }[];
}

export interface Storm {
	id: number;
	name: string;
	started_at: string;
	ended_at: string | null;
}

export interface Coverage {
	plowed: number;
	total: number;
	pct: number;
}

export interface PublicStatus {
	town: {
		name: string;
		units: Units;
		center: LonLat;
		zoom: number;
		basemap: string;
		attribution: string;
	};
	storm: Storm | null;
	coverage: Coverage;
	updated_at: string;
}

export interface Feature<G = Geometry, P = Record<string, unknown>> {
	type: 'Feature';
	id?: number | string;
	geometry: G;
	properties: P;
}

export interface FeatureCollection<G = Geometry, P = Record<string, unknown>> {
	type: 'FeatureCollection';
	features: Feature<G, P>[];
}
