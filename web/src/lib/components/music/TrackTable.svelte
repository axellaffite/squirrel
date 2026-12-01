<script lang="ts" module>
	import type { Track } from '#lib/music/api.ts';

	/** One row: the same track may show twice (a playlist), each row has its own key. */
	export interface TrackEntry {
		key: string;
		track: Track;
	}
</script>

<script lang="ts">
	import { goto } from '$app/navigation';
	import { untrack } from 'svelte';
	import ActionSheet, { type SheetAction } from '#lib/components/music/ActionSheet.svelte';
	import TrackDialogs, { type TrackDialog } from '#lib/components/music/TrackDialogs.svelte';
	import TrackRow from '#lib/components/music/TrackRow.svelte';
	import Alert from '#lib/components/ui/Alert.svelte';
	import { albumHref, artistHref } from '#lib/music/format.ts';
	import { setTrackLike, trackLiked } from '#lib/music/likes.svelte.ts';
	import { player } from '#lib/music/player.svelte.ts';

	interface Reorder {
		/** Moves the row at `from` to `to` (drag and drop, buttons, Alt + arrows). */
		onMove: (from: number, to: number) => void;
		/** Removes the row from the playlist. */
		onRemove: (index: number) => void;
	}

	interface Props {
		entries: readonly TrackEntry[];
		/** The list's accessible name. */
		label: string;
		/** The number column: the track's number on an album, else its position. */
		numbering?: 'track' | 'position';
		showAlbum?: boolean;
		/** Playlists (own ones): reorder and remove. */
		reorder?: Reorder;
		/** After a track was deleted: the page reloads. */
		onChanged?: () => void;
	}

	let { entries, label, numbering = 'position', showAlbum = true, reorder, onChanged }: Props = $props();

	let sheetFor: number | null = $state(null);
	let dialog: TrackDialog | null = $state(null);
	let notice: string | null = $state(null);
	let error: string | null = $state(null);
	let dragFrom: number | null = $state(null);
	let dragOver: number | null = $state(null);

	// Rows present on load arrive once; later rows just appear.
	const arriving = new Set(untrack(() => entries.slice(0, 8).map((entry) => entry.key)));

	const tracks = $derived(entries.map((entry) => entry.track));
	const numberOf = (track: Track, index: number) => (numbering === 'track' ? (track.track_no ?? null) : index + 1);

	function play(index: number) {
		player.playTracks(tracks, index);
	}

	async function toggleLike(track: Track) {
		error = await setTrackLike(track.id, !trackLiked(track));
	}

	function say(message: string) {
		error = null;
		notice = message;
	}

	function actionsFor(index: number): SheetAction[] {
		const track = entries[index].track;
		const liked = trackLiked(track);
		return [
			{ label: 'Play', icon: 'play', run: () => play(index) },
			{ label: 'Play next', icon: 'list-music', run: () => (player.playNext([track]), say(`“${track.title}” plays next.`)) },
			{ label: 'Add to queue', icon: 'list-plus', run: () => (player.addToQueue([track]), say(`Added “${track.title}” to the queue.`)) },
			...(track.mine ? [{ label: 'Add to playlist', icon: 'plus' as const, run: () => (dialog = { kind: 'playlist', track }) }] : []),
			{ label: liked ? 'Unlike' : 'Like', icon: 'heart', run: () => void toggleLike(track) },
			{ label: 'Go to album', icon: 'library', run: () => void goto(albumHref(track.album_id)) },
			...(track.mine ? [{ label: 'Go to artist', icon: 'user' as const, run: () => void goto(artistHref(track.artist_id)) }] : []),
			...(reorder ? [{ label: 'Remove from playlist', icon: 'x' as const, run: () => reorder.onRemove(index) }] : []),
			...(track.mine ? [{ label: 'Delete', icon: 'trash' as const, danger: true, run: () => (dialog = { kind: 'delete', track }) }] : [])
		];
	}

	// ------------------------------------------------------------------ drag and drop (playlists)

	function dragStart(event: DragEvent, index: number) {
		dragFrom = index;
		event.dataTransfer?.setData('text/plain', entries[index].track.title);
		if (event.dataTransfer) event.dataTransfer.effectAllowed = 'move';
	}

	function dragOverRow(event: DragEvent, index: number) {
		if (dragFrom === null) return;
		event.preventDefault();
		dragOver = index;
	}

	function drop(event: DragEvent, index: number) {
		event.preventDefault();
		if (dragFrom !== null && reorder) reorder.onMove(dragFrom, index);
		dragEnd();
	}

	function dragEnd() {
		dragFrom = null;
		dragOver = null;
	}
