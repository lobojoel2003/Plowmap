<script lang="ts">
	import { onDestroy, onMount } from 'svelte';
	import type { GeoJSONSource, Map as MapLibreMap } from 'maplibre-gl';
	import type { FeatureCollection as GeoJSONFeatureCollection } from 'geojson';
	import Directions from '#lib/components/Directions.svelte';
	import Logo from '#lib/components/Logo.svelte';
	import ManeuverIcon from '#lib/components/ManeuverIcon.svelte';
	import MapView from '#lib/components/MapView.svelte';
	import {
		routeStretches,
		type DriverRoute,
		type DriverTruck,
		type QueuedPoint
	} from '#lib/driver.js';
	import { formatDistance, formatDuration } from '#lib/format.js';
	import { lineWidth } from '#lib/map/style.js';
	import { RouteTracker, type Progress } from '#lib/nav.js';
	import type { Instruction, LonLat } from '#lib/types.js';
	import { version } from '#lib/version.js';

	const TOKEN_KEY = 'plowmap.driver.token';
	const QUEUE_KEY = 'plowmap.driver.queue';

	let token = $state<string | null>(null);
	let trucks = $state<DriverTruck[]>([]);
	let townName = $state('');
	let truckId = $state<number | null>(null);
	let pin = $state('');
	let error = $state('');
	let loading = $state(true);
	let data = $state<DriverRoute | null>(null);
	let progress = $state<Progress | null>(null);
	let bladeOverride = $state<boolean | null>(null);
	let overrideFor = -1;
	let showSteps = $state(false);
	let gpsState = $state<'off' | 'on' | 'denied' | 'sim'>('off');
	let pending = $state(0);
	let plowedToast = $state('');
	let follow = $state(true);

	let tracker: RouteTracker | null = null;
	let map: MapLibreMap | null = null;
	let watchId: number | null = null;
	let simTimer: ReturnType<typeof setInterval> | null = null;
	let uploadTimer: ReturnType<typeof setInterval> | null = null;
	let queue: QueuedPoint[] = [];

	const ins = $derived(data && progress ? data.route.instructions[progress.instruction] : null);
	const nextIns = $derived(
		data && progress ? data.route.instructions[progress.instruction + 1] : null
	);
	const blade = $derived(bladeOverride ?? ins?.plow ?? false);
	const minutesLeft = $derived(
		data && progress
			? data.route.stats.duration_min * (1 - progress.fraction)
			: (data?.route.stats.duration_min ?? 0)
	);

	async function call<T>(path: string, init: RequestInit = {}): Promise<T> {
		const res = await fetch(path, {
			...init,
			headers: {
				...(init.body ? { 'content-type': 'application/json' } : {}),
				...(token ? { authorization: `Bearer ${token}` } : {})
			}
		});
		const body = (await res.json().catch(() => ({}))) as T & { message?: string };
		if (res.status === 401 && token) signOut();
		if (!res.ok) throw new Error(body.message ?? res.statusText);
		return body;
	}

	async function loadTrucks() {
		const res = await call<{ town: { name: string }; trucks: DriverTruck[] }>('/api/driver/trucks');
		trucks = res.trucks;
		townName = res.town.name;
		truckId ??= trucks[0]?.id ?? null;
	}

	async function login(e: SubmitEvent) {
		e.preventDefault();
		error = '';
		try {
			const res = await call<{ token: string }>('/api/driver/login', {
				method: 'POST',
				body: JSON.stringify({ truck_id: truckId, pin })
			});
			token = res.token;
			localStorage.setItem(TOKEN_KEY, res.token);
			pin = '';
			await loadRoute();
		} catch (err) {
			error = err instanceof Error ? err.message : String(err);
		}
	}

	async function loadRoute() {
		loading = true;
		try {
			data = await call<DriverRoute>('/api/driver/route');
			tracker = new RouteTracker(data.route.path, data.route.instructions);
			progress = tracker.update(data.route.path[0]);
			error = '';
		} catch (err) {
			error = err instanceof Error ? err.message : String(err);
			data = null;
		} finally {
			loading = false;
		}
	}

	function signOut() {
		stopGps();
		stopSim();
		token = null;
		data = null;
		localStorage.removeItem(TOKEN_KEY);
		void loadTrucks();
	}

	function onFix(p: LonLat, heading: number | null, speed: number | null, accuracy: number | null) {
		if (!tracker || !data) return;
		progress = tracker.update(p, heading, speed);
		if (overrideFor !== progress.instruction) {
			bladeOverride = null;
			overrideFor = progress.instruction;
		}
		queue.push({
			lat: p[1],
			lon: p[0],
			ts: new Date().toISOString(),
			speed_mps: speed,
			heading_deg: heading,
			accuracy_m: accuracy,
			plow_down: blade
		});
		pending = queue.length;
		localStorage.setItem(QUEUE_KEY, JSON.stringify(queue.slice(-5000)));
		drawPosition(p);
	}

	function drawPosition(p: LonLat) {
		if (!map || !tracker || !progress) return;
		void map.getSource<GeoJSONSource>('me')?.setData({
			type: 'Feature',
			properties: {},
			geometry: { type: 'Point', coordinates: p }
		});
		void map.getSource<GeoJSONSource>('done')?.setData({
			type: 'Feature',
			properties: {},
			geometry: {
				type: 'LineString',
				coordinates: [...tracker.path.slice(0, progress.segment + 1), p]
			}
		});
		if (follow) map.easeTo({ center: p, zoom: Math.max(map.getZoom(), 16), duration: 400 });
	}

	async function upload() {
		if (!queue.length || !token) return;
		const batch = queue.slice(0, 500);
		try {
			const res = await call<{ plowed: { name: string }[] }>('/api/driver/positions', {
				method: 'POST',
				body: JSON.stringify({ points: batch })
			});
			queue = queue.slice(batch.length);
			pending = queue.length;
			localStorage.setItem(QUEUE_KEY, JSON.stringify(queue));
			if (res.plowed.length) {
				plowedToast = `Plowed: ${[...new Set(res.plowed.map((s) => s.name || 'unnamed'))].join(', ')}`;
				setTimeout(() => (plowedToast = ''), 4000);
			}
		} catch {
			/* offline: keep the queue and try again later */
		}
	}

	function startGps() {
		if (!('geolocation' in navigator)) {
			gpsState = 'denied';
			return;
		}
		stopSim();
		watchId = navigator.geolocation.watchPosition(
			(pos) =>
				onFix(
					[pos.coords.longitude, pos.coords.latitude],
					pos.coords.heading,
					pos.coords.speed,
					pos.coords.accuracy
				),
			() => (gpsState = 'denied'),
			{ enableHighAccuracy: true, maximumAge: 1000 }
		);
		gpsState = 'on';
	}

	function stopGps() {
		if (watchId !== null) navigator.geolocation.clearWatch(watchId);
		watchId = null;
		if (gpsState === 'on') gpsState = 'off';
	}

	/** Demo: drive the route at 8x speed so the public map lights up. */
	function startSim() {
		if (!tracker) return;
		stopGps();
		gpsState = 'sim';
		let at = progress?.along ?? 0;
		simTimer = setInterval(() => {
			if (!tracker) return;
			const plowing = blade;
			const speed = plowing ? 6.5 : 11;
			at += speed * 8 * 0.25;
			const { point, heading } = tracker.pointAt(at);
			onFix(point, heading, speed, 5);
			if (at >= tracker.total) stopSim();
		}, 250);
	}

	function stopSim() {
		if (simTimer) clearInterval(simTimer);
		simTimer = null;
		if (gpsState === 'sim') gpsState = 'off';
	}

	function step(delta: number) {
		if (!tracker || !data || !progress) return;
		const i = Math.max(
			0,
			Math.min(data.route.instructions.length - 1, progress.instruction + delta)
		);
		const target = data.route.instructions[i];
		progress = tracker.update(target.location);
		map?.easeTo({ center: target.location, zoom: 16.5, duration: 400 });
	}

	function onready(m: MapLibreMap) {
		map = m;
		if (!data) return;
		const color = data.route.color;
		m.addSource('town', { type: 'geojson', data: { type: 'FeatureCollection', features: [] } });
		m.addLayer({
			id: 'town-casing',
			type: 'line',
			source: 'town',
			paint: { 'line-color': '#ffffff', 'line-width': lineWidth(1.5) }
		});
		m.addLayer({
			id: 'town-line',
			type: 'line',
			source: 'town',
			paint: {
				'line-color': ['case', ['to-boolean', ['get', 'plowed_at']], '#9cc3ef', '#b8c2ce'],
				'line-width': lineWidth(0.9)
			}
		});
		void call<GeoJSONFeatureCollection>('/api/driver/streets')
			.then((fc) => m.getSource<GeoJSONSource>('town')?.setData(fc))
			.catch(() => {});
		m.addSource('route', {
			type: 'geojson',
			data: routeStretches(data.route.path, data.route.instructions)
		});
		m.addSource('done', { type: 'geojson', data: { type: 'FeatureCollection', features: [] } });
		m.addSource('me', { type: 'geojson', data: { type: 'FeatureCollection', features: [] } });
		m.addLayer({
			id: 'r-casing',
			type: 'line',
			source: 'route',
			layout: { 'line-cap': 'round', 'line-join': 'round' },
			paint: { 'line-color': '#fff', 'line-width': lineWidth(2.2) }
		});
		m.addLayer({
			id: 'r-plow',
			type: 'line',
			source: 'route',
			filter: ['get', 'plow'],
			layout: { 'line-cap': 'round', 'line-join': 'round' },
			paint: { 'line-color': color, 'line-width': lineWidth(1.4) }
		});
		m.addLayer({
			id: 'r-deadhead',
			type: 'line',
			source: 'route',
			filter: ['!', ['get', 'plow']],
			paint: { 'line-color': '#5d6d7e', 'line-width': lineWidth(0.8), 'line-dasharray': [1.2, 1.2] }
		});
		m.addLayer({
			id: 'r-done',
			type: 'line',
			source: 'done',
			layout: { 'line-cap': 'round', 'line-join': 'round' },
			paint: { 'line-color': '#0b2545', 'line-width': lineWidth(0.6), 'line-opacity': 0.55 }
		});
		m.addLayer({
			id: 'me',
			type: 'circle',
			source: 'me',
			paint: {
				'circle-radius': 9,
				'circle-color': '#1f6fd1',
				'circle-stroke-width': 3,
				'circle-stroke-color': '#fff'
			}
		});
		if (data.bbox) {
			m.fitBounds(
				[
					[data.bbox[0], data.bbox[1]],
					[data.bbox[2], data.bbox[3]]
				],
				{ padding: 40, duration: 0 }
			);
		}
		m.on('dragstart', () => (follow = false));
	}

	onMount(() => {
		token = localStorage.getItem(TOKEN_KEY);
		try {
			queue = JSON.parse(localStorage.getItem(QUEUE_KEY) ?? '[]') as QueuedPoint[];
			pending = queue.length;
		} catch {
			queue = [];
		}
		uploadTimer = setInterval(() => void upload(), 5000);
		if (token) void loadRoute();
		else {
			loading = false;
			void loadTrucks();
		}
	});

	onDestroy(() => {
		stopGps();
		stopSim();
		if (uploadTimer) clearInterval(uploadTimer);
	});
