import type {
	ExpressionSpecification,
	FilterSpecification,
	StyleSpecification
} from '@maplibre/maplibre-gl-style-spec';
import type { FeatureCollection as GeoJSONFeatureCollection, Geometry } from 'geojson';
import type { Map as MapLibreMap } from 'maplibre-gl';
import type { FeatureCollection } from '#lib/types.js';

export const PLAIN_BACKGROUND = '#e9edf1';

/** A remote basemap style, or a plain offline style that only shows Plowmap's own layers. */
export function baseStyle(basemapUrl: string): StyleSpecification | string {
	if (basemapUrl) return basemapUrl;
	return {
		version: 8,
		sources: {},
		layers: [
			{ id: 'background', type: 'background', paint: { 'background-color': PLAIN_BACKGROUND } }
		]
	};
}

/** Town line, water and parks. On a real basemap only the town line is drawn. */
export function addOverlayLayers(map: MapLibreMap, overlays: FeatureCollection, plain: boolean) {
	map.addSource('overlays', { type: 'geojson', data: overlays as GeoJSONFeatureCollection });
	const kind = (k: string): FilterSpecification => ['==', ['get', 'kind'], k];
	if (plain) {
		map.addLayer({
			id: 'ov-land',
			type: 'fill',
			source: 'overlays',
			filter: kind('boundary'),
			paint: { 'fill-color': '#f6f6f1' }
		});
		map.addLayer({
			id: 'ov-park',
			type: 'fill',
			source: 'overlays',
			filter: kind('park'),
			paint: { 'fill-color': '#d5ead0', 'fill-outline-color': '#bcdcb4' }
		});
		map.addLayer({
			id: 'ov-water',
			type: 'fill',
			source: 'overlays',
			filter: kind('water'),
			paint: { 'fill-color': '#b6d8f2' }
		});
	}
	map.addLayer({
		id: 'ov-boundary',
		type: 'line',
		source: 'overlays',
		filter: kind('boundary'),
		paint: {
			'line-color': '#8494a8',
			'line-width': ['interpolate', ['linear'], ['zoom'], 11, 1, 16, 2.5],
			'line-dasharray': [4, 3],
			'line-opacity': 0.8
		}
	});
}

/** Street line width by zoom, scaled by `k` and optionally by a per-feature `factor`. */
export function lineWidth(k = 1, factor?: ExpressionSpecification): ExpressionSpecification {
	const stops: [number, number][] = [
		[11, 0.8],
		[13, 2],
		[15, 4.5],
		[17, 10],
		[19, 22]
	];
	const out: unknown[] = ['interpolate', ['exponential', 1.6], ['zoom']];
	for (const [z, w] of stops) out.push(z, factor ? ['*', w * k, factor] : w * k);
	return out as ExpressionSpecification;
}

export function fitBoundsOf(
	coords: [number, number][]
): [[number, number], [number, number]] | null {
	if (!coords.length) return null;
	let w = Infinity;
	let s = Infinity;
	let e = -Infinity;
	let n = -Infinity;
	for (const [x, y] of coords) {
		if (x < w) w = x;
		if (x > e) e = x;
		if (y < s) s = y;
		if (y > n) n = y;
	}
	return [
		[w, s],
		[e, n]
	];
}

export function featureCoords(fc: { features: { geometry: Geometry }[] }): [number, number][] {
	const out: [number, number][] = [];
	for (const f of fc.features) {
		const g = f.geometry;
		if (g.type === 'LineString') out.push(...(g.coordinates as [number, number][]));
		else if (g.type === 'Point') out.push(g.coordinates as [number, number]);
		else if (g.type === 'MultiLineString' || g.type === 'Polygon')
			for (const ring of g.coordinates) out.push(...(ring as [number, number][]));
	}
	return out;
}
