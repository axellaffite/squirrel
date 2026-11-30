//! Artists, albums and tracks. Listings are the caller's own library; a
//! music album shared with them opens read-only.

use axum::Json;
use axum::extract::State;
use squirrel_db::music::library::{self as db, Cursor, Sort};
use squirrel_db::music::{activity, library::MAX_ARTIST_ALBUMS};
use uuid::Uuid;

use super::{next_cursor, sharer, track_dtos};
use crate::access;
use crate::cursor;
use crate::error::{ApiError, ErrorBody};
use crate::extract::{Caller, CurrentUser};
use crate::input::{ApiJson, ApiPath, ApiQuery};
use crate::music_dto::{
    AlbumPage, AlbumsQuery, ArtistDetail, ArtistDto, ArtistPage, Changed, DeleteTracksRequest,
    MusicAlbumDetail, MusicAlbumDto, PageQuery, TrackPage, TracksQuery, check_ids,
};
use crate::state::AppState;

fn decode(sort: Sort, raw: Option<&str>) -> Result<Option<Cursor>, ApiError> {
    raw.map(|raw| cursor::decode_music(sort, raw)).transpose()
}

#[utoipa::path(get, path = "/api/music/artists", security(("device_bearer" = []), ("session_cookie" = [])), tag = "music",
    params(PageQuery),
    responses((status = 200, body = ArtistPage, description = "Album artists, by name"), (status = 400, body = ErrorBody)))]
pub async fn list_artists(
    State(state): State<AppState>,
    caller: Caller,
    ApiQuery(query): ApiQuery<PageQuery>,
) -> Result<Json<ArtistPage>, ApiError> {
    let after = decode(Sort::Title, query.cursor.as_deref())?;
    let limit = cursor::page_size(query.limit);
    let page = db::artists(&state.pool, caller.user.id, after.as_ref(), limit).await?;
    let next = next_cursor(&page.items, page.has_more, Sort::Title, |a| Cursor {
        key: a.sort_key.clone(),
        at: time::OffsetDateTime::UNIX_EPOCH,
        id: a.id,
    });
    Ok(Json(ArtistPage {
        items: page.items.iter().map(ArtistDto::from).collect(),
        next_cursor: next,
    }))
}

#[utoipa::path(get, path = "/api/music/artists/{id}", security(("device_bearer" = []), ("session_cookie" = [])), tag = "music",
    params(("id" = Uuid, Path, description = "Artist id")),
    responses((status = 200, body = ArtistDetail), (status = 404, body = ErrorBody)))]
pub async fn get_artist(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(id): ApiPath<Uuid>,
) -> Result<Json<ArtistDetail>, ApiError> {
    let user = caller.user.id;
    let artist = db::artist(&state.pool, user, id)
        .await?
        .ok_or(ApiError::NotFound)?;
    let albums = db::albums(
        &state.pool,
        user,
        Some(id),
        Sort::Title,
        None,
        u32::try_from(MAX_ARTIST_ALBUMS).unwrap_or(u32::MAX),
    )
    .await?;
    Ok(Json(ArtistDetail {
        artist: ArtistDto::from(&artist),
        albums: albums
            .items
            .iter()
            .map(|a| MusicAlbumDto::new(a, user))
            .collect(),
    }))
}

#[utoipa::path(get, path = "/api/music/albums", security(("device_bearer" = []), ("session_cookie" = [])), tag = "music",
    params(AlbumsQuery),
    responses((status = 200, body = AlbumPage, description = "Your albums (of one artist, if given)"), (status = 400, body = ErrorBody)))]
