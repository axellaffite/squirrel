<script lang="ts">
	import { goto } from '$app/navigation';
	import { page } from '$app/state';
	import ConfirmDialog from '#lib/components/ConfirmDialog.svelte';
	import NameDialog from '#lib/components/files/NameDialog.svelte';
	import DetailHead from '#lib/components/music/DetailHead.svelte';
	import Mosaic from '#lib/components/music/Mosaic.svelte';
	import MusicPage from '#lib/components/music/MusicPage.svelte';
	import TrackTable from '#lib/components/music/TrackTable.svelte';
	import ShareDialog from '#lib/components/sharing/ShareDialog.svelte';
	import Alert from '#lib/components/ui/Alert.svelte';
	import EmptyState from '#lib/components/ui/EmptyState.svelte';
	import IconButton from '#lib/components/ui/IconButton.svelte';
	import { latestOnly } from '#lib/files/latest.ts';
	import {
		deletePlaylist,
		getPlaylist,
		movePlaylistItem,
		playlistItems,
		removeFromPlaylist,
		renamePlaylist,
		type Playlist,
		type PlaylistItem
	} from '#lib/music/api.ts';
	import { formatLength, plural } from '#lib/music/format.ts';
	import { library } from '#lib/music/library.svelte.ts';
	import { playlistNameProblem } from '#lib/music/names.ts';
	import { player } from '#lib/music/player.svelte.ts';
	import { moveItem } from '#lib/music/reorder.ts';
	import { memberName } from '#lib/sharing/logic.ts';

	type Dialog = 'rename' | 'delete' | 'share' | null;

	const id = $derived(page.params.id ?? '');
	let playlist: Playlist | null = $state(null);
	let items: PlaylistItem[] = $state([]);
	let error: string | null = $state(null);
	let dialog: Dialog = $state(null);
	const track = latestOnly();

	const tracks = $derived(items.map((item) => item.track));
	const entries = $derived(items.map((item) => ({ key: item.item_id, track: item.track })));

	async function load(playlistId: string) {
		const result = await track(Promise.all([getPlaylist(playlistId), playlistItems(playlistId)]));
		if (result.stale) return;
		const [head, list] = result.value;
		if (!head.ok) {
			error = head.status === 404 ? 'This playlist is not yours, or no longer shared with you.' : head.error;
			return;
		}
		playlist = head.data;
		if (list.ok) {
			items = list.data;
			error = null;
		} else error = list.error;
	}

	const reload = () => void load(id);

	async function move(from: number, to: number) {
		if (!playlist) return;
		const moved = moveItem(items, from, to);
		if (!moved) return;
		const item = items[from];
		items = moved.list;
		const result = await movePlaylistItem(playlist.id, item.item_id, moved.after?.item_id ?? null);
		if (!result.ok) {
			error = result.error;
			reload();
		}
	}

	async function remove(index: number) {
		if (!playlist) return;
		const item = items[index];
		items = items.filter((entry) => entry.item_id !== item.item_id);
		const result = await removeFromPlaylist(playlist.id, [item.item_id]);
		if (!result.ok) error = result.error;
		reload();
	}

	async function rename(name: string): Promise<string | null> {
		if (!playlist) return null;
		const result = await renamePlaylist(playlist.id, name);
		if (!result.ok) return result.error;
		playlist = result.data;
		return null;
	}

	async function destroy(): Promise<string | null> {
		if (!playlist) return null;
		const result = await deletePlaylist(playlist.id);
		if (!result.ok) return result.error;
		library.changed();
		void goto('/music/playlists');
		return null;
	}

	$effect(() => {
		void library.version;
		void load(id);
	});
</script>

<svelte:head><title>{playlist?.name ?? 'Playlist'} · Music · Squirrel</title></svelte:head>

<MusicPage title={playlist?.name ?? 'Playlist'} back={{ href: '/music/playlists', label: 'Playlists' }} tabs={false}>
	{#snippet description()}
		{#if playlist}
			<span class="tabular">{plural(playlist.track_count, 'track')} · {formatLength(playlist.duration_ms)}</span>
		{/if}
	{/snippet}

	{#if error}<Alert>{error}</Alert>{/if}
	{#if playlist}
		{@const current = playlist}
		<DetailHead
			name={current.name}
			empty={tracks.length === 0}
			onPlay={() => player.playTracks(tracks, 0)}
			onShuffle={() => player.playTracks(tracks, 0, true)}
		>
			{#snippet cover()}<Mosaic ids={current.cover_ids} />{/snippet}
			{#snippet meta()}{#if current.shared_by}Shared by {memberName(current.shared_by)}{/if}{/snippet}
			{#snippet tools()}
				{#if current.mine}
					<IconButton icon="share" fill="tint" label={`Share ${current.name}`} tooltip="Share" onclick={() => (dialog = 'share')} />
					<IconButton icon="pencil" fill="tint" label={`Rename ${current.name}`} tooltip="Rename" onclick={() => (dialog = 'rename')} />
					<IconButton icon="trash" fill="tint" tone="danger" label={`Delete ${current.name}`} tooltip="Delete" onclick={() => (dialog = 'delete')} />
				{/if}
			{/snippet}
		</DetailHead>
		{#if items.length === 0}
			<EmptyState icon="list-music" title="This playlist is empty">
				{current.mine ? 'Choose Add to playlist on any track to add it here.' : 'Nothing has been added yet.'}
			</EmptyState>
		{:else}
			<TrackTable
				label={`Tracks of ${current.name}`}
				{entries}
				reorder={current.mine ? { onMove: move, onRemove: remove } : undefined}
				onChanged={reload}
			/>
		{/if}
	{:else if !error}
		<p class="muted" aria-live="polite">Loading…</p>
	{/if}
</MusicPage>

{#if playlist && dialog === 'share'}
	<ShareDialog subject={{ playlist_id: playlist.id }} name={playlist.name} onClose={() => (dialog = null)} />
{:else if playlist && dialog === 'rename'}
	<NameDialog
		title="Rename playlist"
		initial={playlist.name}
		submitLabel="Rename"
		validate={playlistNameProblem}
		onSubmit={rename}
		onClose={() => (dialog = null)}
	/>
{:else if playlist && dialog === 'delete'}
	<ConfirmDialog title={`Delete “${playlist.name}”?`} confirmLabel="Delete playlist" onConfirm={destroy} onClose={() => (dialog = null)}>
		The playlist goes away for you and everyone it is shared with. Its tracks stay in your music.
	</ConfirmDialog>
{/if}
