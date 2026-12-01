/**
 * The play queue, as plain immutable data (no I/O, no audio): what plays now, what comes next,
 * shuffle and repeat. The player (`player.svelte.ts`) owns one and replaces it on every change.
 */

export type Repeat = 'off' | 'all' | 'one';

/** One place in the queue: the same track may be queued twice, each entry has its own key. */
export interface Entry<T> {
	key: string;
	track: T;
}

export interface Queue<T> {
	/** In play order (shuffled when `original` is set). */
	items: readonly Entry<T>[];
	/** The order before shuffling; `null` when shuffle is off. */
	original: readonly Entry<T>[] | null;
	/** The playing entry; -1 when the queue is empty. */
	index: number;
	repeat: Repeat;
}

/** A number in [0, 1), like `Math.random`; tests pass a fixed sequence. */
export type Random = () => number;

/** Past this many seconds into a track, "previous" restarts it instead. */
export const RESTART_AFTER_S = 3;
/** A play counts after this many seconds, or half the track if shorter. */
export const PLAY_REPORT_S = 30;

let counter = 0;

/** A key unique within this page (entries restored from storage keep theirs). */
export function newKey(): string {
	counter += 1;
	return `q${Date.now().toString(36)}-${counter}`;
}

export const entriesOf = <T>(tracks: readonly T[], key: () => string = newKey): Entry<T>[] =>
	tracks.map((track) => ({ key: key(), track }));

export function emptyQueue<T>(repeat: Repeat = 'off'): Queue<T> {
	return { items: [], original: null, index: -1, repeat };
}

/** Fisher–Yates over a copy. */
export function shuffled<T>(list: readonly T[], random: Random = Math.random): T[] {
	const out = [...list];
	for (let i = out.length - 1; i > 0; i -= 1) {
		const j = Math.floor(random() * (i + 1));
		[out[i], out[j]] = [out[j], out[i]];
	}
	return out;
}

/** A new queue of `entries` starting at `start`; with shuffle, that entry plays first. */
export function startQueue<T>(
	entries: readonly Entry<T>[],
	start: number,
	options: { shuffle: boolean; repeat: Repeat; random?: Random }
): Queue<T> {
	if (entries.length === 0) return emptyQueue(options.repeat);
	const index = Math.min(Math.max(start, 0), entries.length - 1);
	const base: Queue<T> = { items: [...entries], original: null, index, repeat: options.repeat };
	return options.shuffle ? setShuffle(base, true, options.random) : base;
}

export const current = <T>(queue: Queue<T>): Entry<T> | null => queue.items[queue.index] ?? null;

export const isShuffled = <T>(queue: Queue<T>): boolean => queue.original !== null;

/** Turns shuffle on (the playing entry first, the rest shuffled) or off (back to the original order). */
export function setShuffle<T>(queue: Queue<T>, on: boolean, random: Random = Math.random): Queue<T> {
	if (on === isShuffled(queue)) return queue;
	const playing = current(queue);
	if (on) {
		if (!playing) return { ...queue, original: [...queue.items] };
		const rest = queue.items.filter((entry) => entry.key !== playing.key);
		return { ...queue, original: [...queue.items], items: [playing, ...shuffled(rest, random)], index: 0 };
	}
	const items = queue.original ?? queue.items;
	const index = playing ? items.findIndex((entry) => entry.key === playing.key) : -1;
	return { ...queue, items: [...items], original: null, index: index >= 0 ? index : Math.min(queue.index, items.length - 1) };
}

export const setRepeat = <T>(queue: Queue<T>, repeat: Repeat): Queue<T> => ({ ...queue, repeat });

/** off → all → one → off. */
export const nextRepeat = (repeat: Repeat): Repeat => (repeat === 'off' ? 'all' : repeat === 'all' ? 'one' : 'off');

function insertAfter<T>(list: readonly Entry<T>[], afterKey: string | null, added: readonly Entry<T>[]): Entry<T>[] {
	const at = afterKey === null ? -1 : list.findIndex((entry) => entry.key === afterKey);
	return [...list.slice(0, at + 1), ...added, ...list.slice(at + 1)];
}

