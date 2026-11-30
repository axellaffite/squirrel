//! Sharing folders, files and albums with other accounts of this instance.
//! Only the owner shares, lists and changes shares; a recipient may leave one.

use std::collections::HashMap;

use axum::Json;
use axum::extract::State;
use axum::http::StatusCode;
use squirrel_core::Username;
use squirrel_db::access::Access;
use squirrel_db::shares::{self, ShareRecord, Subject};
use squirrel_db::{albums, media, nodes, users};
use uuid::Uuid;

use crate::access;
use crate::error::{ApiError, ErrorBody};
use crate::extract::Caller;
use crate::files_dto::NodeDto;
use crate::input::{ApiJson, ApiPath, ApiQuery};
use crate::music_dto::{MusicAlbumDto, PlaylistDto};
use crate::routes::albums::{Viewpoint, dtos};
use crate::routes::notifications::announce_share;
use crate::sharing_dto::{
    CreateShareRequest, MemberDto, ShareDto, SharePermission, ShareSubjectRef, SharedByMeDto,
    SharedItemDto,
};
use crate::state::AppState;
use squirrel_db::music::library as music_library;
use squirrel_db::music::playlists as music_playlists;

/// The subject's owner and the caller's access to it (`not_found` without any).
pub(crate) async fn subject_access(
    state: &AppState,
    user: Uuid,
    subject: Subject,
) -> Result<(Uuid, Access), ApiError> {
    Ok(match subject {
        Subject::Node(id) => {
            let found = access::node(state, user, id).await?;
            (found.node.owner_id, found.access)
        }
        Subject::Album(id) => {
            let found = access::album(state, user, id).await?;
            (found.owner_id, found.access)
        }
        Subject::MusicAlbum(id) => {
            let found = access::music_album(state, user, id).await?;
            (found.owner_id, found.access)
        }
        Subject::Playlist(id) => {
            let found = access::playlist(state, user, id).await?;
            (found.owner_id, found.access)
        }
    })
}

/// `subject`, checked to be the caller's own.
async fn owned_subject(state: &AppState, user: Uuid, subject: Subject) -> Result<(), ApiError> {
    let (_, access) = subject_access(state, user, subject).await?;
    access::require_owner(access)
}

#[utoipa::path(post, path = "/api/shares", security(("device_bearer" = []), ("session_cookie" = [], "csrf_token" = [])), tag = "sharing",
    request_body = CreateShareRequest,
    responses(
        (status = 201, body = ShareDto, description = "Shared, or the existing share's permission changed. Lowering an album share to read removes the photos that person added"),
        (status = 403, body = ErrorBody, description = "Only the owner shares"),
        (status = 404, body = ErrorBody),
        (status = 422, body = ErrorBody, description = "No such account, or yourself"),
    ))]
pub async fn create_share(
    State(state): State<AppState>,
    caller: Caller,
    ApiJson(request): ApiJson<CreateShareRequest>,
) -> Result<(StatusCode, Json<ShareDto>), ApiError> {
    let subject = request.subject.subject()?;
    if subject.is_music() && request.permission == SharePermission::Write {
        return Err(ApiError::Validation(
            "music is shared for reading only".into(),
        ));
    }
    owned_subject(&state, caller.user.id, subject).await?;
    let no_account = || ApiError::Validation("there is no account with this username".into());
    let username = Username::parse(request.username.trim()).map_err(|_| no_account())?;
    let recipient = users::find_by_username(&state.pool, &username)
        .await?
        .filter(|user| user.disabled_at.is_none())
        .ok_or_else(no_account)?;
    if recipient.id == caller.user.id {
        return Err(ApiError::Validation(
            "this is already yours: share it with someone else".into(),
        ));
    }
    let id = shares::upsert(
        &state.pool,
        caller.user.id,
        subject,
        recipient.id,
        request.permission.into(),
    )
    .await?;
    let share = shares::find(&state.pool, id)
        .await?
        .ok_or(ApiError::NotFound)?;
    tracing::info!(user_id = %caller.user.id, share_id = %id, "shared");
    announce_share(&state, id).await;
    Ok((StatusCode::CREATED, Json(ShareDto::from(&share))))
}

#[utoipa::path(get, path = "/api/shares", security(("device_bearer" = []), ("session_cookie" = [])), tag = "sharing",
    params(ShareSubjectRef),
    responses(
        (status = 200, body = Vec<ShareDto>, description = "The people it is shared with, in sharing order"),
        (status = 403, body = ErrorBody, description = "Only the owner sees who it is shared with"),
        (status = 404, body = ErrorBody),
        (status = 422, body = ErrorBody),
    ))]
