//! What one listener does: favourite tracks and albums, and plays. Only on
//! tracks and albums they may see (their own, or shared with them).

use sqlx::PgPool;
use time::{Duration, OffsetDateTime};
use uuid::Uuid;

use super::library::{AlbumRecord, TRACK_COLUMNS, TRACK_FROM, TrackRecord, albums_by_ids};
use super::visible_track;
use crate::DbError;

/// Plays sent in one batch, at most.
pub const MAX_PLAYS: usize = 500;
/// Favourites listed per kind, at most.
pub const MAX_FAVOURITES: i64 = 500;
/// Plays are kept this long.
pub const PLAYS_KEPT: Duration = Duration::days(365);

/// The albums `user_id` may see: theirs, or shared with them (`al` is `music_albums`).
fn visible_album() -> &'static str {
    "(al.owner_id = $1 OR EXISTS (SELECT 1 FROM shares s \
                                   WHERE s.music_album_id = al.id AND s.recipient_id = $1))"
}

/// Likes (or unlikes) track `node_id`. `false`: not a track they may see.
pub async fn set_favourite_track(
    pool: &PgPool,
    user_id: Uuid,
    node_id: Uuid,
    favourite: bool,
) -> Result<bool, DbError> {
    if !favourite {
        sqlx::query("DELETE FROM music_favourites WHERE user_id = $1 AND node_id = $2")
            .bind(user_id)
            .bind(node_id)
            .execute(pool)
            .await?;
        return Ok(true);
    }
    let sql = format!(
        "INSERT INTO music_favourites (user_id, node_id) \
         SELECT $1, t.node_id {TRACK_FROM} WHERE t.node_id = $2 AND {} \
         ON CONFLICT (user_id, node_id) WHERE node_id IS NOT NULL DO NOTHING \
         RETURNING 1",
        visible_track("$1")
    );
    let inserted: Option<i32> = sqlx::query_scalar(&sql)
        .bind(user_id)
        .bind(node_id)
        .fetch_optional(pool)
        .await?;
    Ok(inserted.is_some() || is_favourite_track(pool, user_id, node_id).await?)
}

async fn is_favourite_track(pool: &PgPool, user_id: Uuid, node_id: Uuid) -> Result<bool, DbError> {
    Ok(sqlx::query_scalar(
        "SELECT EXISTS (SELECT 1 FROM music_favourites WHERE user_id = $1 AND node_id = $2)",
    )
    .bind(user_id)
    .bind(node_id)
    .fetch_one(pool)
    .await?)
}

/// Likes (or unlikes) music album `album_id`. `false`: not one they may see.
pub async fn set_favourite_album(
    pool: &PgPool,
    user_id: Uuid,
    album_id: Uuid,
    favourite: bool,
) -> Result<bool, DbError> {
    if !favourite {
        sqlx::query("DELETE FROM music_favourites WHERE user_id = $1 AND album_id = $2")
            .bind(user_id)
            .bind(album_id)
            .execute(pool)
            .await?;
        return Ok(true);
    }
    let sql = format!(
        "SELECT EXISTS (SELECT 1 FROM music_albums al WHERE al.id = $2 AND {})",
        visible_album()
    );
    let visible: bool = sqlx::query_scalar(&sql)
        .bind(user_id)
        .bind(album_id)
        .fetch_one(pool)
        .await?;
    if visible {
        sqlx::query(
            "INSERT INTO music_favourites (user_id, album_id) VALUES ($1, $2) \
             ON CONFLICT (user_id, album_id) WHERE album_id IS NOT NULL DO NOTHING",
        )
        .bind(user_id)
        .bind(album_id)
        .execute(pool)
        .await?;
    }
    Ok(visible)
}

/// Of `node_ids`, the tracks `user_id` likes.
pub async fn favourite_tracks_among(
    pool: &PgPool,
    user_id: Uuid,
    node_ids: &[Uuid],
) -> Result<Vec<Uuid>, DbError> {
    if node_ids.is_empty() {
        return Ok(Vec::new());
    }
    Ok(sqlx::query_scalar(
        "SELECT node_id FROM music_favourites WHERE user_id = $1 AND node_id = ANY($2)",
    )
    .bind(user_id)
    .bind(node_ids)
    .fetch_all(pool)
    .await?)
}

