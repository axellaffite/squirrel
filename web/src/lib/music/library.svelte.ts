/**
 * The Music section's shared state: the overview (home rows, counts, upload folder), uploads
 * into the library, and a version number pages watch to reload once new tracks were read.
 */
import { musicOverview, type MusicOverview } from '#lib/music/api.ts';
import { refusedNotice, splitAudio } from '#lib/music/format.ts';
import { createPendingPoller } from '#lib/music/poll.ts';
import { enqueue, onUploadsSettled } from '#lib/upload/uploads.svelte.ts';

class Library {
	overview: MusicOverview | null = $state(null);
	error: string | null = $state(null);
	/** Files refused before uploading (not audio). */
	notice: string | null = $state(null);
	/** Bumped when the library changed (tracks added or deleted): lists reload. */
	version = $state(0);

	#poller = createPendingPoller({ fetch: () => this.#poll() });

	get pending(): number {
		return this.overview?.counts.pending ?? 0;
	}

	/** Reloads the overview; bumps `version` when tracks came or went. */
	async refresh(): Promise<void> {
		const before = this.overview?.counts;
		const result = await musicOverview();
		if (!result.ok) {
			this.error = result.error;
			return;
		}
		this.error = null;
		this.overview = result.data;
		const after = result.data.counts;
		if (before && (before.tracks !== after.tracks || before.albums !== after.albums)) this.changed();
	}

	/** Something changed the library (a delete, a playlist edit): lists reload. */
	changed(): void {
		this.version += 1;
	}

	/** Uploads the audio among `files` into Music; the rest is refused with a notice. */
	async upload(files: readonly File[]): Promise<void> {
		const { audio, refused } = splitAudio(files);
		this.notice = refusedNotice(refused.map((file) => file.name));
		if (audio.length === 0) return;
		if (!this.overview) await this.refresh();
		const folder = this.overview?.upload_folder_id;
		if (folder) enqueue(audio, folder);
	}

	dismissNotice(): void {
		this.notice = null;
	}

	/** While a Music page is open: refresh after uploads, then while tracks are being read. */
	watch(): () => void {
		const stopUploads = onUploadsSettled((parents) => {
			const folder = this.overview?.upload_folder_id;
			if (folder && parents.has(folder)) this.#poller.start();
		});
		return () => {
			stopUploads();
			this.#poller.stop();
		};
	}

	/** Polls once now when tracks are pending (e.g. a page opened right after an upload). */
	resumePolling(): void {
		if (this.pending > 0) this.#poller.start();
	}

	async #poll(): Promise<number | null> {
		await this.refresh();
		return this.error ? null : this.pending;
	}
}

export const library = new Library();