pub async fn list_shares(
    State(state): State<AppState>,
    caller: Caller,
    ApiQuery(subject): ApiQuery<ShareSubjectRef>,
) -> Result<Json<Vec<ShareDto>>, ApiError> {
    let subject = subject.subject()?;
    owned_subject(&state, caller.user.id, subject).await?;
    let list = shares::for_subject(&state.pool, subject).await?;
    Ok(Json(list.iter().map(ShareDto::from).collect()))
}

#[utoipa::path(delete, path = "/api/shares/{id}", security(("device_bearer" = []), ("session_cookie" = [], "csrf_token" = [])), tag = "sharing",
    params(("id" = Uuid, Path, description = "Share id")),
    responses(
        (status = 204, description = "Stopped sharing (owner) or left (recipient). An album recipient's photos leave the album"),
        (status = 404, body = ErrorBody),
    ))]
pub async fn delete_share(
    State(state): State<AppState>,
    caller: Caller,
    ApiPath(id): ApiPath<Uuid>,
) -> Result<StatusCode, ApiError> {
    if shares::delete(&state.pool, caller.user.id, id).await? {
        tracing::info!(user_id = %caller.user.id, share_id = %id, "share removed");
        Ok(StatusCode::NO_CONTENT)
    } else {
        Err(ApiError::NotFound)
    }
}

#[utoipa::path(get, path = "/api/shared-with-me", security(("device_bearer" = []), ("session_cookie" = [])), tag = "sharing",
    responses((status = 200, body = Vec<SharedItemDto>, description = "Newest first, at most 1000")))]
pub async fn shared_with_me(
    State(state): State<AppState>,
    caller: Caller,
) -> Result<Json<Vec<SharedItemDto>>, ApiError> {
    let list = shares::shared_with(&state.pool, caller.user.id).await?;
    let mut nodes = node_dtos(&state, &list, Side::Recipient).await?;
    let mut albums = album_dtos(&state, &list, Side::Recipient).await?;
    let mut music = MusicDtos::load(&state, caller.user.id, &list).await?;
    let items = list
        .iter()
        .filter_map(|share| {
            let node = share.node_id.and_then(|id| nodes.remove(&id));
            let album = share.album_id.and_then(|id| albums.remove(&id));
            let (music_album, playlist) = music.take(share, Some(owner_of(share)));
            // A subject trashed or deleted meanwhile is left out.
            let found =
                node.is_some() || album.is_some() || music_album.is_some() || playlist.is_some();
            found.then(|| SharedItemDto {
                share_id: share.id,
                owner: owner_of(share),
                permission: share.permission().into(),
                shared_at: share.created_at,
                node,
                album,
                music_album,
                playlist,
            })
        })
        .collect();
    Ok(Json(items))
}

#[utoipa::path(get, path = "/api/shared-by-me", security(("device_bearer" = []), ("session_cookie" = [])), tag = "sharing",
    responses((status = 200, body = Vec<SharedByMeDto>, description = "The caller's shared folders, files and albums, most recently shared first (from the newest 1000 shares)")))]
pub async fn shared_by_me(
    State(state): State<AppState>,
    caller: Caller,
) -> Result<Json<Vec<SharedByMeDto>>, ApiError> {
    let list = shares::shared_by(&state.pool, caller.user.id).await?;
    let mut nodes = node_dtos(&state, &list, Side::Owner).await?;
    let mut albums = album_dtos(&state, &list, Side::Owner).await?;
    let mut music = MusicDtos::load(&state, caller.user.id, &list).await?;
    let items = by_subject(&list)
        .into_iter()
        .filter_map(|(newest, people)| {
            let node = newest.node_id.and_then(|id| nodes.remove(&id));
            let album = newest.album_id.and_then(|id| albums.remove(&id));
            let (music_album, playlist) = music.take(newest, None);
            // A subject deleted meanwhile is left out.
            let found =
                node.is_some() || album.is_some() || music_album.is_some() || playlist.is_some();
            found.then(|| SharedByMeDto {
                node,
                album,
                music_album,
                playlist,
                people: people.into_iter().map(ShareDto::from).collect(),
                shared_at: newest.created_at,
            })
        })
        .collect();
    Ok(Json(items))
}

