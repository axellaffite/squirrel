<script lang="ts">
	import type { Snippet } from 'svelte';

	interface Props {
		/** The list's accessible name. */
		label: string;
		/** One row that scrolls sideways (home rows) instead of a wrapping grid. */
		row?: boolean;
		children: Snippet;
	}

	let { label, row = false, children }: Props = $props();
</script>

<ul class="grid" class:row aria-label={label}>
	{@render children()}
</ul>

<style>
	.grid {
		display: grid;
		grid-template-columns: repeat(auto-fill, minmax(var(--music-tile-min), 1fr));
		gap: var(--space-5) var(--space-4);
		margin: 0;
		padding: 0;
		list-style: none;
	}

	.grid > :global(li) {
		display: grid;
		min-width: 0;
	}

	/* Home rows: tiles of the minimum width, scrolling sideways; room for the focus ring. */
	.row {
		grid-template-columns: none;
		grid-auto-flow: column;
		grid-auto-columns: var(--music-tile-min);
		overflow-x: auto;
		overscroll-behavior-x: contain;
		scroll-snap-type: x proximity;
		padding: var(--space-1);
		margin: calc(-1 * var(--space-1));
	}

	.row > :global(li) {
		scroll-snap-align: start;
	}
</style>
