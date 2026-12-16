<script lang="ts">
	let { size = 36 }: { size?: number } = $props();
</script>

<svg width={size} height={size} viewBox="0 0 64 64" aria-hidden="true">
	<defs>
		<linearGradient id="pm-logo-g" x1="0" y1="0" x2="1" y2="1">
			<stop offset="0" stop-color="#1b5a9c" />
			<stop offset="1" stop-color="#0b2545" />
		</linearGradient>
	</defs>
	<rect width="64" height="64" rx="15" fill="url(#pm-logo-g)" />
	<path
		d="M10 50 C 22 50, 22 34, 32 34 S 44 18, 54 18"
		fill="none"
		stroke="#fff"
		stroke-width="7"
		stroke-linecap="round"
	/>
	<path
		d="M10 50 C 22 50, 22 34, 32 34 S 44 18, 54 18"
		fill="none"
		stroke="#0b2545"
		stroke-width="1.6"
		stroke-linecap="round"
		stroke-dasharray="3.5 4.5"
	/>
	<g stroke="#8fd3ff" stroke-width="2.6" stroke-linecap="round">
		<path d="M47 38v14M40.9 41.5l12.2 7M40.9 48.5l12.2-7" />
	</g>
</svg>
