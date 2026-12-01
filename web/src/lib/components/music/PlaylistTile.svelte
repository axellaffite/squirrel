<script lang="ts">
	import Mosaic from '#lib/components/music/Mosaic.svelte';
	import Tile from '#lib/components/music/Tile.svelte';
	import type { Playlist } from '#lib/music/api.ts';
	import { playlistHref, plural } from '#lib/music/format.ts';
	import { memberName } from '#lib/sharing/logic.ts';

	interface Props {
		playlist: Playlist;
		subtitle?: string;
	}

	let { playlist, subtitle }: Props = $props();

	const line = $derived(
		subtitle ?? (playlist.shared_by ? `From ${memberName(playlist.shared_by)}` : plural(playlist.track_count, 'track'))
	);
</script>

<Tile href={playlistHref(playlist.id)} title={playlist.name} subtitle={line} testId="playlist-tile">
	{#snippet cover()}<Mosaic ids={playlist.cover_ids} />{/snippet}
</Tile>
