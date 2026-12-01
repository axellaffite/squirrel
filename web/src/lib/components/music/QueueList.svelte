<script lang="ts">
	import Icon from '#lib/components/icons/Icon.svelte';
	import IconButton from '#lib/components/ui/IconButton.svelte';
	import { formatDuration } from '#lib/music/format.ts';
	import { player } from '#lib/music/player.svelte.ts';
</script>

<!-- The queue as track rows; the playing one in accent with the static bars glyph. -->
<ul class="queue" aria-label="Queue">
	{#each player.queue.items as entry, index (entry.key)}
		{@const playing = index === player.queue.index}
		<li class="row" class:playing>
			<span class="num" aria-hidden="true">{#if playing}<Icon name="playing" />{:else}{index + 1}{/if}</span>
			<button type="button" class="row-link" aria-current={playing ? 'true' : undefined} aria-label={`Play ${entry.track.title}`} onclick={() => player.jump(index)}>
				<span class="title">{entry.track.title}</span>
				<span class="artist">{entry.track.artist}</span>
			</button>
			<span class="duration">{formatDuration(entry.track.duration_ms)}</span>
			<IconButton icon="x" label={`Remove ${entry.track.title} from the queue`} tooltip="Remove" onclick={() => player.remove(entry.key)} />
		</li>
	{/each}
</ul>

<style>
	.queue {
		display: grid;
		margin: 0;
		padding: 0;
		list-style: none;
		border: 1px solid var(--hair);
		border-radius: var(--radius-card);
		background: var(--card);
	}

	.row {
		position: relative;
		display: grid;
		grid-template-columns: var(--space-5) minmax(0, 1fr) auto auto;
		align-items: center;
		gap: var(--space-3);
		min-height: var(--row-min);
		padding: var(--space-1) var(--space-2) var(--space-1) var(--space-3);
		transition: background-color var(--dur-fast) var(--ease);
	}

	.row:not(:first-child) {
		border-top: 1px solid var(--hair);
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

	.row-link {
		display: grid;
		min-width: 0;
		padding: 0;
		border: 0;
		background: none;
		color: var(--ink);
		font: inherit;
		text-align: left;
		cursor: pointer;
	}

	.row-link::after {
		content: '';
		position: absolute;
		inset: 0;
	}

	.row-link:focus-visible {
		outline: none;
	}

	.row:has(.row-link:focus-visible) {
		box-shadow: inset 0 0 0 var(--ring-width) var(--accent);
	}

	.title,
	.artist {
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.title {
		font-weight: var(--weight-label);
	}

	.artist {
		color: var(--ink-muted);
		font-size: var(--text-sm);
		line-height: var(--text-sm-lh);
	}

	.playing .num,
	.playing .title {
		color: var(--accent-ink);
	}

	.row :global(.icon-btn) {
		position: relative;
		z-index: 1;
	}

	@media (hover: hover) {
		.row:has(.row-link:hover) {
			background: var(--tint);
		}
	}
</style>
