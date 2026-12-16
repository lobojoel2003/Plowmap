<script lang="ts">
	import { page } from '$app/state';
	import Logo from '#lib/components/Logo.svelte';
	import Toasts from '#lib/components/Toasts.svelte';
	import { version } from '#lib/version.js';
	import type { LayoutProps } from './$types';

	let { data, children }: LayoutProps = $props();

	const links = [
		{ href: '/admin', label: 'Planner' },
		{ href: '/admin/streets', label: 'Streets' },
		{ href: '/admin/fleet', label: 'Fleet' },
		{ href: '/admin/storm', label: 'Storm' },
		{ href: '/admin/settings', label: 'Settings' }
	];
</script>

<div class="shell">
	<header class="top">
		<a class="brand" href="/admin">
			<Logo size={30} />
			<span class="name">Plowmap</span>
			<span class="town">{data.settings.townName}</span>
		</a>
		<nav aria-label="Admin">
			{#each links as l (l.href)}
				<a href={l.href} aria-current={page.url.pathname === l.href ? 'page' : undefined}>
					{l.label}
				</a>
			{/each}
		</nav>
		<div class="right">
			<a class="btn ghost sm light" href="/" target="_blank" rel="noopener">Public map ↗</a>
			<form method="POST" action="/admin/logout">
				<button class="btn ghost sm light" type="submit">Sign out</button>
			</form>
			<span class="ver" title="Commit {version.sha}">{version.label}</span>
		</div>
	</header>
	<div class="content">{@render children()}</div>
</div>
<Toasts />

<style>
	.shell {
		position: fixed;
		inset: 0;
		display: grid;
		grid-template-rows: 52px 1fr;
	}
	.top {
		display: flex;
		align-items: center;
		gap: 24px;
		padding: 0 14px;
		background: linear-gradient(90deg, var(--navy-900), var(--navy-800));
		color: #fff;
		box-shadow: 0 1px 0 rgba(0, 0, 0, 0.2);
		z-index: 10;
	}
	.brand {
		display: flex;
		align-items: center;
		gap: 10px;
		color: #fff;
		text-decoration: none;
	}
	.name {
		font-weight: 750;
		font-size: 16px;
		letter-spacing: -0.01em;
	}
	.town {
		font-size: 13px;
		color: #a9c1df;
		padding-left: 10px;
		border-left: 1px solid rgba(255, 255, 255, 0.2);
	}
	nav {
		display: flex;
		gap: 2px;
		height: 100%;
	}
	nav a {
		display: flex;
		align-items: center;
		padding: 0 12px;
		color: #c7d6ea;
		font-weight: 600;
		font-size: 13px;
		border-bottom: 2px solid transparent;
		text-decoration: none;
	}
	nav a:hover {
		color: #fff;
	}
	nav a[aria-current='page'] {
		color: #fff;
		border-bottom-color: var(--ice);
	}
	.right {
		margin-left: auto;
		display: flex;
		align-items: center;
		gap: 6px;
	}
	.light {
		color: #dbe6f5;
	}
	.light:hover {
		background: rgba(255, 255, 255, 0.1);
		color: #fff;
	}
	.ver {
		font-size: 11px;
		color: #7f98b8;
		margin-left: 6px;
	}
	.content {
		min-height: 0;
		position: relative;
	}
	@media (max-width: 900px) {
		.town,
		.ver {
			display: none;
		}
	}
</style>
