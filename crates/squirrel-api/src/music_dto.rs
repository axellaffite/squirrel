//! Music: the library, playlists, favourites and plays.

use serde::{Deserialize, Serialize};
use squirrel_db::music::library::{AlbumRecord, ArtistRecord, Counts, TrackRecord};
use squirrel_db::music::playlists::PlaylistRecord;
use time::OffsetDateTime;
use utoipa::{IntoParams, ToSchema};
use uuid::Uuid;

use crate::error::ApiError;
use crate::sharing_dto::MemberDto;

/// Ids one request may name, at most.
pub const MAX_IDS: usize = 500;
/// Playlist names: 1 to this many characters.
pub const MAX_PLAYLIST_NAME: usize = 100;

#[derive(Debug, Clone, Serialize, ToSchema)]
pub struct TrackDto {
    /// The file's node id: stream it from `/api/files/{id}/content`, its cover
    /// from `/api/files/{id}/thumbnail` when `has_cover`.
    pub id: Uuid,
    pub title: String,
    pub artist_id: Uuid,
    pub artist: String,
    pub album_id: Uuid,
    pub album: String,
    pub album_artist: String,
    pub disc_no: Option<i32>,
    pub track_no: Option<i32>,
    pub duration_ms: i64,
    pub year: Option<i32>,
    pub genre: Option<String>,
    /// "mp3", "flac", "aac", "vorbis", "opus", "wav"…
    pub codec: String,
    pub bitrate_kbps: Option<i32>,
    pub size: i64,
    pub mime: Option<String>,
    /// Changes only when the content does: a cache key for downloads.
    pub content_version: String,
    pub has_cover: bool,
    #[serde(with = "time::serde::rfc3339")]
    #[schema(value_type = String, format = DateTime)]
    pub added_at: OffsetDateTime,
    /// Liked by the caller.
    pub favourite: bool,
    /// In the caller's own library (they may delete it or add it to a playlist).
    pub mine: bool,
}

impl TrackDto {
    pub fn new(track: &TrackRecord, caller: Uuid, favourite: bool) -> Self {
        Self {
            id: track.node_id,
            title: track.title.clone(),
            artist_id: track.artist_id,
            artist: track.artist.clone(),
            album_id: track.album_id,
            album: track.album.clone(),
            album_artist: track.album_artist.clone(),
            disc_no: track.disc_no,
            track_no: track.track_no,
            duration_ms: track.duration_ms,
            year: track.year,
            genre: track.genre.clone(),
            codec: track.codec.clone(),
            bitrate_kbps: track.bitrate_kbps,
            size: track.size,
            mime: track.mime.clone(),
            content_version: track.content_version.clone().unwrap_or_default(),
            has_cover: track.has_cover,
            added_at: track.added_at,
            favourite,
            mine: track.owner_id == caller,
        }
    }
}

#[derive(Debug, Clone, Serialize, ToSchema)]
pub struct MusicAlbumDto {
    pub id: Uuid,
    pub title: String,
    pub artist_id: Uuid,
    pub artist: String,
    pub year: Option<i32>,
    pub track_count: i64,
    pub duration_ms: i64,
    /// A track whose thumbnail is the album's cover.
    pub cover_id: Option<Uuid>,
    /// When its newest track was added.
    #[serde(with = "time::serde::rfc3339")]
    #[schema(value_type = String, format = DateTime)]
    pub added_at: OffsetDateTime,
    pub mine: bool,
}

impl MusicAlbumDto {
    pub fn new(album: &AlbumRecord, caller: Uuid) -> Self {
        Self {
            id: album.id,
            title: album.title.clone(),
            artist_id: album.artist_id,
            artist: album.artist.clone(),
            year: album.year,
            track_count: album.track_count,
            duration_ms: album.duration_ms,
            cover_id: album.cover_node_id,
            added_at: album.added_at,
            mine: album.owner_id == caller,
        }
    }
}

#[derive(Debug, Serialize, ToSchema)]
pub struct MusicAlbumDetail {
    pub album: MusicAlbumDto,
    /// In album order.
    pub tracks: Vec<TrackDto>,
    pub favourite: bool,
    /// Who shared it, when it is not the caller's.
    pub shared_by: Option<MemberDto>,
}

#[derive(Debug, Clone, Serialize, ToSchema)]
pub struct ArtistDto {
    pub id: Uuid,
    pub name: String,
    pub album_count: i64,
    pub track_count: i64,
    pub cover_id: Option<Uuid>,
}