</script>

<svelte:head><title>Driver · Plowmap</title></svelte:head>

{#if !token}
	<main class="login">
		<form class="card box" onsubmit={login}>
			<div class="brand">
				<Logo size={40} />
				<div>
					<h1>Plowmap Driver</h1>
					<p class="muted">{townName}</p>
				</div>
			</div>
			<label class="field">
				<span>Truck</span>
				<select class="select big" bind:value={truckId}>
					{#each trucks as t (t.id)}<option value={t.id}>{t.name} ({t.size})</option>{/each}
				</select>
			</label>
			<label class="field">
				<span>PIN</span>
				<input
					class="input big"
					type="password"
					inputmode="numeric"
					autocomplete="off"
					maxlength="8"
					bind:value={pin}
					required
				/>
			</label>
			{#if error}<p class="alert error">{error}</p>{/if}
			<button class="btn primary lg">Start shift</button>
			<p class="hint">
				The Android app adds offline maps, voice and background GPS. {version.label}
			</p>
		</form>
	</main>
{:else if loading}
	<main class="login"><p class="muted">Loading your route…</p></main>
{:else if !data}
	<main class="login">
		<div class="card box">
			<p class="alert warn">{error || 'No route yet.'}</p>
			<button class="btn" onclick={loadRoute}>Try again</button>
			<button class="btn ghost" onclick={signOut}>Sign out</button>
		</div>
	</main>
{:else}
	<main class="drive">
		<MapView
			center={data.route.path[0]}
			zoom={15}
			basemap={data.style_url ?? ''}
			units={data.units}
			{onready}
		>
			{#if ins}
				<header class="banner" style="--c:{data.route.color}">
					<div class="icon" class:plow={ins.plow}>
						<ManeuverIcon
							type={nextIns?.type ?? 'arrive'}
							modifier={nextIns?.modifier ?? null}
							size={40}
						/>
					</div>
					<div class="what">
						<div class="dist num">
							{progress ? formatDistance(progress.toNext, data.units) : ''}
						</div>
						<div class="text">{nextIns?.text ?? ins.text}</div>
						<div class="now">Now: {ins.plow ? 'plowing' : 'blade up on'} {ins.name}</div>
					</div>
				</header>
			{/if}
			{#if progress?.offRoute}<div class="off">
					Off route — return to the highlighted street
				</div>{/if}
			{#if plowedToast}<div class="plowed">{plowedToast}</div>{/if}

			{#if showSteps}
				<aside class="steps card scroll">
					<Directions
						instructions={data.route.instructions}
						units={data.units}
						color={data.route.color}
						onpick={(i: Instruction) => map?.easeTo({ center: i.location, zoom: 17 })}
					/>
				</aside>
			{/if}

			<footer class="bar">
				<button
					class="blade"
					class:down={blade}
					onclick={() => {
						bladeOverride = !blade;
						overrideFor = progress?.instruction ?? -1;
					}}
				>
					{blade ? 'BLADE DOWN' : 'BLADE UP'}
				</button>
				<div class="prog">
					<strong>
						Route {data.route.number} · {Math.round((progress?.fraction ?? 0) * 100)}%
					</strong>
					<span class="muted">
						{formatDuration(minutesLeft)} left · {pending} point{pending === 1 ? '' : 's'} to send
					</span>
				</div>
				<button class="btn" onclick={() => step(-1)} aria-label="Previous step">‹</button>
				<button class="btn" onclick={() => step(1)} aria-label="Next step">›</button>
				<button class="btn" onclick={() => (showSteps = !showSteps)}>Steps</button>
				{#if gpsState === 'sim'}
					<button class="btn" onclick={stopSim}>Stop demo</button>
				{:else if gpsState === 'on'}
					<button class="btn" onclick={stopGps}>GPS on</button>
				{:else}
					<button class="btn primary" onclick={startGps}>Start GPS</button>
					<button class="btn" onclick={startSim} title="Drive the route automatically (demo)">
						Demo drive
					</button>
				{/if}
				<button class="btn" onclick={() => (follow = true)} disabled={follow}>Recenter</button>
				<button class="btn ghost" onclick={signOut}>Sign out</button>
			</footer>
		</MapView>
	</main>
{/if}

<style>
	.login {
		min-height: 100vh;
		display: grid;
		place-items: center;
		padding: 20px;
		background: linear-gradient(160deg, #0b2545, #13315c);
	}
	.box {
		width: min(400px, 100%);
		padding: 26px;
		display: grid;
		gap: 14px;
	}
	.brand {
		display: flex;
		gap: 12px;
		align-items: center;
	}
	.brand h1 {
		font-size: 20px;
	}
	.brand p {
		margin: 0;
	}
	.big {
		height: 46px;
		font-size: 17px;
	}
	.drive {
		position: fixed;
		inset: 0;
	}
	.banner {
		position: absolute;
		top: 12px;
		left: 12px;
		right: 12px;
		max-width: 720px;
		display: flex;
		gap: 14px;
		align-items: center;
		padding: 14px 16px;
		border-radius: 16px;
		background: var(--navy-900);
		color: #fff;
		box-shadow: var(--shadow-lg);
		z-index: 3;
	}
	.icon {
		width: 64px;
		height: 64px;
		border-radius: 14px;
		display: grid;
		place-items: center;
		background: rgba(255, 255, 255, 0.12);
		flex: none;
	}
	.icon.plow {
		background: var(--c);
	}
	.dist {
		font-size: 30px;
		font-weight: 800;
		letter-spacing: -0.02em;
	}
	.text {
		font-size: 17px;
		font-weight: 600;
	}
	.now {
		font-size: 13px;
		color: #a9c1df;
		margin-top: 2px;
	}
	.off,
	.plowed {
		position: absolute;
		top: 120px;
		left: 50%;
		transform: translateX(-50%);
		padding: 10px 16px;
		border-radius: 12px;
		font-weight: 700;
		z-index: 3;
		box-shadow: var(--shadow);
	}
	.off {
		background: #ffb020;
		color: #3b2600;
	}
	.plowed {
		background: #1f9d6b;
		color: #fff;
		top: 170px;
	}
	.steps {
		position: absolute;
		right: 12px;
		top: 110px;
		bottom: 92px;
		width: min(380px, calc(100% - 24px));
		padding: 8px;
		z-index: 3;
	}
	.bar {
		position: absolute;
		left: 12px;
		right: 12px;
		bottom: 12px;
		display: flex;
		align-items: center;
		gap: 8px;
		padding: 10px;
		border-radius: 16px;
		background: rgba(255, 255, 255, 0.96);
		box-shadow: var(--shadow-lg);
		z-index: 3;
		flex-wrap: wrap;
	}
	.blade {
		height: 56px;
		padding: 0 22px;
		border-radius: 12px;
		border: 0;
		font-weight: 800;
		font-size: 16px;
		letter-spacing: 0.04em;
		background: #5d6d7e;
		color: #fff;
		cursor: pointer;
	}
	.blade.down {
		background: linear-gradient(180deg, #2f80ed, #1f6fd1);
	}
	.prog {
		display: grid;
		flex: 1;
		min-width: 160px;
		font-size: 13px;
	}
	.bar .btn {
		height: 44px;
	}
</style>
