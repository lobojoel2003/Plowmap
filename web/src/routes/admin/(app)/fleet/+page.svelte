<script lang="ts">
	import { refreshAll } from '$app/navigation';
	import { onDestroy } from 'svelte';
	import type { Map as MapLibreMap, Marker } from 'maplibre-gl';
	import type { FeatureCollection as GeoJSONFeatureCollection } from 'geojson';
	import { api } from '#lib/api.js';
	import MapView from '#lib/components/MapView.svelte';
	import type { MapLib } from '#lib/map/types.js';
	import { markerElement } from '#lib/map/markers.js';
	import { featureCoords, fitBoundsOf, lineWidth } from '#lib/map/style.js';
	import { toast, toastError } from '#lib/toast.svelte.js';
	import type { Facility, Truck, TruckSize } from '#lib/types.js';
	import type { PageProps } from './$types';

	let { data }: PageProps = $props();

	type PlaceKind = 'depots' | 'salt-sheds';
	interface TruckForm {
		id: number | null;
		name: string;
		size: TruckSize;
		depot_id: number | null;
		salt_capacity_kg: number;
		plow_speed_kph: number;
		deadhead_speed_kph: number;
		max_shift_min: number | null;
		active: boolean;
		pin: string;
	}

	let editing = $state<TruckForm | null>(null);
	let placing = $state<{ kind: PlaceKind; id: number | null; name: string } | null>(null);
	let busy = $state(false);
	let map: MapLibreMap | null = null;
	let lib: MapLib | null = null;
	let markers: Marker[] = [];

	const metric = $derived(data.settings.units === 'metric');
	const kgPerTon = 907.185;

	function blank(): TruckForm {
		return {
			id: null,
			name: `Truck ${data.trucks.length + 1}`,
			size: 'large',
			depot_id: data.depots[0]?.id ?? null,
			salt_capacity_kg: 8000,
			plow_speed_kph: 22,
			deadhead_speed_kph: 45,
			max_shift_min: null,
			active: true,
			pin: ''
		};
	}

	function edit(t: Truck) {
		editing = { ...t, pin: '' };
	}

	async function act(fn: () => Promise<unknown>, done: string) {
		busy = true;
		try {
			await fn();
			await refreshAll();
			placeMarkers();
			toast(done);
			return true;
		} catch (err) {
			toastError(err);
			return false;
		} finally {
			busy = false;
		}
	}

	async function saveTruck() {
		if (!editing) return;
		const t = editing;
		const body = { ...t, pin: t.pin || null };
		const ok = await act(
			() =>
				t.id
					? api(`/api/admin/trucks/${t.id}`, { method: 'PATCH', body })
					: api('/api/admin/trucks', { body }),
			t.id ? `${t.name} saved.` : `${t.name} added.`
		);
		if (ok) editing = null;
	}

	function removeTruck(t: Truck) {
		if (!confirm(`Remove ${t.name}? Its routes in existing plans become unassigned.`)) return;
		void act(() => api(`/api/admin/trucks/${t.id}`, { method: 'DELETE' }), `${t.name} removed.`);
	}

	function removePlace(kind: PlaceKind, p: Facility) {
		if (!confirm(`Remove ${p.name}?`)) return;
		void act(() => api(`/api/admin/${kind}/${p.id}`, { method: 'DELETE' }), `${p.name} removed.`);
	}

	function startPlacing(kind: PlaceKind, place?: Facility) {
		const name =
			place?.name ??
			prompt(
				kind === 'depots' ? 'Depot name' : 'Salt shed name',
				kind === 'depots' ? 'DPW Garage' : 'Salt shed'
			);
		if (!name) return;
		placing = { kind, id: place?.id ?? null, name };
		if (map) map.getCanvas().style.cursor = 'crosshair';
	}

	async function placeAt(lon: number, lat: number) {
		if (!placing) return;
		const p = placing;
		placing = null;
		if (map) map.getCanvas().style.cursor = '';
		await act(
			() =>
				p.id
					? api(`/api/admin/${p.kind}/${p.id}`, {
							method: 'PATCH',
							body: { name: p.name, lon, lat }
						})
					: api(`/api/admin/${p.kind}`, { body: { name: p.name, lon, lat } }),
			`${p.name} placed.`
		);
	}

	function placeMarkers() {
		if (!map || !lib) return;
		markers.forEach((m) => m.remove());
		const make = (kind: PlaceKind, p: Facility) => {
			const marker = new lib!.Marker({
				element: markerElement(
					kind === 'depots' ? 'depot' : 'salt',
					p.name,
					kind === 'depots' ? 32 : 26
				),
				draggable: true
			})
				.setLngLat([p.lon, p.lat])
				.addTo(map!);
			marker.on('dragend', () => {
				const { lng, lat } = marker.getLngLat();
				void act(
					() =>
						api(`/api/admin/${kind}/${p.id}`, {
							method: 'PATCH',
							body: { name: p.name, lon: lng, lat }
						}),
					`${p.name} moved.`
				);
			});
			return marker;
		};
		markers = [
			...data.depots.map((d) => make('depots', d)),
			...data.saltSheds.map((s) => make('salt-sheds', s))
		];
	}

	function onready(m: MapLibreMap, ml: MapLib) {
		map = m;
		lib = ml;
		m.addSource('streets', {
			type: 'geojson',
			data: data.streets as unknown as GeoJSONFeatureCollection
		});
		m.addLayer({
			id: 'f-casing',
			type: 'line',
			source: 'streets',
			paint: { 'line-color': '#fff', 'line-width': lineWidth(1.6) }
		});
		m.addLayer({
			id: 'f-line',
			type: 'line',
			source: 'streets',
			paint: { 'line-color': '#9db0c6', 'line-width': lineWidth(1) }
		});
		m.on('click', (e) => void placeAt(e.lngLat.lng, e.lngLat.lat));
		placeMarkers();
	}

	onDestroy(() => markers.forEach((m) => m.remove()));

	const depotName = (id: number | null) => data.depots.find((d) => d.id === id)?.name ?? 'No depot';
	const capLabel = (kg: number) =>
		metric ? `${(kg / 1000).toFixed(1)} t` : `${(kg / kgPerTon).toFixed(1)} tons`;
