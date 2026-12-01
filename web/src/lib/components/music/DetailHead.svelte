<script lang="ts">
	import type { Snippet } from 'svelte';
	import Icon from '#lib/components/icons/Icon.svelte';
	import Button from '#lib/components/ui/Button.svelte';

	interface Props {
		/** The album or playlist name, for the buttons' accessible names. */
		name: string;
		/** The square cover (a `Cover` or a `Mosaic`). */
		cover: Snippet;
		/** Muted lines under the buttons' row (who shared it…). */
		meta?: Snippet;
		/** Extra buttons after Play and Shuffle (like, share, rename…). */
		tools?: Snippet;
		/** Nothing to play yet. */
		empty?: boolean;
		onPlay: () => void;
		onShuffle: () => void;
	}

	let { name, cover, meta, tools, empty = false, onPlay, onShuffle }: Props = $props();
</script>

<!-- An album or playlist: its cover, then Play (the main action), Shuffle and the rest. -->
<div class="head">
	<span class="art">{@render cover()}</span>
	<div class="side">
		{#if meta}<div class="meta">{@render meta()}</div>{/if}
		<div class="buttons">
			<Button onclick={onPlay} disabled={empty} aria-label={`Play ${name}`}><Icon name="play" />Play</Button>
			<Button variant="secondary" onclick={onShuffle} disabled={empty} aria-label={`Shuffle ${name}`}><Icon name="shuffle" />Shuffle</Button>
			{#if tools}{@render tools()}{/if}
		</div>
	</div>
</div>

<style>
	.head {
		display: grid;
		gap: var(--space-4);
		align-items: end;
	}

	.art {
		display: block;
		width: min(100%, calc(2 * var(--music-tile-min)));
		border-radius: var(--radius-card);
		box-shadow: var(--shadow-card);
	}

	.side {
		display: grid;
		gap: var(--space-3);
		min-width: 0;
	}

	.meta {
		color: var(--ink-muted);
		font-size: var(--text-sm);
		line-height: var(--text-sm-lh);
	}

	.buttons {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		gap: var(--space-2);
	}

	@media (min-width: 48rem) {
		.head {
			grid-template-columns: calc(1.5 * var(--music-tile-min)) minmax(0, 1fr);
		}

		.art {
			width: 100%;
		}
	}
</style>
