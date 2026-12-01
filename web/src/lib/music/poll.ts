/**
 * After an upload, tracks appear once the worker read their tags (seconds). This polls the
 * overview while some are pending: every 3 s, for a minute at most per upload batch.
 */

export const PENDING_POLL_MS = 3_000;
export const PENDING_POLL_MAX_MS = 60_000;

export interface PendingPollerOptions {
	/** Asks the server; resolves how many tracks are still pending, or `null` on failure. */
	fetch: () => Promise<number | null>;
	schedule?: (run: () => void, ms: number) => () => void;
	now?: () => number;
	intervalMs?: number;
	maxMs?: number;
}

export interface PendingPoller {
	/** Asks now, then keeps asking while tracks are pending (a new start extends the deadline). */
	start: () => void;
	stop: () => void;
}

export function createPendingPoller(options: PendingPollerOptions): PendingPoller {
	const schedule =
		options.schedule ??
		((run: () => void, ms: number) => {
			const handle = setTimeout(run, ms);
			return () => clearTimeout(handle);
		});
	const now = options.now ?? Date.now;
	const interval = options.intervalMs ?? PENDING_POLL_MS;
	const max = options.maxMs ?? PENDING_POLL_MAX_MS;
	let deadline = 0;
	let cancel: (() => void) | null = null;
	let running = false;
	let stopped = false;

	async function tick() {
		cancel?.();
		cancel = null;
		if (stopped || running) return;
		running = true;
		const pending = await options.fetch();
		running = false;
		if (stopped) return;
		// A failed request keeps trying until the deadline: the worker may still be busy.
		if ((pending === null || pending > 0) && now() < deadline) cancel = schedule(() => void tick(), interval);
	}

	return {
		start() {
			stopped = false;
			deadline = now() + max;
			void tick();
		},
		stop() {
			stopped = true;
			cancel?.();
			cancel = null;
		}
	};
}
