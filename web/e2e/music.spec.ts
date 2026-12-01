import { randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { expect, test, type Page } from '@playwright/test';
import { openDialog } from './helpers/files.ts';
import { newUser, WORKER_TIMEOUT } from './helpers/photos.ts';

const FIXTURES = fileURLToPath(new URL('./fixtures/', import.meta.url));

function audio(name: string, mimeType: string) {
	return { name, mimeType, buffer: readFileSync(`${FIXTURES}${name}`) };
}

/** Uploads through the Music page's Upload button and the native file chooser. */
async function uploadMusic(page: Page, ...files: ReturnType<typeof audio>[]) {
	const chooser = page.waitForEvent('filechooser');
	await page.getByRole('button', { name: 'Upload', exact: true }).click();
	await (await chooser).setFiles(files);
}

function player(page: Page) {
	return page.getByRole('region', { name: 'Player' });
}

/** The transport and seek bar sit inside the player bar at every width that shows them. */
async function expectBarFits(page: Page) {
	const original = page.viewportSize();
	for (const width of [1280, 800]) {
		await page.setViewportSize({ width, height: 800 });
		const bar = await player(page).boundingBox();
		const transport = await player(page).getByRole('group', { name: 'Playback' }).boundingBox();
		const seek = await player(page).getByRole('slider', { name: /^Seek / }).boundingBox();
		for (const box of [transport, seek]) {
			expect(box && bar, `width ${width}`).toBeTruthy();
			expect(box!.y, `top at width ${width}`).toBeGreaterThan(bar!.y);
			expect(box!.y + box!.height, `bottom at width ${width}`).toBeLessThan(bar!.y + bar!.height);
		}
	}
	if (original) await page.setViewportSize(original);
}

test('music: upload, play, next, a playlist shared with someone who opens it', async ({ browser }) => {
	test.setTimeout(180_000);
	// Fresh accounts: no other spec's music shows up.
	const { page: alice } = await newUser(browser, 'melody');
	const { page: bob, username: bobName } = await newUser(browser, 'listener');

	await alice.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Music', exact: true }).click();
	await expect(alice.getByRole('heading', { level: 1, name: 'Music' })).toBeVisible();
	await expect(alice.getByText('Your music', { exact: true })).toBeVisible();

	// Non-audio is refused before uploading; the two tracks become an album once their tags are read.
	await uploadMusic(alice, audio('track-01.mp3', 'audio/mpeg'), audio('track-02.flac', 'audio/flac'), {
		name: 'notes.txt',
		mimeType: 'text/plain',
		buffer: Buffer.from('not music')
	});
	await expect(alice.getByText("notes.txt isn't audio, so it was not uploaded.")).toBeVisible();
	const album = alice.getByTestId('album-tile').filter({ hasText: 'Acorn Songs' }).first();
	await expect(album).toBeVisible({ timeout: WORKER_TIMEOUT });
	await expect(album).toContainText('The Squirrels');

	// The album, in track order; Play starts with track 1, Next goes to track 2.
	await album.click();
	await expect(alice.getByRole('heading', { level: 1, name: 'Acorn Songs' })).toBeVisible();
	const tracks = alice.getByRole('list', { name: 'Tracks of Acorn Songs' }).getByTestId('track-row');
	await expect(tracks).toHaveCount(2);
	await expect(tracks.nth(0)).toContainText('Winter Storage');
	await expect(tracks.nth(1)).toContainText('Hazelnut Waltz');

	await alice.getByRole('button', { name: 'Play Acorn Songs' }).click();
	await expect(player(alice).getByTestId('player-title')).toHaveText('Winter Storage');
	await expect(tracks.nth(0).getByRole('button', { name: 'Play Winter Storage' })).toHaveAttribute('aria-current', 'true');
	await player(alice).getByRole('button', { name: 'Next track' }).click();
	await expect(player(alice).getByTestId('player-title')).toHaveText('Hazelnut Waltz');
	await expectBarFits(alice);

	// A new playlist from a track's actions.
	const playlist = `Road trip ${randomUUID().slice(0, 6)}`;
	await alice.getByRole('button', { name: 'Actions for Winter Storage' }).click();
	await openDialog(alice).getByRole('button', { name: 'Add to playlist Winter Storage' }).click();
	await openDialog(alice).getByRole('button', { name: 'New playlist…' }).click();
	await openDialog(alice).getByLabel('Playlist name').fill(playlist);
	await openDialog(alice).getByRole('button', { name: 'Create and add' }).click();
	await expect(alice.getByText(`Added “Winter Storage” to ${playlist}.`)).toBeVisible();

	// Alice shares it with Bob (read only: no permission choice).
	await alice.goto('/music/playlists');
	await alice.getByTestId('playlist-tile').filter({ hasText: playlist }).click();
	await expect(alice.getByRole('heading', { level: 1, name: playlist })).toBeVisible();
	await expect(alice.getByRole('list', { name: `Tracks of ${playlist}` }).getByTestId('track-row')).toHaveCount(1);
	await alice.getByRole('button', { name: `Share ${playlist}`, exact: true }).click();
	const dialog = openDialog(alice);
	await expect(dialog.getByRole('radio', { name: 'Write' })).toHaveCount(0);
	await expect(dialog.getByText('Public link')).toHaveCount(0);
	await dialog.getByLabel('Username').fill(bobName);
	await dialog.getByRole('button', { name: 'Share', exact: true }).click();
	await expect(dialog.getByTestId('share-row')).toContainText(`@${bobName}`);
	await dialog.getByRole('button', { name: 'Close' }).click();
	await expect(openDialog(alice)).toHaveCount(0);

	// Bob finds it under Shared and opens it.
	await bob.getByRole('navigation', { name: 'Main' }).getByRole('link', { name: 'Shared' }).click();
	const shared = bob.getByTestId('shared-music').filter({ hasText: playlist });
	await expect(shared).toBeVisible();
	await shared.getByRole('link').click();
	await expect(bob.getByRole('heading', { level: 1, name: playlist })).toBeVisible();
	await expect(bob.getByText(/Shared by /)).toBeVisible();
	await expect(bob.getByRole('list', { name: `Tracks of ${playlist}` })).toContainText('Winter Storage');
	await expect(bob.getByRole('button', { name: `Share ${playlist}`, exact: true })).toHaveCount(0);

	await alice.context().close();
	await bob.context().close();
});
