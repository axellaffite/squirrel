<script lang="ts">
	import { goto } from '$app/navigation';
	import { page } from '$app/state';
	import { untrack } from 'svelte';
	import AlbumTile from '#lib/components/music/AlbumTile.svelte';
	import MusicPage from '#lib/components/music/MusicPage.svelte';
	import TileGrid from '#lib/components/music/TileGrid.svelte';
	import Alert from '#lib/components/ui/Alert.svelte';
	import EmptyState from '#lib/components/ui/EmptyState.svelte';
	import SegmentedControl from '#lib/components/ui/SegmentedControl.svelte';
	import { latestOnly } from '#lib/files/latest.ts';
	import { listMusicAlbums, type AlbumSort, type MusicAlbum } from '#lib/music/api.ts';
	import { plural } from '#lib/music/format.ts';
	import { library } from '#lib/music/library.svelte.ts';

	const SORTS = [
		{ value: 'title', label: 'A to Z' },
		{ value: 'recent', label: 'Recently added' }
	] as const;

	let sort: AlbumSort = $state(untrack(() => (page.url.searchParams.get('sort') === 'recent' ? 'recent' : 'title')));
	let albums: MusicAlbum[] | null = $state(null);
	let error: string | null = $state(null);
	const track = latestOnly();

	async function load(by: AlbumSort) {
		const result = await track(listMusicAlbums(by));
		if (result.stale) return;
		if (result.value.ok) {
			albums = result.value.data;
			error = null;
		} else error = result.value.error;
	}

	function choose(next: AlbumSort) {
		sort = next;
		const url = new URL(page.url.href);
		if (next === 'title') url.searchParams.delete('sort');
		else url.searchParams.set('sort', next);
		void goto(url, { state: {}, shallow: true, replace: true });
	}

	$effect(() => {
		void library.version;
		void load(sort);
	});
</script>

<svelte:head><title>Albums · Music · Squirrel</title></svelte:head>

<MusicPage title="Albums">
	{#snippet description()}{#if albums}<span class="tabular">{plural(albums.length, 'album')}</span>{/if}{/snippet}

	<SegmentedControl label="Sort albums" name="album-sort" options={SORTS} value={sort} onchange={choose} />

	{#if error}<Alert>{error}</Alert>{/if}
	{#if albums === null}
		{#if !error}<p class="muted" aria-live="polite">Loading…</p>{/if}
	{:else if albums.length === 0}
		<EmptyState icon="music" title="No albums yet">Upload audio files: albums come from their tags.</EmptyState>
	{:else}
		<TileGrid label="Albums">
			{#each albums as album (album.id)}<li><AlbumTile {album} /></li>{/each}
		</TileGrid>
	{/if}
</MusicPage>
