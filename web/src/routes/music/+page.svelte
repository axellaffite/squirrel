<script lang="ts">
	import { onDestroy } from 'svelte';
	import SearchField from '#lib/components/files/SearchField.svelte';
	import AlbumTile from '#lib/components/music/AlbumTile.svelte';
	import HomeRow from '#lib/components/music/HomeRow.svelte';
	import MusicPage from '#lib/components/music/MusicPage.svelte';
	import PlaylistTile from '#lib/components/music/PlaylistTile.svelte';
	import SearchResults from '#lib/components/music/SearchResults.svelte';
	import TrackTable from '#lib/components/music/TrackTable.svelte';
	import Alert from '#lib/components/ui/Alert.svelte';
	import EmptyState from '#lib/components/ui/EmptyState.svelte';
	import { latestOnly } from '#lib/files/latest.ts';
	import { searchMusic, type MusicSearchResults } from '#lib/music/api.ts';
	import { plural, SEARCH_DEBOUNCE_MS, searchQuery } from '#lib/music/format.ts';
	import { library } from '#lib/music/library.svelte.ts';
	import { memberName } from '#lib/sharing/logic.ts';

	let query = $state('');
	let searched: string | null = $state(null);
	let results: MusicSearchResults | null = $state(null);
	let searchError: string | null = $state(null);
	let timer: ReturnType<typeof setTimeout> | null = null;
	const track = latestOnly();

	const overview = $derived(library.overview);
	const counts = $derived(overview?.counts);
	const emptyLibrary = $derived(
		overview !== null && counts?.tracks === 0 && counts.pending === 0 && overview.shared.length === 0 && overview.playlists.length === 0
	);

	function typed(value: string) {
		if (timer) clearTimeout(timer);
		const q = searchQuery(value);
		if (q === null) {
			searched = null;
			results = null;
			searchError = null;
			return;
		}
		timer = setTimeout(() => void search(q), SEARCH_DEBOUNCE_MS);
	}

	async function search(q: string) {
		const result = await track(searchMusic(q));
		if (result.stale) return;
		if (result.value.ok) {
			results = result.value.data;
			searched = q;
			searchError = null;
		} else searchError = result.value.error;
	}

	onDestroy(() => {
		if (timer) clearTimeout(timer);
	});
</script>

<svelte:head><title>Music · Squirrel</title></svelte:head>

<MusicPage title="Music">
	{#snippet description()}
		{#if counts && counts.tracks > 0}
			<span class="tabular">{plural(counts.albums, 'album')} · {plural(counts.tracks, 'track')}</span>
		{:else}
			Your albums, artists and playlists.
		{/if}
	{/snippet}
	{#snippet tools()}
		<SearchField bind:value={query} oninput={typed} onsubmit={typed} label="Search music" placeholder="Search artists, albums, tracks" />
	{/snippet}

	{#if library.error}<Alert>{library.error}</Alert>{/if}
	{#if searchError}<Alert>{searchError}</Alert>{/if}

	{#if searched !== null && results}
		<SearchResults query={searched} {results} />
	{:else if overview === null}
		{#if !library.error}<p class="muted" aria-live="polite">Loading…</p>{/if}
	{:else if emptyLibrary}
		<EmptyState icon="music" title="Your music">Upload MP3, FLAC or other audio files. Albums and artists come from their tags.</EmptyState>
	{:else}
		<div class="rows">
			{#if overview.recently_played.length > 0}
				<HomeRow title="Recently played">
					{#each overview.recently_played as album (album.id)}<li><AlbumTile {album} /></li>{/each}
				</HomeRow>
			{/if}
			{#if overview.recently_added.length > 0}
				<HomeRow title="Recently added" more="/music/albums?sort=recent">
					{#each overview.recently_added as album (album.id)}<li><AlbumTile {album} /></li>{/each}
				</HomeRow>
			{/if}
			{#if overview.favourite_albums.length > 0}
				<HomeRow title="Favourites">
					{#each overview.favourite_albums as album (album.id)}<li><AlbumTile {album} /></li>{/each}
				</HomeRow>
			{/if}
			{#if overview.favourite_tracks.length > 0}
				<section class="group" aria-labelledby="liked-tracks">
					<h2 id="liked-tracks">Liked tracks</h2>
					<TrackTable label="Liked tracks" entries={overview.favourite_tracks.map((t) => ({ key: t.id, track: t }))} onChanged={() => library.refresh()} />
				</section>
			{/if}
			{#if overview.shared.length > 0}
				<HomeRow title="Shared with you">
					{#each overview.shared as item, index (item.album?.id ?? item.playlist?.id ?? index)}
						{#if item.album}
							<li><AlbumTile album={item.album} subtitle={`From ${memberName(item.shared_by)}`} /></li>
						{:else if item.playlist}
							<li><PlaylistTile playlist={item.playlist} subtitle={`From ${memberName(item.shared_by)}`} /></li>
						{/if}
					{/each}
				</HomeRow>
			{/if}
			{#if overview.playlists.length > 0}
				<HomeRow title="Playlists" more="/music/playlists">
					{#each overview.playlists as playlist (playlist.id)}<li><PlaylistTile {playlist} /></li>{/each}
				</HomeRow>
			{/if}
		</div>
	{/if}
</MusicPage>

<style>
	.rows,
	.group {
		display: grid;
		gap: var(--space-6);
		min-width: 0;
	}

	.group {
		gap: var(--space-3);
	}

	h2 {
		font-size: var(--text-lg);
		line-height: var(--text-lg-lh);
		font-weight: var(--weight-heading);
		letter-spacing: var(--track-heading);
	}
</style>