/// Whether `user_id` likes album `album_id`.
pub async fn is_favourite_album(
    pool: &PgPool,
    user_id: Uuid,
    album_id: Uuid,
) -> Result<bool, DbError> {
    Ok(sqlx::query_scalar(
        "SELECT EXISTS (SELECT 1 FROM music_favourites WHERE user_id = $1 AND album_id = $2)",
    )
    .bind(user_id)
    .bind(album_id)
    .fetch_one(pool)
    .await?)
}

/// The live tracks `user_id` likes and may still see, newest like first.
pub async fn favourite_tracks(
    pool: &PgPool,
    user_id: Uuid,
    limit: i64,
) -> Result<Vec<TrackRecord>, DbError> {
    let sql = format!(
        "SELECT {TRACK_COLUMNS} FROM music_favourites f \
           JOIN music_tracks t ON t.node_id = f.node_id {} \
          WHERE f.user_id = $1 AND {} \
          ORDER BY f.created_at DESC, t.node_id LIMIT $2",
        super::library::TRACK_JOINS,
        visible_track("$1")
    );
    Ok(sqlx::query_as::<_, TrackRecord>(&sql)
        .bind(user_id)
        .bind(limit.min(MAX_FAVOURITES))
        .fetch_all(pool)
        .await?)
}

/// The albums `user_id` likes and may still see, newest like first.
pub async fn favourite_albums(
    pool: &PgPool,
    user_id: Uuid,
    limit: i64,
) -> Result<Vec<AlbumRecord>, DbError> {
    let sql = format!(
        "SELECT al.id FROM music_favourites f JOIN music_albums al ON al.id = f.album_id \
          WHERE f.user_id = $1 AND {} ORDER BY f.created_at DESC LIMIT $2",
        visible_album()
    );
    let ids: Vec<Uuid> = sqlx::query_scalar(&sql)
        .bind(user_id)
        .bind(limit.min(MAX_FAVOURITES))
        .fetch_all(pool)
        .await?;
    albums_by_ids(pool, &ids).await
}

/// Records plays (track, when). Tracks `user_id` may not see are ignored, and
/// so is the same play sent twice. Returns how many were recorded.
pub async fn record_plays(
    pool: &PgPool,
    user_id: Uuid,
    plays: &[(Uuid, OffsetDateTime)],
) -> Result<u64, DbError> {
    if plays.is_empty() {
        return Ok(0);
    }
    if plays.len() > MAX_PLAYS {
        return Err(DbError::InvalidInput("at most 500 plays at once"));
    }
    let (nodes, times): (Vec<Uuid>, Vec<OffsetDateTime>) = plays.iter().copied().unzip();
    let sql = format!(
        "INSERT INTO music_plays (id, user_id, node_id, played_at) \
         SELECT gen_random_uuid(), $1, p.node_id, p.played_at \
           FROM unnest($2::uuid[], $3::timestamptz[]) AS p (node_id, played_at) \
           JOIN music_tracks t ON t.node_id = p.node_id \
          WHERE {} \
         ON CONFLICT (user_id, node_id, played_at) DO NOTHING",
        visible_track("$1")
    );
    Ok(sqlx::query(&sql)
        .bind(user_id)
        .bind(nodes)
        .bind(times)
        .execute(pool)
        .await?
        .rows_affected())
}

/// The albums of the tracks `user_id` played last, most recent first, among
/// those they may see.
pub async fn recently_played_albums(
    pool: &PgPool,
    user_id: Uuid,
    limit: i64,
) -> Result<Vec<AlbumRecord>, DbError> {
    let sql = format!(
        "SELECT al.id FROM music_plays p \
           JOIN music_tracks t ON t.node_id = p.node_id \
           JOIN nodes n ON n.id = t.node_id AND n.deleted_at IS NULL \
           JOIN music_albums al ON al.id = t.album_id \
          WHERE p.user_id = $1 AND {} \
          GROUP BY al.id ORDER BY max(p.played_at) DESC LIMIT $2",
        visible_album()
    );
    let ids: Vec<Uuid> = sqlx::query_scalar(&sql)
        .bind(user_id)
        .bind(limit)
        .fetch_all(pool)
        .await?;
    albums_by_ids(pool, &ids).await
}

/// Forgets plays older than [`PLAYS_KEPT`]. Returns how many.
pub async fn purge_old_plays(pool: &PgPool) -> Result<u64, DbError> {
    Ok(
        sqlx::query("DELETE FROM music_plays WHERE played_at < now() - $1::interval")
            .bind(PLAYS_KEPT)
            .execute(pool)
            .await?
            .rows_affected(),
    )
}
