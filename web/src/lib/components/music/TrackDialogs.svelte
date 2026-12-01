<script lang="ts" module>
	import type { Track } from '#lib/music/api.ts';

	/** The dialog a track action opened. */
	export type TrackDialog = { kind: 'playlist'; track: Track } | { kind: 'delete'; track: Track };
</script>

<script lang="ts">
	import ConfirmDialog from '#lib/components/ConfirmDialog.svelte';
	import PlaylistPicker from '#lib/components/music/PlaylistPicker.svelte';
	import { deleteTracks } from '#lib/music/api.ts';
	import { library } from '#lib/music/library.svelte.ts';
	import { player } from '#lib/music/player.svelte.ts';

	interface Props {
		dialog: TrackDialog | null;
		onNotice: (message: string) => void;
		/** After a delete. */
		onChanged?: () => void;
	}

	let { dialog = $bindable(), onNotice, onChanged }: Props = $props();

	async function remove(track: Track): Promise<string | null> {
		const result = await deleteTracks([track.id]);
		if (!result.ok) return result.error;
		// A deleted track cannot play any more: drop it from the queue.
		for (const entry of player.queue.items) if (entry.track.id === track.id) player.remove(entry.key);
		onNotice(`Moved “${track.title}” to the trash.`);
		library.changed();
		onChanged?.();
		return null;
	}
</script>

{#if dialog?.kind === 'playlist'}
	{@const track = dialog.track}
	<PlaylistPicker
		name={track.title}
		trackIds={[track.id]}
		onAdded={(playlist) => onNotice(`Added “${track.title}” to ${playlist.name}.`)}
		onClose={() => (dialog = null)}
	/>
{:else if dialog?.kind === 'delete'}
	{@const track = dialog.track}
	<ConfirmDialog title={`Delete “${track.title}”?`} confirmLabel="Move to trash" onConfirm={() => remove(track)} onClose={() => (dialog = null)}>
		It moves to the trash, where you can restore it for 30 days. It leaves your playlists meanwhile.
	</ConfirmDialog>
{/if}
