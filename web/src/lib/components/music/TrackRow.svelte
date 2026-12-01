<script lang="ts">
	import Icon from '#lib/components/icons/Icon.svelte';
	import IconButton from '#lib/components/ui/IconButton.svelte';
	import type { Track } from '#lib/music/api.ts';
	import { formatDuration } from '#lib/music/format.ts';

	interface Props {
		track: Track;
		/** What the number column shows (track number or position), or nothing. */
		number: number | null;
		playing: boolean;
		liked: boolean;
		showAlbum: boolean;
		/** Plays this row (and the list from it). */
		onPlay: () => void;
		onActions: () => void;
		onToggleLike: () => void;
		/** Playlists: keyboard and button reordering; `null` at the ends. */
		onMoveUp?: (() => void) | null;
		onMoveDown?: (() => void) | null;
		/** Playlists: the row can be dragged. */
		draggable?: boolean;
		dropTarget?: boolean;
		ondragstart?: (event: DragEvent) => void;
		ondragover?: (event: DragEvent) => void;
		ondrop?: (event: DragEvent) => void;
		ondragend?: () => void;
		arrive?: number;
	}

	let {
		track,
		number,
		playing,
		liked,
		showAlbum,
		onPlay,
		onActions,
		onToggleLike,
		onMoveUp,
		onMoveDown,
		draggable = false,
		dropTarget = false,
		ondragstart,
		ondragover,
		ondrop,
		ondragend,
		arrive
	}: Props = $props();

	const reorderable = $derived(onMoveUp !== undefined || onMoveDown !== undefined);

	/**
	 * MASTER › Track rows: a double click or Enter plays the row; a tap plays it on touch screens.
	 * A single mouse click only focuses it. `detail` is 0 for a keyboard activation.
	 */
	function click(event: MouseEvent) {
		const coarse = typeof matchMedia !== 'undefined' && matchMedia('(pointer: coarse)').matches;
		if (event.detail === 0 || coarse) onPlay();
	}

	/** Alt + arrow keys move a playlist row (the buttons do the same). */
	function keydown(event: KeyboardEvent) {
		if (!event.altKey) return;
		if (event.key === 'ArrowUp' && onMoveUp) {
			event.preventDefault();
			onMoveUp();
		} else if (event.key === 'ArrowDown' && onMoveDown) {
			event.preventDefault();
			onMoveDown();
		}
	}
</script>

<li
	class="row"
	class:playing
	class:reorderable
	class:drop={dropTarget}
	class:arrive={arrive !== undefined}
	style:--i={arrive}
	data-testid="track-row"
	data-track-id={track.id}
	{draggable}
	{ondragstart}
	{ondragover}
	{ondrop}
	{ondragend}
>
	<span class="num" aria-hidden="true">
		{#if playing}<Icon name="playing" />{:else if number !== null}{number}{/if}
	</span>
	<span class="main">
		<button
			type="button"
			class="row-link"
			aria-label={`Play ${track.title}`}
			aria-current={playing ? 'true' : undefined}
			onclick={click}
			ondblclick={onPlay}
			onkeydown={keydown}>{track.title}</button
		>
		<span class="artist">{track.artist}</span>
	</span>
	{#if showAlbum}<span class="album">{track.album}</span>{/if}
	<span class="duration">{formatDuration(track.duration_ms)}</span>
	<span class="actions">
		{#if reorderable}
			<span class="move">
				<IconButton icon="chevron-up" label={`Move ${track.title} up`} tooltip="Move up" disabled={!onMoveUp} onclick={() => onMoveUp?.()} />
				<IconButton icon="chevron-down" label={`Move ${track.title} down`} tooltip="Move down" disabled={!onMoveDown} onclick={() => onMoveDown?.()} />
			</span>
		{/if}
		<span class="like" class:on={liked}>
			<IconButton
				icon="heart"
				label={liked ? `Unlike ${track.title}` : `Like ${track.title}`}
				tooltip={liked ? 'Unlike' : 'Like'}
				aria-pressed={liked}
				onclick={onToggleLike}
			/>
		</span>
		<IconButton icon="more" label={`Actions for ${track.title}`} tooltip="Actions" onclick={onActions} />
	</span>
</li>

<style>
	/* MASTER › Track rows: the Table's row, number, title (artist under it), album from 768 px,
	   tabular duration, quiet actions. Columns come from the list (TrackTable). */
	.row {
		position: relative;
		display: grid;
		grid-template-columns: var(--track-columns);
		align-items: center;
		gap: var(--space-3);
		min-height: var(--row-min);
		padding: var(--space-1) var(--space-2) var(--space-1) var(--space-3);
		transition: background-color var(--dur-fast) var(--ease);
	}

	.row:not(:first-child) {
		border-top: 1px solid var(--hair);
	}

	.row::after {
		content: '';
		position: absolute;
		inset: var(--space-1);
		border-radius: calc(var(--radius-card) - var(--space-1));
		pointer-events: none;
	}

	.row:has(.row-link:focus-visible)::after {
		box-shadow: 0 0 0 var(--ring-width) var(--accent);
	}

	.drop::after {
		box-shadow: inset 0 var(--ring-width) 0 var(--accent);
	}

	.num,
	.duration {
		color: var(--ink-muted);
		font-size: var(--text-sm);
		line-height: var(--text-sm-lh);
		font-variant-numeric: tabular-nums;
	}

	.num {
		display: grid;
		place-items: center;
	}

	.duration {
		text-align: right;
	}

	.playing .num,
	.playing .row-link {
		color: var(--accent-ink);
	}

	.main {
		display: grid;
		min-width: 0;
	}

	.row-link,
	.artist,
	.album {
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.row-link {
		padding: 0;
		border: 0;
		background: none;
		color: var(--ink);
		font: inherit;
		font-weight: var(--weight-label);
		letter-spacing: var(--track-label);
		text-align: left;
		cursor: pointer;
	}

	/* The title covers the row, so a tap anywhere plays it. */
	.row-link::after {
		content: '';
		position: absolute;
		inset: 0;
	}

	.row-link:focus-visible {
		outline: none;
	}

	.artist,
	.album {
		color: var(--ink-muted);
		font-size: var(--text-sm);
		line-height: var(--text-sm-lh);
	}

	.actions {
		position: relative;
		z-index: 1;
		display: flex;
		align-items: center;
		justify-content: flex-end;
	}

	.move,
	.like {
		display: none;
	}

	.like.on {
		display: inline-flex;
		color: var(--accent-ink);
	}

	.like.on :global(.icon-btn) {
		color: inherit;
	}

	.reorderable {
		cursor: grab;
	}

	@media (hover: hover) {
		.row:has(.row-link:hover) {
			background: var(--tint);
		}
	}

	@media (min-width: 48rem) {
		.move,
		.like {
			display: inline-flex;
		}
	}
</style>
