<script lang="ts" module>
	import type { IconName } from '#lib/components/icons/paths.ts';

	export interface SheetAction {
		label: string;
		icon: IconName;
		run: () => void;
		danger?: boolean;
	}
</script>

<script lang="ts">
	import Icon from '#lib/components/icons/Icon.svelte';
	import Dialog from '#lib/components/ui/Dialog.svelte';

	interface Props {
		/** The subject, as the sheet's title and in each action's name ("Play next Winter Storage"). */
		title: string;
		actions: readonly SheetAction[];
		/** Runs once the sheet closed, however it closed. */
		onClose: () => void;
	}

	let { title, actions, onClose }: Props = $props();

	let dialog: Dialog | undefined = $state();
	let open = $state(true);
	/** The chosen action runs after the sheet closed, so focus and the next dialog start clean. */
	let chosen: (() => void) | null = null;

	function choose(run: () => void) {
		chosen = run;
		dialog?.close();
	}

	function closed() {
		onClose();
		chosen?.();
	}
</script>

<!-- The same actions sheet as the file rows (NodeActions): a tint well of white-hover rows. -->
<Dialog bind:this={dialog} bind:open {title} onclose={closed}>
	<ul class="actions">
		{#each actions as action (action.label)}
			<li>
				<button
					type="button"
					class="action"
					class:danger={action.danger}
					aria-label={`${action.label} ${title}`}
					onclick={() => choose(action.run)}
				>
					<span class="well"><Icon name={action.icon} /></span>{action.label}
				</button>
			</li>
		{/each}
	</ul>
</Dialog>

<style>
	.actions {
		display: grid;
		gap: var(--space-1);
		margin: 0;
		padding: var(--space-2);
		list-style: none;
		border-radius: var(--radius-well);
		background: var(--tint);
	}

	.action {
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
		font-size: var(--text-md);
		font-weight: var(--weight-label);
		text-align: left;
		cursor: pointer;
		transition:
			background-color var(--dur-fast) var(--ease),
			box-shadow var(--dur) var(--ease),
			transform var(--dur-fast) var(--ease);
	}

	.danger {
		color: var(--danger);
	}

	.well {
		display: grid;
		place-items: center;
		width: var(--well-sm);
		height: var(--well-sm);
		flex: none;
		border-radius: var(--radius-control);
		background: var(--card);
		box-shadow: var(--shadow-card);
	}

	@media (hover: hover) {
		.action:hover {
			background: var(--card);
			box-shadow: var(--shadow-card);
		}
	}

	.action:focus-visible {
		outline: var(--ring-width) solid var(--accent);
		outline-offset: calc(-1 * var(--ring-width));
	}

	.action:active {
		transform: translateY(var(--press));
	}
</style>
