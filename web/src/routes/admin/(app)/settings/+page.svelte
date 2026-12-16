<script lang="ts">
	import { refreshAll } from '$app/navigation';
	import { untrack } from 'svelte';
	import { api } from '#lib/api.js';
	import { toast, toastError } from '#lib/toast.svelte.js';
	import type { Settings } from '#lib/types.js';
	import { version } from '#lib/version.js';
	import type { PageProps } from './$types';

	let { data }: PageProps = $props();

	const OPENFREEMAP = 'https://tiles.openfreemap.org/styles/positron';

	let form = $state<Settings>(untrack(() => structuredClone(data.settings)));
	let saving = $state(false);
	let importing = $state<string | null>(null);
	let place = $state('');
	let pins = $state<{ truck: string; pin: string }[]>([]);

	async function save(e: SubmitEvent) {
		e.preventDefault();
		saving = true;
		try {
			const saved = await api<Settings>('/api/admin/settings', { method: 'PATCH', body: form });
			form = saved;
			await refreshAll();
			toast('Settings saved.');
		} catch (err) {
			toastError(err);
		} finally {
			saving = false;
		}
	}

	async function runImport(body: Record<string, unknown>, label: string, warn: string) {
		if (!confirm(warn)) return;
		importing = label;
		try {
			const res = await api<{ message: string; pins?: { truck: string; pin: string }[] }>(
				'/api/admin/import',
				{ body }
			);
			pins = res.pins ?? [];
			toast(res.message);
			await refreshAll();
			form = structuredClone(data.settings);
		} catch (err) {
			toastError(err);
		} finally {
			importing = null;
		}
	}
</script>

<svelte:head><title>Settings · Plowmap</title></svelte:head>