/** Queues `added` right after the playing entry (in the original order too). */
export function playNext<T>(queue: Queue<T>, added: readonly Entry<T>[]): Queue<T> {
	if (added.length === 0) return queue;
	if (queue.items.length === 0) return { ...queue, items: [...added], original: queue.original ? [...added] : null, index: 0 };
	const playingKey = current(queue)?.key ?? null;
	return {
		...queue,
		items: insertAfter(queue.items, playingKey, added),
		original: queue.original ? insertAfter(queue.original, playingKey, added) : null
	};
}

/** Queues `added` at the end. */
export function addToQueue<T>(queue: Queue<T>, added: readonly Entry<T>[]): Queue<T> {
	if (added.length === 0) return queue;
	return {
		...queue,
		items: [...queue.items, ...added],
		original: queue.original ? [...queue.original, ...added] : null,
		index: queue.index < 0 ? 0 : queue.index
	};
}

/**
 * Removes one entry. Removing the playing one makes the entry after it current (or the one
 * before, at the end); the caller then loads it.
 */
export function removeEntry<T>(queue: Queue<T>, key: string): Queue<T> {
	const at = queue.items.findIndex((entry) => entry.key === key);
	if (at < 0) return queue;
	const items = queue.items.filter((entry) => entry.key !== key);
	const original = queue.original ? queue.original.filter((entry) => entry.key !== key) : null;
	if (items.length === 0) return { ...queue, items, original, index: -1 };
	const index = at < queue.index ? queue.index - 1 : Math.min(queue.index, items.length - 1);
	return { ...queue, items, original, index };
}

export const jumpTo = <T>(queue: Queue<T>, index: number): Queue<T> =>
	index >= 0 && index < queue.items.length ? { ...queue, index } : queue;

/** What happens on "next" or at the end of a track. */
export type Step<T> =
	| { kind: 'play'; queue: Queue<T> }
	/** Repeat one: the same entry from the start. */
	| { kind: 'restart'; queue: Queue<T> }
	/** Nothing follows (repeat off at the end). */
	| { kind: 'end'; queue: Queue<T> };

/**
 * The step after the playing entry. `auto` (the track ended by itself) honours "repeat one";
 * a person pressing Next always moves on.
 */
export function next<T>(queue: Queue<T>, auto: boolean): Step<T> {
	if (queue.items.length === 0) return { kind: 'end', queue };
	if (auto && queue.repeat === 'one') return { kind: 'restart', queue };
	if (queue.index < queue.items.length - 1) return { kind: 'play', queue: { ...queue, index: queue.index + 1 } };
	if (queue.repeat === 'off') return { kind: 'end', queue };
	return { kind: 'play', queue: { ...queue, index: 0 } };
}

/** "Previous": restarts the track past 3 s (or at the very start), else goes back one. */
export function previous<T>(queue: Queue<T>, positionS: number): Step<T> {
	if (queue.items.length === 0) return { kind: 'end', queue };
	if (positionS > RESTART_AFTER_S) return { kind: 'restart', queue };
	if (queue.index > 0) return { kind: 'play', queue: { ...queue, index: queue.index - 1 } };
	if (queue.repeat === 'all' && queue.items.length > 1) {
		return { kind: 'play', queue: { ...queue, index: queue.items.length - 1 } };
	}
	return { kind: 'restart', queue };
}

/** The entries after the playing one, in play order. */
export const upNext = <T>(queue: Queue<T>): readonly Entry<T>[] => queue.items.slice(queue.index + 1);

/** Seconds of listening after which a play is reported: 30 s, or half the track when shorter. */
export function playThreshold(durationS: number): number {
	if (!Number.isFinite(durationS) || durationS <= 0) return PLAY_REPORT_S;
	return Math.min(PLAY_REPORT_S, durationS / 2);
}

export const shouldReport = (listenedS: number, durationS: number): boolean => listenedS >= playThreshold(durationS);
