<script lang="ts">
	import AlbumTile from '#lib/components/music/AlbumTile.svelte';
	import ArtistTile from '#lib/components/music/ArtistTile.svelte';
	import TileGrid from '#lib/components/music/TileGrid.svelte';
	import TrackTable from '#lib/components/music/TrackTable.svelte';
	import type { MusicSearchResults } from '#lib/music/api.ts';

	interface Props {
		query: string;
		results: MusicSearchResults;
	}

	let { query, results }: Props = $props();

	const empty = $derived(results.artists.length + results.albums.length + results.tracks.length === 0);
</script>

<section class="results" aria-labelledby="music-results">
	<h2 id="music-results" class="visually-hidden">Results for “{query}”</h2>
	{#if empty}
		<p class="muted">Nothing in your music matches “{query}”.</p>
	{/if}
	{#if results.artists.length > 0}
		<section class="group" aria-labelledby="results-artists">
			<h3 id="results-artists">Artists</h3>
			<TileGrid label="Artists found" row>
				{#each results.artists as artist (artist.id)}<li><ArtistTile {artist} /></li>{/each}
			</TileGrid>
		</section>
	{/if}
	{#if results.albums.length > 0}
		<section class="group" aria-labelledby="results-albums">
			<h3 id="results-albums">Albums</h3>
			<TileGrid label="Albums found" row>
				{#each results.albums as album (album.id)}<li><AlbumTile {album} /></li>{/each}
			</TileGrid>
		</section>
	{/if}
	{#if results.tracks.length > 0}
		<section class="group" aria-labelledby="results-tracks">
			<h3 id="results-tracks">Tracks</h3>
			<TrackTable label="Tracks found" entries={results.tracks.map((track) => ({ key: track.id, track }))} />
		</section>
	{/if}
</section>

<style>
	.results,
	.group {
		display: grid;
		gap: var(--space-3);
		min-width: 0;
	}

	.results {
		gap: var(--space-5);
	}

	h3 {
		color: var(--ink-muted);
		font-size: var(--text-sm);
		line-height: var(--text-sm-lh);
		font-weight: var(--weight-label);
	}
</style>