impl From<&ArtistRecord> for ArtistDto {
    fn from(artist: &ArtistRecord) -> Self {
        Self {
            id: artist.id,
            name: artist.name.clone(),
            album_count: artist.album_count,
            track_count: artist.track_count,
            cover_id: artist.cover_node_id,
        }
    }
}

#[derive(Debug, Serialize, ToSchema)]
pub struct ArtistDetail {
    pub artist: ArtistDto,
    /// By title.
    pub albums: Vec<MusicAlbumDto>,
}

#[derive(Debug, Clone, Serialize, ToSchema)]
pub struct PlaylistDto {
    pub id: Uuid,
    pub name: String,
    pub track_count: i64,
    pub duration_ms: i64,
    /// Up to four tracks whose thumbnails make the cover mosaic.
    pub cover_ids: Vec<Uuid>,
    #[serde(with = "time::serde::rfc3339")]
    #[schema(value_type = String, format = DateTime)]
    pub created_at: OffsetDateTime,
    #[serde(with = "time::serde::rfc3339")]
    #[schema(value_type = String, format = DateTime)]
    pub updated_at: OffsetDateTime,
    pub mine: bool,
    /// Who shared it, when it is not the caller's.
    pub shared_by: Option<MemberDto>,
}

impl PlaylistDto {
    pub fn new(playlist: &PlaylistRecord, caller: Uuid, shared_by: Option<MemberDto>) -> Self {
        Self {
            id: playlist.id,
            name: playlist.name.clone(),
            track_count: playlist.track_count,
            duration_ms: playlist.duration_ms,
            cover_ids: playlist.cover_node_ids.clone(),
            created_at: playlist.created_at,
            updated_at: playlist.updated_at,
            mine: playlist.owner_id == caller,
            shared_by,
        }
    }
}

#[derive(Debug, Serialize, ToSchema)]
pub struct PlaylistItemDto {
    /// The item (a track may appear more than once).
    pub item_id: Uuid,
    pub track: TrackDto,
}

#[derive(Debug, Serialize, ToSchema)]
pub struct PlaylistItemsPage {
    /// In playlist order.
    pub items: Vec<PlaylistItemDto>,
    pub next_cursor: Option<String>,
}

#[derive(Debug, Serialize, ToSchema)]
pub struct AlbumPage {
    pub items: Vec<MusicAlbumDto>,
    pub next_cursor: Option<String>,
}

#[derive(Debug, Serialize, ToSchema)]
pub struct ArtistPage {
    pub items: Vec<ArtistDto>,
    pub next_cursor: Option<String>,
}

#[derive(Debug, Serialize, ToSchema)]
pub struct TrackPage {
    pub items: Vec<TrackDto>,
    pub next_cursor: Option<String>,
}

#[derive(Debug, Clone, Copy, Serialize, ToSchema)]
pub struct MusicCounts {
    pub tracks: i64,
    pub albums: i64,
    pub artists: i64,
    /// Files uploaded but not in the library yet (being read).
    pub pending: i64,
}

impl MusicCounts {
    pub fn new(counts: Counts, pending: i64) -> Self {
        Self {
            tracks: counts.tracks,
            albums: counts.albums,
            artists: counts.artists,
            pending,
        }
    }
}

/// A music album or a playlist shared with the caller.
#[derive(Debug, Serialize, ToSchema)]
pub struct SharedMusicDto {
    pub album: Option<MusicAlbumDto>,
    pub playlist: Option<PlaylistDto>,
    pub shared_by: MemberDto,
}

#[derive(Debug, Serialize, ToSchema)]
pub struct MusicOverview {
    /// Upload music into this folder (`POST /api/uploads` with it as `parent_id`).
    pub upload_folder_id: Uuid,
    pub counts: MusicCounts,
    pub recently_added: Vec<MusicAlbumDto>,
    pub recently_played: Vec<MusicAlbumDto>,
    pub favourite_albums: Vec<MusicAlbumDto>,
    pub favourite_tracks: Vec<TrackDto>,
    /// The caller's playlists, most recently changed first.
    pub playlists: Vec<PlaylistDto>,
    pub shared: Vec<SharedMusicDto>,
}

#[derive(Debug, Serialize, ToSchema)]
pub struct MusicSearchResults {
    pub artists: Vec<ArtistDto>,
    pub albums: Vec<MusicAlbumDto>,
    pub tracks: Vec<TrackDto>,
}

