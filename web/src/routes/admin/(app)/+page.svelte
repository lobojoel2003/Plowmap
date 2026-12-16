<script lang="ts">
	import { goto, refreshAll } from '$app/navigation';
	import { onDestroy, untrack } from 'svelte';
	import { SvelteSet } from 'svelte/reactivity';
	import type { GeoJSONSource, Map as MapLibreMap, MapLayerMouseEvent, Marker } from 'maplibre-gl';
	import type { FeatureCollection as GeoJSONFeatureCollection } from 'geojson';
	import { api } from '#lib/api.js';
	import Directions from '#lib/components/Directions.svelte';
	import MapView from '#lib/components/MapView.svelte';
	import type { MapLib } from '#lib/map/types.js';
	import RouteCard from '#lib/components/RouteCard.svelte';
	import { formatDuration, pct, timeAgo } from '#lib/format.js';
	import { markerElement } from '#lib/map/markers.js';
	import { featureCoords, fitBoundsOf, lineWidth } from '#lib/map/style.js';
	import { toast, toastError } from '#lib/toast.svelte.js';
	import type { Instruction, PlanDetail, StreetProps } from '#lib/types.js';
	import type { PageProps } from './$types';

	let { data }: PageProps = $props();

	// follows the page data, and is overwritten locally after each edit
	let plan = $derived<PlanDetail | null>(data.plan);

	const selection = new SvelteSet<number>();
	let focus = $state<number | null>(null);
	let directionsFor = $state<number | null>(null);
	let busy = $state<string | null>(null);
	let timeLimit = $state(untrack(() => data.settings.timeLimitS));
	let hover = $state<{ x: number; y: number; name: string; route: number | null } | null>(null);
	let renaming = $state(false);
	let newName = $state('');
	let map: MapLibreMap | null = null;
	let lib: MapLib | null = null;
	let markers: Marker[] = [];
	let resequenceTimer: ReturnType<typeof setTimeout> | null = null;

	const streetsById = $derived(
		new Map(
			data.streets.features.map((f) => [f.id as number, f.properties as unknown as StreetProps])
		)
	);
	const lockSet = $derived(new Set(plan?.locks ?? []));
	const maxDuration = $derived(
		Math.max(0, ...(plan?.routes.map((r) => r.stats.duration_min) ?? [0]))
	);
	const totalMin = $derived(plan?.routes.reduce((s, r) => s + r.stats.duration_min, 0) ?? 0);
	const focusedRoute = $derived(plan?.routes.find((r) => r.number === focus) ?? null);
	const directionsRoute = $derived(plan?.routes.find((r) => r.number === directionsFor) ?? null);
	const selectedNames = $derived(
		[...new Set([...selection].map((id) => streetsById.get(id)?.name || 'Unnamed'))].slice(0, 3)
	);
	const ready = $derived({
		streets: data.streets.features.length,
		depots: data.depots.length,
		trucks: data.trucks.filter((t) => t.active).length
	});

	// ------------------------------------------------------------------------ map paint ----

	function paintStreets() {
		if (!map || !map.getSource('streets')) return;
		const colors = new Map(plan?.routes.map((r) => [r.number, r.color]) ?? []);
		for (const f of data.streets.features) {
			const id = f.id as number;
			const route = plan?.assignments[String(id)] ?? 0;
			map.setFeatureState(
				{ source: 'streets', id },
				{
					route,
					color: route ? (colors.get(route) ?? '#9aa5b1') : '#9aa5b1',
					locked: lockSet.has(id),
					selected: selection.has(id)
				}
			);
		}
		map.setPaintProperty('st-line', 'line-opacity', [
			'case',
			['any', ['==', focus ?? 0, 0], ['==', ['feature-state', 'route'], focus ?? 0]],
			1,
			0.16
		]);
		drawFocus();
	}

	function drawFocus() {
		const src = map?.getSource<GeoJSONSource>('focus');
		if (!src) return;
		const r = focusedRoute;
		const features: GeoJSONFeatureCollection['features'] = [];
		if (r) {
			for (const leg of r.legs) {
				features.push({
					type: 'Feature',
					geometry: { type: 'LineString', coordinates: r.path.slice(leg.from, leg.to + 1) },
					properties: { kind: leg.kind, color: r.color }
				});
			}
		}
		void src.setData({ type: 'FeatureCollection', features });
	}

	function arrowImage(): ImageData {
		const s = 24;
		const c = document.createElement('canvas');
		c.width = c.height = s;
		const ctx = c.getContext('2d')!;
		ctx.strokeStyle = '#ffffff';
		ctx.lineWidth = 3.2;
		ctx.lineCap = 'round';
		ctx.lineJoin = 'round';
		ctx.beginPath();
		ctx.moveTo(8, 6);
		ctx.lineTo(16, 12);
		ctx.lineTo(8, 18);
		ctx.stroke();
		return ctx.getImageData(0, 0, s, s);
	}

	function placeMarkers() {
		if (!map || !lib) return;
		markers.forEach((m) => m.remove());
		markers = [
			...data.depots.map((d) =>
				new lib!.Marker({ element: markerElement('depot', d.name, 30) })
					.setLngLat([d.lon, d.lat])
					.addTo(map!)
			),
			...data.saltSheds.map((s) =>
				new lib!.Marker({ element: markerElement('salt', s.name, 24), offset: [16, -12] })
					.setLngLat([s.lon, s.lat])
					.addTo(map!)
			)
		];
	}

	function onready(m: MapLibreMap, ml: MapLib) {
		map = m;
		lib = ml;
		m.boxZoom.disable();
		m.addImage('pm-arrow', arrowImage(), { pixelRatio: 2 });
		m.addSource('streets', {
			type: 'geojson',
			data: data.streets as unknown as GeoJSONFeatureCollection,
			promoteId: 'id'
		});
		m.addSource('focus', { type: 'geojson', data: { type: 'FeatureCollection', features: [] } });
		m.addLayer({
			id: 'st-selected',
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
			id: 'st-casing',
			type: 'line',
			source: 'streets',
			layout: { 'line-cap': 'round', 'line-join': 'round' },
			paint: { 'line-color': '#ffffff', 'line-width': lineWidth(1.6) }
		});
		m.addLayer({
			id: 'st-line',
			type: 'line',
			source: 'streets',
			filter: ['get', 'required'],
			layout: { 'line-cap': 'round', 'line-join': 'round' },
			paint: {
				'line-color': ['coalesce', ['feature-state', 'color'], '#9aa5b1'],
				'line-width': lineWidth(1)
			}
		});
		m.addLayer({
			id: 'st-state',
			type: 'line',
			source: 'streets',
			filter: ['!', ['get', 'required']],
			paint: { 'line-color': '#9aa5b1', 'line-width': lineWidth(0.7), 'line-dasharray': [2, 1.5] }
		});
		m.addLayer({
			id: 'st-locked',
			type: 'line',
			source: 'streets',
			paint: {
				'line-color': '#ffffff',
				'line-width': lineWidth(0.35),
				'line-dasharray': [1, 1.4],
				'line-opacity': ['case', ['boolean', ['feature-state', 'locked'], false], 1, 0]
			}
		});
		m.addLayer({
			id: 'focus-deadhead',
			type: 'line',
			source: 'focus',
			filter: ['==', ['get', 'kind'], 'deadhead'],
			paint: { 'line-color': '#33445c', 'line-width': 2, 'line-dasharray': [1.5, 1.5] }
		});
		m.addLayer({
			id: 'focus-arrows',
			type: 'symbol',
			source: 'focus',
			layout: {
				'symbol-placement': 'line',
				'symbol-spacing': 70,
				'icon-image': 'pm-arrow',
				'icon-size': ['interpolate', ['linear'], ['zoom'], 13, 0.6, 17, 1.1],
				'icon-allow-overlap': true,
				'icon-ignore-placement': true
			},
			paint: { 'icon-opacity': ['interpolate', ['linear'], ['zoom'], 12.5, 0, 13.5, 0.95] }
		});
		m.addLayer({
			id: 'st-hit',
			type: 'line',
			source: 'streets',
			paint: { 'line-color': '#000', 'line-width': lineWidth(3.5), 'line-opacity': 0 }
		});

		m.on('mousemove', 'st-hit', (e: MapLayerMouseEvent) => {
			const f = e.features?.[0];
			if (!f) return;
			m.getCanvas().style.cursor = 'pointer';
			const id = f.id as number;
			hover = {
				x: e.point.x,
				y: e.point.y,
				name: String(f.properties?.name || 'Unnamed street'),
				route: plan?.assignments[String(id)] ?? null
			};
		});
		m.on('mouseleave', 'st-hit', () => {
			m.getCanvas().style.cursor = '';
			hover = null;
		});
		m.on('click', 'st-hit', (e: MapLayerMouseEvent) => {
			const id = e.features?.[0]?.id as number | undefined;
			if (id === undefined) return;
			const additive =
				e.originalEvent.shiftKey || e.originalEvent.metaKey || e.originalEvent.ctrlKey;
			if (!additive) selection.clear();
			if (additive && selection.has(id)) selection.delete(id);
			else selection.add(id);
			paintStreets();
		});
		m.on('click', (e) => {
			const hits = m.queryRenderedFeatures(e.point, { layers: ['st-hit'] });
			if (!hits.length && !e.originalEvent.shiftKey) {
				selection.clear();
				paintStreets();
			}
		});
		setupBoxSelect(m);
		placeMarkers();
		paintStreets();
	}

	function setupBoxSelect(m: MapLibreMap) {
		const canvas = m.getCanvasContainer();
		let start: { x: number; y: number } | null = null;
		let box: HTMLDivElement | null = null;
		const pos = (e: MouseEvent) => {
			const r = canvas.getBoundingClientRect();
			return { x: e.clientX - r.left - canvas.clientLeft, y: e.clientY - r.top - canvas.clientTop };
		};
		canvas.addEventListener(
			'mousedown',
			(e) => {
				if (!e.shiftKey || e.button !== 0) return;
				m.dragPan.disable();
				start = pos(e);
				const move = (ev: MouseEvent) => {
					if (!start) return;
					const p = pos(ev);
					if (!box) {
						box = document.createElement('div');
						box.className = 'pm-box';
						canvas.appendChild(box);
					}
					const minX = Math.min(start.x, p.x);
					const minY = Math.min(start.y, p.y);
					box.style.transform = `translate(${minX}px, ${minY}px)`;
					box.style.width = `${Math.abs(p.x - start.x)}px`;
					box.style.height = `${Math.abs(p.y - start.y)}px`;
				};
				const up = (ev: MouseEvent) => {
					document.removeEventListener('mousemove', move);
					document.removeEventListener('mouseup', up);
					m.dragPan.enable();
					const p = pos(ev);
					if (box && start) {
						const feats = m.queryRenderedFeatures(
							[
								[Math.min(start.x, p.x), Math.min(start.y, p.y)],
								[Math.max(start.x, p.x), Math.max(start.y, p.y)]
							],
							{ layers: ['st-hit'] }
						);
						for (const f of feats) if (typeof f.id === 'number') selection.add(f.id);
						paintStreets();
					}
					box?.remove();
					box = null;
					start = null;
				};
				document.addEventListener('mousemove', move);
				document.addEventListener('mouseup', up);
			},
			true
		);
	}

	$effect(() => {
		// repaint when the plan, focus or locks change
		void plan;
		void focus;
		void lockSet;
		untrack(() => paintStreets());
	});

	// --------------------------------------------------------------------------- actions ---

	async function reloadPlan(id = plan?.id) {
		if (!id) return;
		plan = await api<PlanDetail>(`/api/admin/plans/${id}`);
	}

	async function run(label: string, fn: () => Promise<void>) {
		if (busy) return;
		busy = label;
		try {
			await fn();
		} catch (err) {
			toastError(err);
		} finally {
			busy = null;
		}
	}

	function createPlan() {
		return run('Planning routes…', async () => {
			const { id } = await api<{ id: number }>('/api/admin/plans', {
				body: { time_limit_s: timeLimit }
			});
			toast('New plan ready. Review it, then publish it to the drivers.');
			await goto(`/admin?plan=${id}`, { refreshAll: true });
		});
	}

	function optimize() {
		if (!plan) return;
		const id = plan.id;
		return run('Optimizing…', async () => {
			await api(`/api/admin/plans/${id}/optimize`, {
				body: { mode: 'full', time_limit_s: timeLimit }
			});
			await reloadPlan(id);
			toast('Routes re-optimized. Locked streets and routes were kept.');
		});
	}

	function resequence(quiet = false) {
		if (!plan) return;
		const id = plan.id;
		return run('Updating directions…', async () => {
			await api(`/api/admin/plans/${id}/optimize`, { body: { mode: 'resequence' } });
			await reloadPlan(id);
			if (!quiet) toast('Directions updated.');
		});
	}

	function scheduleResequence() {
		if (resequenceTimer) clearTimeout(resequenceTimer);
		resequenceTimer = setTimeout(() => {
			resequenceTimer = null;
			if (busy) scheduleResequence();
			else void resequence(true);
		}, 1200);
	}

	async function assign(route: number) {
		if (!plan || !selection.size) return;
		const ids = [...selection];
		const id = plan.id;
		await run('Moving streets…', async () => {
			const { moved } = await api<{ moved: number }>(`/api/admin/plans/${id}/assign`, {
				body: { street_ids: ids, route }
			});
			await reloadPlan(id);
			toast(
				moved
					? `Moved ${moved} street${moved > 1 ? 's' : ''} to route ${route}.`
					: 'Already on that route.'
			);
		});
		selection.clear();
		paintStreets();
		if (plan?.stale) scheduleResequence();
	}

	function lockSelection(locked: boolean) {
		if (!plan || !selection.size) return;
		const id = plan.id;
		const ids = [...selection];
		return run(locked ? 'Locking…' : 'Unlocking…', async () => {
			await api(`/api/admin/plans/${id}/lock`, { body: { street_ids: ids, locked } });
			await reloadPlan(id);
			toast(locked ? `Locked ${ids.length} street(s) to their routes.` : 'Unlocked.');
		});
	}

	function toggleRouteLock(number: number, locked: boolean) {
		if (!plan) return;
		const id = plan.id;
		return run('Saving…', async () => {
			await api(`/api/admin/plans/${id}/lock`, { body: { route: number, locked } });
			await reloadPlan(id);
		});
	}

	function publish() {
		if (!plan) return;
		const id = plan.id;
		return run('Publishing…', async () => {
			if (plan?.stale)
				await api(`/api/admin/plans/${id}/optimize`, { body: { mode: 'resequence' } });
			await api(`/api/admin/plans/${id}/publish`, { body: {} });
			toast('Published. Drivers get these routes the next time they open the app.');
			await refreshAll();
		});
	}

	function rename() {
		if (!plan || !newName.trim()) return;
		const id = plan.id;
		return run('Saving…', async () => {
			await api(`/api/admin/plans/${id}`, { method: 'PATCH', body: { name: newName.trim() } });
			renaming = false;
			await refreshAll();
		});
	}

	function removePlan() {
		if (!plan || !confirm(`Delete “${plan.name}”? This cannot be undone.`)) return;
		const id = plan.id;
		return run('Deleting…', async () => {
			await api(`/api/admin/plans/${id}`, { method: 'DELETE' });
			await goto('/admin', { refreshAll: true });
		});
	}

	function loadDemo() {
		return run('Loading the demo town…', async () => {
			const res = await api<{ message: string }>('/api/admin/import', { body: { demo: true } });
			toast(res.message);
			await refreshAll();
			location.reload();
		});
	}

	function focusRoute(n: number) {
		focus = focus === n ? null : n;
		const r = plan?.routes.find((x) => x.number === focus);
		if (r && map) {
			const b = fitBoundsOf(r.path);
			if (b)
				map.fitBounds(b, { padding: { top: 60, bottom: 60, left: 60, right: 60 }, duration: 600 });
		}
	}

	function pickInstruction(i: Instruction) {
		map?.flyTo({ center: i.location, zoom: Math.max(map.getZoom(), 16), duration: 600 });
	}

	function onkeydown(e: KeyboardEvent) {
		const t = e.target as HTMLElement;
		if (t.closest('input, textarea, select')) return;
		if (e.key === 'Escape') {
			selection.clear();
			focus = null;
			paintStreets();
		} else if (/^[1-9]$/.test(e.key) && selection.size && plan) {
			const n = Number(e.key);
			if (plan.routes.some((r) => r.number === n)) void assign(n);
		}
	}

	onDestroy(() => {
		if (resequenceTimer) clearTimeout(resequenceTimer);
		markers.forEach((m) => m.remove());
	});
