<script lang="ts">
	import { isActive } from '#lib/nav.ts';

	interface Props {
		/** The current path, to mark the active tab. */
		path: string;
	}

	let { path }: Props = $props();

	const tabs = [
		{ href: '/music', label: 'Home' },
		{ href: '/music/albums', label: 'Albums' },
		{ href: '/music/artists', label: 'Artists' },
		{ href: '/music/tracks', label: 'Tracks' },
		{ href: '/music/playlists', label: 'Playlists' }
	];

	const current = (href: string) => (href === '/music' ? path === href : isActive(href, path));
</script>

<!-- MASTER's segmented control as links (like the Photos tabs): each sub-section is its own page. -->
<nav class="tabs" aria-label="Music">
	{#each tabs as tab (tab.href)}
		<a href={tab.href} class="tab" aria-current={current(tab.href) ? 'page' : undefined}>{tab.label}</a>
	{/each}
</nav>

<style>
	.tabs {
		display: inline-flex;
		justify-self: start;
		max-width: 100%;
		gap: var(--space-1);
		padding: var(--space-1);
		overflow-x: auto;
		border-radius: var(--radius-full);
		background: var(--tint);
	}

	.tab {
		position: relative;
		display: inline-flex;
		align-items: center;
		min-height: var(--control-sm);
		padding: 0 var(--space-4);
		border-radius: var(--radius-full);
		color: var(--ink-muted);
		font-size: var(--text-sm);
		line-height: var(--text-sm-lh);
		font-weight: var(--weight-label);
		letter-spacing: var(--track-label);
		white-space: nowrap;
		text-decoration: none;
		transition:
			color var(--dur-fast) var(--ease),
			background-color var(--dur-fast) var(--ease),
			box-shadow var(--dur) var(--ease),
			transform var(--dur-fast) var(--ease);
	}

	/* 44 px hit area around the 36 px pill. */
	.tab::before {
		content: '';
		position: absolute;
		inset: calc((var(--control-sm) - var(--tap)) / 2) 0;
	}

	@media (hover: hover) {
		.tab:not([aria-current='page']):hover {
			color: var(--ink);
		}
	}

	.tab[aria-current='page'] {
		background: var(--card);
		color: var(--ink);
		box-shadow: var(--shadow-knob);
	}

	.tab:focus-visible {
		outline: var(--ring-width) solid var(--accent);
		outline-offset: var(--ring-offset);
	}

	.tab:active {
		transform: translateY(var(--press));
	}

	@media (forced-colors: active) {
		.tab[aria-current='page'] {
			outline: 1px solid Highlight;
		}
	}
</style>
