import { describe, expect, it } from 'vitest';
import { parseQueue, parseVolume, readQueue, readVolume, SAVED_MAX, saveQueue, saveVolume, trimForSave } from '#lib/music/persist.ts';
import { entriesOf, startQueue } from '#lib/music/queue.ts';

function memory() {
	const map = new Map<string, string>();
	return {
		getItem: (key: string) => map.get(key) ?? null,
		setItem: (key: string, value: string) => void map.set(key, value),
		removeItem: (key: string) => void map.delete(key),
		map
	};
}

const isTrack = (value: unknown): value is string => typeof value === 'string';

describe('volume', () => {
	it('round-trips and clamps', () => {
		const storage = memory();
		saveVolume({ volume: 0.4, muted: true }, storage);
		expect(readVolume(storage)).toEqual({ volume: 0.4, muted: true });
		expect(parseVolume({ volume: 7 })).toEqual({ volume: 1, muted: false });
		expect(parseVolume('nope')).toEqual({ volume: 1, muted: false });
	});

	it('survives storage that throws', () => {
		const broken = {
			getItem: () => {
				throw new Error('blocked');
			},
			setItem: () => {
				throw new Error('blocked');
			},
			removeItem: () => undefined
		};
		expect(readVolume(broken)).toEqual({ volume: 1, muted: false });
		expect(() => saveVolume({ volume: 1, muted: false }, broken)).not.toThrow();
	});
});

describe('queue', () => {
	it('round-trips per account', () => {
		const storage = memory();
		const queue = startQueue(entriesOf(['a', 'b']), 1, { shuffle: false, repeat: 'all' });
		saveQueue('alice', { queue, positionS: 42 }, storage);
		expect(readQueue('alice', isTrack, storage)).toEqual({ queue, positionS: 42 });
		expect(readQueue('bob', isTrack, storage)).toBeNull();
		saveQueue('alice', null, storage);
		expect(readQueue('alice', isTrack, storage)).toBeNull();
	});

	it('restores nothing from malformed data', () => {
		expect(parseQueue({ items: [{ key: 'k', track: 3 }] }, isTrack)).toBeNull();
		expect(parseQueue({ items: [] }, isTrack)).toBeNull();
		expect(parseQueue(null, isTrack)).toBeNull();
		const fixed = parseQueue({ items: [{ key: 'k', track: 'a' }], original: null, index: 9, repeat: 'x', positionS: -1 }, isTrack);
		expect(fixed?.queue.index).toBe(0);
		expect(fixed?.queue.repeat).toBe('off');
		expect(fixed?.positionS).toBe(0);
	});

	it('trims long queues around the playing entry', () => {
		const tracks = Array.from({ length: SAVED_MAX + 10 }, (_, i) => `t${i}`);
		const queue = startQueue(entriesOf(tracks), SAVED_MAX + 5, { shuffle: false, repeat: 'off' });
		const trimmed = trimForSave({ queue, positionS: 0 }).queue;
		expect(trimmed.items).toHaveLength(SAVED_MAX);
		expect(trimmed.items[trimmed.index].track).toBe(`t${SAVED_MAX + 5}`);
	});
});
