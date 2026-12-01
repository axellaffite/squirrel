import { api, errorMessage } from '#lib/api/client.ts';
import type { components } from '#lib/api/schema.d.ts';
import { collectPages, type Outcome } from '#lib/files/pages.ts';

export type { Outcome } from '#lib/files/pages.ts';
export type MusicOverview = components['schemas']['MusicOverview'];
export type MusicAlbum = components['schemas']['MusicAlbumDto'];
export type MusicAlbumDetail = components['schemas']['MusicAlbumDetail'];
export type Artist = components['schemas']['ArtistDto'];
export type ArtistDetail = components['schemas']['ArtistDetail'];
export type Track = components['schemas']['TrackDto'];
export type Playlist = components['schemas']['PlaylistDto'];
export type PlaylistItem = components['schemas']['PlaylistItemDto'];
export type SharedMusic = components['schemas']['SharedMusicDto'];
export type MusicSearchResults = components['schemas']['MusicSearchResults'];
export type AlbumSort = 'title' | 'recent';

/** Listings are fetched whole, 500 at a time (the server's maximum). */
const PAGE = 500;

async function call<T>(request: Promise<{ data?: T; error?: unknown; response: Response }>): Promise<Outcome<T>> {
	try {
		const { data, error, response } = await request;
		if (response.ok) return { ok: true, data: data as T };
		return { ok: false, error: errorMessage(error, response), status: response.status };
	} catch {
		return { ok: false, error: errorMessage(null), status: 0 };
	}
}

const cursorOf = (cursor: string | null) => cursor ?? undefined;

/** Home rows, counts and the folder uploads go to. */
export const musicOverview = (): Promise<Outcome<MusicOverview>> => call(api.GET('/api/music'));

export function listMusicAlbums(sort: AlbumSort = 'title'): Promise<Outcome<MusicAlbum[]>> {
	return collectPages((cursor) =>
		call(api.GET('/api/music/albums', { params: { query: { sort, cursor: cursorOf(cursor), limit: PAGE } } }))
	);
}

export const musicAlbum = (id: string): Promise<Outcome<MusicAlbumDetail>> =>
	call(api.GET('/api/music/albums/{id}', { params: { path: { id } } }));

export function listArtists(): Promise<Outcome<Artist[]>> {
	return collectPages((cursor) =>
		call(api.GET('/api/music/artists', { params: { query: { cursor: cursorOf(cursor), limit: PAGE } } }))
	);
}

export const artistDetail = (id: string): Promise<Outcome<ArtistDetail>> =>
	call(api.GET('/api/music/artists/{id}', { params: { path: { id } } }));

export function listTracks(sort: AlbumSort = 'title'): Promise<Outcome<Track[]>> {
	return collectPages((cursor) =>
		call(api.GET('/api/music/tracks', { params: { query: { sort, cursor: cursorOf(cursor), limit: PAGE } } }))
	);
}

export const searchMusic = (q: string): Promise<Outcome<MusicSearchResults>> =>
	call(api.GET('/api/music/search', { params: { query: { q } } }));

/** Moves the caller's tracks to the trash. */
export const deleteTracks = (ids: readonly string[]): Promise<Outcome<{ changed: number }>> =>
	call(api.POST('/api/music/tracks/delete', { body: { track_ids: [...ids] } }));

export const setTrackFavourite = (id: string, liked: boolean): Promise<Outcome<unknown>> =>
	liked
		? call(api.PUT('/api/music/favourites/tracks/{id}', { params: { path: { id } } }))
		: call(api.DELETE('/api/music/favourites/tracks/{id}', { params: { path: { id } } }));

export const setAlbumFavourite = (id: string, liked: boolean): Promise<Outcome<unknown>> =>
	liked
		? call(api.PUT('/api/music/favourites/albums/{id}', { params: { path: { id } } }))
		: call(api.DELETE('/api/music/favourites/albums/{id}', { params: { path: { id } } }));

export interface Play {
	track_id: string;
	played_at: string;
}

export const recordPlays = (plays: readonly Play[]): Promise<Outcome<{ changed: number }>> =>
	call(api.POST('/api/music/plays', { body: { plays: [...plays] } }));

export const listPlaylists = (): Promise<Outcome<Playlist[]>> => call(api.GET('/api/music/playlists'));

export const createPlaylist = (name: string): Promise<Outcome<Playlist>> =>
	call(api.POST('/api/music/playlists', { body: { name } }));

export const getPlaylist = (id: string): Promise<Outcome<Playlist>> =>
	call(api.GET('/api/music/playlists/{id}', { params: { path: { id } } }));

export const renamePlaylist = (id: string, name: string): Promise<Outcome<Playlist>> =>
	call(api.PATCH('/api/music/playlists/{id}', { params: { path: { id } }, body: { name } }));

export const deletePlaylist = (id: string): Promise<Outcome<unknown>> =>
	call(api.DELETE('/api/music/playlists/{id}', { params: { path: { id } } }));

export function playlistItems(id: string): Promise<Outcome<PlaylistItem[]>> {
	return collectPages((cursor) =>
		call(
			api.GET('/api/music/playlists/{id}/items', {
				params: { path: { id }, query: { cursor: cursorOf(cursor), limit: PAGE } }
			})
		)
	);
}

/** Appends `trackIds` to a playlist (in that order). */
export const addToPlaylist = (id: string, trackIds: readonly string[]): Promise<Outcome<{ changed: number }>> =>
	call(api.POST('/api/music/playlists/{id}/items', { params: { path: { id } }, body: { track_ids: [...trackIds] } }));

export const removeFromPlaylist = (id: string, itemIds: readonly string[]): Promise<Outcome<{ changed: number }>> =>
	call(
		api.POST('/api/music/playlists/{id}/items/remove', { params: { path: { id } }, body: { item_ids: [...itemIds] } })
	);

/** Moves an item right after `afterItemId`, or to the top when it is `null`. */
export const movePlaylistItem = (id: string, itemId: string, afterItemId: string | null): Promise<Outcome<unknown>> =>
	call(
		api.PATCH('/api/music/playlists/{id}/items/{item_id}', {
			params: { path: { id, item_id: itemId } },
			body: { after_item_id: afterItemId }
		})
	);
