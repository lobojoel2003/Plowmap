<script lang="ts">
	import { onMount, type Snippet } from 'svelte';
	import type { Map as MapLibreMap } from 'maplibre-gl';
	import type { FeatureCollection, LonLat, Units } from '#lib/types.js';
	import { addOverlayLayers, baseStyle } from '#lib/map/style.js';
	import { markerElement } from '#lib/map/markers.js';
	import type { MapLib } from '#lib/map/types.js';

	interface Props {
		center: LonLat;
		zoom: number;
		basemap?: string;
		overlays?: FeatureCollection | null;
		units?: Units;
		attribution?: string;
		showPois?: boolean;
		/** Fit the view to these bounds once the map has loaded. */
		fit?: [[number, number], [number, number]] | null;
		onready?: (map: MapLibreMap, ml: MapLib) => void;
		children?: Snippet;
	}

	let {
		center,
		zoom,
		basemap = '',
		overlays = null,
		units = 'imperial',
		attribution = '',
		showPois = true,
		fit = null,
		onready,
		children
	}: Props = $props();

	let container: HTMLDivElement;
	let failed = $state(false);

	onMount(() => {
		let map: MapLibreMap | undefined;
		let destroyed = false;
		void (async () => {
			const ml = await import('#lib/map/maplibre.js');
			if (destroyed) return;
			try {
				map = new ml.Map({
					container,
					style: baseStyle(basemap),
					center,
					zoom,
					bounds: fit ?? undefined,
					fitBoundsOptions: { padding: 40 },
					maxZoom: 19,
					dragRotate: false,
					pitchWithRotate: false,
					fadeDuration: 0,
					attributionControl: { compact: true, customAttribution: attribution || undefined }
				});
			} catch (err) {
				console.error('Map failed to start', err);
				failed = true;
				return;
			}
			map.touchZoomRotate.disableRotation();
			map.addControl(new ml.NavigationControl({ showCompass: false }), 'bottom-right');
			map.addControl(
				new ml.ScaleControl({ unit: units === 'metric' ? 'metric' : 'imperial' }),
				'bottom-left'
			);
			map.on('load', () => {
				if (!map) return;
				if (overlays) {
					addOverlayLayers(map, overlays, !basemap);
					if (showPois) {
						for (const f of overlays.features) {
							if (f.properties.kind !== 'poi' || f.geometry.type !== 'Point') continue;
							const name = typeof f.properties.name === 'string' ? f.properties.name : '';
							new ml.Marker({
								element: markerElement(
									typeof f.properties.poi === 'string' ? f.properties.poi : 'townhall',
									name,
									24
								)
							})
								.setLngLat(f.geometry.coordinates as [number, number])
								.addTo(map);
						}
					}
				}
				onready?.(map, ml);
			});
		})();
		return () => {
			destroyed = true;
			map?.remove();
		};
	});
</script>

<div class="map-wrap">
	<div class="map" bind:this={container}></div>
	{#if failed}
		<div class="map-failed">The map needs WebGL, which this browser has turned off.</div>
	{/if}
	{@render children?.()}
</div>

<style>
	.map-wrap {
		position: relative;
		width: 100%;
		height: 100%;
		overflow: hidden;
	}
	.map {
		position: absolute;
		inset: 0;
	}
	.map-failed {
		position: absolute;
		inset: 0;
		display: grid;
		place-items: center;
		color: var(--muted);
		background: var(--bg);
	}
</style>
