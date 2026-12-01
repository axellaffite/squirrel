<script lang="ts">
	import { onMount } from 'svelte';
	import Icon from '#lib/components/icons/Icon.svelte';
	import Mosaic from '#lib/components/music/Mosaic.svelte';
	import Alert from '#lib/components/ui/Alert.svelte';
	import Button from '#lib/components/ui/Button.svelte';
	import Dialog from '#lib/components/ui/Dialog.svelte';
	import TextField from '#lib/components/ui/TextField.svelte';
	import { addToPlaylist, createPlaylist, listPlaylists, type Playlist } from '#lib/music/api.ts';
	import { plural } from '#lib/music/format.ts';
	import { playlistNameProblem } from '#lib/music/names.ts';

	interface Props {
		/** What is added, for the title ("Winter Storage", "Acorn Songs"). */
		name: string;
		trackIds: readonly string[];
		/** After adding: the playlist's name, for a confirmation. */
		onAdded: (playlist: Playlist) => void;
		onClose: () => void;
	}

	let { name, trackIds, onAdded, onClose }: Props = $props();

	let dialog: Dialog | undefined = $state();
	let open = $state(true);
	let playlists: Playlist[] | null = $state(null);
	let creating = $state(false);
	let newName = $state('');
	let nameError: string | null = $state(null);
	let error: string | null = $state(null);
	let busy = $state(false);
	const uid = $props.id();
	const formId = `new-playlist-${uid}`;

	onMount(async () => {
		const result = await listPlaylists();
		if (result.ok) playlists = result.data.filter((playlist) => playlist.mine);
		else error = result.error;
	});

	async function add(playlist: Playlist) {
		busy = true;
		error = null;
		const result = await addToPlaylist(playlist.id, trackIds);
		busy = false;
		if (!result.ok) {
			error = result.error;
			return;
		}
		onAdded(playlist);
		dialog?.close();
	}

	async function create(event: SubmitEvent) {
		event.preventDefault();
		nameError = playlistNameProblem(newName);
		if (nameError) return;
		busy = true;
		error = null;
		const result = await createPlaylist(newName.trim());
		busy = false;
		if (!result.ok) {
			error = result.error;
			return;
		}
		await add(result.data);
	}
</script>

<Dialog bind:this={dialog} bind:open title={`Add “${name}” to a playlist`} onclose={onClose}>
	<div class="body">
		{#if creating}
			<form id={formId} class="form" onsubmit={create} novalidate>
				<TextField label="Playlist name" bind:value={newName} error={nameError} required autofocus autocomplete="off" />
			</form>
		{:else}
			<ul class="list" aria-label="Playlists">
				<li>
					<button type="button" class="pick" onclick={() => (creating = true)}>
						<span class="well"><Icon name="plus" /></span>New playlist…
					</button>
				</li>
				{#each playlists ?? [] as playlist (playlist.id)}
					<li>
						<button type="button" class="pick" disabled={busy} aria-label={`Add to ${playlist.name}`} onclick={() => add(playlist)}>
							<span class="well art"><Mosaic ids={playlist.cover_ids} /></span>
							<span class="text">
								<span class="title">{playlist.name}</span>
								<span class="meta">{plural(playlist.track_count, 'track')}</span>
							</span>
						</button>
					</li>
				{/each}
			</ul>
			{#if playlists === null && !error}<p class="muted" aria-live="polite">Loading…</p>{/if}
		{/if}
		{#if error}<Alert>{error}</Alert>{/if}
	</div>
	{#snippet actions()}
		{#if creating}
			<Button variant="secondary" onclick={() => (creating = false)}>Back</Button>
			<Button type="submit" form={formId} disabled={busy}>Create and add</Button>
		{:else}
			<Button variant="secondary" onclick={() => dialog?.close()}>Cancel</Button>
		{/if}
	{/snippet}
</Dialog>

<style>
	.body,
	.form {
		display: grid;
		gap: var(--space-4);
	}

	.list {
		display: grid;
		gap: var(--space-1);
		max-height: var(--picker-max);
		margin: 0;
		padding: var(--space-2);
		overflow-y: auto;
		list-style: none;
		border-radius: var(--radius-well);
		background: var(--tint);
	}

	.pick {
		display: flex;
		align-items: center;
		gap: var(--space-3);
		width: 100%;
		min-height: var(--row-min);
		padding: var(--space-2);
		border: 0;
		border-radius: var(--radius-card);
		background: transparent;
		color: var(--ink);
		font: inherit;
		font-weight: var(--weight-label);
		text-align: left;
		cursor: pointer;
		transition:
			background-color var(--dur-fast) var(--ease),
			box-shadow var(--dur) var(--ease);
	}

	.pick:disabled {
		opacity: var(--disabled-opacity);
		cursor: not-allowed;
	}

	.well {
		display: grid;
		place-items: center;
		width: var(--well-sm);
		height: var(--well-sm);
		flex: none;
		overflow: hidden;
		border-radius: var(--radius-control);
		background: var(--card);
		box-shadow: var(--shadow-card);
	}

	.text {
		display: grid;
		min-width: 0;
	}

	.title,
	.meta {
		overflow: hidden;
		text-overflow: ellipsis;
		white-space: nowrap;
	}

	.meta {
		color: var(--ink-muted);
		font-size: var(--text-sm);
		line-height: var(--text-sm-lh);
		font-weight: var(--weight-body);
		font-variant-numeric: tabular-nums;
	}

	@media (hover: hover) {
		.pick:not(:disabled):hover {
			background: var(--card);
			box-shadow: var(--shadow-card);
		}
	}

	.pick:focus-visible {
		outline: var(--ring-width) solid var(--accent);
		outline-offset: calc(-1 * var(--ring-width));
	}
</style>
