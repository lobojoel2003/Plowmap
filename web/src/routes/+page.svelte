<script lang="ts">
	import { onDestroy, untrack } from 'svelte';
	import type { Map as MapLibreMap, MapLayerMouseEvent, GeoJSONSource, Marker } from 'maplibre-gl';
	import type { ExpressionSpecification } from '@maplibre/maplibre-gl-style-spec';
	import type { FeatureCollection as GeoJSONFeatureCollection, LineString, Point } from 'geojson';
	import MapView from '#lib/components/MapView.svelte';
	import type { MapLib } from '#lib/map/types.js';
	import Logo from '#lib/components/Logo.svelte';
	import {
		NOT_MAINTAINED_COLOR,
		NOT_PLOWED_COLOR,
		PLOWED_BUCKETS,
		plowedColor
	} from '#lib/colors.js';
	import { formatClock, minutesSince, timeAgo } from '#lib/format.js';
	import { featureCoords, fitBoundsOf, lineWidth } from '#lib/map/style.js';
	import { truckElement } from '#lib/map/markers.js';
	import type { FeatureCollection, PublicStatus } from '#lib/types.js';
	import type { PageProps } from './$types';

	let { data }: PageProps = $props();

	interface StreetProps {
		id: number;
		name: string;
		priority: 1 | 2 | 3;
		tags: string[];
		maintained: boolean;
		plowed_at: string | null;
		passes: number;
	}

	type Streets = FeatureCollection<LineString, StreetProps>;

	let status = $state<PublicStatus>(untrack(() => data.status));
	let streets = $state<Streets | null>(null);
	let now = $state(Date.now());
	let lastFetch = $state(Date.now());
	let query = $state('');
	let selectedName = $state<string | null>(null);
	let panelOpen = $state(true);
	let map: MapLibreMap | null = null;
	let lib: MapLib | null = null;
	let truckMarkers: Marker[] = [];
	let hoverId: number | null = null;

	const town = $derived(status.town);
	const storm = $derived(status.storm);
	const active = $derived(!!storm && !storm.ended_at);

	const names = $derived.by(() => {
		if (!streets) return [] as string[];
		const set = new Set<string>();
		for (const f of streets.features) if (f.properties.name) set.add(f.properties.name);
		return [...set].sort((a, b) => a.localeCompare(b));
	});

	const matches = $derived.by(() => {
		const q = query.trim().toLowerCase();
		if (q.length < 2) return [];
		return names.filter((n) => n.toLowerCase().includes(q)).slice(0, 8);
	});

	const selected = $derived.by(() => {
		if (!streets || !selectedName) return null;
		const parts = streets.features.filter((f) => f.properties.name === selectedName);
		if (!parts.length) return null;
		const maintained = parts.filter((p) => p.properties.maintained);
		const plowed = maintained.filter((p) => p.properties.plowed_at);
		const latest = plowed
			.map((p) => p.properties.plowed_at as string)
			.sort()
			.at(-1);
		const oldest = plowed
			.map((p) => p.properties.plowed_at as string)
			.sort()
			.at(0);
		const priority = Math.min(...parts.map((p) => p.properties.priority)) as 1 | 2 | 3;
		const tags = [...new Set(parts.flatMap((p) => p.properties.tags))];
		return {
			name: selectedName,
			blocks: maintained.length,
			plowedBlocks: plowed.length,
			latest: latest ?? null,
			oldest: oldest ?? null,
			priority,
			tags,
			maintained: maintained.length > 0,
			coords: parts.flatMap((p) => p.geometry.coordinates as [number, number][])
		};
	});

	function decorate(fc: Streets, at: number): GeoJSONFeatureCollection {
		return {
			type: 'FeatureCollection',
			features: fc.features.map((f) => ({
				...f,
				properties: {
					...f.properties,
					plowed_min: f.properties.plowed_at ? (minutesSince(f.properties.plowed_at, at) ?? -1) : -1
				}
			}))
		};
	}

	async function refresh() {
		try {
			const [s, fc] = await Promise.all([
				fetch('/api/public/status').then((r) => r.json() as Promise<PublicStatus>),
				fetch('/api/public/streets').then((r) => r.json() as Promise<Streets>)
			]);
			status = s;
			streets = fc;
			lastFetch = Date.now();
			const src = map?.getSource<GeoJSONSource>('streets');
			void src?.setData(decorate(fc, lastFetch));
			await refreshTrucks();
		} catch (err) {
			console.warn('refresh failed', err);
		}
	}

	async function refreshTrucks() {
		if (!map || !lib) return;
		const fc = (await fetch('/api/public/trucks').then((r) => r.json())) as FeatureCollection<
			Point,
			{ name: string; heading: number | null; plow_down: boolean }
		>;
		truckMarkers.forEach((m) => m.remove());
		truckMarkers = fc.features.map((f) =>
			new lib!.Marker({
				element: truckElement(f.properties.name, f.properties.heading, f.properties.plow_down)
			})
				.setLngLat(f.geometry.coordinates as [number, number])
				.addTo(map!)
		);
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
			PLOWED_BUCKETS[0].maxMin,
			PLOWED_BUCKETS[1].color,
			PLOWED_BUCKETS[1].maxMin,
			PLOWED_BUCKETS[2].color,
			PLOWED_BUCKETS[2].maxMin,
			PLOWED_BUCKETS[3].color
		]
	];

	async function onready(m: MapLibreMap, ml: MapLib) {
		map = m;
		lib = ml;
		const fc = (await fetch('/api/public/streets').then((r) => r.json())) as Streets;
		streets = fc;
		lastFetch = Date.now();
		const bounds = fitBoundsOf(featureCoords(fc));
		if (bounds) {
			const wide = m.getContainer().clientWidth > 700;
			m.fitBounds(bounds, {
				padding: wide ? { top: 40, bottom: 40, left: 400, right: 40 } : 30,
				duration: 0
			});
		}
		m.addSource('streets', { type: 'geojson', data: decorate(fc, lastFetch), promoteId: 'id' });
		m.addLayer({
			id: 'streets-casing',
			type: 'line',
			source: 'streets',
			layout: { 'line-cap': 'round', 'line-join': 'round' },
			paint: { 'line-color': '#ffffff', 'line-width': lineWidth(1.7) }
		});
		m.addLayer({
			id: 'streets-selected',
			type: 'line',
			source: 'streets',
			filter: ['==', ['get', 'name'], ''],
			layout: { 'line-cap': 'round', 'line-join': 'round' },
			paint: { 'line-color': '#0b2545', 'line-width': lineWidth(2.6), 'line-opacity': 0.9 }
		});
		m.addLayer({
			id: 'streets',
			type: 'line',
			source: 'streets',
			filter: ['get', 'maintained'],
			layout: { 'line-cap': 'round', 'line-join': 'round' },
			paint: {
				'line-color': colorExpr,
				'line-width': lineWidth(1, ['case', ['boolean', ['feature-state', 'hover'], false], 1.5, 1])
			}
		});
		m.addLayer({
			id: 'streets-state',
			type: 'line',
			source: 'streets',
			filter: ['!', ['get', 'maintained']],
			paint: {
				'line-color': NOT_MAINTAINED_COLOR,
				'line-width': lineWidth(0.8),
				'line-dasharray': [2, 1.5]
			}
		});
		m.on('mousemove', 'streets', (e: MapLayerMouseEvent) => {
			const id = e.features?.[0]?.id as number | undefined;
			if (id === undefined || id === hoverId) return;
			if (hoverId !== null) m.setFeatureState({ source: 'streets', id: hoverId }, { hover: false });
			hoverId = id;
			m.setFeatureState({ source: 'streets', id }, { hover: true });
			m.getCanvas().style.cursor = 'pointer';
		});
		m.on('mouseleave', 'streets', () => {
			if (hoverId !== null) m.setFeatureState({ source: 'streets', id: hoverId }, { hover: false });
			hoverId = null;
			m.getCanvas().style.cursor = '';
		});
		m.on('click', (e) => {
			const hit = m.queryRenderedFeatures(
				[
					[e.point.x - 6, e.point.y - 6],
					[e.point.x + 6, e.point.y + 6]
				],
				{ layers: ['streets', 'streets-state'] }
			)[0];
			select(hit ? String(hit.properties.name || '') || null : null, false);
		});
		await refreshTrucks();
	}

	function select(name: string | null, fly = true) {
		selectedName = name;
		query = '';
		panelOpen = true;
		map?.setFilter('streets-selected', ['==', ['get', 'name'], name ?? '']);
		if (fly && name && selected) {
			const b = fitBoundsOf(selected.coords);
			if (b && map) {
				const el = map.getContainer();
				const phone = el.clientWidth <= 640;
				const padding = phone
					? { top: 40, left: 30, right: 30, bottom: Math.round(el.clientHeight * 0.62) + 20 }
					: { top: 80, bottom: 80, left: 420, right: 80 };
				map.fitBounds(b, { padding, maxZoom: 16.5, duration: 700 });
			}
		}
	}

	const PRIORITY_TEXT: Record<1 | 2 | 3, string> = {
		1: 'Priority 1: main roads, hills and emergency routes are plowed first.',
		2: 'Priority 2: collector streets and school routes are plowed next.',
		3: 'Priority 3: neighbourhood streets are plowed once main roads are open.'
	};

	const tickTimer = setInterval(() => (now = Date.now()), 5000);
	const refreshTimer = setInterval(() => void refresh(), 30_000);
	onDestroy(() => {
		clearInterval(tickTimer);
		clearInterval(refreshTimer);
	});
