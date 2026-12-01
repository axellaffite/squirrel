<script lang="ts">
	import Cover from '#lib/components/music/Cover.svelte';
	import Tile from '#lib/components/music/Tile.svelte';
	import type { Artist } from '#lib/music/api.ts';
	import { artistHref, plural } from '#lib/music/format.ts';

	interface Props {
		artist: Artist;
	}

	let { artist }: Props = $props();
</script>

<Tile href={artistHref(artist.id)} title={artist.name} subtitle={plural(artist.album_count, 'album')} testId="artist-tile">
	{#snippet cover()}<Cover id={artist.cover_id} icon="user" large />{/snippet}
</Tile>
