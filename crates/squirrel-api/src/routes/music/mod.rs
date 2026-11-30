//! Music: each user's library (built from the tags of the files in their
//! hidden Music root), playlists, favourites and plays. Music albums and
//! playlists shared with the caller are read-only for them; everything else
//! here is the caller's own. Files stream from `/api/files/{id}/content`.

pub mod activity;
pub mod library;
pub mod playlists;

use std::collections::HashSet;

use axum::Json;
use axum::extract::State;
use squirrel_db::music::home::{self, SharedMusic};
use squirrel_db::music::library::{Cursor, Sort, TrackRecord};
use squirrel_db::music::{activity as db_activity, library as db_library, search};
use uuid::Uuid;

use crate::cursor;
use crate::error::{ApiError, ErrorBody};
use crate::extract::Caller;
use crate::input::ApiQuery;
use crate::music_dto::{
    ArtistDto, MusicAlbumDto, MusicCounts, MusicOverview, MusicSearchQuery, MusicSearchResults,
    MusicSort, PlaylistDto, SharedMusicDto, TrackDto,
};
use crate::sharing_dto::MemberDto;
use crate::state::AppState;

/// Characters a search may have.
const MAX_QUERY_CHARS: usize = 200;

impl From<MusicSort> for Sort {
    fn from(sort: MusicSort) -> Self {
        match sort {
            MusicSort::Title => Sort::Title,
            MusicSort::Recent => Sort::Recent,
        }
    }
}

/// `tracks` as `caller` sees them, with their likes.
pub(crate) async fn track_dtos(
    state: &AppState,
    caller: Uuid,
    tracks: &[TrackRecord],
) -> Result<Vec<TrackDto>, ApiError> {
    let ids: Vec<Uuid> = tracks.iter().map(|t| t.node_id).collect();
    let liked: HashSet<Uuid> = db_activity::favourite_tracks_among(&state.pool, caller, &ids)
        .await?
        .into_iter()
        .collect();
    Ok(tracks
        .iter()
        .map(|t| TrackDto::new(t, caller, liked.contains(&t.node_id)))
        .collect())
}

/// The cursor of the page after `items`, when there is one.
pub(crate) fn next_cursor<T>(
    items: &[T],
    has_more: bool,
    sort: Sort,
    cursor_of: impl Fn(&T) -> Cursor,
) -> Option<String> {
    items
        .last()
        .filter(|_| has_more)
        .map(|last| cursor::encode_music(sort, &cursor_of(last)))
}

#[utoipa::path(get, path = "/api/music", security(("device_bearer" = []), ("session_cookie" = [])), tag = "music",
    responses((status = 200, body = MusicOverview, description = "The Music home: where to upload, counts and the home rows (20 items each)")))]
pub async fn music_overview(
    State(state): State<AppState>,
    caller: Caller,
) -> Result<Json<MusicOverview>, ApiError> {
    let user = caller.user.id;
    let pool = &state.pool;
    let rows = i64::from(home::ROW_ITEMS);
    let album_dtos = |albums: Vec<db_library::AlbumRecord>| -> Vec<MusicAlbumDto> {
        albums.iter().map(|a| MusicAlbumDto::new(a, user)).collect()
    };
    let favourite_tracks = db_activity::favourite_tracks(pool, user, rows).await?;
    let playlists = squirrel_db::music::playlists::list(pool, user).await?;
    let shared = home::shared_with(pool, user, rows)
        .await?
        .into_iter()
        .map(|item| shared_dto(item, user))
        .collect();
    Ok(Json(MusicOverview {
        upload_folder_id: squirrel_db::music::root_id(pool, user).await?,
        counts: MusicCounts::new(
            db_library::counts(pool, user).await?,
            db_library::pending_count(pool, user).await?,
        ),
        recently_added: album_dtos(home::recently_added(pool, user).await?),
        recently_played: album_dtos(db_activity::recently_played_albums(pool, user, rows).await?),
        favourite_albums: album_dtos(db_activity::favourite_albums(pool, user, rows).await?),
        favourite_tracks: track_dtos(&state, user, &favourite_tracks).await?,
        playlists: playlists
            .iter()
            .take(home::ROW_ITEMS as usize)
            .map(|p| PlaylistDto::new(p, user, None))
            .collect(),
        shared,
    }))
}

fn shared_dto(item: SharedMusic, caller: Uuid) -> SharedMusicDto {
    let member = |by: squirrel_db::music::home::Sharer| MemberDto {
        username: by.username,
        display_name: by.display_name,
    };
    match item {
        SharedMusic::Album { album, by } => SharedMusicDto {
            album: Some(MusicAlbumDto::new(&album, caller)),
            playlist: None,
            shared_by: member(by),
        },
        SharedMusic::Playlist { playlist, by } => {
            let by = member(by);
            SharedMusicDto {
                album: None,
                playlist: Some(PlaylistDto::new(&playlist, caller, Some(by.clone()))),
                shared_by: by,
            }
        }
    }
}

#[utoipa::path(get, path = "/api/music/search", security(("device_bearer" = []), ("session_cookie" = [])), tag = "music",
    params(MusicSearchQuery),
    responses(
        (status = 200, body = MusicSearchResults, description = "Your artists, albums and tracks whose names start with every word (50 of each at most)"),
        (status = 422, body = ErrorBody),
    ))]
pub async fn search_music(
    State(state): State<AppState>,
    caller: Caller,
    ApiQuery(query): ApiQuery<MusicSearchQuery>,
) -> Result<Json<MusicSearchResults>, ApiError> {
    if query.q.chars().count() > MAX_QUERY_CHARS {
        return Err(ApiError::Validation(format!(
            "a search has at most {MAX_QUERY_CHARS} characters"
        )));
    }
    let user = caller.user.id;
    let found = search::search(&state.pool, user, &query.q).await?;
    Ok(Json(MusicSearchResults {
        artists: found.artists.iter().map(ArtistDto::from).collect(),
        albums: found
            .albums
            .iter()
            .map(|a| MusicAlbumDto::new(a, user))
            .collect(),
        tracks: track_dtos(&state, user, &found.tracks).await?,
    }))
}

/// Who owns a music album or playlist shared with the caller.
pub(crate) async fn sharer(
    state: &AppState,
    owner_id: Uuid,
) -> Result<Option<MemberDto>, ApiError> {
    Ok(squirrel_db::users::find_by_id(&state.pool, owner_id)
        .await?
        .map(|user| MemberDto::from(&user)))
}