pub async fn list_music_albums(
    State(state): State<AppState>,
    caller: Caller,
    ApiQuery(query): ApiQuery<AlbumsQuery>,
) -> Result<Json<AlbumPage>, ApiError> {
    let user = caller.user.id;
    let sort = Sort::from(query.sort.unwrap_or_default());
    let after = decode(sort, query.cursor.as_deref())?;
    let limit = cursor::page_size(query.limit);
    let page = db::albums(
        &state.pool,
        user,
        query.artist_id,
        sort,
        after.as_ref(),
        limit,
    )
    .await?;
    let next = next_cursor(&page.items, page.has_more, sort, |a| Cursor {
        key: a.sort_key.clone(),
        at: a.added_at,
        id: a.id,
    });
    Ok(Json(AlbumPage {
        items: page
            .items
            .iter()
            .map(|a| MusicAlbumDto::new(a, user))
            .collect(),
        next_cursor: next,
    }))
}

#[utoipa::path(get, path = "/api/music/albums/{id}", security(("device_bearer" = []), ("session_cookie" = [])), tag = "music",
    params(("id" = Uuid, Path, description = "Music album id")),
    responses((status = 200, body = MusicAlbumDetail, description = "Yours, or shared with you"), (status = 404, body = ErrorBody)))]
pub async fn get_music_album(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(id): ApiPath<Uuid>,
) -> Result<Json<MusicAlbumDetail>, ApiError> {
    let user = caller.user.id;
    let found = access::music_album(&state, user, id).await?;
    let album = db::album(&state.pool, id)
        .await?
        .ok_or(ApiError::NotFound)?;
    let tracks = db::album_tracks(&state.pool, id).await?;
    let shared_by = if found.access.is_owner() {
        None
    } else {
        sharer(&state, found.owner_id).await?
    };
    Ok(Json(MusicAlbumDetail {
        album: MusicAlbumDto::new(&album, user),
        tracks: track_dtos(&state, user, &tracks).await?,
        favourite: activity::is_favourite_album(&state.pool, user, id).await?,
        shared_by,
    }))
}

#[utoipa::path(get, path = "/api/music/tracks", security(("device_bearer" = []), ("session_cookie" = [])), tag = "music",
    params(TracksQuery),
    responses((status = 200, body = TrackPage, description = "Your tracks"), (status = 400, body = ErrorBody)))]
pub async fn list_tracks(
    State(state): State<AppState>,
    caller: Caller,
    ApiQuery(query): ApiQuery<TracksQuery>,
) -> Result<Json<TrackPage>, ApiError> {
    let user = caller.user.id;
    let sort = Sort::from(query.sort.unwrap_or_default());
    let after = decode(sort, query.cursor.as_deref())?;
    let limit = cursor::page_size(query.limit);
    let page = db::tracks(&state.pool, user, sort, after.as_ref(), limit).await?;
    let next = next_cursor(&page.items, page.has_more, sort, |t| Cursor {
        key: t.sort_key.clone(),
        at: t.added_at,
        id: t.node_id,
    });
    Ok(Json(TrackPage {
        items: track_dtos(&state, user, &page.items).await?,
        next_cursor: next,
    }))
}

/// Browser session only, like deleting files: a stolen phone token cannot
/// empty the library.
#[utoipa::path(post, path = "/api/music/tracks/delete", security(("session_cookie" = [], "csrf_token" = [])), tag = "music",
    request_body = DeleteTracksRequest,
    responses(
        (status = 200, body = Changed, description = "Your tracks moved to the trash (restore them from the trash); others are ignored"),
        (status = 422, body = ErrorBody),
    ))]
pub async fn delete_tracks(
    State(state): State<AppState>,
    current: CurrentUser,
    ApiJson(request): ApiJson<DeleteTracksRequest>,
) -> Result<Json<Changed>, ApiError> {
    check_ids(&request.track_ids)?;
    let user = current.user.id;
    let mut changed = 0;
    for &id in &request.track_ids {
        let Some(found) = squirrel_db::access::music_file(&state.pool, user, id).await? else {
            continue;
        };
        if !found.access.is_owner() {
            continue;
        }
        match squirrel_db::trash::trash(&state.pool, user, id).await {
            Ok(()) => changed += 1,
            Err(squirrel_db::DbError::NotFound) => {}
            Err(err) => return Err(err.into()),
        }
    }
    tracing::info!(user_id = %user, count = changed, "tracks moved to the trash");
    Ok(Json(Changed { changed }))
}
