<script lang="ts">
	import Icon from '#lib/components/icons/Icon.svelte';
	import { player } from '#lib/music/player.svelte.ts';

	interface Props {
		/** 56 px (Now playing) instead of 44 px. */
		large?: boolean;
	}

	let { large = false }: Props = $props();

	const title = $derived(player.track?.title ?? '');
	const label = $derived(`${player.playing ? 'Pause' : 'Play'} ${title}`.trim());
</script>

<!-- The screen's main action: an accent circle with an on-accent icon. -->
<button type="button" class="play" class:large aria-label={label} title={player.playing ? 'Pause' : 'Play'} onclick={() => player.toggle()}>
	<Icon name={player.playing ? 'pause' : 'play'} size={large ? 24 : 20} />
</button>

<style>
	.play {
		display: grid;
		place-items: center;
		width: var(--play-button);
		height: var(--play-button);
		flex: none;
		padding: 0;
		border: 0;
		border-radius: var(--radius-full);
		background: var(--accent);
		color: var(--on-accent);
		box-shadow: var(--shadow-card);
		cursor: pointer;
		transition:
			background-color var(--dur-fast) var(--ease),
			transform var(--dur-fast) var(--ease);
	}

	.large {
		width: var(--play-button-lg);
		height: var(--play-button-lg);
	}

	@media (hover: hover) {
		.play:hover {
			background: color-mix(in srgb, var(--accent) 88%, var(--ink));
		}
	}

	.play:focus-visible {
		outline: var(--ring-width) solid var(--accent);
		outline-offset: var(--ring-offset);
	}

	.play:active {
		transform: translateY(var(--press));
	}

	@media (forced-colors: active) {
		.play {
			border: 1px solid ButtonText;
		}
	}
</style>
