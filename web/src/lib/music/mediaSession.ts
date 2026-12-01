/** The Media Session API: media keys, headset buttons, the lock screen and its artwork. */
import type { Track } from '#lib/music/api.ts';
import { coverUrl } from '#lib/music/format.ts';

/** Seconds a seek key moves (MASTER › Player bar). */
export const SEEK_STEP_S = 5;

/** What the session's buttons drive. */
export interface MediaTarget {
	play: () => void;
	pause: () => void;
	previous: () => void;
	next: () => void;
	seek: (seconds: number) => void;
	seekBy: (delta: number) => void;
}

export function mediaSession(): MediaSession | null {
	return typeof navigator !== 'undefined' && 'mediaSession' in navigator ? navigator.mediaSession : null;
}

export function updateMetadata(track: Track): void {
	const session = mediaSession();
	if (!session || typeof MediaMetadata === 'undefined') return;
	const cover = track.has_cover ? coverUrl(track.id, 'preview') : null;
	session.metadata = new MediaMetadata({
		title: track.title,
		artist: track.artist,
		album: track.album,
		artwork: cover ? [{ src: new URL(cover, location.origin).href }] : []
	});
}

export function clearMetadata(): void {
	const session = mediaSession();
	if (session) session.metadata = null;
}

/** Media keys, headset buttons and the lock screen drive the same player. */
export function installMediaSession(target: MediaTarget): void {
	const session = mediaSession();
	if (!session) return;
	const handlers: [MediaSessionAction, MediaSessionActionHandler][] = [
		['play', () => target.play()],
		['pause', () => target.pause()],
		['previoustrack', () => target.previous()],
		['nexttrack', () => target.next()],
		['seekbackward', (details) => target.seekBy(-(details.seekOffset ?? SEEK_STEP_S))],
		['seekforward', (details) => target.seekBy(details.seekOffset ?? SEEK_STEP_S)],
		['seekto', (details) => target.seek(details.seekTime ?? 0)]
	];
	for (const [action, handler] of handlers) {
		try {
			session.setActionHandler(action, handler);
		} catch {
			// The browser does not support this action.
		}
	}
}
