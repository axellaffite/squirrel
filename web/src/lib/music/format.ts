/** Wording, URLs and file checks for the Music section (no I/O). */

export type CoverSize = 'thumb' | 'preview';

/** Extensions accepted when the browser gives no audio MIME type (or a generic one). */
const AUDIO_EXTENSIONS = new Set(['mp3', 'flac', 'm4a', 'aac', 'ogg', 'oga', 'opus', 'wav', 'aif', 'aiff']);

/** Whether a picked or dropped file looks like audio (the server has the last word). */
export function isAudioFile(file: { name: string; type: string }): boolean {
	if (file.type.startsWith('audio/')) return true;
	const dot = file.name.lastIndexOf('.');
	return dot > 0 && AUDIO_EXTENSIONS.has(file.name.slice(dot + 1).toLowerCase());
}

/** Splits picked files into audio to upload and the rest, refused. */
export function splitAudio<T extends { name: string; type: string }>(files: readonly T[]): { audio: T[]; refused: T[] } {
	return { audio: files.filter(isAudioFile), refused: files.filter((file) => !isAudioFile(file)) };
}

/** "notes.txt isn't audio." / "3 files aren't audio." */
export function refusedNotice(names: readonly string[]): string | null {
	if (names.length === 0) return null;
	const what = names.length === 1 ? `${names[0]} isn't` : `${names.length} files aren't`;
	return `${what} audio, so ${names.length === 1 ? 'it was' : 'they were'} not uploaded.`;
}

/** "1:05", "12:30", "1:02:03" (tabular in the UI). */
export function formatTime(seconds: number): string {
	const total = Number.isFinite(seconds) && seconds > 0 ? Math.floor(seconds) : 0;
	const h = Math.floor(total / 3600);
	const m = Math.floor((total % 3600) / 60);
	const s = String(total % 60).padStart(2, '0');
	return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${s}` : `${m}:${s}`;
}

export const formatDuration = (ms: number): string => formatTime(ms / 1000);

/** "42 min", "1 h 5 min" for an album or a playlist. */
export function formatLength(ms: number): string {
	const minutes = Math.round(ms / 60_000);
	if (minutes < 60) return `${minutes} min`;
	const h = Math.floor(minutes / 60);
	const m = minutes % 60;
	return m === 0 ? `${h} h` : `${h} h ${m} min`;
}

export const plural = (count: number, one: string, many = `${one}s`): string => `${count} ${count === 1 ? one : many}`;

/** "3 tracks being added". */
export const pendingText = (pending: number): string => `${plural(pending, 'track')} being added`;

/** A track's (or album's, through `cover_id`) cover; `null` when there is none. */
export function coverUrl(id: string | null | undefined, size: CoverSize = 'thumb'): string | null {
	return id ? `/api/files/${encodeURIComponent(id)}/thumbnail?size=${size}` : null;
}

export const streamUrl = (id: string): string => `/api/files/${encodeURIComponent(id)}/content`;

export const albumHref = (id: string): string => `/music/albums/${id}`;
export const artistHref = (id: string): string => `/music/artists/${id}`;
export const playlistHref = (id: string): string => `/music/playlists/${id}`;

/** Search starts at this many characters (the server's prefix search). */
export const SEARCH_MIN = 2;
export const SEARCH_DEBOUNCE_MS = 250;

/** The query to send, or `null` while it is too short. */
export function searchQuery(raw: string): string | null {
	const q = raw.trim().replace(/\s+/g, ' ');
	return [...q].length >= SEARCH_MIN ? q : null;
}
