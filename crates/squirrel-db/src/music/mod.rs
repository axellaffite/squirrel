//! Music: each user's hidden Music root (`nodes.section = 'music'`) and the
//! library built from the tags of the audio files in it.
//!
//! - Files sit flat in the root. Folder routes never reach them
//!   ([`crate::access::node`] leaves sections out); they are read through
//!   [`crate::access::music_file`].
//! - A track is visible while its node is live: trashed tracks disappear from
//!   every listing and come back on restore. Deleting a file for good deletes
//!   its track, and albums and artists left empty go with it (a trigger).
//! - Music albums and playlists are shared for reading only. A recipient sees
//!   the tracks they hold, nothing else of the owner's library.

pub mod activity;
pub mod catalog;
pub mod home;
pub mod library;
pub mod playlists;
pub mod search;

use sqlx::{PgConnection, PgPool};
use uuid::Uuid;

use crate::DbError;

/// `nodes.section` of the Music root and its files.
pub const SECTION: &str = "music";
const ROOT_NAME: &str = "Music";

/// A track is visible to `user` (bound as `$user`): theirs, or in a music
/// album or a playlist shared with them. Expects `t` to be `music_tracks`.
pub(crate) fn visible_track(user: &str) -> String {
    format!(
        "(t.owner_id = {user} \
          OR EXISTS (SELECT 1 FROM shares s \
                      WHERE s.music_album_id = t.album_id AND s.recipient_id = {user}) \
          OR EXISTS (SELECT 1 FROM playlist_items pi \
                       JOIN shares s ON s.playlist_id = pi.playlist_id \
                      WHERE pi.node_id = t.node_id AND s.recipient_id = {user}))"
    )
}

/// Creates `owner_id`'s Music root, inside the caller's transaction.
pub(crate) async fn create_root(conn: &mut PgConnection, owner_id: Uuid) -> Result<(), DbError> {
    sqlx::query(
        "INSERT INTO nodes (id, owner_id, parent_id, name, kind, section) \
         VALUES ($1, $2, NULL, $3, 'folder', $4)",
    )
    .bind(Uuid::now_v7())
    .bind(owner_id)
    .bind(ROOT_NAME)
    .bind(SECTION)
    .execute(conn)
    .await?;
    Ok(())
}

/// The id of `owner_id`'s Music root (where music is uploaded).
pub async fn root_id(pool: &PgPool, owner_id: Uuid) -> Result<Uuid, DbError> {
    sqlx::query_scalar(
        "SELECT id FROM nodes WHERE owner_id = $1 AND parent_id IS NULL AND section = $2",
    )
    .bind(owner_id)
    .bind(SECTION)
    .fetch_optional(pool)
    .await?
    .ok_or(DbError::NotFound)
}

/// Whether track `node_id` is in a music album or a playlist shared with `user_id`.
pub(crate) async fn shared_track(
    pool: &PgPool,
    user_id: Uuid,
    node_id: Uuid,
) -> Result<bool, DbError> {
    let sql = format!(
        "SELECT EXISTS (SELECT 1 FROM music_tracks t WHERE t.node_id = $1 AND {})",
        visible_track("$2")
    );
    Ok(sqlx::query_scalar(&sql)
        .bind(node_id)
        .bind(user_id)
        .fetch_one(pool)
        .await?)
}
