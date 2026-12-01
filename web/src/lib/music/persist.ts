/**
 * What the player remembers across reloads, per device: the queue and position (per account,
 * restored paused) and the volume. Storage can be missing or throw (private mode, blocked site
 * data): nothing is remembered then, and nothing breaks.
 */
import type { Entry, Queue, Repeat } from '#lib/music/queue.ts';

type Storage = Pick<globalThis.Storage, 'getItem' | 'setItem' | 'removeItem'>;

export const VOLUME_KEY = 'squirrel-volume';
const QUEUE_PREFIX = 'squirrel-queue:';
/** Longer queues are saved cut around the playing entry. */
export const SAVED_MAX = 1000;

export interface SavedVolume {
	volume: number;
	muted: boolean;
}

export interface SavedQueue<T> {
	queue: Queue<T>;
	positionS: number;
}

export const DEFAULT_VOLUME: SavedVolume = { volume: 1, muted: false };

export function safeLocalStorage(): Storage | null {
	try {
		return typeof localStorage === 'undefined' ? null : localStorage;
	} catch {
		return null;
	}
}

function read(storage: Storage | null, key: string): unknown {
	try {
		const raw = storage?.getItem(key);
		return raw ? (JSON.parse(raw) as unknown) : null;
	} catch {
		return null;
	}
}

function write(storage: Storage | null, key: string, value: unknown): void {
	try {
		if (value === null) storage?.removeItem(key);
		else storage?.setItem(key, JSON.stringify(value));
	} catch {
		// Not remembered this time (quota, private mode).
	}
}

const isObject = (value: unknown): value is Record<string, unknown> => typeof value === 'object' && value !== null;
const clamp01 = (value: number) => Math.min(1, Math.max(0, value));

export function parseVolume(value: unknown): SavedVolume {
	if (!isObject(value)) return DEFAULT_VOLUME;
	const volume = typeof value.volume === 'number' && Number.isFinite(value.volume) ? clamp01(value.volume) : 1;
	return { volume, muted: value.muted === true };
}

export const readVolume = (storage: Storage | null = safeLocalStorage()): SavedVolume => parseVolume(read(storage, VOLUME_KEY));

export const saveVolume = (saved: SavedVolume, storage: Storage | null = safeLocalStorage()): void =>
	write(storage, VOLUME_KEY, saved);

const REPEATS: readonly Repeat[] = ['off', 'all', 'one'];

function parseEntries<T>(value: unknown, isTrack: (track: unknown) => track is T): Entry<T>[] | null {
	if (!Array.isArray(value)) return null;
	const entries = value.filter(
		(entry): entry is Entry<T> => isObject(entry) && typeof entry.key === 'string' && isTrack(entry.track)
	);
	return entries.length === value.length ? entries : null;
}

/** A saved queue, checked entry by entry; anything malformed restores nothing. */
export function parseQueue<T>(value: unknown, isTrack: (track: unknown) => track is T): SavedQueue<T> | null {
	if (!isObject(value)) return null;
	const items = parseEntries(value.items, isTrack);
	if (!items || items.length === 0) return null;
	const original = value.original === null ? null : parseEntries(value.original, isTrack);
	if (value.original !== null && original === null) return null;
	const index = typeof value.index === 'number' && Number.isInteger(value.index) ? value.index : 0;
	const repeat = REPEATS.find((r) => r === value.repeat) ?? 'off';
	const positionS = typeof value.positionS === 'number' && Number.isFinite(value.positionS) ? Math.max(0, value.positionS) : 0;
	return {
		queue: { items, original, index: Math.min(Math.max(index, 0), items.length - 1), repeat },
		positionS
	};
}

/** Keeps at most `SAVED_MAX` entries, from the playing one on (shuffle is dropped when cut). */
export function trimForSave<T>(saved: SavedQueue<T>): SavedQueue<T> {
	const { queue } = saved;
	if (queue.items.length <= SAVED_MAX) return saved;
	const start = Math.max(0, Math.min(queue.index, queue.items.length - SAVED_MAX));
	return { ...saved, queue: { ...queue, items: queue.items.slice(start, start + SAVED_MAX), original: null, index: queue.index - start } };
}

const queueKey = (account: string) => `${QUEUE_PREFIX}${account}`;

export function readQueue<T>(
	account: string,
	isTrack: (track: unknown) => track is T,
	storage: Storage | null = safeLocalStorage()
): SavedQueue<T> | null {
	return parseQueue(read(storage, queueKey(account)), isTrack);
}

/** Saves the queue (`null` forgets it). */
export function saveQueue<T>(account: string, saved: SavedQueue<T> | null, storage: Storage | null = safeLocalStorage()): void {
	if (saved === null || saved.queue.items.length === 0) {
		write(storage, queueKey(account), null);
		return;
	}
	const trimmed = trimForSave(saved);
	write(storage, queueKey(account), { ...trimmed.queue, positionS: trimmed.positionS });
}
