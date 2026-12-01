<script lang="ts">
	import Slider from '#lib/components/music/Slider.svelte';
	import { formatTime } from '#lib/music/format.ts';
	import { player, SEEK_STEP_S } from '#lib/music/player.svelte.ts';

	const length = $derived(player.length);
	const title = $derived(player.track?.title ?? 'track');
</script>

<!-- Tabular times either side of the seek bar. -->
<div class="seek">
	<span class="time">{formatTime(player.position)}</span>
	<Slider
		label={`Seek ${title}`}
		value={player.position}
		max={length}
		step={SEEK_STEP_S}
		valueText={`${formatTime(player.position)} of ${formatTime(length)}`}
		disabled={!(length > 0)}
		onchange={(seconds) => player.seek(seconds)}
	/>
	<span class="time">{formatTime(length)}</span>
</div>

<style>
	.seek {
		display: grid;
		grid-template-columns: auto minmax(0, 1fr) auto;
		align-items: center;
		gap: var(--space-2);
		width: 100%;
	}

	.time {
		min-width: var(--space-6);
		color: var(--ink-muted);
		font-size: var(--text-xs);
		line-height: var(--text-xs-lh);
		font-variant-numeric: tabular-nums;
		text-align: center;
	}
</style>
