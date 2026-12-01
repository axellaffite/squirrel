<script lang="ts">
	import { page } from '$app/state';
	import { onMount, type Snippet } from 'svelte';
	import DropZone from '#lib/components/files/DropZone.svelte';
	import Icon from '#lib/components/icons/Icon.svelte';
	import MusicTabs from '#lib/components/music/MusicTabs.svelte';
	import Page from '#lib/components/shell/Page.svelte';
	import Alert from '#lib/components/ui/Alert.svelte';
	import Button from '#lib/components/ui/Button.svelte';
	import { pendingText } from '#lib/music/format.ts';
	import { library } from '#lib/music/library.svelte.ts';

	interface Props {
		title: string;
		/** Detail pages: a back button to their list. */
		back?: { href: string; label: string };
		description?: Snippet;
		/** Page actions shown before Upload. */
		tools?: Snippet;
		/** Lists show the section tabs; detail pages do not. */
		tabs?: boolean;
		children: Snippet;
	}

	let { title, back, description, tools, tabs = true, children }: Props = $props();

	const ACCEPT = 'audio/*,.mp3,.flac,.m4a,.aac,.ogg,.oga,.opus,.wav,.aif,.aiff';
	let input: HTMLInputElement | undefined = $state();

	function picked() {
		const files = Array.from(input?.files ?? []);
		if (input) input.value = '';
		if (files.length > 0) void library.upload(files);
	}

	onMount(() => {
		const stop = library.watch();
		void library.refresh().then(() => library.resumePolling());
		return () => {
			stop();
			library.dismissNotice();
		};
	});
</script>

<DropZone enabled onFiles={(files) => void library.upload(files)}>
	<Page {title} {back} {description}>
		{#snippet actions()}
			{#if tools}{@render tools()}{/if}
			<Button onclick={() => input?.click()}><Icon name="upload" />Upload</Button>
			<input bind:this={input} class="visually-hidden" type="file" multiple accept={ACCEPT} tabindex="-1" aria-hidden="true" onchange={picked} />
		{/snippet}

		{#if tabs}<MusicTabs path={page.url.pathname} />{/if}

		<div class="live" aria-live="polite">
			{#if library.pending > 0}
				<Alert tone="info" role="note"><span class="tabular">{pendingText(library.pending)}</span>…</Alert>
			{/if}
			{#if library.notice}<Alert tone="info" role="note">{library.notice}</Alert>{/if}
		</div>

		{@render children()}
	</Page>
</DropZone>

<style>
	.live {
		display: contents;
	}
</style>