<div class="page scroll">
	<div class="inner">
		<h1>Settings</h1>

		<form class="card section" onsubmit={save}>
			<h2>Town</h2>
			<div class="grid">
				<label class="field">
					<span>Town name</span><input
						class="input"
						bind:value={form.townName}
						required
						maxlength="120"
					/>
				</label>
				<label class="field">
					<span>Units</span>
					<select class="select" bind:value={form.units}>
						<option value="imperial">Miles and feet</option>
						<option value="metric">Kilometres and metres</option>
					</select>
				</label>
				<label class="field">
					<span>Map center longitude</span><input
						class="input"
						type="number"
						step="any"
						bind:value={form.center[0]}
					/>
				</label>
				<label class="field">
					<span>Map center latitude</span><input
						class="input"
						type="number"
						step="any"
						bind:value={form.center[1]}
					/>
				</label>
				<label class="field">
					<span>Map zoom</span><input
						class="input"
						type="number"
						step="0.1"
						min="3"
						max="20"
						bind:value={form.zoom}
					/>
				</label>
			</div>
			<label class="field">
				<span>Basemap style URL</span>
				<input
					class="input"
					type="url"
					placeholder="Empty: plain map that works offline"
					bind:value={form.basemapStyleUrl}
				/>
				<span class="hint">
					Any MapLibre style. <button
						type="button"
						class="link"
						onclick={() => (form.basemapStyleUrl = OPENFREEMAP)}
					>
						Use OpenFreeMap
					</button>
					(free, no key) for real towns; keep it empty for the demo town.
				</span>
			</label>
			<label class="switch">
				<span>Show live truck positions on the public map</span><input
					type="checkbox"
					bind:checked={form.publicShowTrucks}
				/>
			</label>

			<h2>Planning</h2>
			<div class="grid">
				<label class="field">
					<span>Shift limit (minutes)</span><input
						class="input"
						type="number"
						min="15"
						max="1440"
						bind:value={form.maxShiftMin}
					/>
				</label>
				<label class="field">
					<span>Default solve time (seconds)</span><input
						class="input"
						type="number"
						min="1"
						max="300"
						bind:value={form.timeLimitS}
					/>
				</label>
				<label class="field">
					<span>Salt per lane-km (kg)</span><input
						class="input"
						type="number"
						min="0"
						max="2000"
						bind:value={form.saltRateKgPerLaneKm}
					/>
				</label>
			</div>
			<div class="right">
				<button class="btn primary" disabled={saving}>
					{saving ? 'Saving…' : 'Save settings'}
				</button>
			</div>
		</form>

		<section class="card section">
			<h2>Import streets</h2>
			<p class="muted">
				Importing replaces all streets and deletes existing plans and storm history. Priorities are
				suggested from road class and nearby hospitals, schools and fire stations; review them on
				the Streets page.
			</p>
			<form
				class="row"
				onsubmit={(e) => {
					e.preventDefault();
					void runImport(
						{ place },
						'Importing from OpenStreetMap…',
						`Replace all streets with ${place} from OpenStreetMap?`
					);
				}}
			>
				<input
					class="input"
					placeholder="Town, e.g. Sudbury, Massachusetts, USA"
					bind:value={place}
					required
					aria-label="Place name"
				/>
				<button class="btn primary" disabled={!!importing || !place.trim()}>
					Import from OpenStreetMap
				</button>
			</form>
			<div class="row">
				<button
					class="btn"
					disabled={!!importing}
					onclick={() =>
						runImport(
							{ demo: true },
							'Loading demo town…',
							'Replace everything with the Maple Falls demo town?'
						)}
				>
					Load the Maple Falls demo town
				</button>
				<span class="hint">A fictional town with 196 streets, 4 trucks and 2 salt sheds.</span>
			</div>
			{#if importing}<div class="alert info">
					{importing} This can take a minute for a large town.
				</div>{/if}
			{#if pins.length}
				<div class="alert info">
					Demo driver PINs:
					{#each pins as p, i (p.truck)}<strong>{p.truck}</strong>
						{p.pin}{i < pins.length - 1 ? ' · ' : ''}{/each}
				</div>
			{/if}
		</section>

		<section class="card section">
			<h2>About</h2>
			<dl>
				<dt>Plowmap</dt>
				<dd>{version.label} · commit <code>{version.sha}</code></dd>
				<dt>Route solver</dt>
				<dd>
					{#if data.solver}
						<span class="chip green">online</span> v{data.solver.version}
						{data.solver.ortools ? '· OR-Tools' : ''}{data.solver.osm
							? ' · OpenStreetMap import'
							: ''}
					{:else}
						<span class="chip red">offline</span> check <code>SOLVER_URL</code>
					{/if}
				</dd>
				<dt>Driver app</dt>
				<dd>
					Drivers sign in with their truck and PIN in the Android app or at <a href="/driver">
						/driver
					</a>.
				</dd>
			</dl>
		</section>
	</div>
</div>

<style>
	.page {
		position: absolute;
		inset: 0;
		padding: 28px 20px 60px;
	}
	.inner {
		max-width: 820px;
		margin: 0 auto;
		display: grid;
		gap: 18px;
	}
	h1 {
		font-size: 22px;
	}
	.section {
		padding: 20px;
		display: grid;
		gap: 14px;
	}
	.section h2 {
		font-size: 15px;
	}
	.section p {
		margin: 0;
	}
	.grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
		gap: 12px;
	}
	.row {
		display: flex;
		gap: 10px;
		align-items: center;
	}
	.row .input {
		flex: 1;
	}
	.right {
		display: flex;
		justify-content: flex-end;
	}
	.link {
		border: 0;
		background: none;
		color: var(--blue-600);
		padding: 0;
		cursor: pointer;
		font-weight: 600;
	}
	dl {
		display: grid;
		grid-template-columns: 140px 1fr;
		gap: 8px 12px;
		margin: 0;
	}
	dt {
		font-weight: 600;
		color: var(--ink-2);
	}
	dd {
		margin: 0;
	}
	code {
		font-family: var(--mono);
		font-size: 12px;
	}
</style>
