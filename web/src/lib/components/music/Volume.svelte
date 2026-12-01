<script lang="ts">
	import Slider from '#lib/components/music/Slider.svelte';
	import IconButton from '#lib/components/ui/IconButton.svelte';
	import { player } from '#lib/music/player.svelte.ts';

	/** The slider works in percent, 5 % per arrow key. */
	const STEP = 5;

	const percent = $derived(Math.round((player.muted ? 0 : player.volume) * 100));
</script>

<span class="volume">
	<IconButton
		icon={player.muted || player.volume === 0 ? 'volume-off' : 'volume'}
		label={player.muted ? 'Unmute' : 'Mute'}
		aria-pressed={player.muted}
		onclick={() => player.toggleMute()}
	/>
	<span class="slider">
		<Slider label="Volume" value={percent} max={100} step={STEP} bigStep={20} valueText={`${percent} %`} onchange={(value) => player.setVolume(value / 100)} />
	</span>
</span>

<style>
	.volume {
		display: inline-flex;
		align-items: center;
		gap: var(--space-1);
	}

	.slider {
		display: flex;
		width: var(--volume-w);
	}
</style>
