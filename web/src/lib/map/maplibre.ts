/**
 * MapLibre for the browser. MapLibre 6 loads its web worker from a separate file, so the
 * bundler emits that file and MapLibre is pointed at its URL before any map is created.
 */
import { setWorkerUrl } from 'maplibre-gl';
import workerUrl from 'maplibre-gl/dist/maplibre-gl-worker.mjs?url';
import 'maplibre-gl/dist/maplibre-gl.css';

setWorkerUrl(workerUrl);

export {
	GeoJSONSource,
	LngLatBounds,
	Map,
	Marker,
	NavigationControl,
	Popup,
	ScaleControl
} from 'maplibre-gl';
export type { LngLatLike, MapLayerMouseEvent, MapGeoJSONFeature } from 'maplibre-gl';
export type {
	ExpressionSpecification,
	LayerSpecification,
	StyleSpecification
} from '@maplibre/maplibre-gl-style-spec';
