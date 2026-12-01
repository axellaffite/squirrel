<script lang="ts">
	import { page } from '$app/state';
	import Cover from '#lib/components/music/Cover.svelte';
	import DetailHead from '#lib/components/music/DetailHead.svelte';
	import MusicPage from '#lib/components/music/MusicPage.svelte';
	import TrackTable from '#lib/components/music/TrackTable.svelte';
	import ShareDialog from '#lib/components/sharing/ShareDialog.svelte';
	import Alert from '#lib/components/ui/Alert.svelte';
	import IconButton from '#lib/components/ui/IconButton.svelte';
	import { latestOnly } from '#lib/files/latest.ts';
	import { musicAlbum, type MusicAlbumDetail } from '#lib/music/api.ts';
	import { artistHref, formatLength, plural } from '#lib/music/format.ts';
	import { library } from '#lib/music/library.svelte.ts';
	import { albumLiked, setAlbumLike } from '#lib/music/likes.svelte.ts';
	import { player } from '#lib/music/player.svelte.ts';
	import { memberName } from '#lib/sharing/logic.ts';

	const id = $derived(page.params.id ?? '');
	let detail = $state<MusicAlbumDetail | null>(null);
	let error: string | null = $state(null);
	let sharing = $state(false);
	const track = latestOnly();

	const album = $derived(detail?.album ?? null);
	const tracks = $derived(detail?.tracks ?? []);
	const liked = $derived(album && detail ? albumLiked(album.id, detail.favourite) : false);

	async function load(albumId: string) {
		const result = await track(musicAlbum(albumId));
		if (result.stale) return;
		if (result.value.ok) {
			detail = result.value.data;
			error = null;
		} else {
			error = result.value.status === 404 ? 'This album is not in your music, or no longer shared with you.' : result.value.error;
		}
	}

	async function toggleLike() {
		if (album) error = await setAlbumLike(album.id, !liked);
	}

	$effect(() => {
		void library.version;
		void load(id);
	});
</script>

<svelte:head><title>{album?.title ?? 'Album'} · Music · Squirrel</title></svelte:head>

<MusicPage title={album?.title ?? 'Album'} back={{ href: '/music/albums', label: 'Albums' }} tabs={false}>
	{#snippet description()}
		{#if album}
			{#if album.mine}<a href={artistHref(album.artist_id)}>{album.artist}</a>{:else}{album.artist}{/if}
			<span class="tabular">
				{#if album.year}· {album.year}{/if} · {plural(album.track_count, 'track')} · {formatLength(album.duration_ms)}
			</span>
		{/if}
	{/snippet}

	{#if error}<Alert>{error}</Alert>{/if}
	{#if album}
		<DetailHead
			name={album.title}
			empty={tracks.length === 0}
			onPlay={() => player.playTracks(tracks, 0)}
			onShuffle={() => player.playTracks(tracks, 0, true)}
		>
			{#snippet cover()}<Cover id={album.cover_id} size="preview" large />{/snippet}
			{#snippet meta()}{#if detail?.shared_by}Shared by {memberName(detail.shared_by)}{/if}{/snippet}
			{#snippet tools()}
				<span class="like" class:on={liked}>
					<IconButton
						icon="heart"
						fill="tint"
						label={liked ? `Unlike ${album.title}` : `Like ${album.title}`}
						tooltip={liked ? 'Unlike' : 'Like'}
						aria-pressed={liked}
						onclick={toggleLike}
					/>
				</span>
				{#if album.mine}
					<IconButton icon="share" fill="tint" label={`Share ${album.title}`} tooltip="Share" onclick={() => (sharing = true)} />
				{/if}
			{/snippet}
		</DetailHead>
		<TrackTable label={`Tracks of ${album.title}`} entries={tracks.map((t) => ({ key: t.id, track: t }))} numbering="track" showAlbum={false} />
	{:else if !error}
		<p class="muted" aria-live="polite">Loading…</p>
	{/if}
</MusicPage>

{#if sharing && album}
	<ShareDialog subject={{ music_album_id: album.id }} name={album.title} onClose={() => (sharing = false)} />
{/if}

<style>
	.like.on :global(.icon-btn) {
		color: var(--accent-ink);
	}
</style>
