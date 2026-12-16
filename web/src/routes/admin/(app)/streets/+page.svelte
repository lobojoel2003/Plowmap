<script lang="ts">
	import { refreshAll } from '$app/navigation';
	import { SvelteSet } from 'svelte/reactivity';
	import type { GeoJSONSource, Map as MapLibreMap, MapLayerMouseEvent } from 'maplibre-gl';
	import type { ExpressionSpecification } from '@maplibre/maplibre-gl-style-spec';
	import type { FeatureCollection as GeoJSONFeatureCollection } from 'geojson';
	import { api } from '#lib/api.js';
	import MapView from '#lib/components/MapView.svelte';
	import { PRIORITY_COLORS, PRIORITY_LABELS } from '#lib/colors.js';
	import { formatLength } from '#lib/format.js';
	import { featureCoords, fitBoundsOf, lineWidth } from '#lib/map/style.js';
	import { toast, toastError } from '#lib/toast.svelte.js';
	import type { StreetProps } from '#lib/types.js';
	import type { PageProps } from './$types';

	let { data }: PageProps = $props();

	type ColorBy = 'priority' | 'size' | 'passes';
	const TAGS = [
		{ id: 'hill', label: 'Hill' },
		{ id: 'school', label: 'School route' },
		{ id: 'hospital', label: 'Hospital route' },
		{ id: 'emergency', label: 'Emergency' }
	];

	const selection = new SvelteSet<number>();
	let colorBy = $state<ColorBy>('priority');
	let query = $state('');
	let saving = $state(false);
	let map: MapLibreMap | null = null;

	const streets = $derived(
		data.streets.features.map((f) => f.properties as unknown as StreetProps)
	);
	const byId = $derived(new Map(streets.map((s) => [s.id, s])));
	const selected = $derived(
		[...selection].map((id) => byId.get(id)).filter((s): s is StreetProps => !!s)
	);
	const totals = $derived.by(() => {
		const t = { 1: 0, 2: 0, 3: 0, km: 0, off: 0 };
		for (const s of streets) {
			if (!s.required) {
				t.off++;
				continue;
			}
			t[s.priority]++;
			t.km += s.length_m / 1000;
		}
		return t;
	});
	const results = $derived.by(() => {
		const q = query.trim().toLowerCase();
		if (q.length < 2) return [];
		const groups = new Map<string, number[]>();
		for (const s of streets) {
			if (!s.name.toLowerCase().includes(q)) continue;
			groups.set(s.name, [...(groups.get(s.name) ?? []), s.id]);
		}
		return [...groups.entries()].slice(0, 12);
	});

	// common value of a field over the selection, or undefined when mixed
	function common<K extends keyof StreetProps>(key: K): StreetProps[K] | undefined {
		if (!selected.length) return undefined;
		const first = JSON.stringify(selected[0][key]);
		return selected.every((s) => JSON.stringify(s[key]) === first) ? selected[0][key] : undefined;
	}

	const colorExpr = $derived.by((): ExpressionSpecification => {
		if (colorBy === 'size')
			return [
				'match',
				['coalesce', ['get', 'max_truck'], 'any'],
				'small',
				'#d64545',
				'medium',
				'#e8a33d',
				'#5b8def'
			];
		if (colorBy === 'passes')
			return [
				'case',
				['get', 'oneway'],
				'#9b51e0',
				['==', ['coalesce', ['get', 'passes'], 0], 1],
				'#00a6a6',
				['==', ['coalesce', ['get', 'passes'], 0], 2],
				'#2f80ed',
				['<=', ['get', 'lanes'], 1],
				'#00a6a6',
				'#2f80ed'
			];
		return [
			'match',
			['get', 'priority'],
			1,
			PRIORITY_COLORS[1],
			2,
			PRIORITY_COLORS[2],
			PRIORITY_COLORS[3]
		];
	});

	$effect(() => {
		const expr = colorExpr;
		if (map?.getLayer('s-line')) map.setPaintProperty('s-line', 'line-color', expr);
	});

	function paintSelection() {
		if (!map) return;
		for (const s of streets)
			map.setFeatureState({ source: 'streets', id: s.id }, { selected: selection.has(s.id) });
	}

	function onready(m: MapLibreMap) {
		map = m;
		m.boxZoom.disable();
		m.addSource('streets', {
			type: 'geojson',
			data: data.streets as unknown as GeoJSONFeatureCollection,
			promoteId: 'id'
		});
		m.addLayer({
			id: 's-selected',
			type: 'line',
			source: 'streets',
			layout: { 'line-cap': 'round', 'line-join': 'round' },
			paint: {
				'line-color': '#0b2545',
				'line-width': lineWidth(3),
				'line-opacity': ['case', ['boolean', ['feature-state', 'selected'], false], 0.85, 0]
			}
		});
		m.addLayer({
			id: 's-casing',
			type: 'line',
			source: 'streets',
			layout: { 'line-cap': 'round', 'line-join': 'round' },
			paint: { 'line-color': '#fff', 'line-width': lineWidth(1.6) }
		});
		m.addLayer({
			id: 's-line',
			type: 'line',
			source: 'streets',
			filter: ['get', 'required'],
			layout: { 'line-cap': 'round', 'line-join': 'round' },
			paint: { 'line-color': colorExpr, 'line-width': lineWidth(1) }
		});
		m.addLayer({
			id: 's-off',
			type: 'line',
			source: 'streets',
			filter: ['!', ['get', 'required']],
			paint: { 'line-color': '#9aa5b1', 'line-width': lineWidth(0.7), 'line-dasharray': [2, 1.5] }
		});
		m.addLayer({
			id: 's-hit',
			type: 'line',
			source: 'streets',
			paint: { 'line-color': '#000', 'line-width': lineWidth(3.5), 'line-opacity': 0 }
		});
		m.on('mouseenter', 's-hit', () => (m.getCanvas().style.cursor = 'pointer'));
		m.on('mouseleave', 's-hit', () => (m.getCanvas().style.cursor = ''));
		m.on('click', (e) => {
			const f = m.queryRenderedFeatures(
				[
					[e.point.x - 4, e.point.y - 4],
					[e.point.x + 4, e.point.y + 4]
				],
				{ layers: ['s-hit'] }
			)[0];
			const additive =
				e.originalEvent.shiftKey || e.originalEvent.metaKey || e.originalEvent.ctrlKey;
			if (!additive) selection.clear();
			if (f && typeof f.id === 'number') {
				if (additive && selection.has(f.id)) selection.delete(f.id);
				else selection.add(f.id);
			}
			paintSelection();
		});
		m.on('dblclick', 's-hit', (e: MapLayerMouseEvent) => {
			e.preventDefault();
			const name: unknown = e.features?.[0]?.properties?.name;
			if (typeof name !== 'string' || !name) return;
			selection.clear();
			for (const s of streets) if (s.name === name) selection.add(s.id);
			paintSelection();
		});
	}

	function selectIds(ids: number[]) {
		selection.clear();
		ids.forEach((id) => selection.add(id));
		query = '';
		paintSelection();
		const coords = data.streets.features
			.filter((f) => selection.has(f.id as number))
			.flatMap((f) =>
				f.geometry.type === 'LineString' ? (f.geometry.coordinates as [number, number][]) : []
			);
		const b = fitBoundsOf(coords);
		if (b) map?.fitBounds(b, { padding: 100, maxZoom: 17, duration: 600 });
	}

	async function save(patch: Record<string, unknown>, label = 'Saved') {
		if (!selection.size) return;
		saving = true;
		try {
			const { updated } = await api<{ updated: number }>('/api/admin/streets', {
				method: 'PATCH',
				body: { ids: [...selection], patch }
			});
			await refreshAll();
			const src = map?.getSource<GeoJSONSource>('streets');
			void src?.setData(data.streets);
			setTimeout(paintSelection, 50);
			toast(`${label}: ${updated} street${updated === 1 ? '' : 's'}.`);
		} catch (err) {
			toastError(err);
		} finally {
			saving = false;
		}
	}

	function toggleTag(tag: string) {
		const all = selected.every((s) => s.tags.includes(tag));
		void save(
			all ? { remove_tags: [tag] } : { add_tags: [tag] },
			all ? 'Tag removed' : 'Tag added'
		);
	}
