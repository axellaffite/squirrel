import { describe, expect, it } from 'vitest';
import {
	coverUrl,
	formatDuration,
	formatLength,
	formatTime,
	isAudioFile,
	pendingText,
	refusedNotice,
	searchQuery,
	splitAudio
} from '#lib/music/format.ts';

describe('audio files', () => {
	it('accepts audio MIME types and known extensions', () => {
		expect(isAudioFile({ name: 'a.bin', type: 'audio/mpeg' })).toBe(true);
		expect(isAudioFile({ name: 'Song.FLAC', type: '' })).toBe(true);
		expect(isAudioFile({ name: 'x.aiff', type: 'application/octet-stream' })).toBe(true);
		expect(isAudioFile({ name: 'notes.txt', type: 'text/plain' })).toBe(false);
		expect(isAudioFile({ name: 'mp3', type: '' })).toBe(false);
	});

	it('splits and words the refused ones', () => {
		const { audio, refused } = splitAudio([
			{ name: 'a.mp3', type: 'audio/mpeg' },
			{ name: 'b.jpg', type: 'image/jpeg' }
		]);
		expect(audio.map((f) => f.name)).toEqual(['a.mp3']);
		expect(refusedNotice(refused.map((f) => f.name))).toBe("b.jpg isn't audio, so it was not uploaded.");
		expect(refusedNotice(['a', 'b'])).toBe("2 files aren't audio, so they were not uploaded.");
		expect(refusedNotice([])).toBeNull();
	});
});

describe('times', () => {
	it('formats positions and durations', () => {
		expect(formatTime(0)).toBe('0:00');
		expect(formatTime(65.9)).toBe('1:05');
		expect(formatTime(3723)).toBe('1:02:03');
		expect(formatTime(Number.NaN)).toBe('0:00');
		expect(formatDuration(185_000)).toBe('3:05');
	});

	it('formats album lengths', () => {
		expect(formatLength(42 * 60_000)).toBe('42 min');
		expect(formatLength(65 * 60_000)).toBe('1 h 5 min');
		expect(formatLength(120 * 60_000)).toBe('2 h');
	});
});

describe('wording and urls', () => {
	it('words pending tracks', () => {
		expect(pendingText(1)).toBe('1 track being added');
		expect(pendingText(3)).toBe('3 tracks being added');
	});

	it('builds cover URLs only when there is a cover', () => {
		expect(coverUrl('abc')).toBe('/api/files/abc/thumbnail?size=thumb');
		expect(coverUrl('abc', 'preview')).toBe('/api/files/abc/thumbnail?size=preview');
		expect(coverUrl(null)).toBeNull();
	});

	it('waits for two characters before searching', () => {
		expect(searchQuery(' a ')).toBeNull();
		expect(searchQuery('  ha   zel ')).toBe('ha zel');
	});
});