/// `list` (newest first) grouped by subject: each subject's newest share, in
/// that order, with all its shares oldest first.
fn by_subject(list: &[ShareRecord]) -> Vec<(&ShareRecord, Vec<&ShareRecord>)> {
    let mut groups: Vec<(&ShareRecord, Vec<&ShareRecord>)> = Vec::new();
    let mut index: HashMap<Subject, usize> = HashMap::new();
    for share in list {
        let key = share.subject();
        match index.get(&key) {
            Some(&at) => groups[at].1.push(share),
            None => {
                index.insert(key, groups.len());
                groups.push((share, vec![share]));
            }
        }
    }
    groups
        .into_iter()
        .map(|(newest, people)| (newest, people.into_iter().rev().collect()))
        .collect()
}

/// Which side of the shares the caller is on.
#[derive(Clone, Copy, PartialEq, Eq)]
enum Side {
    Owner,
    Recipient,
}

fn owner_of(share: &ShareRecord) -> MemberDto {
    MemberDto {
        username: share.person_username.clone(),
        display_name: share.person_display_name.clone(),
    }
}

async fn node_dtos(
    state: &AppState,
    list: &[ShareRecord],
    side: Side,
) -> Result<HashMap<Uuid, NodeDto>, ApiError> {
    let ids: Vec<Uuid> = list.iter().filter_map(|share| share.node_id).collect();
    let records = nodes::find_live_many(&state.pool, &ids).await?;
    let hashes: Vec<String> = records
        .iter()
        .filter_map(|node| node.blob_sha256.clone())
        .collect();
    let thumbnails = media::thumbnails_for(&state.pool, &hashes).await?;
    Ok(records
        .iter()
        .map(|node| {
            let dto = NodeDto::with_thumbnails(node, &thumbnails);
            // The owner's folder holding a shared item stays private.
            let dto = match side {
                Side::Owner => dto,
                Side::Recipient => NodeDto {
                    parent_id: None,
                    ..dto
                },
            };
            (node.id, dto)
        })
        .collect())
}

async fn album_dtos(
    state: &AppState,
    list: &[ShareRecord],
    side: Side,
) -> Result<HashMap<Uuid, crate::albums_dto::AlbumDto>, ApiError> {
    let shares_by_album: HashMap<Uuid, &ShareRecord> = list
        .iter()
        .filter_map(|share| share.album_id.map(|id| (id, share)))
        .collect();
    let ids: Vec<Uuid> = shares_by_album.keys().copied().collect();
    let records: Vec<_> = albums::find_many(&state.pool, &ids)
        .await?
        .into_iter()
        .filter_map(|record| {
            let share = shares_by_album.get(&record.id)?;
            let viewpoint = match side {
                Side::Owner => Viewpoint::OWNER,
                Side::Recipient => Viewpoint {
                    access: share.permission().access(),
                    shared_by: Some(owner_of(share)),
                },
            };
            Some((record, viewpoint))
        })
        .collect();
    Ok(dtos(state, &records)
        .await?
        .into_iter()
        .map(|album| (album.id, album))
        .collect())
}

/// The music albums and playlists of a list of shares, as the caller sees them.
struct MusicDtos {
    albums: HashMap<Uuid, MusicAlbumDto>,
    playlists: HashMap<Uuid, squirrel_db::music::playlists::PlaylistRecord>,
    caller: Uuid,
}

impl MusicDtos {
    async fn load(state: &AppState, caller: Uuid, list: &[ShareRecord]) -> Result<Self, ApiError> {
        let album_ids: Vec<Uuid> = list.iter().filter_map(|s| s.music_album_id).collect();
        let playlist_ids: Vec<Uuid> = list.iter().filter_map(|s| s.playlist_id).collect();
        let albums = music_library::albums_by_ids(&state.pool, &album_ids)
            .await?
            .iter()
            .map(|album| (album.id, MusicAlbumDto::new(album, caller)))
            .collect();
        let playlists = music_playlists::by_ids(&state.pool, &playlist_ids)
            .await?
            .into_iter()
            .map(|playlist| (playlist.id, playlist))
            .collect();
        Ok(Self {
            albums,
            playlists,
            caller,
        })
    }

    /// The music album or playlist of `share` (a copy: a subject may be
    /// shared with several people).
    fn take(
        &mut self,
        share: &ShareRecord,
        shared_by: Option<MemberDto>,
    ) -> (Option<MusicAlbumDto>, Option<PlaylistDto>) {
        let album = share
            .music_album_id
            .and_then(|id| self.albums.get(&id).cloned());
        let playlist = share.playlist_id.and_then(|id| {
            self.playlists
                .get(&id)
                .map(|p| PlaylistDto::new(p, self.caller, shared_by))
        });
        (album, playlist)
    }
}
