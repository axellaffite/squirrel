<script lang="ts">
	import { page } from '$app/state';
	import AlbumTile from '#lib/components/music/AlbumTile.svelte';
	import MusicPage from '#lib/components/music/MusicPage.svelte';
	import TileGrid from '#lib/components/music/TileGrid.svelte';
	import Alert from '#lib/components/ui/Alert.svelte';
	import { latestOnly } from '#lib/files/latest.ts';
	import { artistDetail, type ArtistDetail } from '#lib/music/api.ts';
	import { plural } from '#lib/music/format.ts';
	import { library } from '#lib/music/library.svelte.ts';

	const id = $derived(page.params.id ?? '');
	let detail: ArtistDetail | null = $state(null);
	let error: string | null = $state(null);
	const track = latestOnly();

	async function load(artistId: string) {
		const result = await track(artistDetail(artistId));
		if (result.stale) return;
		if (result.value.ok) {
			detail = result.value.data;
			error = null;
		} else error = result.value.status === 404 ? 'This artist is not in your music.' : result.value.error;
	}

	$effect(() => {
		void library.version;
		void load(id);
	});
</script>

<svelte:head><title>{detail?.artist.name ?? 'Artist'} · Music · Squirrel</title></svelte:head>

<MusicPage title={detail?.artist.name ?? 'Artist'} back={{ href: '/music/artists', label: 'Artists' }} tabs={false}>
	{#snippet description()}
		{#if detail}
			<span class="tabular">{plural(detail.artist.album_count, 'album')} · {plural(detail.artist.track_count, 'track')}</span>
		{/if}
	{/snippet}

	{#if error}<Alert>{error}</Alert>{/if}
	{#if detail}
		<TileGrid label={`Albums by ${detail.artist.name}`}>
			{#each detail.albums as album (album.id)}<li><AlbumTile {album} subtitle={album.year ? String(album.year) : plural(album.track_count, 'track')} /></li>{/each}
		</TileGrid>
	{:else if !error}
		<p class="muted" aria-live="polite">Loading…</p>
	{/if}
</MusicPage>