</script>

<svelte:head><title>Streets · Plowmap</title></svelte:head>

<div class="layout">
	<aside class="side scroll">
		<section>
			<h2>Streets</h2>
			<p class="muted">
				Mark what matters before planning: priorities, hills, one-way streets, cul-de-sacs and truck
				limits.
			</p>
		</section>

		<section class="stats">
			{#each [1, 2, 3] as const as p (p)}
				<div class="stat">
					<span class="dot" style="background:{PRIORITY_COLORS[p]}"></span>
					<span>{PRIORITY_LABELS[p]}</span>
					<strong class="num">{totals[p]}</strong>
				</div>
			{/each}
			<div class="stat muted">
				<span class="dot" style="background:#9aa5b1"></span><span>
					Not plowed by the town
				</span><strong class="num">{totals.off}</strong>
			</div>
			<p class="hint">{formatLength(totals.km, data.settings.units)} of town streets to plow.</p>
		</section>

		<div class="segmented" role="group" aria-label="Color streets by">
			<button aria-pressed={colorBy === 'priority'} onclick={() => (colorBy = 'priority')}>
				Priority
			</button>
			<button aria-pressed={colorBy === 'size'} onclick={() => (colorBy = 'size')}>
				Truck limit
			</button>
			<button aria-pressed={colorBy === 'passes'} onclick={() => (colorBy = 'passes')}>
				Passes
			</button>
		</div>

		<div class="search">
			<input
				class="input"
				type="search"
				placeholder="Search streets…"
				bind:value={query}
				aria-label="Search streets"
			/>
			{#if results.length}
				<ul class="results card">
					{#each results as [name, ids] (name)}
						<li>
							<button onclick={() => selectIds(ids)}>
								{name || 'Unnamed'} <span class="muted">· {ids.length}</span>
							</button>
						</li>
					{/each}
				</ul>
			{/if}
		</div>

		{#if !selected.length}
			<div class="alert info">
				Click a street on the map to edit it. Shift-click adds more; double-click selects the whole
				street.
			</div>
		{:else}
			{@const prio = common('priority')}
			{@const req = common('required')}
			{@const one = common('oneway')}
			{@const cul = common('cul_de_sac')}
			{@const passes = common('passes')}
			{@const maxTruck = common('max_truck')}
			<section class="editor card">
				<header>
					<strong>
						{selected.length === 1
							? selected[0].name || 'Unnamed street'
							: `${selected.length} streets selected`}
					</strong>
					<button
						class="btn ghost sm"
						onclick={() => {
							selection.clear();
							paintSelection();
						}}
					>
						Clear
					</button>
				</header>
				{#if selected.length === 1}
					<p class="hint">
						{selected[0].highway} · {Math.round(selected[0].length_m)} m · {selected[0].lanes} lane{selected[0]
							.lanes > 1
							? 's'
							: ''}
					</p>
				{/if}

				<div class="row">
					<span class="label">Priority</span>
					<div class="segmented">
						{#each [1, 2, 3] as const as p (p)}
							<button
								aria-pressed={prio === p}
								disabled={saving}
								onclick={() => save({ priority: p }, 'Priority set')}
							>
								<span class="dot" style="background:{PRIORITY_COLORS[p]}"></span>
								{p}
							</button>
						{/each}
					</div>
				</div>

				<div class="row col">
					<span class="label">Tags</span>
					<div class="tags">
						{#each TAGS as t (t.id)}
							{@const on = selected.every((s) => s.tags.includes(t.id))}
							<button
								class="tag"
								class:on
								aria-pressed={on}
								disabled={saving}
								onclick={() => toggleTag(t.id)}
							>
								{t.label}
							</button>
						{/each}
					</div>
				</div>

				<label class="switch">
					<span>Plowed by the town</span>
					<input
						type="checkbox"
						checked={req === true}
						indeterminate={req === undefined}
						disabled={saving}
						onchange={(e) => save({ required: e.currentTarget.checked })}
					/>
				</label>
				<label class="switch">
					<span>One-way street</span>
					<input
						type="checkbox"
						checked={one === true}
						indeterminate={one === undefined}
						disabled={saving}
						onchange={(e) => save({ oneway: e.currentTarget.checked })}
					/>
				</label>
				<label class="switch">
					<span>Cul-de-sac or dead end</span>
					<input
						type="checkbox"
						checked={cul === true}
						indeterminate={cul === undefined}
						disabled={saving}
						onchange={(e) => save({ cul_de_sac: e.currentTarget.checked })}
					/>
				</label>

				<div class="row">
					<span class="label">Passes</span>
					<div class="segmented">
						<button aria-pressed={passes === null} onclick={() => save({ passes: null })}>
							Auto
						</button>
						<button aria-pressed={passes === 1} onclick={() => save({ passes: 1 })}>One</button>
						<button aria-pressed={passes === 2} onclick={() => save({ passes: 2 })}>
							Each side
						</button>
					</div>
				</div>
				<div class="row">
					<span class="label">Largest truck</span>
					<div class="segmented">
						<button aria-pressed={maxTruck === null} onclick={() => save({ max_truck: null })}>
							Any
						</button>
						<button
							aria-pressed={maxTruck === 'medium'}
							onclick={() => save({ max_truck: 'medium' })}
						>
							Medium
						</button>
						<button
							aria-pressed={maxTruck === 'small'}
							onclick={() => save({ max_truck: 'small' })}
						>
							Small
						</button>
					</div>
				</div>
				{#if selected.length === 1}
					<label class="field">
						<span>Notes for drivers</span>
						<textarea
							class="textarea"
							value={selected[0].notes}
							placeholder="e.g. Low branches near #42"
							onchange={(e) => save({ notes: e.currentTarget.value }, 'Notes saved')}></textarea>
					</label>
				{/if}
				<p class="hint">Changes mark existing plans for re-optimization.</p>
			</section>
		{/if}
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
		padding: 18px 16px;
		display: flex;
		flex-direction: column;
		gap: 14px;
		min-height: 0;
	}
	.side h2 {
		font-size: 18px;
		margin-bottom: 4px;
	}
	.side p {
		margin: 0;
	}
	.mapcol {
		position: relative;
	}
	.stats {
		display: grid;
		gap: 6px;
	}
	.stat {
		display: flex;
		align-items: center;
		gap: 8px;
	}
	.stat strong {
		margin-left: auto;
	}
	.search {
		position: relative;
	}
	.results {
		position: absolute;
		left: 0;
		right: 0;
		top: 38px;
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
	.editor {
		padding: 14px;
		display: grid;
		gap: 12px;
	}
	.editor header {
		display: flex;
		justify-content: space-between;
		align-items: center;
	}
	.row {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: 8px;
	}
	.row.col {
		flex-direction: column;
		align-items: stretch;
	}
	.tags {
		display: flex;
		flex-wrap: wrap;
		gap: 6px;
	}
	.tag {
		border: 1px solid var(--line-strong);
		background: #fff;
		border-radius: 999px;
		padding: 4px 10px;
		font-size: 12px;
		font-weight: 600;
		cursor: pointer;
		color: var(--ink-2);
	}
	.tag.on {
		background: var(--navy-900);
		border-color: var(--navy-900);
		color: #fff;
	}
	.segmented button {
		display: inline-flex;
		align-items: center;
		gap: 5px;
	}
</style>