</script>

<svelte:head><title>Fleet · Plowmap</title></svelte:head>

<div class="layout">
	<aside class="side scroll">
		<section class="block">
			<div class="head">
				<h2>Trucks</h2>
				<button class="btn sm primary" onclick={() => (editing = blank())} disabled={busy}>
					Add truck
				</button>
			</div>
			{#if !data.trucks.length}<p class="muted">No trucks yet.</p>{/if}
			<ul class="list">
				{#each data.trucks as t (t.id)}
					<li class="item" class:inactive={!t.active}>
						<div class="avatar">{t.size[0].toUpperCase()}</div>
						<div class="info">
							<strong>{t.name}</strong>
							<span class="muted small">
								{t.size} · {capLabel(t.salt_capacity_kg)} salt · {depotName(t.depot_id)}
								{#if !t.has_pin}· <span class="warn">no PIN</span>{/if}
								{#if !t.active}· off duty{/if}
							</span>
						</div>
						<button class="btn ghost sm" onclick={() => edit(t)}>Edit</button>
					</li>
				{/each}
			</ul>
		</section>

		{#if editing}
			<form
				class="card form"
				onsubmit={(e) => {
					e.preventDefault();
					void saveTruck();
				}}
			>
				<h3>{editing.id ? `Edit ${editing.name}` : 'New truck'}</h3>
				<label class="field">
					<span>Name</span><input class="input" bind:value={editing.name} required maxlength="80" />
				</label>
				<div class="grid2">
					<label class="field">
						<span>Size</span>
						<select class="select" bind:value={editing.size}>
							<option value="small">Small (pickup)</option>
							<option value="medium">Medium</option>
							<option value="large">Large</option>
						</select>
					</label>
					<label class="field">
						<span>Depot</span>
						<select class="select" bind:value={editing.depot_id}>
							{#each data.depots as d (d.id)}<option value={d.id}>{d.name}</option>{/each}
						</select>
					</label>
					<label class="field">
						<span>Salt capacity (kg)</span><input
							class="input"
							type="number"
							min="50"
							step="50"
							bind:value={editing.salt_capacity_kg}
						/>
					</label>
					<label class="field">
						<span>Shift limit (min)</span><input
							class="input"
							type="number"
							min="15"
							placeholder="Town default"
							bind:value={editing.max_shift_min}
						/>
					</label>
					<label class="field">
						<span>Plowing speed (km/h)</span><input
							class="input"
							type="number"
							min="3"
							max="90"
							bind:value={editing.plow_speed_kph}
						/>
					</label>
					<label class="field">
						<span>Travel speed (km/h)</span><input
							class="input"
							type="number"
							min="5"
							max="130"
							bind:value={editing.deadhead_speed_kph}
						/>
					</label>
				</div>
				<label class="field">
					<span>Driver PIN {editing.id ? '(leave empty to keep)' : ''}</span>
					<input
						class="input"
						inputmode="numeric"
						pattern="\d{'{'}4,8}"
						maxlength="8"
						autocomplete="off"
						bind:value={editing.pin}
						placeholder="4–8 digits"
					/>
				</label>
				<label class="switch">
					<span>On duty (included in plans)</span><input
						type="checkbox"
						bind:checked={editing.active}
					/>
				</label>
				<div class="buttons">
					{#if editing.id}
						{@const current = data.trucks.find((t) => t.id === editing?.id)}
						{#if current}<button
								class="btn danger"
								type="button"
								onclick={() => removeTruck(current)}
							>
								Remove
							</button>{/if}
					{/if}
					<span class="grow"></span>
					<button class="btn" type="button" onclick={() => (editing = null)}>Cancel</button>
					<button class="btn primary" type="submit" disabled={busy}>Save</button>
				</div>
			</form>
		{/if}

		{#each [{ kind: 'depots' as const, title: 'Depots', list: data.depots, icon: 'depot' }, { kind: 'salt-sheds' as const, title: 'Salt sheds', list: data.saltSheds, icon: 'salt' }] as group (group.kind)}
			<section class="block">
				<div class="head">
					<h2>{group.title}</h2>
					<button class="btn sm" onclick={() => startPlacing(group.kind)} disabled={busy}>
						Add on map
					</button>
				</div>
				<ul class="list">
					{#each group.list as p (p.id)}
						<li class="item">
							<div class="avatar {group.icon}"></div>
							<div class="info">
								<strong>{p.name}</strong>
								<span class="muted small num">{p.lat.toFixed(5)}, {p.lon.toFixed(5)}</span>
							</div>
							<button class="btn ghost sm" onclick={() => startPlacing(group.kind, p)}>Move</button>
							<button class="btn ghost sm danger" onclick={() => removePlace(group.kind, p)}>
								Remove
							</button>
						</li>
					{/each}
				</ul>
			</section>
		{/each}
		<p class="hint">Drag the markers on the map to fine-tune locations.</p>
	</aside>
	<section class="mapcol">
		<MapView
			center={data.settings.center}
			zoom={data.settings.zoom}
			basemap={data.settings.basemapStyleUrl}
			units={data.settings.units}
			attribution={data.settings.dataAttribution}
			overlays={data.overlays}
			showPois={false}
			fit={fitBoundsOf(featureCoords(data.streets))}
			{onready}
		>
			{#if placing}
				<div class="placing card">
					Click the map to place <strong>{placing.name}</strong>
					<button
						class="btn ghost sm"
						onclick={() => {
							placing = null;
							if (map) map.getCanvas().style.cursor = '';
						}}
					>
						Cancel
					</button>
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
		grid-template-columns: 420px 1fr;
	}
	.side {
		background: var(--panel);
		border-right: 1px solid var(--line);
		padding: 18px 16px;
		display: flex;
		flex-direction: column;
		gap: 18px;
		min-height: 0;
	}
	.mapcol {
		position: relative;
	}
	.head {
		display: flex;
		justify-content: space-between;
		align-items: center;
		margin-bottom: 8px;
	}
	.head h2 {
		font-size: 16px;
	}
	.list {
		list-style: none;
		margin: 0;
		padding: 0;
		display: grid;
		gap: 6px;
	}
	.item {
		display: flex;
		align-items: center;
		gap: 10px;
		padding: 8px 10px;
		border: 1px solid var(--line);
		border-radius: 10px;
	}
	.item.inactive {
		opacity: 0.6;
	}
	.avatar {
		width: 30px;
		height: 30px;
		border-radius: 8px;
		background: var(--navy-900);
		color: #fff;
		display: grid;
		place-items: center;
		font-weight: 750;
		font-size: 12px;
		flex: none;
	}
	.avatar.salt {
		background: #6b7c93;
		clip-path: polygon(50% 8%, 96% 92%, 4% 92%);
		border-radius: 0;
	}
	.info {
		flex: 1;
		min-width: 0;
		display: grid;
	}
	.small {
		font-size: 12px;
	}
	.warn {
		color: var(--warn);
		font-weight: 600;
	}
	.form {
		padding: 16px;
		display: grid;
		gap: 12px;
		border-color: #cfe0f8;
		box-shadow: var(--shadow);
	}
	.form h3 {
		font-size: 15px;
	}
	.grid2 {
		display: grid;
		grid-template-columns: 1fr 1fr;
		gap: 10px;
	}
	.buttons {
		display: flex;
		gap: 8px;
	}
	.grow {
		flex: 1;
	}
	.placing {
		position: absolute;
		top: 14px;
		left: 50%;
		transform: translateX(-50%);
		padding: 8px 8px 8px 14px;
		display: flex;
		align-items: center;
		gap: 10px;
		box-shadow: var(--shadow-lg);
		z-index: 3;
	}
</style>
