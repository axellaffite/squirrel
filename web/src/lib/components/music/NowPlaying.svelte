<script lang="ts">
	import Cover from '#lib/components/music/Cover.svelte';
	import QueueList from '#lib/components/music/QueueList.svelte';
	import SeekBar from '#lib/components/music/SeekBar.svelte';
	import Transport from '#lib/components/music/Transport.svelte';
	import Button from '#lib/components/ui/Button.svelte';
	import Dialog from '#lib/components/ui/Dialog.svelte';
	import { player } from '#lib/music/player.svelte.ts';

	interface Props {
		/** "queue" (from 768 px): the queue only; "full" (phones): cover, seek bar and transport too. */
		mode: 'full' | 'queue';
		onClose: () => void;
	}

	let { mode, onClose }: Props = $props();

	let dialog: Dialog | undefined = $state();
	let open = $state(true);
	const track = $derived(player.track);

	function clear() {
		player.clear();
		dialog?.close();
	}

	// The queue emptied (last track removed): nothing left to show.
	$effect(() => {
		if (!player.active) dialog?.close();
	});
</script>

<Dialog bind:this={dialog} bind:open title={mode === 'full' ? 'Now playing' : 'Queue'} onclose={onClose}>
	<div class="body">
		{#if mode === 'full' && track}
			<span class="art"><Cover id={track.has_cover ? track.id : null} size="preview" large /></span>
			<div class="titles">
				<p class="title">{track.title}</p>
				<p class="artist">{track.artist}</p>
			</div>
			<SeekBar />
			<Transport large />
		{/if}
		<section class="queue" aria-labelledby="queue-heading">
			<div class="queue-head">
				<h3 id="queue-heading">Queue</h3>
				<Button variant="quiet" size="sm" onclick={clear}>Clear queue</Button>
			</div>
			<QueueList />
		</section>
	</div>
</Dialog>

<style>
	.body,
	.queue {
		display: grid;
		gap: var(--space-4);
	}

	.queue {
		gap: var(--space-2);
	}

	.art {
		display: block;
		width: 100%;
		border-radius: var(--radius-card);
		overflow: hidden;
	}

	.titles {
		display: grid;
		gap: var(--space-1);
		min-width: 0;
	}

	.title {
		font-size: var(--text-xl);
		line-height: var(--text-xl-lh);
		font-weight: var(--weight-strong);
		letter-spacing: var(--track-heading);
		overflow-wrap: anywhere;
	}

	.artist {
		color: var(--ink-muted);
	}

	.queue-head {
		display: flex;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-3);
	}

	h3 {
		color: var(--ink-muted);
		font-size: var(--text-sm);
		line-height: var(--text-sm-lh);
		font-weight: var(--weight-label);
	}
</style>
