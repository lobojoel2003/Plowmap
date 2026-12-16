<script lang="ts">
	import { dismiss, toasts } from '#lib/toast.svelte.js';
</script>

<div class="toasts" aria-live="polite">
	{#each toasts as t (t.id)}
		<div class="toast {t.kind}" role={t.kind === 'error' ? 'alert' : 'status'}>
			<span>{t.text}</span>
			<button class="x" aria-label="Dismiss" onclick={() => dismiss(t.id)}>×</button>
		</div>
	{/each}
</div>

<style>
	.toasts {
		position: fixed;
		right: 16px;
		bottom: 16px;
		display: grid;
		gap: 8px;
		z-index: 1000;
		max-width: min(420px, calc(100vw - 32px));
	}
	.toast {
		display: flex;
		gap: 12px;
		align-items: flex-start;
		padding: 11px 12px 11px 14px;
		border-radius: 10px;
		background: var(--navy-900);
		color: #fff;
		box-shadow: var(--shadow-lg);
		font-size: 13px;
		animation: in 0.18s ease-out;
	}
	.toast.ok {
		border-left: 4px solid #3ccf8e;
	}
	.toast.error {
		border-left: 4px solid #ff6b6b;
	}
	.toast.info {
		border-left: 4px solid var(--ice);
	}
	.toast span {
		flex: 1;
	}
	.x {
		border: 0;
		background: none;
		color: #9fb3cc;
		font-size: 18px;
		line-height: 1;
		cursor: pointer;
	}
	@keyframes in {
		from {
			transform: translateY(8px);
			opacity: 0;
		}
	}
</style>
