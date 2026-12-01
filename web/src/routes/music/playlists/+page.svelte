<script lang="ts">
	import { goto } from '$app/navigation';
	import NameDialog from '#lib/components/files/NameDialog.svelte';
	import Icon from '#lib/components/icons/Icon.svelte';
	import MusicPage from '#lib/components/music/MusicPage.svelte';
	import PlaylistTile from '#lib/components/music/PlaylistTile.svelte';
	import TileGrid from '#lib/components/music/TileGrid.svelte';
	import Alert from '#lib/components/ui/Alert.svelte';
	import Button from '#lib/components/ui/Button.svelte';
	import EmptyState from '#lib/components/ui/EmptyState.svelte';
	import { createPlaylist, listPlaylists, type Playlist } from '#lib/music/api.ts';
	import { playlistHref, plural } from '#lib/music/format.ts';
	import { library } from '#lib/music/library.svelte.ts';
	import { playlistNameProblem } from '#lib/music/names.ts';

	let playlists = $state<Playlist[] | null>(null);
	let error: string | null = $state(null);
	let naming = $state(false);

	const mine = $derived((playlists ?? []).filter((playlist) => playlist.mine));
	const shared = $derived((playlists ?? []).filter((playlist) => !playlist.mine));

	async function load() {
		const result = await listPlaylists();
		if (result.ok) {
			playlists = result.data;
			error = null;
		} else error = result.error;
	}

	async function create(name: string): Promise<string | null> {
		const result = await createPlaylist(name);
		if (!result.ok) return result.error;
		void goto(playlistHref(result.data.id));
		return null;
	}

	$effect(() => {
		void library.version;
		void load();
	});
</script>

<svelte:head><title>Playlists · Music · Squirrel</title></svelte:head>

<MusicPage title="Playlists">
	{#snippet description()}{#if playlists}<span class="tabular">{plural(mine.length, 'playlist')}</span>{/if}{/snippet}
	{#snippet tools()}
		<Button variant="secondary" onclick={() => (naming = true)}><Icon name="plus" />New playlist</Button>
	{/snippet}

	{#if error}<Alert>{error}</Alert>{/if}
	{#if playlists === null}
		{#if !error}<p class="muted" aria-live="polite">Loading…</p>{/if}
	{:else if playlists.length === 0}
		<EmptyState icon="list-music" title="No playlists yet">Make one here, or choose Add to playlist on any track.</EmptyState>
	{:else}
		{#if mine.length > 0}
			<TileGrid label="Your playlists">
				{#each mine as playlist (playlist.id)}<li><PlaylistTile {playlist} /></li>{/each}
			</TileGrid>
		{/if}
		{#if shared.length > 0}
			<section class="group" aria-labelledby="shared-playlists">
				<h2 id="shared-playlists">Shared with you</h2>
				<TileGrid label="Playlists shared with you">
					{#each shared as playlist (playlist.id)}<li><PlaylistTile {playlist} /></li>{/each}
				</TileGrid>
			</section>
		{/if}
	{/if}
</MusicPage>

{#if naming}
	<NameDialog title="New playlist" submitLabel="Create playlist" validate={playlistNameProblem} onSubmit={create} onClose={() => (naming = false)} />
{/if}

<style>
	.group {
		display: grid;
		gap: var(--space-3);
	}

	h2 {
		color: var(--ink-muted);
		font-size: var(--text-sm);
		line-height: var(--text-sm-lh);
		font-weight: var(--weight-label);
	}
</style>
