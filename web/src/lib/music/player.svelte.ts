/**
 * The app-wide music player: one `HTMLAudioElement`, the queue, shuffle, repeat, position and
 * volume. Queue rules live in `queue.ts` (pure, tested); this file wires them to the audio
 * element, the Media Session (media keys, lock screen), play reports and local storage.
 */
import { recordPlays, type Play, type Track } from '#lib/music/api.ts';
import { streamUrl } from '#lib/music/format.ts';
import { clearMetadata, installMediaSession, mediaSession, updateMetadata } from '#lib/music/mediaSession.ts';
import { readQueue, readVolume, saveQueue, saveVolume } from '#lib/music/persist.ts';
import * as Q from '#lib/music/queue.ts';

export { SEEK_STEP_S } from '#lib/music/mediaSession.ts';
/** Listening gaps longer than this between two time updates are seeks, not listening. */
const MAX_TICK_S = 1.5;
const SAVE_EVERY_MS = 10_000;
const SAVE_DEBOUNCE_MS = 300;
/** Plays kept while the server cannot be reached (the API takes 500 at once). */
const PENDING_PLAYS_MAX = 500;

const isObject = (value: unknown): value is Record<string, unknown> => typeof value === 'object' && value !== null;

/** Enough of a `Track` to play and show it again after a reload. */
export function isTrack(value: unknown): value is Track {
	return (
		isObject(value) &&
		['id', 'title', 'artist', 'artist_id', 'album', 'album_id'].every((key) => typeof value[key] === 'string') &&
		typeof value.duration_ms === 'number' &&
		typeof value.has_cover === 'boolean' &&
		typeof value.mine === 'boolean'
	);
}

class Player {
	queue: Q.Queue<Track> = $state(Q.emptyQueue());
	playing = $state(false);
	/** Seconds into the current track. */
	position = $state(0);
	/** Seconds; 0 until known (the track's tagged duration is used meanwhile). */
	duration = $state(0);
	volume = $state(1);
	muted = $state(false);
	/** A quiet message after a track failed to play. */
	error: string | null = $state(null);

	#audio: HTMLAudioElement | null = null;
	#account: string | null = null;
	#autoplay = false;
	#startAt = 0;
	#listened = 0;
	#lastTime = 0;
	#reported = false;
	#failures = 0;
	#pendingPlays: Play[] = [];
	#lastSave = 0;
	#saveTimer: ReturnType<typeof setTimeout> | null = null;

	get current(): Q.Entry<Track> | null {
		return Q.current(this.queue);
	}

	get track(): Track | null {
		return this.current?.track ?? null;
	}

	get shuffle(): boolean {
		return Q.isShuffled(this.queue);
	}

	get repeat(): Q.Repeat {
		return this.queue.repeat;
	}

	/** The duration to show: the element's once loaded, else the tagged one. */
	get length(): number {
		return this.duration > 0 ? this.duration : (this.track?.duration_ms ?? 0) / 1000;
	}

	get active(): boolean {
		return this.queue.items.length > 0;
	}

	isPlayingTrack(id: string): boolean {
		return this.track?.id === id;
	}

	/** Plays `tracks` from `start` (a new queue). With `shuffle`, the chosen one plays first. */
	playTracks(tracks: readonly Track[], start = 0, shuffle = false): void {
		if (tracks.length === 0) return;
		const begin = shuffle && start === 0 ? Math.floor(Math.random() * tracks.length) : start;
		this.#setQueue(Q.startQueue(Q.entriesOf(tracks), begin, { shuffle, repeat: this.queue.repeat }));
		this.#load(true);
	}

	playNext(tracks: readonly Track[]): void {
		const wasEmpty = !this.active;
		this.#setQueue(Q.playNext(this.queue, Q.entriesOf(tracks)));
		if (wasEmpty) this.#load(true);
	}

	addToQueue(tracks: readonly Track[]): void {
		const wasEmpty = !this.active;
		this.#setQueue(Q.addToQueue(this.queue, Q.entriesOf(tracks)));
		if (wasEmpty) this.#load(true);
	}

	toggle(): void {
		if (this.playing) this.pause();
		else this.play();
	}

	play(): void {
		const audio = this.#element();
		if (!audio || !this.active) return;
		this.#autoplay = true;
		if (!audio.src) this.#load(true);
		else this.#start(audio);
	}