</script>

<div class="live" aria-live="polite">{#if notice}<Alert tone="success" role="status">{notice}</Alert>{/if}</div>
{#if error}<Alert>{error}</Alert>{/if}

<!-- MASTER › Track rows: the Table, header band from 768 px. -->
<div class="table" class:with-album={showAlbum} class:reorder={!!reorder}>
	<div class="thead" aria-hidden="true">
		<span>#</span>
		<span>Title</span>
		{#if showAlbum}<span class="album-col">Album</span>{/if}
		<span class="right">Time</span>
		<span></span>
	</div>
	<ul class="rows" aria-label={label}>
		{#each entries as entry, index (entry.key)}
			<TrackRow
				track={entry.track}
				number={numberOf(entry.track, index)}
				playing={player.isPlayingTrack(entry.track.id)}
				liked={trackLiked(entry.track)}
				{showAlbum}
				arrive={arriving.has(entry.key) ? index : undefined}
				onPlay={() => play(index)}
				onActions={() => (sheetFor = index)}
				onToggleLike={() => void toggleLike(entry.track)}
				onMoveUp={reorder ? (index > 0 ? () => reorder.onMove(index, index - 1) : null) : undefined}
				onMoveDown={reorder ? (index < entries.length - 1 ? () => reorder.onMove(index, index + 1) : null) : undefined}
				draggable={!!reorder}
				dropTarget={dragOver === index && dragFrom !== index}
				ondragstart={reorder ? (event) => dragStart(event, index) : undefined}
				ondragover={reorder ? (event) => dragOverRow(event, index) : undefined}
				ondrop={reorder ? (event) => drop(event, index) : undefined}
				ondragend={reorder ? dragEnd : undefined}
			/>
		{/each}
	</ul>
</div>

{#if sheetFor !== null && entries[sheetFor]}
	{@const index = sheetFor}
	<ActionSheet title={entries[index].track.title} actions={actionsFor(index)} onClose={() => (sheetFor = null)} />
{/if}

<TrackDialogs bind:dialog onNotice={say} {onChanged} />

<style>
	.live {
		display: contents;
	}

	/* Columns: number, title, (album), duration, actions; phones drop the album. */
	.table {
		--track-columns: var(--space-5) minmax(0, 1fr) auto auto;
		border: 1px solid var(--hair);
		border-radius: var(--radius-card);
		background: var(--card);
		box-shadow: var(--shadow-card);
	}

	.thead {
		display: none;
	}

	.rows {
		display: grid;
		margin: 0;
		padding: 0;
		list-style: none;
	}

	.album-col {
		display: none;
	}

	.table :global(.album) {
		display: none;
	}

	@media (min-width: 48rem) {
		/* Fixed side columns, so every row lines up with the header without a subgrid. */
		.table {
			--track-columns: var(--space-5) minmax(0, 2fr) var(--space-8) calc(2 * var(--control-sm));
		}

		.table.with-album {
			--track-columns: var(--space-5) minmax(0, 2fr) minmax(0, 1fr) var(--space-8) calc(2 * var(--control-sm));
		}

		.table.reorder {
			--track-columns: var(--space-5) minmax(0, 2fr) var(--space-8) calc(4 * var(--control-sm));
		}

		.table.with-album.reorder {
			--track-columns: var(--space-5) minmax(0, 2fr) minmax(0, 1fr) var(--space-8) calc(4 * var(--control-sm));
		}

		.album-col,
		.table :global(.album) {
			display: block;
		}

		.thead {
			display: grid;
			grid-template-columns: var(--track-columns);
			align-items: center;
			gap: var(--space-3);
			min-height: var(--table-head);
			padding: 0 var(--space-2) 0 var(--space-3);
			border-bottom: 1px solid var(--hair);
			border-radius: calc(var(--radius-card) - 1px) calc(var(--radius-card) - 1px) 0 0;
			background: var(--head);
			color: var(--ink-muted);
			font-size: var(--text-sm);
			line-height: var(--text-sm-lh);
			font-weight: var(--weight-label);
		}

		.thead span:first-child {
			text-align: center;
		}

		.right {
			text-align: right;
		}
	}
</style>
