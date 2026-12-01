<script lang="ts">
	import AlbumTile from '#lib/components/music/AlbumTile.svelte';
	import PlaylistTile from '#lib/components/music/PlaylistTile.svelte';
	import Button from '#lib/components/ui/Button.svelte';
	import type { MusicAlbum, Playlist } from '#lib/music/api.ts';

	interface Props {
		album?: MusicAlbum | null;
		playlist?: Playlist | null;
		/** Under the tile: who shared it, or who it is shared with. */
		line: string;
		/** "Leave" (shared with me) or "Manage" (shared by me). */
		actionLabel: string;
		/** The action's accessible name before the subject ("Manage sharing of"); the label by default. */
		actionName?: string;
		onAction: () => void;
		testId: string;
	}

	let { album = null, playlist = null, line, actionLabel, actionName = actionLabel, onAction, testId }: Props = $props();

	const name = $derived(album?.title ?? playlist?.name ?? '');
	const kind = $derived(album ? 'Album' : 'Playlist');
</script>

<!-- A music album or playlist tile (the link), then who and one quiet action. -->
<li class="shared" data-testid={testId}>
	{#if album}<AlbumTile {album} subtitle={`${kind} · ${album.artist}`} />{:else if playlist}<PlaylistTile {playlist} subtitle={kind} />{/if}
	<div class="foot">
		<span class="line">{line}</span>
		<Button variant="quiet" size="sm" aria-label={`${actionName} ${name}`} onclick={onAction}>{actionLabel}</Button>
	</div>
</li>

<style>
	.shared {
		display: grid;
		gap: var(--space-1);
		min-width: 0;
	}

	.foot {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-2);
		min-width: 0;
	}

	.line {
		min-width: 0;
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
		color: var(--ink-muted);
		font-size: var(--text-sm);
		line-height: var(--text-sm-lh);
	}
</style>
