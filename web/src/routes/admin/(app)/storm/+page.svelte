<script lang="ts">
	import { refreshAll } from '$app/navigation';
	import { onDestroy } from 'svelte';
	import type { GeoJSONSource, Map as MapLibreMap, Marker } from 'maplibre-gl';
	import type { ExpressionSpecification } from '@maplibre/maplibre-gl-style-spec';
	import type { FeatureCollection as GeoJSONFeatureCollection, LineString, Point } from 'geojson';
	import { api } from '#lib/api.js';
	import MapView from '#lib/components/MapView.svelte';
	import type { MapLib } from '#lib/map/types.js';
	import {
		NOT_MAINTAINED_COLOR,
		NOT_PLOWED_COLOR,
		PLOWED_BUCKETS,
		PRIORITY_COLORS
	} from '#lib/colors.js';
	import { formatClock, formatDuration, minutesSince, timeAgo } from '#lib/format.js';
	import { truckElement } from '#lib/map/markers.js';
	import { featureCoords, fitBoundsOf, lineWidth } from '#lib/map/style.js';
	import { toast, toastError } from '#lib/toast.svelte.js';
	import type { Coverage, FeatureCollection, Storm } from '#lib/types.js';
	import type { PageProps } from './$types';

	let { data }: PageProps = $props();

	interface Live {
		storm: Storm | null;
		coverage: Coverage;
		streets: FeatureCollection<
			LineString,
			{ id: number; priority: 1 | 2 | 3; maintained: boolean; plowed_at: string | null }
		>;
		trucks: FeatureCollection<
			Point,
			{
				id: number;
				name: string;
				ts: string;
				heading: number | null;
				speed_mps: number | null;
				plow_down: boolean;
			}
		>;
	}

	let live = $state<Live | null>(null);
	let now = $state(Date.now());
	let busy = $state(false);
	let stormName = $state('');
	let map: MapLibreMap | null = null;
	let lib: MapLib | null = null;
	let markers: Marker[] = [];

	const storm = $derived(live?.storm ?? null);
	const active = $derived(!!storm && !storm.ended_at);
	const byPriority = $derived.by(() => {
		const out = { 1: [0, 0], 2: [0, 0], 3: [0, 0] } as Record<1 | 2 | 3, [number, number]>;
		for (const f of live?.streets.features ?? []) {
			if (!f.properties.maintained) continue;
			out[f.properties.priority][1]++;
			if (f.properties.plowed_at) out[f.properties.priority][0]++;
		}
		return out;
	});
	const units = $derived(data.settings.units);

	function truckLine(
		t: { ts: string; plow_down: boolean; speed_mps: number | null },
		stale: boolean
	) {
		const parts = [`${stale ? 'last seen' : 'updated'} ${timeAgo(t.ts, now)}`];
		if (!stale) {
			parts.push(t.plow_down ? 'plowing' : 'blade up');
			if (t.speed_mps) {
				parts.push(
					units === 'metric'
						? `${Math.round(t.speed_mps * 3.6)} km/h`
						: `${Math.round(t.speed_mps * 2.237)} mph`
				);
			}
		}
		return parts.join(' · ');
	}

	const colorExpr: ExpressionSpecification = [
		'case',
		['!', ['get', 'maintained']],
		NOT_MAINTAINED_COLOR,
		['<', ['get', 'plowed_min'], 0],
		NOT_PLOWED_COLOR,
		[
			'step',
			['get', 'plowed_min'],
			PLOWED_BUCKETS[0].color,
			60,
			PLOWED_BUCKETS[1].color,
			180,
			PLOWED_BUCKETS[2].color,
			360,
			PLOWED_BUCKETS[3].color
		]
	];

	async function load() {
		try {
			live = await api<Live>('/api/admin/live');
			now = Date.now();
			const fc: GeoJSONFeatureCollection = {
				type: 'FeatureCollection',
				features: live.streets.features.map((f) => ({
					...f,
					properties: {
						...f.properties,
						plowed_min: f.properties.plowed_at
							? (minutesSince(f.properties.plowed_at, now) ?? -1)
							: -1
					}
				}))
			};
			void map?.getSource<GeoJSONSource>('live')?.setData(fc);
			if (map && lib) {
				markers.forEach((m) => m.remove());
				markers = live.trucks.features.map((f) =>
					new lib!.Marker({
						element: truckElement(f.properties.name, f.properties.heading, f.properties.plow_down)
					})
						.setLngLat(f.geometry.coordinates as [number, number])
						.addTo(map!)
				);
			}
		} catch (err) {
			console.warn(err);
		}
	}

	async function onready(m: MapLibreMap, ml: MapLib) {
		map = m;
		lib = ml;
		m.addSource('live', { type: 'geojson', data: { type: 'FeatureCollection', features: [] } });
		m.addLayer({
			id: 'l-casing',
			type: 'line',
			source: 'live',
			paint: { 'line-color': '#fff', 'line-width': lineWidth(1.6) }
		});
		m.addLayer({
			id: 'l-line',
			type: 'line',
			source: 'live',
			layout: { 'line-cap': 'round' },
			paint: { 'line-color': colorExpr, 'line-width': lineWidth(1) }
		});
		await load();
	}

	async function startStorm() {
		busy = true;
		try {
			await api('/api/admin/storms', { body: { name: stormName || undefined } });
			stormName = '';
			toast('Storm started. Plowed streets now count toward this storm.');
			await Promise.all([load(), refreshAll()]);
		} catch (err) {
			toastError(err);
		} finally {
			busy = false;
		}
	}

	async function endStorm() {
		if (
			!storm ||
			!confirm(`End ${storm.name}? The public map keeps showing it until the next storm.`)
		)
			return;
		busy = true;
		try {
			await api(`/api/admin/storms/${storm.id}/end`, { body: {} });
			toast('Storm ended.');
			await Promise.all([load(), refreshAll()]);
		} catch (err) {
			toastError(err);
		} finally {
			busy = false;
		}
	}

	const timer = setInterval(() => void load(), 10_000);
	const tick = setInterval(() => (now = Date.now()), 5_000);
	onDestroy(() => {
		clearInterval(timer);
		clearInterval(tick);
		markers.forEach((m) => m.remove());
	});
