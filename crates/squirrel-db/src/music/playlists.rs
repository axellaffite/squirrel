//! Playlists: an owner's ordered list of their own tracks. A track may appear
//! more than once; `position` leaves gaps of [`GAP`] so inserting and moving
//! touch one row, and the list is renumbered only when two items meet.
//! Functions taking `owner_id` act only on that owner's playlists.

use sqlx::{FromRow, PgConnection, PgPool};
use time::OffsetDateTime;
use uuid::Uuid;

use super::library::{TRACK_COLUMNS, TRACK_JOINS, TrackRecord};
use crate::{DbError, Page};

/// Space left between neighbours.
pub const GAP: i64 = 1024;
/// Items one playlist may hold.
pub const MAX_ITEMS: i64 = 5000;
/// Playlists listed at most.
pub const MAX_PLAYLISTS: i64 = 1000;

#[derive(Debug, Clone, PartialEq, Eq, FromRow)]
pub struct PlaylistRecord {
    pub id: Uuid,
    pub owner_id: Uuid,
    pub name: String,
    pub created_at: OffsetDateTime,
    pub updated_at: OffsetDateTime,
    /// Live items.
    pub track_count: i64,
    pub duration_ms: i64,
    /// Covers of up to four distinct albums, in playlist order.
    pub cover_node_ids: Vec<Uuid>,
}

#[derive(Debug, Clone, PartialEq, Eq, FromRow)]
pub struct PlaylistItemRecord {
    pub item_id: Uuid,
    pub position: i64,
    #[sqlx(flatten)]
    pub track: TrackRecord,
}

const PLAYLIST_SELECT: &str = "SELECT p.id, p.owner_id, p.name, p.created_at, p.updated_at, \
       (SELECT count(*) FROM playlist_items i \
          JOIN nodes n ON n.id = i.node_id AND n.deleted_at IS NULL \
         WHERE i.playlist_id = p.id) AS track_count, \
       (SELECT COALESCE(sum(t.duration_ms), 0)::bigint FROM playlist_items i \
          JOIN music_tracks t ON t.node_id = i.node_id \
          JOIN nodes n ON n.id = i.node_id AND n.deleted_at IS NULL \
         WHERE i.playlist_id = p.id) AS duration_ms, \
       ARRAY(SELECT c.node_id FROM ( \
               SELECT DISTINCT ON (t.album_id) t.album_id, i.node_id, i.position \
                 FROM playlist_items i \
                 JOIN music_tracks t ON t.node_id = i.node_id \
                 JOIN nodes n ON n.id = i.node_id AND n.deleted_at IS NULL \
                 JOIN media m ON m.sha256 = n.blob_sha256 AND m.thumbs_state = 'ready' \
                WHERE i.playlist_id = p.id \
                ORDER BY t.album_id, i.position) c \
             ORDER BY c.position LIMIT 4) AS cover_node_ids \
  FROM playlists p";

/// `owner_id`'s playlists, most recently changed first.
pub async fn list(pool: &PgPool, owner_id: Uuid) -> Result<Vec<PlaylistRecord>, DbError> {
    let sql = format!(
        "{PLAYLIST_SELECT} WHERE p.owner_id = $1 ORDER BY p.updated_at DESC, p.id DESC LIMIT $2"
    );
    Ok(sqlx::query_as::<_, PlaylistRecord>(&sql)
        .bind(owner_id)
        .bind(MAX_PLAYLISTS)
        .fetch_all(pool)
        .await?)
}

/// Playlists `ids` whoever owns them, in the order of `ids`: only for ids
/// the caller may see.
pub async fn by_ids(pool: &PgPool, ids: &[Uuid]) -> Result<Vec<PlaylistRecord>, DbError> {
    if ids.is_empty() {
        return Ok(Vec::new());
    }
    let sql = format!("{PLAYLIST_SELECT} WHERE p.id = ANY($1)");
    let rows = sqlx::query_as::<_, PlaylistRecord>(&sql)
        .bind(ids)
        .fetch_all(pool)
        .await?;
    Ok(super::library::in_order(ids, rows, |p| p.id))
}

