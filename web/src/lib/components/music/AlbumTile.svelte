<script lang="ts">
	import Cover from '#lib/components/music/Cover.svelte';
	import Tile from '#lib/components/music/Tile.svelte';
	import type { MusicAlbum } from '#lib/music/api.ts';
	import { albumHref } from '#lib/music/format.ts';

	interface Props {
		album: MusicAlbum;
		/** Replaces the artist line (e.g. "From Bob"). */
		subtitle?: string;
	}

	let { album, subtitle }: Props = $props();
</script>

<Tile href={albumHref(album.id)} title={album.title} subtitle={subtitle ?? album.artist} testId="album-tile">
	{#snippet cover()}<Cover id={album.cover_id} large />{/snippet}
</Tile>