</script>

<svelte:head>
	<title>{town.name} · Plowed streets</title>
	<meta
		name="description"
		content="Live snow plowing status for {town.name}: see when your street was plowed."
	/>
</svelte:head>

<main class="page">
	<MapView
		center={town.center}
		zoom={town.zoom}
		basemap={town.basemap}
		units={town.units}
		attribution={town.attribution}
		overlays={data.overlays}
		{onready}
	>
		<section class="panel card" class:collapsed={!panelOpen} aria-label="Plowing status">
			<header class="head">
				<Logo size={38} />
				<div class="title">
					<h1>{town.name}</h1>
					<p>Snow plowing status</p>
				</div>
				<button
					class="btn ghost icon toggle"
					aria-label={panelOpen ? 'Hide panel' : 'Show panel'}
					aria-expanded={panelOpen}
					onclick={() => (panelOpen = !panelOpen)}
				>
					<svg width="18" height="18" viewBox="0 0 24 24" aria-hidden="true">
						<path
							d={panelOpen ? 'M6 15l6-6 6 6' : 'M6 9l6 6 6-6'}
							fill="none"
							stroke="currentColor"
							stroke-width="2.2"
							stroke-linecap="round"
							stroke-linejoin="round"
						/>
					</svg>
				</button>
			</header>

			<div class="body">
				<div class="storm" class:active>
					{#if active && storm}
						<span class="pulse" aria-hidden="true"></span>
						<div>
							<strong>Plows are out</strong>
							<span class="muted">· {storm.name} · since {formatClock(storm.started_at)}</span>
						</div>
					{:else if storm}
						<span class="calm" aria-hidden="true"></span>
						<div>
							<strong>No storm in progress</strong>
							<span class="muted">· showing {storm.name}</span>
						</div>
					{:else}
						<span class="calm" aria-hidden="true"></span>
						<div><strong>No storm in progress</strong></div>
					{/if}
				</div>

				<div class="progress">
					<div class="progress-top">
						<span>
							<strong class="num">{status.coverage.pct.toFixed(0)}%</strong> of streets plowed
						</span>
						<span class="muted num">{status.coverage.plowed} / {status.coverage.total}</span>
					</div>
					<div
						class="bar"
						role="progressbar"
						aria-valuenow={status.coverage.pct}
						aria-valuemin="0"
						aria-valuemax="100"
					>
						<div style="width: {Math.min(100, status.coverage.pct)}%"></div>
					</div>
				</div>

				<div class="search">
					<svg width="16" height="16" viewBox="0 0 24 24" aria-hidden="true">
						<circle cx="11" cy="11" r="7" fill="none" stroke="currentColor" stroke-width="2" /><path
							d="M20 20l-3.5-3.5"
							stroke="currentColor"
							stroke-width="2"
							stroke-linecap="round"
						/>
					</svg>
					<input
						class="input"
						type="search"
						placeholder="Find your street"
						aria-label="Find your street"
						bind:value={query}
						onkeydown={(e) => e.key === 'Enter' && matches[0] && select(matches[0])}
					/>
					{#if matches.length}
						<ul class="results card" role="listbox">
							{#each matches as name (name)}
								<li>
									<button role="option" aria-selected="false" onclick={() => select(name)}>
										{name}
									</button>
								</li>
							{/each}
						</ul>
					{/if}
				</div>

				{#if selected}
					{@const mins = minutesSince(selected.latest, now)}
					<article class="street">
						<div class="street-head">
							<h2>{selected.name}</h2>
							<button class="btn ghost sm" onclick={() => select(null)}>Close</button>
						</div>
						{#if !selected.maintained}
							<p class="state">
								<span class="dot" style="background:{NOT_MAINTAINED_COLOR}"></span>Not plowed by the
								town
							</p>
							<p class="muted small">This road is maintained by the state or is private.</p>
						{:else if selected.plowedBlocks === 0}
							<p class="state">
								<span class="dot" style="background:{NOT_PLOWED_COLOR}"></span>Not plowed yet{active
									? ' this storm'
									: ''}
							</p>
							<p class="muted small">{PRIORITY_TEXT[selected.priority]}</p>
						{:else}
							<p class="state">
								<span class="dot" style="background:{plowedColor(mins)}"></span>Plowed {timeAgo(
									selected.latest,
									now
								)}
							</p>
							<p class="muted small">
								{#if selected.plowedBlocks < selected.blocks}
									{selected.plowedBlocks} of {selected.blocks} blocks plowed so far.
								{:else if selected.blocks > 1}
									All {selected.blocks} blocks plowed{selected.oldest &&
									selected.oldest !== selected.latest
										? `, the first ${timeAgo(selected.oldest, now)}`
										: ''}.
								{/if}
								{PRIORITY_TEXT[selected.priority]}
							</p>
						{/if}
						{#if selected.tags.some((t) => ['hospital', 'school', 'hill', 'emergency'].includes(t))}
							<div class="tags">
								{#each selected.tags.filter( (t) => ['hospital', 'school', 'hill', 'emergency'].includes(t) ) as tag (tag)}
									<span class="chip">
										{tag === 'hill'
											? 'Hill'
											: tag === 'school'
												? 'School route'
												: tag === 'hospital'
													? 'Hospital route'
													: 'Emergency route'}
									</span>
								{/each}
							</div>
						{/if}
					</article>
				{/if}

				<ul class="legend">
					{#each PLOWED_BUCKETS as b (b.label)}
						<li><span class="swatch" style="background:{b.color}"></span>{b.label}</li>
					{/each}
					<li><span class="swatch" style="background:{NOT_PLOWED_COLOR}"></span>Not plowed yet</li>
					<li><span class="swatch dashed"></span>Not a town road</li>
				</ul>

				<footer class="foot">
					<span class="muted">
						Updated {timeAgo(new Date(lastFetch).toISOString(), now)} · refreshes automatically
					</span>
					<a href={data.admin ? '/admin' : '/admin/login'}>{data.admin ? 'Planner' : 'Staff'}</a>
				</footer>
			</div>
		</section>
	</MapView>
</main>

<style>
	.page {
		position: fixed;
		inset: 0;
	}
	.panel {
		position: absolute;
		top: 16px;
		left: 16px;
		width: 360px;
		max-height: calc(100% - 32px);
		display: flex;
		flex-direction: column;
		box-shadow: var(--shadow-lg);
		border: 0;
		overflow: hidden;
		z-index: 2;
	}
	.head {
		display: flex;
		align-items: center;
		gap: 12px;
		padding: 14px 14px 12px 16px;
		background: linear-gradient(135deg, var(--navy-900), var(--navy-700));
		color: #fff;
	}
	.title {
		flex: 1;
		min-width: 0;
	}
	.title h1 {
		font-size: 18px;
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}
	.title p {
		margin: 2px 0 0;
		font-size: 12px;
		color: #b9cde6;
	}
	.toggle {
		color: #fff;
	}
	.toggle:hover {
		background: rgba(255, 255, 255, 0.12);
	}
	.body {
		padding: 14px 16px 12px;
		display: grid;
		gap: 14px;
		overflow-y: auto;
	}
	.collapsed .body {
		display: none;
	}
	.storm {
		display: flex;
		align-items: center;
		gap: 10px;
		padding: 10px 12px;
		border-radius: 10px;
		background: var(--panel-2);
		border: 1px solid var(--line);
		font-size: 13px;
	}
	.storm.active {
		background: #eef5ff;
		border-color: #cfe0f8;
	}
	.pulse,
	.calm {
		width: 10px;
		height: 10px;
		border-radius: 50%;
		flex: none;
	}
	.pulse {
		background: var(--blue-500);
		animation: pulse 1.8s infinite;
	}
	.calm {
		background: #9aa9bb;
	}
	.progress-top {
		display: flex;
		justify-content: space-between;
		align-items: baseline;
		font-size: 13px;
		margin-bottom: 6px;
	}
	.progress-top strong {
		font-size: 22px;
		letter-spacing: -0.02em;
	}
	.bar {
		height: 8px;
		border-radius: 999px;
		background: #fde6cf;
		overflow: hidden;
	}
	.bar div {
		height: 100%;
		border-radius: 999px;
		background: linear-gradient(90deg, #0b5cad, #3d8fe0);
		transition: width 0.6s;
	}
	.search {
		position: relative;
	}
	.search svg {
		position: absolute;
		left: 10px;
		top: 9px;
		color: var(--muted);
	}
	.search .input {
		padding-left: 32px;
		height: 36px;
	}
	.results {
		position: absolute;
		top: 40px;
		left: 0;
		right: 0;
		list-style: none;
		margin: 0;
		padding: 4px;
		z-index: 5;
		box-shadow: var(--shadow);
	}
	.results button {
		width: 100%;
		text-align: left;
		border: 0;
		background: none;
		padding: 7px 10px;
		border-radius: 6px;
		cursor: pointer;
	}
	.results button:hover {
		background: var(--blue-100);
	}
	.street {
		border: 1px solid var(--line);
		border-radius: 10px;
		padding: 12px;
		background: #fff;
	}
	.street-head {
		display: flex;
		justify-content: space-between;
		align-items: center;
	}
	.street h2 {
		font-size: 16px;
	}
	.state {
		display: flex;
		align-items: center;
		gap: 8px;
		margin: 8px 0 4px;
		font-size: 15px;
		font-weight: 650;
	}
	.state .dot {
		width: 12px;
		height: 12px;
	}
	.small {
		font-size: 12.5px;
		margin: 0;
	}
	.tags {
		display: flex;
		gap: 6px;
		flex-wrap: wrap;
		margin-top: 8px;
	}
	.legend {
		list-style: none;
		margin: 0;
		padding: 0;
		display: grid;
		grid-template-columns: 1fr 1fr;
		gap: 6px 10px;
		font-size: 12px;
		color: var(--ink-2);
	}
	.legend li {
		display: flex;
		align-items: center;
		gap: 8px;
	}
	.swatch {
		width: 22px;
		height: 5px;
		border-radius: 3px;
		flex: none;
	}
	.swatch.dashed {
		background: repeating-linear-gradient(90deg, #9aa5b1 0 5px, transparent 5px 8px);
	}
	.foot {
		display: flex;
		justify-content: space-between;
		font-size: 11.5px;
		border-top: 1px solid var(--line);
		padding-top: 10px;
	}
	@media (max-width: 640px) {
		.panel {
			top: auto;
			bottom: 0;
			left: 0;
			width: 100%;
			max-height: 62%;
			border-radius: 16px 16px 0 0;
		}
	}
</style>
