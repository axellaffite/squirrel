<script lang="ts">
	import type { Snippet } from 'svelte';
	import TileGrid from '#lib/components/music/TileGrid.svelte';
	import Button from '#lib/components/ui/Button.svelte';

	interface Props {
		/** Section label, also the list's name. */
		title: string;
		/** A quiet "See all" link. */
		more?: string;
		children: Snippet;
	}

	let { title, more, children }: Props = $props();

	const id = $props.id();
</script>

<section class="row" aria-labelledby={`row-${id}`}>
	<div class="head">
		<h2 id={`row-${id}`}>{title}</h2>
		{#if more}<Button variant="quiet" size="sm" href={more} aria-label={`See all: ${title}`}>See all</Button>{/if}
	</div>
	<TileGrid label={title} row>{@render children()}</TileGrid>
</section>

<style>
	.row {
		display: grid;
		gap: var(--space-3);
		min-width: 0;
	}

	.head {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-3);
		min-height: var(--control-sm);
	}

	h2 {
		font-size: var(--text-lg);
		line-height: var(--text-lg-lh);
		font-weight: var(--weight-heading);
		letter-spacing: var(--track-heading);
	}
</style>