	pause(): void {
		this.#autoplay = false;
		this.#audio?.pause();
	}

	next(): void {
		this.#step(Q.next(this.queue, false));
	}

	previous(): void {
		this.#step(Q.previous(this.queue, this.position));
	}

	jump(index: number): void {
		this.#setQueue(Q.jumpTo(this.queue, index));
		this.#load(true);
	}

	remove(key: string): void {
		const wasCurrent = this.current?.key === key;
		this.#setQueue(Q.removeEntry(this.queue, key));
		if (!this.active) this.clear();
		else if (wasCurrent) this.#load(this.playing);
	}

	clear(): void {
		this.#autoplay = false;
		this.#setQueue(Q.emptyQueue(this.queue.repeat));
		this.#unload();
	}

	seek(seconds: number): void {
		const target = Math.min(Math.max(seconds, 0), this.length || seconds);
		this.position = target;
		this.#lastTime = target;
		const audio = this.#audio;
		if (audio && audio.readyState > 0) audio.currentTime = target;
		else this.#startAt = target;
		this.#updatePosition();
	}

	seekBy(delta: number): void {
		this.seek(this.position + delta);
	}

	toggleShuffle(): void {
		this.#setQueue(Q.setShuffle(this.queue, !this.shuffle));
	}

	cycleRepeat(): void {
		this.#setQueue(Q.setRepeat(this.queue, Q.nextRepeat(this.queue.repeat)));
	}

	setVolume(volume: number): void {
		this.volume = Math.min(1, Math.max(0, volume));
		if (this.volume > 0) this.muted = false;
		this.#applyVolume();
	}

	toggleMute(): void {
		this.muted = !this.muted;
		this.#applyVolume();
	}

	dismissError(): void {
		this.error = null;
	}

	/** After sign-in: the account's last queue, paused where it was. */
	restore(account: string): void {
		if (this.#account === account) return;
		this.reset();
		this.#account = account;
		const savedVolume = readVolume();
		this.volume = savedVolume.volume;
		this.muted = savedVolume.muted;
		const saved = readQueue(account, isTrack);
		if (!saved) return;
		this.queue = saved.queue;
		this.position = saved.positionS;
		this.#load(false, saved.positionS);
	}

	/** On sign-out: stops and forgets everything in memory (storage keeps the account's queue). */
	reset(): void {
		this.#persistNow();
		void this.#flushPlays();
		this.#account = null;
		this.#autoplay = false;
		this.queue = Q.emptyQueue();
		this.error = null;
		this.#unload();
	}

	// ------------------------------------------------------------------ internals

	#setQueue(queue: Q.Queue<Track>): void {
		this.queue = queue;
		this.#saveSoon();
	}

