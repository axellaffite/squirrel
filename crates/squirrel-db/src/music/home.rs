//! The rows of the Music home, and the music shared with a listener.

use sqlx::{FromRow, PgPool};
use time::OffsetDateTime;
use uuid::Uuid;

use super::library::{AlbumRecord, Cursor, Sort, albums, albums_by_ids};
use super::playlists::{self, PlaylistRecord};
use crate::DbError;

/// Items per home row.
pub const ROW_ITEMS: u32 = 20;

/// `owner_id`'s albums, newest addition first.
pub async fn recently_added(pool: &PgPool, owner_id: Uuid) -> Result<Vec<AlbumRecord>, DbError> {
    Ok(albums(
        pool,
        owner_id,
        None,
        Sort::Recent,
        None::<&Cursor>,
        ROW_ITEMS,
    )
    .await?
    .items)
}

/// A music album or playlist shared with a listener, with who shared it.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum SharedMusic {
    Album {
        album: AlbumRecord,
        by: Sharer,
    },
    Playlist {
        playlist: PlaylistRecord,
        by: Sharer,
    },
}

#[derive(Debug, Clone, PartialEq, Eq, FromRow)]
pub struct Sharer {
    pub username: String,
    pub display_name: String,
}

/// Music albums (with a live track) and playlists shared with `user_id` by
/// enabled accounts, newest share first.
pub async fn shared_with(
    pool: &PgPool,
    user_id: Uuid,
    limit: i64,
) -> Result<Vec<SharedMusic>, DbError> {
    #[derive(FromRow)]
    struct Row {
        music_album_id: Option<Uuid>,
        playlist_id: Option<Uuid>,
        #[sqlx(flatten)]
        by: Sharer,
        #[allow(dead_code)]
        created_at: OffsetDateTime,
    }
    let rows = sqlx::query_as::<_, Row>(
        "SELECT s.music_album_id, s.playlist_id, u.username, u.display_name, s.created_at \
           FROM shares s JOIN users u ON u.id = s.owner_id \
          WHERE s.recipient_id = $1 AND u.disabled_at IS NULL \
            AND (s.music_album_id IS NOT NULL OR s.playlist_id IS NOT NULL) \
          ORDER BY s.created_at DESC, s.id DESC LIMIT $2",
    )
    .bind(user_id)
    .bind(limit)
    .fetch_all(pool)
    .await?;
    let album_ids: Vec<Uuid> = rows.iter().filter_map(|r| r.music_album_id).collect();
    let playlist_ids: Vec<Uuid> = rows.iter().filter_map(|r| r.playlist_id).collect();
    let mut found_albums = albums_by_ids(pool, &album_ids).await?.into_iter();
    let mut found_playlists = playlists::by_ids(pool, &playlist_ids).await?.into_iter();
    let mut next_album = found_albums.next();
    let mut next_playlist = found_playlists.next();
    let mut shared = Vec::with_capacity(rows.len());
    for row in rows {
        if let Some(id) = row.music_album_id {
            if next_album.as_ref().is_some_and(|album| album.id == id) {
                let album = next_album.take().expect("checked above");
                next_album = found_albums.next();
                shared.push(SharedMusic::Album { album, by: row.by });
            }
        } else if let Some(id) = row.playlist_id
            && next_playlist
                .as_ref()
                .is_some_and(|playlist| playlist.id == id)
        {
            let playlist = next_playlist.take().expect("checked above");
            next_playlist = found_playlists.next();
            shared.push(SharedMusic::Playlist {
                playlist,
                by: row.by,
            });
        }
    }
    Ok(shared)
}
