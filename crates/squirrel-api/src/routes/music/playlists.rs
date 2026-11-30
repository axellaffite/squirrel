//! Playlists: the caller's, editable, and those shared with them, read-only.

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use squirrel_db::music::playlists as db;
use uuid::Uuid;

use super::{sharer, track_dtos};
use crate::access;
use crate::cursor;
use crate::error::{ApiError, ErrorBody};
use crate::extract::Caller;
use crate::input::{ApiJson, ApiPath, ApiQuery};
use crate::music_dto::{
    AddPlaylistItemsRequest, Changed, MovePlaylistItemRequest, PageQuery, PlaylistDto,
    PlaylistItemDto, PlaylistItemsPage, PlaylistNameRequest, RemovePlaylistItemsRequest, check_ids,
};
use crate::state::AppState;

#[derive(serde::Deserialize, utoipa::IntoParams)]
#[into_params(parameter_in = Path)]
pub struct ItemPath {
    /// Playlist id
    pub id: Uuid,
    /// Item id
    pub item_id: Uuid,
}

async fn owned(state: &AppState, user: Uuid, id: Uuid) -> Result<(), ApiError> {
    let found = access::playlist(state, user, id).await?;
    access::require_owner(found.access)
}

async fn playlist_dto(state: &AppState, user: Uuid, id: Uuid) -> Result<PlaylistDto, ApiError> {
    let found = access::playlist(state, user, id).await?;
    let playlist = db::find(&state.pool, id).await?.ok_or(ApiError::NotFound)?;
    let shared_by = if found.access.is_owner() {
        None
    } else {
        sharer(state, found.owner_id).await?
    };
    Ok(PlaylistDto::new(&playlist, user, shared_by))
}

#[utoipa::path(get, path = "/api/music/playlists", security(("device_bearer" = []), ("session_cookie" = [])), tag = "music",
    responses((status = 200, body = Vec<PlaylistDto>, description = "Your playlists, most recently changed first (1000 at most)")))]
pub async fn list_playlists(
    State(state): State<AppState>,
    caller: Caller,
) -> Result<Json<Vec<PlaylistDto>>, ApiError> {
    let user = caller.user.id;
    let list = db::list(&state.pool, user).await?;
    Ok(Json(
        list.iter()
            .map(|p| PlaylistDto::new(p, user, None))
            .collect(),
    ))
}

#[utoipa::path(post, path = "/api/music/playlists", security(("device_bearer" = []), ("session_cookie" = [], "csrf_token" = [])), tag = "music",
    request_body = PlaylistNameRequest,
    responses((status = 201, body = PlaylistDto), (status = 400, body = ErrorBody), (status = 422, body = ErrorBody)))]
pub async fn create_playlist(
    State(state): State<AppState>,
    caller: Caller,
    ApiJson(request): ApiJson<PlaylistNameRequest>,
) -> Result<(StatusCode, Json<PlaylistDto>), ApiError> {
    let user = caller.user.id;
    let id = db::create(&state.pool, user, &request.name()?).await?;
    tracing::info!(user_id = %user, playlist_id = %id, "playlist created");
    Ok((
        StatusCode::CREATED,
        Json(playlist_dto(&state, user, id).await?),
    ))
}

#[utoipa::path(get, path = "/api/music/playlists/{id}", security(("device_bearer" = []), ("session_cookie" = [])), tag = "music",
    params(("id" = Uuid, Path, description = "Playlist id")),
    responses((status = 200, body = PlaylistDto, description = "Yours, or shared with you"), (status = 404, body = ErrorBody)))]
pub async fn get_playlist(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(id): ApiPath<Uuid>,
) -> Result<Json<PlaylistDto>, ApiError> {
    Ok(Json(playlist_dto(&state, caller.user.id, id).await?))
}

#[utoipa::path(patch, path = "/api/music/playlists/{id}", security(("device_bearer" = []), ("session_cookie" = [], "csrf_token" = [])), tag = "music",
    params(("id" = Uuid, Path, description = "Playlist id")),
    request_body = PlaylistNameRequest,
    responses((status = 200, body = PlaylistDto), (status = 403, body = ErrorBody), (status = 404, body = ErrorBody), (status = 422, body = ErrorBody)))]
pub async fn rename_playlist(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(id): ApiPath<Uuid>,
    ApiJson(request): ApiJson<PlaylistNameRequest>,
) -> Result<Json<PlaylistDto>, ApiError> {
    let user = caller.user.id;
    owned(&state, user, id).await?;
    db::rename(&state.pool, user, id, &request.name()?).await?;
    Ok(Json(playlist_dto(&state, user, id).await?))
}

#[utoipa::path(delete, path = "/api/music/playlists/{id}", security(("device_bearer" = []), ("session_cookie" = [], "csrf_token" = [])), tag = "music",
    params(("id" = Uuid, Path, description = "Playlist id")),
    responses((status = 204, description = "Deleted (the tracks stay in your library)"), (status = 403, body = ErrorBody), (status = 404, body = ErrorBody)))]