</script>

<svelte:head><title>Planner · Plowmap</title></svelte:head>
<svelte:window {onkeydown} />

<div class="layout">
	<aside class="side scroll">
		{#if !plan}
			<section class="empty">
				<h2>Plan your plow routes</h2>
				<p class="muted">Plowmap splits your streets into balanced routes, one per truck.</p>
				<ul class="checklist">
					<li class:done={ready.streets > 0}>
						<span></span>{ready.streets} streets imported
						{#if !ready.streets}<a href="/admin/settings">Import</a>{/if}
					</li>
					<li class:done={ready.depots > 0}>
						<span></span>{ready.depots} depot{ready.depots === 1 ? '' : 's'}
					</li>
					<li class:done={ready.trucks > 0}>
						<span></span>{ready.trucks} active truck{ready.trucks === 1 ? '' : 's'}
					</li>
				</ul>
				{#if ready.streets && ready.depots && ready.trucks}
					<button class="btn primary lg" onclick={createPlan} disabled={!!busy}>
						Create the first plan
					</button>
				{:else}
					<button class="btn primary lg" onclick={loadDemo} disabled={!!busy}>
						Try the demo town
					</button>
					<p class="hint">Or import your own town from OpenStreetMap in Settings.</p>
				{/if}
			</section>
		{:else}
			<section class="plan-head">
				<div class="plan-row">
					<select
						class="select"
						aria-label="Plan"
						value={plan.id}
						onchange={(e) => goto(`/admin?plan=${e.currentTarget.value}`)}
					>
						{#each data.plans as p (p.id)}
							<option value={p.id}>{p.name}{p.status === 'published' ? ' · published' : ''}</option>
						{/each}
					</select>
					<button
						class="btn"
						onclick={createPlan}
						disabled={!!busy}
						title="Solve a new plan from scratch"
					>
						New plan
					</button>
				</div>
				<div class="plan-title">
					{#if renaming}
						<form
							class="rename"
							onsubmit={(e) => {
								e.preventDefault();
								void rename();
							}}
						>
							<input class="input" bind:value={newName} aria-label="Plan name" />
							<button class="btn sm primary">Save</button>
							<button class="btn sm ghost" type="button" onclick={() => (renaming = false)}>
								Cancel
							</button>
						</form>
					{:else}
						<h2>{plan.name}</h2>
						<span
							class="chip {plan.status === 'published'
								? 'green'
								: plan.status === 'draft'
									? 'blue'
									: ''}"
						>
							{plan.status}
						</span>
						<button
							class="btn ghost sm"
							onclick={() => {
								newName = plan?.name ?? '';
								renaming = true;
							}}
						>
							Rename
						</button>
						<button class="btn ghost sm danger" onclick={removePlan}>Delete</button>
					{/if}
				</div>
				<p class="updated muted">
					Updated {timeAgo(plan.updated_at)}{plan.stats.method
						? ` · ${plan.stats.method} · ${plan.stats.solve_s?.toFixed(1)} s`
						: ''}
				</p>
			</section>

			<section class="kpis">
				<div class="kpi">
					<span class="k">Town done in</span>
					<strong class="num">{formatDuration(maxDuration)}</strong>
				</div>
				<div class="kpi">
					<span class="k">Balance</span>
					<strong class="num">{pct(plan.stats.balance ?? 0)}</strong>
				</div>
				<div class="kpi">
					<span class="k">Truck time</span>
					<strong class="num">{formatDuration(totalMin)}</strong>
				</div>
			</section>

			<section class="actions">
				<label class="limit">
					<span class="label">Solve for</span>
					<select class="select" bind:value={timeLimit} aria-label="Optimization time">
						<option value={5}>5 s</option>
						<option value={10}>10 s</option>
						<option value={20}>20 s</option>
						<option value={60}>1 min</option>
						<option value={180}>3 min</option>
					</select>
				</label>
				<button class="btn" onclick={optimize} disabled={!!busy}>Optimize</button>
				<button
					class="btn primary"
					onclick={publish}
					disabled={!!busy || plan.status === 'published'}
				>
					{plan.status === 'published' ? 'Published' : 'Publish'}
				</button>
			</section>

			{#if busy}
				<div class="alert info busy"><span class="spinner"></span>{busy}</div>
			{:else if plan.stale}
				<div class="alert warn">
					Streets changed since these directions were made.
					<button class="btn sm" onclick={() => resequence()}>Update directions</button>
				</div>
			{/if}
			{#each plan.warnings as w (w)}<div class="alert warn">{w}</div>{/each}
			{#if plan.unassigned.length}
				<div class="alert warn">
					{plan.unassigned.length} street(s) could not be routed: {plan.unassigned[0].reason}.
				</div>
			{/if}

			<section class="routes" role="list" aria-label="Routes">
				<div class="routes-head">
					<h3>Routes</h3>
					<span class="hint">Drag selected streets onto a route, or press its number</span>
				</div>
				{#each plan.routes as r (r.id)}
					<RouteCard
						route={r}
						{maxDuration}
						units={data.settings.units}
						focused={focus === r.number}
						canDrop={selection.size > 0}
						onfocus={() => focusRoute(r.number)}
						onlock={() => toggleRouteLock(r.number, !r.locked)}
						ondropstreets={() => assign(r.number)}
						ondirections={() => {
							directionsFor = directionsFor === r.number ? null : r.number;
							if (directionsFor && focus !== r.number) focusRoute(r.number);
						}}
					/>
					{#if directionsFor === r.number && directionsRoute}
						<div class="dirs card">
							<div class="dirs-head">
								<strong>Turn-by-turn · Route {r.number}</strong>
								<span class="muted">{directionsRoute.instructions.length} steps</span>
							</div>
							<Directions
								instructions={directionsRoute.instructions}
								units={data.settings.units}
								color={r.color}
								onpick={pickInstruction}
							/>
						</div>
					{/if}
				{/each}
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
		>
			{#if hover}
				<div class="tip" style="left:{hover.x + 14}px; top:{hover.y + 14}px">
					<strong>{hover.name}</strong>
					{#if hover.route}<span>Route {hover.route}</span>{/if}
				</div>
			{/if}
			{#if plan && selection.size}
				<div class="selbar card">
					<div
						class="chipdrag"
						draggable="true"
						role="button"
						tabindex="0"
						aria-label="Drag selected streets onto a route"
						ondragstart={(e) => e.dataTransfer?.setData('text/plain', 'plowmap-selection')}
					>
						<span class="count">{selection.size}</span>
						<span class="names">{selectedNames.join(', ')}{selection.size > 3 ? '…' : ''}</span>
					</div>
					<span class="sep"></span>
					<span class="label">Move to</span>
					{#each plan.routes as r (r.id)}
						<button
							class="rbtn"
							style="--c:{r.color}"
							disabled={r.locked || !!busy}
							title="Route {r.number} · {r.truck_name}"
							onclick={() => assign(r.number)}
						>
							{r.number}
						</button>
					{/each}
					<span class="sep"></span>
					<button class="btn sm" onclick={() => lockSelection(true)} disabled={!!busy}>Lock</button>
					<button class="btn sm ghost" onclick={() => lockSelection(false)} disabled={!!busy}>
						Unlock
					</button>
					<button
						class="btn sm ghost"
						onclick={() => {
							selection.clear();
							paintStreets();
						}}
					>
						Clear
					</button>
				</div>
			{:else if plan}
				<div class="maphint">
					Click a street to select it · Shift-click or Shift-drag to select more
				</div>
			{/if}
			{#if focusedRoute}
				<div class="focuschip card" style="--c:{focusedRoute.color}">
					<span class="dot" style="background:{focusedRoute.color}"></span>
					Showing route {focusedRoute.number} · {focusedRoute.truck_name}
					<button class="btn ghost sm" onclick={() => (focus = null)}>Show all</button>
				</div>
			{/if}
		</MapView>
	</section>
</div>

<style>
	.layout {
		position: absolute;
		inset: 0;
		display: grid;
		grid-template-columns: 400px 1fr;
	}
	.side {
		background: var(--panel);
		border-right: 1px solid var(--line);
		padding: 16px;
		display: flex;
		flex-direction: column;
		gap: 14px;
		min-height: 0;
	}
	.mapcol {
		position: relative;
		min-width: 0;
	}
	.empty {
		display: grid;
		gap: 14px;
		padding: 18px 4px;
	}
	.empty h2 {
		font-size: 20px;
	}
	.checklist {
		list-style: none;
		padding: 0;
		margin: 0;
		display: grid;
		gap: 8px;
	}
	.checklist li {
		display: flex;
		align-items: center;
		gap: 10px;
	}
	.checklist li span {
		width: 18px;
		height: 18px;
		border-radius: 50%;
		border: 2px solid var(--line-strong);
	}
	.checklist li.done span {
		background: var(--ok);
		border-color: var(--ok);
		box-shadow: inset 0 0 0 3px #fff;
	}
	.checklist a {
		margin-left: auto;
		font-size: 12px;
	}
	.plan-row {
		display: flex;
		gap: 8px;
	}
	.plan-title {
		display: flex;
		align-items: center;
		gap: 8px;
		margin-top: 12px;
	}
	.plan-title h2 {
		font-size: 18px;
		margin-right: auto;
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}
	.rename {
		display: flex;
		gap: 6px;
		width: 100%;
	}
	.updated {
		margin: 4px 0 0;
		font-size: 12px;
	}
	.kpis {
		display: grid;
		grid-template-columns: repeat(3, 1fr);
		gap: 8px;
	}
	.kpi {
		padding: 10px 12px;
		border-radius: 10px;
		background: var(--panel-2);
		border: 1px solid var(--line);
		display: grid;
		gap: 2px;
	}
	.kpi .k {
		font-size: 11px;
		color: var(--muted);
		font-weight: 600;
	}
	.kpi strong {
		font-size: 17px;
		letter-spacing: -0.01em;
	}
	.actions {
		display: flex;
		align-items: flex-end;
		gap: 8px;
	}
	.limit {
		display: grid;
		gap: 3px;
		width: 92px;
	}
	.actions .btn {
		flex: 1;
	}
	.busy {
		display: flex;
		align-items: center;
		gap: 10px;
	}
	.spinner {
		width: 14px;
		height: 14px;
		border-radius: 50%;
		border: 2px solid #b8cff0;
		border-top-color: var(--blue-500);
		animation: spin 0.8s linear infinite;
	}
	.alert .btn {
		margin-left: 8px;
	}
	.routes {
		display: grid;
		gap: 8px;
	}
	.routes-head {
		display: flex;
		align-items: baseline;
		justify-content: space-between;
		gap: 8px;
	}
	.routes-head h3 {
		font-size: 14px;
	}
	.dirs {
		padding: 10px;
		max-height: 360px;
		overflow-y: auto;
		margin-top: -2px;
	}
	.dirs-head {
		display: flex;
		justify-content: space-between;
		margin: 0 4px 8px;
		font-size: 12.5px;
	}
	.tip {
		position: absolute;
		pointer-events: none;
		background: rgba(11, 37, 69, 0.94);
		color: #fff;
		padding: 6px 9px;
		border-radius: 8px;
		font-size: 12px;
		display: grid;
		gap: 1px;
		z-index: 3;
		box-shadow: var(--shadow);
	}
	.tip span {
		color: #a9c1df;
	}
	.selbar {
		position: absolute;
		left: 50%;
		bottom: 22px;
		transform: translateX(-50%);
		display: flex;
		align-items: center;
		gap: 8px;
		padding: 8px 10px;
		box-shadow: var(--shadow-lg);
		z-index: 4;
		white-space: nowrap;
	}
	.chipdrag {
		display: flex;
		align-items: center;
		gap: 8px;
		padding: 4px 10px 4px 4px;
		border-radius: 8px;
		background: var(--navy-900);
		color: #fff;
		cursor: grab;
		max-width: 280px;
	}
	.chipdrag .count {
		background: var(--ice);
		color: var(--navy-900);
		border-radius: 6px;
		padding: 1px 7px;
		font-weight: 750;
	}
	.chipdrag .names {
		overflow: hidden;
		text-overflow: ellipsis;
		font-size: 12.5px;
	}
	.sep {
		width: 1px;
		height: 22px;
		background: var(--line);
	}
	.rbtn {
		width: 28px;
		height: 28px;
		border-radius: 7px;
		border: 0;
		background: var(--c);
		color: #fff;
		font-weight: 750;
		cursor: pointer;
	}
	.rbtn:disabled {
		opacity: 0.35;
		cursor: not-allowed;
	}
	.maphint {
		position: absolute;
		left: 50%;
		bottom: 22px;
		transform: translateX(-50%);
		background: rgba(255, 255, 255, 0.92);
		border: 1px solid var(--line);
		padding: 6px 12px;
		border-radius: 999px;
		font-size: 12px;
		color: var(--ink-2);
		box-shadow: var(--shadow-sm);
		z-index: 2;
	}
	.focuschip {
		position: absolute;
		top: 14px;
		left: 14px;
		display: flex;
		align-items: center;
		gap: 8px;
		padding: 6px 6px 6px 12px;
		font-weight: 600;
		font-size: 13px;
		box-shadow: var(--shadow);
		z-index: 2;
		border-left: 4px solid var(--c);
	}
	:global(.pm-box) {
		position: absolute;
		top: 0;
		left: 0;
		background: rgba(47, 128, 237, 0.12);
		border: 2px solid #2f80ed;
		border-radius: 4px;
		pointer-events: none;
	}
	@media (max-width: 960px) {
		.layout {
			grid-template-columns: 1fr;
			grid-template-rows: 55% 45%;
		}
		.side {
			order: 2;
			border-right: 0;
			border-top: 1px solid var(--line);
		}
	}
</style>
