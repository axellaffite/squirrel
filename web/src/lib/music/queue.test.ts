import { describe, expect, it } from 'vitest';
import {
	addToQueue,
	current,
	emptyQueue,
	entriesOf,
	next,
	nextRepeat,
	playNext,
	playThreshold,
	previous,
	removeEntry,
	setShuffle,
	shouldReport,
	startQueue,
	upNext,
	type Queue
} from '#lib/music/queue.ts';

let n = 0;
const key = () => `k${(n += 1)}`;
const entries = (...tracks: string[]) => entriesOf(tracks, key);
const tracks = (queue: Queue<string>) => queue.items.map((entry) => entry.track);
const now = (queue: Queue<string>) => current(queue)?.track ?? null;
/** A repeating sequence standing in for `Math.random`. */
const sequence = (...values: number[]) => {
	let i = 0;
	return () => values[i++ % values.length];
};

describe('startQueue', () => {
	it('starts at the chosen entry', () => {
		const queue = startQueue(entries('a', 'b', 'c'), 1, { shuffle: false, repeat: 'off' });
		expect(now(queue)).toBe('b');
		expect(tracks(queue)).toEqual(['a', 'b', 'c']);
	});

	it('with shuffle, plays the chosen entry first and shuffles the rest', () => {
		const queue = startQueue(entries('a', 'b', 'c', 'd'), 2, { shuffle: true, repeat: 'off', random: sequence(0) });
		expect(queue.index).toBe(0);
		expect(now(queue)).toBe('c');
		expect([...tracks(queue)].sort()).toEqual(['a', 'b', 'c', 'd']);
	});

	it('is empty without entries', () => {
		expect(startQueue([], 0, { shuffle: true, repeat: 'all' }).index).toBe(-1);
	});
});

describe('shuffle', () => {
	it('keeps the current track first and goes back to the original order when turned off', () => {
		const start = startQueue(entries('a', 'b', 'c', 'd'), 2, { shuffle: false, repeat: 'off' });
		const on = setShuffle(start, true, sequence(0.9, 0.1, 0.5));
		expect(now(on)).toBe('c');
		expect(on.index).toBe(0);
		const off = setShuffle(on, false);
		expect(tracks(off)).toEqual(['a', 'b', 'c', 'd']);
		expect(now(off)).toBe('c');
		expect(off.original).toBeNull();
	});

	it('is a no-op when already in the asked state', () => {
		const start = startQueue(entries('a'), 0, { shuffle: false, repeat: 'off' });
		expect(setShuffle(start, false)).toBe(start);
	});
});

describe('play next and add to queue', () => {
	it('inserts after the playing entry', () => {
		const queue = playNext(startQueue(entries('a', 'b', 'c'), 0, { shuffle: false, repeat: 'off' }), entries('x', 'y'));
		expect(tracks(queue)).toEqual(['a', 'x', 'y', 'b', 'c']);
		expect(now(queue)).toBe('a');
	});

	it('adds at the end, also to the original order when shuffled', () => {
		const shuffledQueue = startQueue(entries('a', 'b'), 0, { shuffle: true, repeat: 'off', random: sequence(0) });
		const queue = addToQueue(shuffledQueue, entries('z'));
		expect(tracks(queue).at(-1)).toBe('z');
		expect(queue.original?.map((entry) => entry.track)).toEqual(['a', 'b', 'z']);
		expect(tracks(setShuffle(playNext(queue, entries('n')), false))).toEqual(['a', 'n', 'b', 'z']);
	});

	it('starts an empty queue', () => {
		expect(now(addToQueue(emptyQueue<string>(), entries('a')))).toBe('a');
		expect(now(playNext(emptyQueue<string>(), entries('a')))).toBe('a');
	});

	it('allows the same track twice', () => {
		const queue = addToQueue(startQueue(entries('a'), 0, { shuffle: false, repeat: 'off' }), entries('a'));
		expect(tracks(queue)).toEqual(['a', 'a']);
		expect(new Set(queue.items.map((entry) => entry.key)).size).toBe(2);
	});
});

describe('next', () => {
	const at = (index: number, repeat: 'off' | 'all' | 'one') => startQueue(entries('a', 'b', 'c'), index, { shuffle: false, repeat });

	it('moves on, and ends at the last track with repeat off', () => {
		const step = next(at(0, 'off'), true);
		expect(step.kind).toBe('play');
		expect(now(step.queue)).toBe('b');
		expect(next(at(2, 'off'), true).kind).toBe('end');
	});

	it('wraps with repeat all', () => {
		const step = next(at(2, 'all'), true);
		expect(step.kind).toBe('play');
		expect(now(step.queue)).toBe('a');
	});

	it('restarts with repeat one when the track ended, but Next still moves on', () => {
		expect(next(at(1, 'one'), true).kind).toBe('restart');
		expect(now(next(at(1, 'one'), false).queue)).toBe('c');
	});

	it('cycles the repeat modes', () => {
		expect([nextRepeat('off'), nextRepeat('all'), nextRepeat('one')]).toEqual(['all', 'one', 'off']);
	});
});

describe('previous', () => {
	const at = (index: number, repeat: 'off' | 'all' = 'off') => startQueue(entries('a', 'b', 'c'), index, { shuffle: false, repeat });

	it('restarts the track past 3 seconds', () => {
		expect(previous(at(1), 3.5).kind).toBe('restart');
	});

	it('goes back one within the first 3 seconds', () => {
		const step = previous(at(1), 2);
		expect(step.kind).toBe('play');
		expect(now(step.queue)).toBe('a');
	});

	it('restarts the first track, or wraps to the last with repeat all', () => {
		expect(previous(at(0), 0).kind).toBe('restart');
		expect(now(previous(at(0, 'all'), 0).queue)).toBe('c');
	});
});

describe('removeEntry', () => {
	const start = () => startQueue(entries('a', 'b', 'c'), 1, { shuffle: false, repeat: 'off' });

	it('keeps the playing entry when removing another', () => {
		const queue = start();
		const removed = removeEntry(queue, queue.items[0].key);
		expect(tracks(removed)).toEqual(['b', 'c']);
		expect(now(removed)).toBe('b');
	});

	it('makes the next entry current when removing the playing one', () => {
		const queue = start();
		expect(now(removeEntry(queue, queue.items[1].key))).toBe('c');
		const last = startQueue(entries('a', 'b'), 1, { shuffle: false, repeat: 'off' });
		expect(now(removeEntry(last, last.items[1].key))).toBe('a');
	});

	it('empties the queue', () => {
		const one = startQueue(entries('a'), 0, { shuffle: false, repeat: 'off' });
		expect(removeEntry(one, one.items[0].key).index).toBe(-1);
	});

	it('lists what comes next', () => {
		expect(upNext(start()).map((entry) => entry.track)).toEqual(['c']);
	});
});

describe('play reports', () => {
	it('counts after 30 s, or half of a short track', () => {
		expect(playThreshold(240)).toBe(30);
		expect(playThreshold(40)).toBe(20);
		expect(playThreshold(Number.NaN)).toBe(30);
		expect(shouldReport(29, 240)).toBe(false);
		expect(shouldReport(30, 240)).toBe(true);
		expect(shouldReport(20, 40)).toBe(true);
	});
});