pub async fn delete_playlist(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(id): ApiPath<Uuid>,
) -> Result<StatusCode, ApiError> {
    let user = caller.user.id;
    owned(&state, user, id).await?;
    db::delete(&state.pool, user, id).await?;
    tracing::info!(user_id = %user, playlist_id = %id, "playlist deleted");
    Ok(StatusCode::NO_CONTENT)
}

#[utoipa::path(get, path = "/api/music/playlists/{id}/items", security(("device_bearer" = []), ("session_cookie" = [])), tag = "music",
    params(("id" = Uuid, Path, description = "Playlist id"), PageQuery),
    responses((status = 200, body = PlaylistItemsPage), (status = 400, body = ErrorBody), (status = 404, body = ErrorBody)))]
pub async fn playlist_items(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(id): ApiPath<Uuid>,
    ApiQuery(query): ApiQuery<PageQuery>,
) -> Result<Json<PlaylistItemsPage>, ApiError> {
    let user = caller.user.id;
    access::playlist(&state, user, id).await?;
    let after = query
        .cursor
        .as_deref()
        .map(cursor::decode_position)
        .transpose()?;
    let limit = cursor::page_size(query.limit);
    let page = db::items(&state.pool, id, after, limit).await?;
    let tracks: Vec<_> = page.items.iter().map(|item| item.track.clone()).collect();
    let dtos = track_dtos(&state, user, &tracks).await?;
    let next_cursor = page
        .items
        .last()
        .filter(|_| page.has_more)
        .map(|last| cursor::encode_position(last.position));
    Ok(Json(PlaylistItemsPage {
        items: page
            .items
            .iter()
            .zip(dtos)
            .map(|(item, track)| PlaylistItemDto {
                item_id: item.item_id,
                track,
            })
            .collect(),
        next_cursor,
    }))
}

#[utoipa::path(post, path = "/api/music/playlists/{id}/items", security(("device_bearer" = []), ("session_cookie" = [], "csrf_token" = [])), tag = "music",
    params(("id" = Uuid, Path, description = "Playlist id")),
    request_body = AddPlaylistItemsRequest,
    responses(
        (status = 200, body = Changed, description = "Added in the given order; tracks that are not yours are skipped"),
        (status = 400, body = ErrorBody, description = "More than 5000 tracks"),
        (status = 403, body = ErrorBody),
        (status = 404, body = ErrorBody, description = "No such playlist, or no such item to add after"),
        (status = 422, body = ErrorBody),
    ))]
pub async fn add_playlist_items(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(id): ApiPath<Uuid>,
    ApiJson(request): ApiJson<AddPlaylistItemsRequest>,
) -> Result<Json<Changed>, ApiError> {
    check_ids(&request.track_ids)?;
    let user = caller.user.id;
    owned(&state, user, id).await?;
    let changed = db::add_items(
        &state.pool,
        user,
        id,
        &request.track_ids,
        request.after_item_id,
    )
    .await?;
    Ok(Json(Changed { changed }))
}

#[utoipa::path(post, path = "/api/music/playlists/{id}/items/remove", security(("device_bearer" = []), ("session_cookie" = [], "csrf_token" = [])), tag = "music",
    params(("id" = Uuid, Path, description = "Playlist id")),
    request_body = RemovePlaylistItemsRequest,
    responses((status = 200, body = Changed), (status = 403, body = ErrorBody), (status = 404, body = ErrorBody), (status = 422, body = ErrorBody)))]
pub async fn remove_playlist_items(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(id): ApiPath<Uuid>,
    ApiJson(request): ApiJson<RemovePlaylistItemsRequest>,
) -> Result<Json<Changed>, ApiError> {
    check_ids(&request.item_ids)?;
    let user = caller.user.id;
    owned(&state, user, id).await?;
    let changed = db::remove_items(&state.pool, user, id, &request.item_ids).await?;
    Ok(Json(Changed { changed }))
}

#[utoipa::path(patch, path = "/api/music/playlists/{id}/items/{item_id}", security(("device_bearer" = []), ("session_cookie" = [], "csrf_token" = [])), tag = "music",
    params(ItemPath),
    request_body = MovePlaylistItemRequest,
    responses((status = 204, description = "Moved"), (status = 403, body = ErrorBody), (status = 404, body = ErrorBody)))]
pub async fn move_playlist_item(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(path): ApiPath<ItemPath>,
    ApiJson(request): ApiJson<MovePlaylistItemRequest>,
) -> Result<StatusCode, ApiError> {
    let user = caller.user.id;
    owned(&state, user, path.id).await?;
    db::move_item(
        &state.pool,
        user,
        path.id,
        path.item_id,
        request.after_item_id,
    )
    .await?;
    Ok(StatusCode::NO_CONTENT)
}
