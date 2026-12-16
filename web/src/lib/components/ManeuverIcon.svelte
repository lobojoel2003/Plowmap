<script lang="ts">
	let {
		type,
		modifier = null,
		size = 22
	}: { type: string; modifier?: string | null; size?: number } = $props();

	const rotation = $derived.by(() => {
		switch (modifier) {
			case 'slight right':
				return 35;
			case 'right':
				return 90;
			case 'sharp right':
				return 135;
			case 'slight left':
				return -35;
			case 'left':
				return -90;
			case 'sharp left':
				return -135;
			default:
				return 0;
		}
	});
</script>

<svg width={size} height={size} viewBox="0 0 24 24" aria-hidden="true" class="mi">
	{#if type === 'uturn'}
		<path
			d="M8 20V9a4 4 0 0 1 8 0v6"
			fill="none"
			stroke="currentColor"
			stroke-width="2.4"
			stroke-linecap="round"
		/>
		<path
			d="M12.5 12.5 16 16l3.5-3.5"
			fill="none"
			stroke="currentColor"
			stroke-width="2.4"
			stroke-linecap="round"
			stroke-linejoin="round"
		/>
	{:else if type === 'depart'}
		<circle cx="12" cy="17" r="3" fill="currentColor" />
		<path
			d="M12 14V4M8 8l4-4 4 4"
			fill="none"
			stroke="currentColor"
			stroke-width="2.4"
			stroke-linecap="round"
			stroke-linejoin="round"
		/>
	{:else if type === 'arrive'}
		<path
			d="M5 20V5h11l-2 3.5L16 12H5"
			fill="currentColor"
			stroke="currentColor"
			stroke-width="1.6"
			stroke-linejoin="round"
		/>
	{:else if type === 'refill'}
		<path
			d="M12 4 4 19h16z"
			fill="none"
			stroke="currentColor"
			stroke-width="2.2"
			stroke-linejoin="round"
		/>
		<path d="M12 10v5" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" />
	{:else if type === 'blade_down' || type === 'blade_up'}
		<path d="M4 16h16" stroke="currentColor" stroke-width="3" stroke-linecap="round" />
		<path
			d={type === 'blade_down' ? 'M12 4v8M8.5 8.5 12 12l3.5-3.5' : 'M12 12V4M8.5 7.5 12 4l3.5 3.5'}
			fill="none"
			stroke="currentColor"
			stroke-width="2.4"
			stroke-linecap="round"
			stroke-linejoin="round"
		/>
	{:else}
		<g transform="rotate({rotation} 12 14)">
			<path
				d="M12 21V7M7 11.5 12 6.5l5 5"
				fill="none"
				stroke="currentColor"
				stroke-width="2.6"
				stroke-linecap="round"
				stroke-linejoin="round"
			/>
		</g>
	{/if}
</svg>

<style>
	.mi {
		flex: none;
	}
</style>