/// Playlist `id` (access checked by the caller).
pub async fn find(pool: &PgPool, id: Uuid) -> Result<Option<PlaylistRecord>, DbError> {
    Ok(by_ids(pool, &[id]).await?.into_iter().next())
}

pub async fn create(pool: &PgPool, owner_id: Uuid, name: &str) -> Result<Uuid, DbError> {
    let count: i64 = sqlx::query_scalar("SELECT count(*) FROM playlists WHERE owner_id = $1")
        .bind(owner_id)
        .fetch_one(pool)
        .await?;
    if count >= MAX_PLAYLISTS {
        return Err(DbError::InvalidInput("you have too many playlists"));
    }
    let id = Uuid::now_v7();
    sqlx::query("INSERT INTO playlists (id, owner_id, name) VALUES ($1, $2, $3)")
        .bind(id)
        .bind(owner_id)
        .bind(name)
        .execute(pool)
        .await?;
    Ok(id)
}

pub async fn rename(pool: &PgPool, owner_id: Uuid, id: Uuid, name: &str) -> Result<(), DbError> {
    let done = sqlx::query(
        "UPDATE playlists SET name = $3, updated_at = now() WHERE id = $1 AND owner_id = $2",
    )
    .bind(id)
    .bind(owner_id)
    .bind(name)
    .execute(pool)
    .await?;
    found(done.rows_affected())
}

pub async fn delete(pool: &PgPool, owner_id: Uuid, id: Uuid) -> Result<(), DbError> {
    let done = sqlx::query("DELETE FROM playlists WHERE id = $1 AND owner_id = $2")
        .bind(id)
        .bind(owner_id)
        .execute(pool)
        .await?;
    found(done.rows_affected())
}

/// Where a page of items resumes: after this position.
pub async fn items(
    pool: &PgPool,
    id: Uuid,
    after_position: Option<i64>,
    limit: u32,
) -> Result<Page<PlaylistItemRecord>, DbError> {
    let sql = format!(
        "SELECT i.id AS item_id, i.position, {TRACK_COLUMNS} \
           FROM playlist_items i JOIN music_tracks t ON t.node_id = i.node_id {TRACK_JOINS} \
          WHERE i.playlist_id = $1 AND ($2::bigint IS NULL OR i.position > $2) \
          ORDER BY i.position LIMIT $3"
    );
    let rows = sqlx::query_as::<_, PlaylistItemRecord>(&sql)
        .bind(id)
        .bind(after_position)
        .bind(i64::from(limit) + 1)
        .fetch_all(pool)
        .await?;
    Ok(Page::from_overfetch(rows, limit))
}

/// Adds `owner_id`'s tracks `node_ids`, in that order, after item
/// `after_item` (at the end when `None`). Tracks that are not the owner's
/// live tracks are skipped. Returns how many were added.
pub async fn add_items(
    pool: &PgPool,
    owner_id: Uuid,
    id: Uuid,
    node_ids: &[Uuid],
    after_item: Option<Uuid>,
) -> Result<u64, DbError> {
    let mut tx = pool.begin().await?;
    lock(&mut tx, owner_id, id).await?;
    let mine: Vec<Uuid> = sqlx::query_scalar(
        "SELECT t.node_id FROM music_tracks t \
           JOIN nodes n ON n.id = t.node_id AND n.deleted_at IS NULL \
          WHERE t.owner_id = $1 AND t.node_id = ANY($2)",
    )
    .bind(owner_id)
    .bind(node_ids)
    .fetch_all(&mut *tx)
    .await?;
    let adding: Vec<Uuid> = node_ids
        .iter()
        .copied()
        .filter(|n| mine.contains(n))
        .collect();
    if adding.is_empty() {
        return Ok(0);
    }
    let held: i64 =
        sqlx::query_scalar("SELECT count(*) FROM playlist_items WHERE playlist_id = $1")
            .bind(id)
            .fetch_one(&mut *tx)
            .await?;
    if held + adding.len() as i64 > MAX_ITEMS {
        return Err(DbError::InvalidInput(
            "a playlist holds at most 5000 tracks",
        ));
    }
    let positions = slots(&mut tx, id, after_item, adding.len()).await?;
    for (node_id, position) in adding.iter().zip(positions) {
        sqlx::query(
            "INSERT INTO playlist_items (id, playlist_id, owner_id, node_id, position) \
             VALUES ($1, $2, $3, $4, $5)",
        )
        .bind(Uuid::now_v7())
        .bind(id)
        .bind(owner_id)
        .bind(node_id)
        .bind(position)
        .execute(&mut *tx)
        .await?;
    }
    touch(&mut tx, id).await?;
    tx.commit().await?;
    Ok(adding.len() as u64)
}

