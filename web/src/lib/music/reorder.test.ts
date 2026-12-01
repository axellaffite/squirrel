import { describe, expect, it } from 'vitest';
import { moveItem } from '#lib/music/reorder.ts';

describe('moveItem', () => {
	const list = ['a', 'b', 'c', 'd'];

	it('moves down, after the item it passes', () => {
		expect(moveItem(list, 0, 2)).toEqual({ list: ['b', 'c', 'a', 'd'], after: 'c' });
	});

	it('moves up, and to the top with no item before', () => {
		expect(moveItem(list, 2, 1)).toEqual({ list: ['a', 'c', 'b', 'd'], after: 'a' });
		expect(moveItem(list, 3, 0)).toEqual({ list: ['d', 'a', 'b', 'c'], after: null });
	});

	it('ignores moves that change nothing or leave the list', () => {
		expect(moveItem(list, 1, 1)).toBeNull();
		expect(moveItem(list, 0, -1)).toBeNull();
		expect(moveItem(list, 3, 4)).toBeNull();
	});
});
