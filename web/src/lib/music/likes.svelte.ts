/**
 * Likes changed on this page, over what the listings said: a track liked from the player shows
 * liked in every list without reloading them.
 */
import { setAlbumFavourite, setTrackFavourite, type Outcome } from '#lib/music/api.ts';

const tracks: Record<string, boolean> = $state({});
const albums: Record<string, boolean> = $state({});

export const trackLiked = (track: { id: string; favourite: boolean }): boolean => tracks[track.id] ?? track.favourite;

export const albumLiked = (id: string, listed: boolean): boolean => albums[id] ?? listed;

async function toggle(
	store: Record<string, boolean>,
	id: string,
	liked: boolean,
	send: (id: string, liked: boolean) => Promise<Outcome<unknown>>
): Promise<string | null> {
	const before = store[id];
	store[id] = liked;
	const result = await send(id, liked);
	if (result.ok) return null;
	if (before === undefined) delete store[id];
	else store[id] = before;
	return result.error;
}

/** Likes or unlikes; resolves an error message (the like is then put back). */
export const setTrackLike = (id: string, liked: boolean): Promise<string | null> => toggle(tracks, id, liked, setTrackFavourite);

export const setAlbumLike = (id: string, liked: boolean): Promise<string | null> => toggle(albums, id, liked, setAlbumFavourite);
