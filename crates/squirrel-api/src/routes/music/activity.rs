//! Likes and plays: one listener's own, on music they may play.

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use squirrel_db::music::activity as db;
use uuid::Uuid;

use crate::error::{ApiError, ErrorBody};
use crate::extract::Caller;
use crate::input::{ApiJson, ApiPath};
use crate::music_dto::{Changed, RecordPlaysRequest, check_ids};
use crate::state::AppState;

fn found(visible: bool) -> Result<StatusCode, ApiError> {
    if visible {
        Ok(StatusCode::NO_CONTENT)
    } else {
        Err(ApiError::NotFound)
    }
}

#[utoipa::path(put, path = "/api/music/favourites/tracks/{id}", security(("device_bearer" = []), ("session_cookie" = [], "csrf_token" = [])), tag = "music",
    params(("id" = Uuid, Path, description = "Track id")),
    responses((status = 204, description = "Liked"), (status = 404, body = ErrorBody)))]
pub async fn like_track(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(id): ApiPath<Uuid>,
) -> Result<StatusCode, ApiError> {
    found(db::set_favourite_track(&state.pool, caller.user.id, id, true).await?)
}

#[utoipa::path(delete, path = "/api/music/favourites/tracks/{id}", security(("device_bearer" = []), ("session_cookie" = [], "csrf_token" = [])), tag = "music",
    params(("id" = Uuid, Path, description = "Track id")),
    responses((status = 204, description = "No longer liked")))]
pub async fn unlike_track(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(id): ApiPath<Uuid>,
) -> Result<StatusCode, ApiError> {
    found(db::set_favourite_track(&state.pool, caller.user.id, id, false).await?)
}

#[utoipa::path(put, path = "/api/music/favourites/albums/{id}", security(("device_bearer" = []), ("session_cookie" = [], "csrf_token" = [])), tag = "music",
    params(("id" = Uuid, Path, description = "Music album id")),
    responses((status = 204, description = "Liked"), (status = 404, body = ErrorBody)))]
pub async fn like_album(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(id): ApiPath<Uuid>,
) -> Result<StatusCode, ApiError> {
    found(db::set_favourite_album(&state.pool, caller.user.id, id, true).await?)
}

#[utoipa::path(delete, path = "/api/music/favourites/albums/{id}", security(("device_bearer" = []), ("session_cookie" = [], "csrf_token" = [])), tag = "music",
    params(("id" = Uuid, Path, description = "Music album id")),
    responses((status = 204, description = "No longer liked")))]
pub async fn unlike_album(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(id): ApiPath<Uuid>,
) -> Result<StatusCode, ApiError> {
    found(db::set_favourite_album(&state.pool, caller.user.id, id, false).await?)
}

#[utoipa::path(post, path = "/api/music/plays", security(("device_bearer" = []), ("session_cookie" = [], "csrf_token" = [])), tag = "music",
    request_body = RecordPlaysRequest,
    responses(
        (status = 200, body = Changed, description = "Plays recorded (a play sent twice counts once). Send one after 30 seconds or half the track"),
        (status = 422, body = ErrorBody),
    ))]
pub async fn record_plays(
    State(state): State<AppState>,
    caller: Caller,
    ApiJson(request): ApiJson<RecordPlaysRequest>,
) -> Result<Json<Changed>, ApiError> {
    check_ids(&request.plays)?;
    // A clock far off would only pollute "recently played": such plays are dropped.
    let now = time::OffsetDateTime::now_utc();
    let plausible = (now - db::PLAYS_KEPT)..=(now + time::Duration::days(1));
    let plays: Vec<_> = request
        .plays
        .iter()
        .filter(|play| plausible.contains(&play.played_at))
        .map(|play| (play.track_id, play.played_at))
        .collect();
    let changed = db::record_plays(&state.pool, caller.user.id, &plays).await?;
    Ok(Json(Changed { changed }))
}