/// Removes items `item_ids` of `owner_id`'s playlist `id`.
pub async fn remove_items(
    pool: &PgPool,
    owner_id: Uuid,
    id: Uuid,
    item_ids: &[Uuid],
) -> Result<u64, DbError> {
    let mut tx = pool.begin().await?;
    lock(&mut tx, owner_id, id).await?;
    let removed = sqlx::query("DELETE FROM playlist_items WHERE playlist_id = $1 AND id = ANY($2)")
        .bind(id)
        .bind(item_ids)
        .execute(&mut *tx)
        .await?
        .rows_affected();
    touch(&mut tx, id).await?;
    tx.commit().await?;
    Ok(removed)
}

/// Moves item `item_id` right after `after_item` (to the top when `None`).
pub async fn move_item(
    pool: &PgPool,
    owner_id: Uuid,
    id: Uuid,
    item_id: Uuid,
    after_item: Option<Uuid>,
) -> Result<(), DbError> {
    if after_item == Some(item_id) {
        return Ok(());
    }
    let mut tx = pool.begin().await?;
    lock(&mut tx, owner_id, id).await?;
    let exists: bool = sqlx::query_scalar(
        "SELECT EXISTS (SELECT 1 FROM playlist_items WHERE playlist_id = $1 AND id = $2)",
    )
    .bind(id)
    .bind(item_id)
    .fetch_one(&mut *tx)
    .await?;
    if !exists {
        return Err(DbError::NotFound);
    }
    let position = moved_position(&mut tx, id, after_item, item_id).await?;
    sqlx::query("UPDATE playlist_items SET position = $3 WHERE playlist_id = $1 AND id = $2")
        .bind(id)
        .bind(item_id)
        .bind(position)
        .execute(&mut *tx)
        .await?;
    touch(&mut tx, id).await?;
    tx.commit().await?;
    Ok(())
}

async fn lock(conn: &mut PgConnection, owner_id: Uuid, id: Uuid) -> Result<(), DbError> {
    let locked: Option<Uuid> =
        sqlx::query_scalar("SELECT id FROM playlists WHERE id = $1 AND owner_id = $2 FOR UPDATE")
            .bind(id)
            .bind(owner_id)
            .fetch_optional(conn)
            .await?;
    locked.map(|_| ()).ok_or(DbError::NotFound)
}

async fn touch(conn: &mut PgConnection, id: Uuid) -> Result<(), DbError> {
    sqlx::query("UPDATE playlists SET updated_at = now() WHERE id = $1")
        .bind(id)
        .execute(conn)
        .await?;
    Ok(())
}

/// `count` free positions after item `after_item` (at the end when `None`),
/// renumbering the list once when its neighbours are too close.
async fn slots(
    conn: &mut PgConnection,
    id: Uuid,
    after_item: Option<Uuid>,
    count: usize,
) -> Result<Vec<i64>, DbError> {
    for _ in 0..2 {
        let (low, high) = bounds(conn, id, after_item, None).await?;
        if let Some(positions) = spread(low, high, count) {
            return Ok(positions);
        }
        renumber(conn, id).await?;
    }
    Err(DbError::InvalidInput(
        "the playlist cannot hold more tracks here",
    ))
}

