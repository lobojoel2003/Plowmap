<script lang="ts">
	import type { Instruction, Units } from '#lib/types.js';
	import { formatDistance } from '#lib/format.js';
	import ManeuverIcon from './ManeuverIcon.svelte';

	let {
		instructions,
		units,
		color,
		onpick
	}: {
		instructions: Instruction[];
		units: Units;
		color: string;
		onpick?: (i: Instruction) => void;
	} = $props();
</script>

<ol class="dirs" style="--c: {color}">
	{#each instructions as ins (ins.index)}
		<li>
			<button onclick={() => onpick?.(ins)}>
				<span class="icon" class:plow={ins.plow}>
					<ManeuverIcon type={ins.type} modifier={ins.modifier} size={18} />
				</span>
				<span class="text">{ins.text}</span>
				{#if ins.distance_m > 0}<span class="dist num">
						{formatDistance(ins.distance_m, units)}
					</span>{/if}
			</button>
		</li>
	{/each}
</ol>

<style>
	.dirs {
		list-style: none;
		margin: 0;
		padding: 0;
		display: grid;
		gap: 2px;
	}
	button {
		width: 100%;
		display: flex;
		align-items: center;
		gap: 10px;
		padding: 6px 8px;
		border: 0;
		background: none;
		border-radius: 8px;
		text-align: left;
		cursor: pointer;
		font-size: 12.5px;
	}
	button:hover {
		background: var(--panel-2);
	}
	.icon {
		width: 28px;
		height: 28px;
		border-radius: 8px;
		display: grid;
		place-items: center;
		background: #eef2f7;
		color: var(--ink-2);
		flex: none;
	}
	.icon.plow {
		background: var(--c);
		color: #fff;
	}
	.text {
		flex: 1;
	}
	.dist {
		color: var(--muted);
		font-size: 11.5px;
	}
</style>
