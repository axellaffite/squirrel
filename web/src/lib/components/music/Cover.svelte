<script lang="ts">
	import Icon from '#lib/components/icons/Icon.svelte';
	import type { IconName } from '#lib/components/icons/paths.ts';
	import { coverUrl, type CoverSize } from '#lib/music/format.ts';

	interface Props {
		/** The track whose thumbnail is the cover; `null` shows the placeholder. */
		id: string | null | undefined;
		size?: CoverSize;
		/** The placeholder's icon. */
		icon?: IconName;
		/** Large placeholder icon (tiles, Now playing); small for player and rows. */
		large?: boolean;
	}

	let { id, size = 'thumb', icon = 'music', large = false }: Props = $props();

	let failed = $state(false);
	const src = $derived(failed ? null : coverUrl(id, size));

	$effect(() => {
		void id;
		failed = false;
	});
</script>

<!-- Decorative: the title next to it names the album or track. -->
<span class="cover" class:large>
	{#if src}
		<img {src} alt="" loading="lazy" decoding="async" onerror={() => (failed = true)} />
	{:else}
		<Icon name={icon} size={large ? 24 : 20} />
	{/if}
</span>

<style>
	.cover {
		display: grid;
		place-items: center;
		width: 100%;
		aspect-ratio: var(--music-cover-ratio);
		overflow: hidden;
		border-radius: inherit;
		background: var(--tint);
		color: var(--ink-muted);
	}

	img {
		width: 100%;
		height: 100%;
		object-fit: cover;
	}

	/* MASTER: a 32 px music icon on an empty tile. */
	.large :global(svg) {
		width: var(--space-6);
		height: var(--space-6);
	}
</style>
