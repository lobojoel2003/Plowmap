<script lang="ts">
	import { enhance } from '$app/forms';
	import Logo from '#lib/components/Logo.svelte';
	import { version } from '#lib/version.js';
	import type { PageProps } from './$types';

	let { data, form }: PageProps = $props();
	let busy = $state(false);
</script>

<svelte:head><title>Sign in · Plowmap</title></svelte:head>

<main class="wrap">
	<form
		class="card box"
		method="POST"
		use:enhance={() => {
			busy = true;
			return async ({ update }) => {
				await update();
				busy = false;
			};
		}}
	>
		<div class="brand">
			<Logo size={44} />
			<div>
				<h1>Plowmap</h1>
				<p class="muted">Route planner for public works</p>
			</div>
		</div>
		{#if !data.configured}
			<p class="alert warn">
				Sign-in is disabled until <code>ADMIN_PASSWORD</code> is set on the server.
			</p>
		{/if}
		<label class="field">
			<span>Password</span>
			<!-- svelte-ignore a11y_autofocus -->
			<input
				class="input"
				type="password"
				name="password"
				autocomplete="current-password"
				required
				autofocus
			/>
		</label>
		{#if form?.error}<p class="alert error" role="alert">{form.error}</p>{/if}
		<button class="btn primary lg" type="submit" disabled={busy}>
			{busy ? 'Signing in…' : 'Sign in'}
		</button>
		<a class="back" href="/">← Public plowing map</a>
	</form>
	<p class="ver muted">{version.label}</p>
</main>

<style>
	.wrap {
		min-height: 100vh;
		display: grid;
		place-items: center;
		align-content: center;
		gap: 16px;
		background:
			radial-gradient(1200px 600px at 10% -10%, #1b4479 0%, transparent 60%),
			linear-gradient(160deg, #0b2545, #13315c 60%, #0b2545);
		padding: 24px;
	}
	.box {
		width: min(380px, 100%);
		padding: 28px;
		display: grid;
		gap: 16px;
		box-shadow: var(--shadow-lg);
	}
	.brand {
		display: flex;
		align-items: center;
		gap: 12px;
		margin-bottom: 4px;
	}
	h1 {
		font-size: 22px;
	}
	.brand p {
		margin: 2px 0 0;
		font-size: 13px;
	}
	.back {
		text-align: center;
		font-size: 13px;
	}
	.ver {
		color: #8aa4c4;
		font-size: 12px;
	}
	code {
		font-family: var(--mono);
	}
</style>