</script>

<svelte:head><title>Storm · Plowmap</title></svelte:head>

<div class="layout">
	<aside class="side scroll">
		<section class="status card" class:active>
			{#if active && storm}
				<div class="line"><span class="pulse"></span><strong>{storm.name}</strong></div>
				<p class="muted">
					Started {formatClock(storm.started_at)} · running {formatDuration(
						(now - new Date(storm.started_at).getTime()) / 60000
					)}
				</p>
				<button class="btn danger" onclick={endStorm} disabled={busy}>End storm</button>
			{:else}
				<div class="line"><span class="calm"></span><strong>No storm in progress</strong></div>
				<p class="muted">
					A storm starts automatically when a driver lowers the blade, or start one now.
				</p>
				<div class="start">
					<input
						class="input"
						placeholder="Name (optional)"
						bind:value={stormName}
						aria-label="Storm name"
					/>
					<button class="btn primary" onclick={startStorm} disabled={busy}>Start storm</button>
				</div>
			{/if}
		</section>

		<section class="cov">
			<div class="big">
				<strong class="num">{live ? live.coverage.pct.toFixed(0) : '–'}%</strong>
				<span class="muted">
					of town streets plowed{storm && !active ? ` in ${storm.name}` : ''}
				</span>
			</div>
			{#each [1, 2, 3] as const as p (p)}
				{@const [done, total] = byPriority[p]}
				<div class="prow">
					<span class="dot" style="background:{PRIORITY_COLORS[p]}"></span>
					<span>Priority {p}</span>
					<div class="pbar">
						<div
							style="width:{total ? (done / total) * 100 : 0}%; background:{PRIORITY_COLORS[p]}"
						></div>
					</div>
					<span class="num muted">{done}/{total}</span>
				</div>
			{/each}
		</section>

		<section>
			<h3>Trucks</h3>
			{#if !live?.trucks.features.length}
				<p class="muted">No truck has reported a position in the last 12 hours.</p>
			{:else}
				<ul class="trucks">
					{#each live.trucks.features as t (t.properties.id)}
						{@const stale = (minutesSince(t.properties.ts, now) ?? 99) > 5}
						<li>
							<span class="tdot" class:on={t.properties.plow_down && !stale} class:stale></span>
							<div>
								<strong>{t.properties.name}</strong>
								<span class="muted small">{truckLine(t.properties, stale)}</span>
							</div>
						</li>
					{/each}
				</ul>
			{/if}
		</section>

		<section>
			<h3>Recent storms</h3>
			<ul class="storms">
				{#each data.storms as s (s.id)}
					<li>
						<span>{s.name}</span>
						<span class="muted small">
							{new Date(s.started_at).toLocaleDateString()} · {s.ended_at
								? formatDuration(
										(new Date(s.ended_at).getTime() - new Date(s.started_at).getTime()) / 60000
									)
								: 'in progress'}
						</span>
					</li>
				{:else}
					<li class="muted">None yet.</li>
				{/each}
			</ul>
		</section>
	</aside>
	<section class="mapcol">
		<MapView
			center={data.settings.center}
			zoom={data.settings.zoom}
			basemap={data.settings.basemapStyleUrl}
			units={data.settings.units}
			attribution={data.settings.dataAttribution}
			overlays={data.overlays}
			fit={fitBoundsOf(featureCoords(data.streets))}
			{onready}
		/>
	</section>
</div>

<style>
	.layout {
		position: absolute;
		inset: 0;
		display: grid;
		grid-template-columns: 380px 1fr;
	}
	.side {
		background: var(--panel);
		border-right: 1px solid var(--line);
		padding: 16px;
		display: flex;
		flex-direction: column;
		gap: 18px;
		min-height: 0;
	}
	.mapcol {
		position: relative;
	}
	h3 {
		font-size: 14px;
		margin-bottom: 8px;
	}
	.status {
		padding: 14px;
		display: grid;
		gap: 8px;
	}
	.status.active {
		background: #eef5ff;
		border-color: #cfe0f8;
	}
	.status p {
		margin: 0;
	}
	.line {
		display: flex;
		align-items: center;
		gap: 10px;
		font-size: 15px;
	}
	.pulse,
	.calm {
		width: 10px;
		height: 10px;
		border-radius: 50%;
	}
	.pulse {
		background: var(--blue-500);
		animation: pulse 1.8s infinite;
	}
	.calm {
		background: #9aa9bb;
	}
	.start {
		display: flex;
		gap: 8px;
	}
	.cov {
		display: grid;
		gap: 8px;
	}
	.big strong {
		font-size: 34px;
		letter-spacing: -0.03em;
		margin-right: 6px;
	}
	.prow {
		display: grid;
		grid-template-columns: 10px 70px 1fr 52px;
		align-items: center;
		gap: 8px;
		font-size: 12.5px;
	}
	.pbar {
		height: 7px;
		border-radius: 999px;
		background: #eef2f7;
		overflow: hidden;
	}
	.pbar div {
		height: 100%;
		border-radius: 999px;
	}
	.trucks,
	.storms {
		list-style: none;
		margin: 0;
		padding: 0;
		display: grid;
		gap: 8px;
	}
	.trucks li {
		display: flex;
		gap: 10px;
		align-items: center;
	}
	.trucks li div,
	.storms li {
		display: grid;
	}
	.tdot {
		width: 12px;
		height: 12px;
		border-radius: 50%;
		background: #5d6d7e;
		flex: none;
	}
	.tdot.on {
		background: var(--blue-500);
		box-shadow: 0 0 0 3px #d6e6fb;
	}
	.tdot.stale {
		background: #cbd5e1;
	}
	.small {
		font-size: 12px;
	}
</style>
