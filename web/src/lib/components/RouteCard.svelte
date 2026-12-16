<script lang="ts">
	import type { PlanRoute, Units } from '#lib/types.js';
	import { formatDuration, formatLength, formatWeight } from '#lib/format.js';

	interface Props {
		route: PlanRoute;
		maxDuration: number;
		units: Units;
		focused: boolean;
		canDrop: boolean;
		onfocus: () => void;
		onlock: () => void;
		ondropstreets: () => void;
		ondirections: () => void;
	}

	let {
		route,
		maxDuration,
		units,
		focused,
		canDrop,
		onfocus,
		onlock,
		ondropstreets,
		ondirections
	}: Props = $props();
	let over = $state(false);
	const pct = $derived(maxDuration > 0 ? (route.stats.duration_min / maxDuration) * 100 : 0);
	const longest = $derived(maxDuration > 0 && route.stats.duration_min >= maxDuration - 0.01);
</script>

<div
	class="route"
	class:focused
	class:over
	style="--c: {route.color}"
	role="listitem"
	ondragover={(e) => {
		if (!canDrop || route.locked) return;
		e.preventDefault();
		over = true;
	}}
	ondragleave={() => (over = false)}
	ondrop={(e) => {
		e.preventDefault();
		over = false;
		if (canDrop && !route.locked) ondropstreets();
	}}
>
	<button class="main" onclick={onfocus} aria-pressed={focused}>
		<div class="row1">
			<span class="badge">{route.number}</span>
			<span class="truck">{route.truck_name}</span>
			{#if route.truck_size}<span class="chip">{route.truck_size}</span>{/if}
			<span class="dur num" class:longest>{formatDuration(route.stats.duration_min)}</span>
		</div>
		<div class="bar"><div style="width: {pct}%"></div></div>
		<div class="meta num">
			<span>{route.stats.streets} streets</span>
			<span>{formatLength(route.stats.plow_km, units)} plowed</span>
			<span>{formatLength(route.stats.deadhead_km, units)} deadhead</span>
			<span>
				{formatWeight(route.stats.salt_kg, units)} salt{route.stats.refills
					? ` · ${route.stats.refills} reload${route.stats.refills > 1 ? 's' : ''}`
					: ''}
			</span>
		</div>
	</button>
	<div class="actions">
		<button
			class="btn ghost icon sm"
			title={route.locked ? 'Unlock route' : 'Lock route: keep it exactly as is'}
			aria-label={route.locked ? 'Unlock route' : 'Lock route'}
			aria-pressed={route.locked}
			onclick={onlock}
		>
			<svg width="15" height="15" viewBox="0 0 24 24" aria-hidden="true">
				<rect
					x="5"
					y="11"
					width="14"
					height="10"
					rx="2"
					fill={route.locked ? 'currentColor' : 'none'}
					stroke="currentColor"
					stroke-width="2"
				/>
				<path
					d={route.locked ? 'M8 11V8a4 4 0 0 1 8 0v3' : 'M8 11V8a4 4 0 0 1 7.5-2'}
					fill="none"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
				/>
			</svg>
		</button>
		<button
			class="btn ghost icon sm"
			title="Turn-by-turn directions"
			aria-label="Directions"
			onclick={ondirections}
		>
			<svg width="15" height="15" viewBox="0 0 24 24" aria-hidden="true">
				<path
					d="M5 6h14M5 12h14M5 18h9"
					stroke="currentColor"
					stroke-width="2"
					stroke-linecap="round"
				/>
			</svg>
		</button>
	</div>
</div>

<style>
	.route {
		position: relative;
		display: flex;
		align-items: stretch;
		border: 1px solid var(--line);
		border-radius: 10px;
		background: #fff;
		overflow: hidden;
		transition:
			border-color 0.15s,
			box-shadow 0.15s;
	}
	.route::before {
		content: '';
		width: 5px;
		background: var(--c);
		flex: none;
	}
	.route.focused {
		border-color: var(--c);
		box-shadow: 0 0 0 2px color-mix(in srgb, var(--c) 30%, transparent);
	}
	.route.over {
		border-color: var(--c);
		background: color-mix(in srgb, var(--c) 8%, white);
		box-shadow: 0 0 0 3px color-mix(in srgb, var(--c) 35%, transparent);
	}
	.main {
		flex: 1;
		min-width: 0;
		border: 0;
		background: none;
		text-align: left;
		padding: 10px 6px 10px 11px;
		cursor: pointer;
	}
	.row1 {
		display: flex;
		align-items: center;
		gap: 8px;
	}
	.badge {
		width: 22px;
		height: 22px;
		border-radius: 6px;
		background: var(--c);
		color: #fff;
		display: grid;
		place-items: center;
		font-weight: 750;
		font-size: 12px;
		flex: none;
	}
	.truck {
		font-weight: 650;
		white-space: nowrap;
		overflow: hidden;
		text-overflow: ellipsis;
	}
	.dur {
		margin-left: auto;
		font-weight: 700;
	}
	.dur.longest {
		color: var(--navy-900);
	}
	.bar {
		height: 6px;
		border-radius: 999px;
		background: #eef2f7;
		margin: 8px 0 6px;
		overflow: hidden;
	}
	.bar div {
		height: 100%;
		background: var(--c);
		border-radius: 999px;
		transition: width 0.4s;
	}
	.meta {
		display: flex;
		flex-wrap: wrap;
		gap: 2px 10px;
		font-size: 11.5px;
		color: var(--muted);
	}
	.actions {
		display: flex;
		flex-direction: column;
		justify-content: center;
		gap: 2px;
		padding: 0 6px;
		border-left: 1px solid var(--line);
	}
	.actions .btn[aria-pressed='true'] {
		color: var(--navy-900);
	}
</style>
