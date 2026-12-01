import { describe, expect, it } from 'vitest';
import { PLAYLIST_NAME_MAX, playlistNameProblem } from '#lib/music/names.ts';

describe('playlistNameProblem', () => {
	it('needs 1 to 100 characters once trimmed', () => {
		expect(playlistNameProblem('   ')).toBe('Enter a name.');
		expect(playlistNameProblem(' Road trip ')).toBeNull();
		expect(playlistNameProblem('x'.repeat(PLAYLIST_NAME_MAX))).toBeNull();
		expect(playlistNameProblem('x'.repeat(PLAYLIST_NAME_MAX + 1))).toMatch(/at most/);
	});
});
