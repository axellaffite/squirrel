<script lang="ts">
	import { page } from '$app/state';
	import Cover from '#lib/components/music/Cover.svelte';
	import NowPlaying from '#lib/components/music/NowPlaying.svelte';
	import PlayButton from '#lib/components/music/PlayButton.svelte';
	import SeekBar from '#lib/components/music/SeekBar.svelte';
	import Transport from '#lib/components/music/Transport.svelte';
	import Volume from '#lib/components/music/Volume.svelte';
	import IconButton from '#lib/components/ui/IconButton.svelte';
	import { isActive } from '#lib/nav.ts';
	import { player } from '#lib/music/player.svelte.ts';

	let sheet: 'full' | 'queue' | null = $state(null);
	let bar: HTMLElement | undefined = $state();

	const track = $derived(player.track);

	function openNowPlaying() {
		const wide = typeof matchMedia !== 'undefined' && matchMedia('(min-width: 48rem)').matches;
		sheet = wide ? 'queue' : 'full';
	}

	/**
	 * Space plays or pauses on Music pages and inside the bar, unless focus is on something
	 * Space already operates (a field, a button, a link, a slider). Other pages keep their keys.
	 */
	function keydown(event: KeyboardEvent) {
		if (event.key !== ' ' || event.repeat || event.metaKey || event.ctrlKey || event.altKey) return;
		const target = event.target instanceof Element ? event.target : null;
		const inBar = !!target && !!bar?.contains(target);
		if (!inBar && !isActive('/music', page.url.pathname)) return;
		if (target?.closest('input, textarea, select, button, a, summary, [contenteditable="true"], [role="slider"], [role="tab"], dialog')) return;
		event.preventDefault();
		player.toggle();
	}
</script>

<svelte:window onkeydown={keydown} />

{#if track}
	<section bind:this={bar} class="player" aria-label="Player">
		{#if player.error}
			<p class="error" role="status">
				<span>{player.error}</span>
				<IconButton icon="x" label="Dismiss the playback message" tooltip="Dismiss" onclick={() => player.dismissError()} />
			</p>
		{/if}
		<button type="button" class="now" aria-label={`Now playing: ${track.title} by ${track.artist}`} onclick={openNowPlaying}>
			<span class="art"><Cover id={track.has_cover ? track.id : null} /></span>
			<span class="titles">
				<span class="title" data-testid="player-title">{track.title}</span>
				<span class="artist">{track.artist}</span>
			</span>
		</button>
		<span class="compact"><PlayButton /></span>
		<div class="centre">
			<Transport />
			<SeekBar />
		</div>
		<div class="side">
			<IconButton icon="list-music" label="Show the queue" tooltip="Queue" onclick={() => (sheet = 'queue')} />
			<span class="volume"><Volume /></span>
		</div>
	</section>
{/if}

{#if sheet}
	<NowPlaying mode={sheet} onClose={() => (sheet = null)} />
{/if}

<style>
	/* MASTER › Player bar. Phones: a rounded white bar 12 px from the edges, above the floating rail. */
	.player {
		position: fixed;
		z-index: 9;
		left: calc(var(--frame) + env(safe-area-inset-left));
		right: calc(var(--frame) + env(safe-area-inset-right));
		bottom: calc(var(--space-3) + env(safe-area-inset-bottom) + var(--rail-bar-h) + var(--space-2));
		display: flex;
		align-items: center;
		gap: var(--space-3);
		height: var(--player-h);
		padding: 0 var(--space-3) 0 var(--space-2);
		border: 1px solid var(--hair);
		border-radius: var(--radius-panel);
		background: var(--card);
		box-shadow: var(--shadow-pop);
	}

	.error {
		position: absolute;
		left: 0;
		right: 0;
		bottom: calc(100% + var(--space-2));
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-2);
		padding: var(--space-1) var(--space-1) var(--space-1) var(--space-4);
		border-radius: var(--radius-card);
		background: var(--card);
		box-shadow: var(--shadow-pop);
		color: var(--ink);
		font-size: var(--text-sm);
		line-height: var(--text-sm-lh);
	}

	.now {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		flex: 1;
		min-width: 0;
		min-height: var(--tap);
		padding: 0;
		border: 0;
		border-radius: var(--radius-control);
		background: none;
		color: var(--ink);
		font: inherit;
		text-align: left;
		cursor: pointer;
	}

	.now:focus-visible {
		outline: var(--ring-width) solid var(--accent);
		outline-offset: var(--ring-offset);
	}

	.art {
		display: block;
		width: var(--player-cover);
		flex: none;
		border-radius: var(--radius-control);
	}

	.titles {
		display: grid;
		min-width: 0;
	}

	.title,
	.artist {
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.title {
		font-weight: var(--weight-label);
		letter-spacing: var(--track-label);
	}

	.artist {
		color: var(--ink-muted);
		font-size: var(--text-sm);
		line-height: var(--text-sm-lh);
	}

	.compact {
		display: inline-flex;
	}

	.centre,
	.side,
	.volume {
		display: none;
	}

	/* From 768 px: transport and seek bar in the centre, the queue on the right. */
	@media (min-width: 48rem) {
		.now {
			flex: 1 1 0;
		}

		.compact {
			display: none;
		}

		.centre {
			display: grid;
			flex: 2 1 0;
			min-width: 0;
			justify-items: center;
			gap: 0;
		}

		/* The 44 px transport row and the seek bar must fit the 72 px bar: here (a pointer
		   layout) the seek bar's hit area is 24 px, tucked 4 px under the transport. */
		.centre :global(.seek) {
			margin-top: calc(-1 * var(--space-1));
		}

		.centre :global(.slider) {
			height: var(--space-5);
		}

		.side {
			display: flex;
			flex: 1 1 0;
			align-items: center;
			justify-content: flex-end;
			gap: var(--space-2);
		}
	}

	/* From 1024 px: docked under the panel (square top corners), the volume on the right. */
	@media (min-width: 64rem) {
		.player {
			left: calc(var(--frame) + var(--rail-w) + var(--space-4));
			right: var(--frame);
			bottom: var(--frame);
			padding: 0 var(--space-4);
			border-radius: 0 0 var(--radius-panel) var(--radius-panel);
		}

		.volume {
			display: inline-flex;
		}
	}

	@media (forced-colors: active) {
		.player {
			border: 1px solid CanvasText;
		}
	}
</style>
