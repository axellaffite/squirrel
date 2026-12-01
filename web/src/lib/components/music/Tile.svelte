<script lang="ts">
	import type { Snippet } from 'svelte';

	interface Props {
		href: string;
		title: string;
		/** The muted line under the title (artist, track count). */
		subtitle?: string;
		/** The square cover (a `Cover` or a `Mosaic`). */
		cover: Snippet;
		testId?: string;
	}

	let { href, title, subtitle, cover, testId }: Props = $props();
</script>

<!-- MASTER › Album tile: a square cover over the title and a muted line; the whole tile is the link. -->
<a class="tile" {href} data-testid={testId}>
	<span class="art">{@render cover()}</span>
	<span class="title">{title}</span>
	{#if subtitle}<span class="subtitle">{subtitle}</span>{/if}
</a>

<style>
	.tile {
		display: grid;
		gap: var(--space-1);
		min-width: 0;
		border-radius: var(--radius-tile);
		color: var(--ink);
		text-decoration: none;
	}

	.art {
		display: block;
		margin-bottom: var(--space-1);
		border-radius: var(--radius-tile);
		transition: box-shadow var(--dur) var(--ease);
	}

	.title,
	.subtitle {
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.title {
		font-weight: var(--weight-label);
		letter-spacing: var(--track-label);
	}

	.subtitle {
		color: var(--ink-muted);
		font-size: var(--text-sm);
		line-height: var(--text-sm-lh);
	}

	@media (hover: hover) {
		.tile:hover .art {
			box-shadow: var(--shadow-hover);
		}
	}

	.tile:focus-visible {
		outline: var(--ring-width) solid var(--accent);
		outline-offset: var(--ring-offset);
	}

	.tile:active .art {
		transform: translateY(var(--press));
	}
</style>
