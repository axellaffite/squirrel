<script lang="ts">
	import Cover from '#lib/components/music/Cover.svelte';

	interface Props {
		/** Up to four tracks whose covers make the mosaic. */
		ids: readonly string[];
	}

	let { ids }: Props = $props();

	const shown = $derived(ids.length >= 4 ? ids.slice(0, 4) : ids.slice(0, 1));
</script>

<!-- MASTER › Playlist mosaic: four covers in a 2 × 2 grid, one fills the square, none shows list-music. -->
{#if shown.length === 4}
	<span class="mosaic">
		{#each shown as id, index (index)}<Cover {id} />{/each}
	</span>
{:else}
	<Cover id={shown[0] ?? null} icon="list-music" large />
{/if}

<style>
	.mosaic {
		display: grid;
		grid-template-columns: 1fr 1fr;
		width: 100%;
		aspect-ratio: var(--music-cover-ratio);
		overflow: hidden;
		border-radius: inherit;
		background: var(--tint);
	}

	.mosaic :global(.cover) {
		border-radius: 0;
	}
</style>