#[derive(Debug, Clone, Copy, Default, Deserialize, ToSchema)]
#[serde(rename_all = "snake_case")]
pub enum MusicSort {
    /// Alphabetical.
    #[default]
    Title,
    /// Newest first.
    Recent,
}

#[derive(Debug, Deserialize, IntoParams)]
#[into_params(parameter_in = Query)]
pub struct AlbumsQuery {
    pub artist_id: Option<Uuid>,
    #[param(inline)]
    pub sort: Option<MusicSort>,
    pub cursor: Option<String>,
    /// Default 100, at most 500.
    pub limit: Option<u32>,
}

#[derive(Debug, Deserialize, IntoParams)]
#[into_params(parameter_in = Query)]
pub struct TracksQuery {
    #[param(inline)]
    pub sort: Option<MusicSort>,
    pub cursor: Option<String>,
    /// Default 100, at most 500.
    pub limit: Option<u32>,
}

#[derive(Debug, Deserialize, IntoParams)]
#[into_params(parameter_in = Query)]
pub struct PageQuery {
    pub cursor: Option<String>,
    /// Default 100, at most 500.
    pub limit: Option<u32>,
}

#[derive(Debug, Deserialize, IntoParams)]
#[into_params(parameter_in = Query)]
pub struct MusicSearchQuery {
    /// At most 200 characters; words of 2 characters and more count.
    pub q: String,
}

#[derive(Debug, Deserialize, ToSchema)]
pub struct PlaylistNameRequest {
    /// 1 to 100 characters.
    pub name: String,
}

impl PlaylistNameRequest {
    pub fn name(&self) -> Result<String, ApiError> {
        let name = self.name.trim();
        let length = name.chars().count();
        if length == 0 || length > MAX_PLAYLIST_NAME || name.chars().any(char::is_control) {
            return Err(ApiError::Validation(
                "a playlist name has 1 to 100 characters".into(),
            ));
        }
        Ok(name.to_owned())
    }
}

#[derive(Debug, Deserialize, ToSchema)]
pub struct AddPlaylistItemsRequest {
    /// Tracks of your library, in the order to add them (1 to 500).
    pub track_ids: Vec<Uuid>,
    /// Insert after this item; at the end when absent.
    pub after_item_id: Option<Uuid>,
}

#[derive(Debug, Deserialize, ToSchema)]
pub struct RemovePlaylistItemsRequest {
    /// 1 to 500 items.
    pub item_ids: Vec<Uuid>,
}

#[derive(Debug, Deserialize, ToSchema)]
pub struct MovePlaylistItemRequest {
    /// Move right after this item; to the top when absent.
    pub after_item_id: Option<Uuid>,
}

#[derive(Debug, Deserialize, ToSchema)]
pub struct DeleteTracksRequest {
    /// Your tracks to move to the trash (1 to 500).
    pub track_ids: Vec<Uuid>,
}

#[derive(Debug, Deserialize, ToSchema)]
pub struct PlayDto {
    pub track_id: Uuid,
    #[serde(with = "time::serde::rfc3339")]
    #[schema(value_type = String, format = DateTime)]
    pub played_at: OffsetDateTime,
}

#[derive(Debug, Deserialize, ToSchema)]
pub struct RecordPlaysRequest {
    /// 1 to 500 plays. Tracks you can no longer play are ignored.
    pub plays: Vec<PlayDto>,
}

#[derive(Debug, Serialize, ToSchema)]
pub struct Changed {
    /// How many items were actually changed.
    pub changed: u64,
}

/// `ids` holds 1 to [`MAX_IDS`] ids.
pub fn check_ids<T>(ids: &[T]) -> Result<(), ApiError> {
    if ids.is_empty() || ids.len() > MAX_IDS {
        return Err(ApiError::Validation(format!("give 1 to {MAX_IDS} ids")));
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn playlist_names_are_trimmed_and_bounded() {
        let named = |name: &str| PlaylistNameRequest { name: name.into() }.name();
        assert_eq!(named("  Road trip ").unwrap(), "Road trip");
        assert!(named("   ").is_err());
        assert!(named(&"x".repeat(101)).is_err());
        assert!(named("a\u{0}b").is_err());
        assert_eq!(named(&"é".repeat(100)).unwrap().chars().count(), 100);
    }

    #[test]
    fn id_lists_are_bounded() {
        assert!(check_ids::<Uuid>(&[]).is_err());
        assert!(check_ids(&[Uuid::nil()]).is_ok());
        assert!(check_ids(&vec![Uuid::nil(); MAX_IDS + 1]).is_err());
    }
}
