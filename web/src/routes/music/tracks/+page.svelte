<script lang="ts">
	import MusicPage from '#lib/components/music/MusicPage.svelte';
	import TrackTable from '#lib/components/music/TrackTable.svelte';
	import Alert from '#lib/components/ui/Alert.svelte';
	import Button from '#lib/components/ui/Button.svelte';
	import EmptyState from '#lib/components/ui/EmptyState.svelte';
	import Icon from '#lib/components/icons/Icon.svelte';
	import SegmentedControl from '#lib/components/ui/SegmentedControl.svelte';
	import { latestOnly } from '#lib/files/latest.ts';
	import { listTracks, type AlbumSort, type Track } from '#lib/music/api.ts';
	import { plural } from '#lib/music/format.ts';
	import { library } from '#lib/music/library.svelte.ts';
	import { player } from '#lib/music/player.svelte.ts';

	const SORTS = [
		{ value: 'title', label: 'A to Z' },
		{ value: 'recent', label: 'Recently added' }
	] as const;

	let sort: AlbumSort = $state('title');
	let tracks: Track[] | null = $state(null);
	let error: string | null = $state(null);
	const track = latestOnly();

	async function load(by: AlbumSort) {
		const result = await track(listTracks(by));
		if (result.stale) return;
		if (result.value.ok) {
			tracks = result.value.data;
			error = null;
		} else error = result.value.error;
	}

	$effect(() => {
		void library.version;
		void load(sort);
	});
</script>

<svelte:head><title>Tracks · Music · Squirrel</title></svelte:head>

<MusicPage title="Tracks">
	{#snippet description()}{#if tracks}<span class="tabular">{plural(tracks.length, 'track')}</span>{/if}{/snippet}

	<div class="bar">
		<SegmentedControl label="Sort tracks" name="track-sort" options={SORTS} value={sort} onchange={(value) => (sort = value)} />
		{#if tracks && tracks.length > 0}
			<Button variant="secondary" size="sm" onclick={() => player.playTracks(tracks ?? [], 0, true)}><Icon name="shuffle" />Shuffle all</Button>
		{/if}
	</div>

	{#if error}<Alert>{error}</Alert>{/if}
	{#if tracks === null}
		{#if !error}<p class="muted" aria-live="polite">Loading…</p>{/if}
	{:else if tracks.length === 0}
		<EmptyState icon="music" title="No tracks yet">Upload MP3, FLAC or other audio files.</EmptyState>
	{:else}
		<TrackTable label="Tracks" entries={tracks.map((t) => ({ key: t.id, track: t }))} onChanged={() => load(sort)} />
	{/if}
</MusicPage>

<style>
	.bar {
		display: flex;
		flex-wrap: wrap;
		align-items: center;
		justify-content: space-between;
		gap: var(--space-3);
	}
</style>