/// A free position for `moving` right after `after_item` (first when
/// `None`), between its future neighbours (itself left out).
async fn moved_position(
    conn: &mut PgConnection,
    id: Uuid,
    after_item: Option<Uuid>,
    moving: Uuid,
) -> Result<i64, DbError> {
    for _ in 0..2 {
        let (low, high) = bounds(conn, id, after_item, Some(moving)).await?;
        let low = match after_item {
            Some(_) => low,
            None => high.map_or(0, |high| high - 2 * GAP),
        };
        if let Some(position) = spread(low, high, 1).and_then(|p| p.first().copied()) {
            return Ok(position);
        }
        renumber(conn, id).await?;
    }
    Err(DbError::InvalidInput("the item cannot be moved here"))
}

/// The positions around the insertion point: `after_item`'s (or the last
/// one's, or 0) and the next one's, ignoring `skip`.
async fn bounds(
    conn: &mut PgConnection,
    id: Uuid,
    after_item: Option<Uuid>,
    skip: Option<Uuid>,
) -> Result<(i64, Option<i64>), DbError> {
    let low: i64 = match (after_item, skip) {
        (Some(after), _) => sqlx::query_scalar(
            "SELECT position FROM playlist_items WHERE playlist_id = $1 AND id = $2",
        )
        .bind(id)
        .bind(after)
        .fetch_optional(&mut *conn)
        .await?
        .ok_or(DbError::NotFound)?,
        // Moving to the top: before the first other item.
        (None, Some(_)) => i64::MIN,
        (None, None) => {
            sqlx::query_scalar(
                "SELECT COALESCE(max(position), 0) FROM playlist_items WHERE playlist_id = $1",
            )
            .bind(id)
            .fetch_one(&mut *conn)
            .await?
        }
    };
    let high: Option<i64> = sqlx::query_scalar(
        "SELECT min(position) FROM playlist_items \
          WHERE playlist_id = $1 AND position > $2 AND ($3::uuid IS NULL OR id <> $3)",
    )
    .bind(id)
    .bind(low)
    .bind(skip)
    .fetch_one(&mut *conn)
    .await?;
    Ok((low, high))
}

/// `count` positions strictly between `low` and `high` (open-ended at the end).
pub(crate) fn spread(low: i64, high: Option<i64>, count: usize) -> Option<Vec<i64>> {
    let count = i64::try_from(count).ok()?;
    match high {
        None => Some((1..=count).map(|i| low.saturating_add(i * GAP)).collect()),
        Some(high) => {
            let step = (high - low) / (count + 1);
            (step >= 1).then(|| (1..=count).map(|i| low + i * step).collect())
        }
    }
}

/// Spaces the items [`GAP`] apart again, keeping their order. Two steps, as
/// the position index is checked row by row.
async fn renumber(conn: &mut PgConnection, id: Uuid) -> Result<(), DbError> {
    sqlx::query("UPDATE playlist_items SET position = -position - 1 WHERE playlist_id = $1")
        .bind(id)
        .execute(&mut *conn)
        .await?;
    sqlx::query(
        "UPDATE playlist_items i SET position = r.rn * $2 \
           FROM (SELECT id, row_number() OVER (ORDER BY position DESC) AS rn \
                   FROM playlist_items WHERE playlist_id = $1) r \
          WHERE i.id = r.id",
    )
    .bind(id)
    .bind(GAP)
    .execute(&mut *conn)
    .await?;
    Ok(())
}

fn found(rows: u64) -> Result<(), DbError> {
    if rows == 0 {
        Err(DbError::NotFound)
    } else {
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn spread_appends_a_gap_apart_and_splits_a_gap_evenly() {
        assert_eq!(spread(2048, None, 2), Some(vec![3072, 4096]));
        assert_eq!(spread(0, Some(1024), 3), Some(vec![256, 512, 768]));
        assert_eq!(spread(10, Some(12), 1), Some(vec![11]));
        assert_eq!(spread(10, Some(11), 1), None);
        assert_eq!(spread(0, Some(4), 4), None);
    }
}
