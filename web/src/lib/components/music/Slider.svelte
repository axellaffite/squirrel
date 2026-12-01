<script lang="ts">
	interface Props {
		/** Accessible name, with its subject ("Seek Winter Storage", "Volume"). */
		label: string;
		value: number;
		max: number;
		/** Arrow keys move by this much; Page Up / Down by `bigStep`. */
		step: number;
		bigStep?: number;
		/** Spoken value ("1:05 of 3:20", "40 %"). */
		valueText: string;
		disabled?: boolean;
		onchange: (value: number) => void;
	}

	let { label, value, max, step, bigStep = step * 6, valueText, disabled = false, onchange }: Props = $props();

	let track: HTMLDivElement | undefined = $state();
	let dragging = $state(false);
	let dragValue = $state(0);

	const shown = $derived(dragging ? dragValue : value);
	const fraction = $derived(max > 0 ? Math.min(1, Math.max(0, shown / max)) : 0);

	function valueAt(clientX: number): number {
		const rect = track?.getBoundingClientRect();
		if (!rect || rect.width === 0) return 0;
		return Math.min(1, Math.max(0, (clientX - rect.left) / rect.width)) * max;
	}

	function down(event: PointerEvent) {
		if (disabled || max <= 0 || event.button !== 0) return;
		track?.setPointerCapture(event.pointerId);
		dragging = true;
		dragValue = valueAt(event.clientX);
	}

	function move(event: PointerEvent) {
		if (dragging) dragValue = valueAt(event.clientX);
	}

	function up(event: PointerEvent) {
		if (!dragging) return;
		dragging = false;
		track?.releasePointerCapture(event.pointerId);
		onchange(valueAt(event.clientX));
	}

	function keydown(event: KeyboardEvent) {
		if (disabled) return;
		const next =
			event.key === 'ArrowRight' || event.key === 'ArrowUp' ? value + step
			: event.key === 'ArrowLeft' || event.key === 'ArrowDown' ? value - step
			: event.key === 'PageUp' ? value + bigStep
			: event.key === 'PageDown' ? value - bigStep
			: event.key === 'Home' ? 0
			: event.key === 'End' ? max
			: null;
		if (next === null) return;
		event.preventDefault();
		onchange(Math.min(max, Math.max(0, next)));
	}
</script>

<!-- MASTER › seek bar: a 4 px track pill, accent fill, a 12 px white knob on hover and focus. -->
<div
	bind:this={track}
	class="slider"
	class:dragging
	role="slider"
	tabindex={disabled ? -1 : 0}
	aria-label={label}
	aria-valuemin={0}
	aria-valuemax={Math.round(max)}
	aria-valuenow={Math.round(shown)}
	aria-valuetext={valueText}
	aria-disabled={disabled || undefined}
	style:--fraction={fraction}
	onpointerdown={down}
	onpointermove={move}
	onpointerup={up}
	onpointercancel={() => (dragging = false)}
	onkeydown={keydown}
>
	<span class="rail"><span class="fill"></span></span>
	<span class="knob"></span>
</div>

<style>
	.slider {
		position: relative;
		display: flex;
		align-items: center;
		width: 100%;
		min-width: 0;
		/* 44 px hit area around the 4 px track. */
		height: var(--tap);
		border-radius: var(--radius-full);
		cursor: pointer;
		touch-action: none;
	}

	.slider[aria-disabled='true'] {
		opacity: var(--disabled-opacity);
		cursor: not-allowed;
	}

	.rail {
		position: relative;
		width: 100%;
		height: var(--seek-h);
		overflow: hidden;
		border-radius: var(--radius-full);
		background: var(--track);
	}

	/* The fill is clipped (not resized): MASTER animates no width. */
	.fill {
		position: absolute;
		inset: 0;
		background: var(--accent);
		clip-path: inset(0 calc((1 - var(--fraction)) * 100%) 0 0);
	}

	.knob {
		position: absolute;
		top: 50%;
		left: calc(var(--fraction) * 100%);
		width: var(--seek-knob);
		height: var(--seek-knob);
		margin: calc(var(--seek-knob) / -2) 0 0 calc(var(--seek-knob) / -2);
		border-radius: var(--radius-full);
		background: var(--card);
		box-shadow: var(--shadow-knob);
		opacity: 0;
		transition: opacity var(--dur-fast) var(--ease);
		pointer-events: none;
	}

	.slider:focus-visible {
		outline: none;
	}

	.slider:focus-visible .knob,
	.dragging .knob {
		opacity: 1;
	}

	.slider:focus-visible .rail {
		outline: var(--ring-width) solid var(--accent);
		outline-offset: var(--ring-offset);
	}

	@media (hover: hover) {
		.slider:hover .knob {
			opacity: 1;
		}
	}

	@media (forced-colors: active) {
		.fill {
			background: Highlight;
		}

		.knob {
			border: 1px solid CanvasText;
		}
	}
</style>
