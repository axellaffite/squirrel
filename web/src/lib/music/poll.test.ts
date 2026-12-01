import { describe, expect, it } from 'vitest';
import { createPendingPoller } from '#lib/music/poll.ts';

function harness(answers: (number | null)[]) {
	let time = 0;
	let queued: (() => void) | null = null;
	let calls = 0;
	const poller = createPendingPoller({
		fetch: async () => answers[Math.min(calls++, answers.length - 1)],
		schedule: (run, ms) => {
			queued = () => {
				time += ms;
				run();
			};
			return () => (queued = null);
		},
		now: () => time,
		intervalMs: 3_000,
		maxMs: 9_000
	});
	const flush = () => new Promise((resolve) => setTimeout(resolve, 0));
	return {
		poller,
		calls: () => calls,
		async advance() {
			const run = queued;
			queued = null;
			run?.();
			await flush();
		},
		flush,
		scheduled: () => queued !== null
	};
}

describe('createPendingPoller', () => {
	it('polls while tracks are pending and stops at zero', async () => {
		const h = harness([2, 1, 0]);
		h.poller.start();
		await h.flush();
		expect(h.scheduled()).toBe(true);
		await h.advance();
		await h.advance();
		expect(h.calls()).toBe(3);
		expect(h.scheduled()).toBe(false);
	});

	it('gives up after the deadline', async () => {
		const h = harness([5]);
		h.poller.start();
		await h.flush();
		for (let i = 0; i < 10; i += 1) await h.advance();
		expect(h.calls()).toBe(4);
		expect(h.scheduled()).toBe(false);
	});

	it('stops on request', async () => {
		const h = harness([5]);
		h.poller.start();
		await h.flush();
		h.poller.stop();
		expect(h.scheduled()).toBe(false);
	});
});
