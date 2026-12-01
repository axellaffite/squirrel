<script lang="ts">
	import PlayButton from '#lib/components/music/PlayButton.svelte';
	import IconButton from '#lib/components/ui/IconButton.svelte';
	import { player } from '#lib/music/player.svelte.ts';

	interface Props {
		/** Now playing: the 56 px play button, shuffle and repeat at the ends. */
		large?: boolean;
	}

	let { large = false }: Props = $props();

	const REPEAT_LABELS = { off: 'Repeat: off', all: 'Repeat: all', one: 'Repeat: this track' } as const;
</script>

<!-- Shuffle, previous, play / pause, next, repeat; active shuffle and repeat show an accent icon. -->
<div class="transport" class:large role="group" aria-label="Playback">
	<span class="toggle" class:on={player.shuffle}>
		<IconButton
			icon="shuffle"
			label={player.shuffle ? 'Shuffle: on' : 'Shuffle: off'}
			tooltip="Shuffle"
			aria-pressed={player.shuffle}
			onclick={() => player.toggleShuffle()}
		/>
	</span>
	<IconButton icon="skip-back" label="Previous track" tooltip="Previous" onclick={() => player.previous()} />
	<PlayButton {large} />
	<IconButton icon="skip-forward" label="Next track" tooltip="Next" onclick={() => player.next()} />
	<span class="toggle" class:on={player.repeat !== 'off'}>
		<IconButton
			icon={player.repeat === 'one' ? 'repeat-1' : 'repeat'}
			label={REPEAT_LABELS[player.repeat]}
			tooltip="Repeat"
			aria-pressed={player.repeat !== 'off'}
			onclick={() => player.cycleRepeat()}
		/>
	</span>
</div>

<style>
	.transport {
		display: flex;
		align-items: center;
		justify-content: center;
		gap: var(--space-2);
	}

	.large {
		justify-content: space-between;
	}

	.toggle {
		display: inline-flex;
	}

	.toggle.on :global(.icon-btn) {
		color: var(--accent-ink);
	}
</style>