	#element(): HTMLAudioElement | null {
		if (this.#audio || typeof Audio === 'undefined') return this.#audio;
		const audio = new Audio();
		audio.preload = 'metadata';
		audio.addEventListener('play', () => (this.playing = true));
		audio.addEventListener('pause', () => {
			this.playing = false;
			this.#persistNow();
		});
		audio.addEventListener('playing', () => {
			this.#failures = 0;
			this.error = null;
		});
		audio.addEventListener('loadedmetadata', () => {
			this.duration = Number.isFinite(audio.duration) ? audio.duration : 0;
			if (this.#startAt > 0) audio.currentTime = Math.min(this.#startAt, audio.duration || this.#startAt);
			this.#startAt = 0;
		});
		audio.addEventListener('durationchange', () => {
			this.duration = Number.isFinite(audio.duration) ? audio.duration : 0;
		});
		audio.addEventListener('timeupdate', () => this.#tick(audio));
		audio.addEventListener('ended', () => this.#step(Q.next(this.queue, true)));
		audio.addEventListener('error', () => this.#failed());
		this.#audio = audio;
		this.#applyVolume();
		installMediaSession(this);
		if (typeof window !== 'undefined') window.addEventListener('pagehide', () => this.#persistNow());
		return audio;
	}

	#load(autoplay: boolean, startAt = 0): void {
		const audio = this.#element();
		const entry = this.current;
		if (!audio || !entry) return;
		this.#autoplay = autoplay;
		this.#startAt = startAt;
		this.position = startAt;
		this.duration = 0;
		this.#resetListening(startAt);
		audio.src = streamUrl(entry.track.id);
		updateMetadata(entry.track);
		if (autoplay) this.#start(audio);
	}

	#start(audio: HTMLAudioElement): void {
		audio.play().catch((error: unknown) => {
			// A blocked autoplay (no gesture yet) or a load replaced by the next one: stay paused.
			if (error instanceof DOMException && (error.name === 'NotAllowedError' || error.name === 'AbortError')) {
				this.playing = false;
			}
		});
	}

	#unload(): void {
		const audio = this.#audio;
		this.playing = false;
		this.position = 0;
		this.duration = 0;
		if (audio) {
			audio.pause();
			audio.removeAttribute('src');
			audio.load();
		}
		clearMetadata();
	}

	#restart(): void {
		this.#resetListening(0);
		this.seek(0);
		if (this.#autoplay || this.playing) this.play();
	}

	#step(step: Q.Step<Track>): void {
		if (step.kind === 'restart') {
			this.#restart();
			return;
		}
		if (step.kind === 'end') {
			// The queue ran out: back to the start of the last track, paused.
			this.#autoplay = false;
			this.#audio?.pause();
			this.seek(0);
			return;
		}
		this.#setQueue(step.queue);
		this.#load(this.#autoplay || this.playing);
	}

	/** A track that cannot be fetched or decoded: say so once, skip it; never loop forever. */
	#failed(): void {
		const audio = this.#audio;
		if (!audio?.getAttribute('src')) return;
		const title = this.track?.title ?? 'this track';
		this.#failures += 1;
		const step = Q.next(this.queue, false);
		if (this.#failures >= this.queue.items.length || step.kind !== 'play') {
			this.error = `Couldn't play “${title}”. Playback stopped.`;
			this.#autoplay = false;
			this.playing = false;
			return;
		}
		this.error = `Couldn't play “${title}”. Skipped to the next track.`;
		this.#setQueue(step.queue);
		this.#load(this.#autoplay);
	}

	#resetListening(from: number): void {
		this.#listened = 0;
		this.#lastTime = from;
		this.#reported = false;
	}

	#tick(audio: HTMLAudioElement): void {
		const time = audio.currentTime;
		const delta = time - this.#lastTime;
		if (!audio.paused && delta > 0 && delta < MAX_TICK_S) this.#listened += delta;
		this.#lastTime = time;
		this.position = time;
		const track = this.track;
		if (track && !this.#reported && Q.shouldReport(this.#listened, this.length)) {
			this.#reported = true;
			this.#pendingPlays = [...this.#pendingPlays, { track_id: track.id, played_at: new Date().toISOString() }].slice(
				-PENDING_PLAYS_MAX
			);
			void this.#flushPlays();
		}
		if (Date.now() - this.#lastSave > SAVE_EVERY_MS) this.#persistNow();
		this.#updatePosition();
	}

	async #flushPlays(): Promise<void> {
		const batch = this.#pendingPlays;
		if (batch.length === 0) return;
		this.#pendingPlays = [];
		const result = await recordPlays(batch);
		// Kept for the next report when the server could not take them (offline, busy).
		if (!result.ok && result.status !== 422) this.#pendingPlays = [...batch, ...this.#pendingPlays].slice(-PENDING_PLAYS_MAX);
	}

	#applyVolume(): void {
		if (this.#audio) {
			this.#audio.volume = this.volume;
			this.#audio.muted = this.muted;
		}
		saveVolume({ volume: this.volume, muted: this.muted });
	}

	#saveSoon(): void {
		if (this.#saveTimer) clearTimeout(this.#saveTimer);
		this.#saveTimer = setTimeout(() => this.#persistNow(), SAVE_DEBOUNCE_MS);
	}

	#persistNow(): void {
		if (this.#saveTimer) clearTimeout(this.#saveTimer);
		this.#saveTimer = null;
		this.#lastSave = Date.now();
		if (this.#account) saveQueue(this.#account, this.active ? { queue: this.queue, positionS: this.position } : null);
	}

	#updatePosition(): void {
		const session = mediaSession();
		if (!session?.setPositionState || !(this.length > 0)) return;
		try {
			session.setPositionState({ duration: this.length, position: Math.min(this.position, this.length), playbackRate: 1 });
		} catch {
			// Some browsers refuse a position past a not-yet-known duration.
		}
	}
}

export const player = new Player();
