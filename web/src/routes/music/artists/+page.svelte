<script lang="ts">
	import ArtistTile from '#lib/components/music/ArtistTile.svelte';
	import MusicPage from '#lib/components/music/MusicPage.svelte';
	import TileGrid from '#lib/components/music/TileGrid.svelte';
	import Alert from '#lib/components/ui/Alert.svelte';
	import EmptyState from '#lib/components/ui/EmptyState.svelte';
	import { listArtists, type Artist } from '#lib/music/api.ts';
	import { plural } from '#lib/music/format.ts';
	import { library } from '#lib/music/library.svelte.ts';

	let artists: Artist[] | null = $state(null);
	let error: string | null = $state(null);

	async function load() {
		const result = await listArtists();
		if (result.ok) {
			artists = result.data;
			error = null;
		} else error = result.error;
	}

	$effect(() => {
		void library.version;
		void load();
	});
</script>

<svelte:head><title>Artists · Music · Squirrel</title></svelte:head>

<MusicPage title="Artists">
	{#snippet description()}{#if artists}<span class="tabular">{plural(artists.length, 'artist')}</span>{/if}{/snippet}

	{#if error}<Alert>{error}</Alert>{/if}
	{#if artists === null}
		{#if !error}<p class="muted" aria-live="polite">Loading…</p>{/if}
	{:else if artists.length === 0}
		<EmptyState icon="user" title="No artists yet">Upload audio files: artists come from their tags.</EmptyState>
	{:else}
		<TileGrid label="Artists">
			{#each artists as artist (artist.id)}<li><ArtistTile {artist} /></li>{/each}
		</TileGrid>
	{/if}
</MusicPage>
