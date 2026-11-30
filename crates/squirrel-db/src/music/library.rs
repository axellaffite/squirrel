//! Reading the library: tracks, albums and artists, only live tracks.
//! Functions taking an `owner_id` list that owner's library; the others expect
//! the caller to have checked access ([`crate::access`]).

use sqlx::{FromRow, PgPool, Postgres, QueryBuilder};
use time::OffsetDateTime;
use uuid::Uuid;

use crate::{DbError, Page};

/// Tracks of one album or playlist page, at most.
pub const MAX_ALBUM_TRACKS: i64 = 2000;
/// Albums of one artist, at most.
pub const MAX_ARTIST_ALBUMS: i64 = 500;

macro_rules! track_joins {
    () => {
        "JOIN nodes n ON n.id = t.node_id AND n.deleted_at IS NULL \
         JOIN music_artists ar ON ar.id = t.artist_id \
         JOIN music_albums al ON al.id = t.album_id \
         JOIN music_artists aa ON aa.id = al.artist_id \
         LEFT JOIN media m ON m.sha256 = n.blob_sha256"
    };
}

/// The joins giving a live track `t` (`music_tracks`) its names; `n` is its node.
pub(crate) const TRACK_JOINS: &str = track_joins!();
/// Live tracks with their names. `t` is `music_tracks`, `n` its node.
pub(crate) const TRACK_FROM: &str = concat!("FROM music_tracks t ", track_joins!());

pub(crate) const TRACK_COLUMNS: &str = "t.node_id, t.owner_id, t.title, t.artist_id, \
     ar.name AS artist, t.album_id, al.title AS album, al.artist_id AS album_artist_id, \
     aa.name AS album_artist, t.disc_no, t.track_no, t.duration_ms, t.year, t.genre, t.codec, \
     t.bitrate_kbps, t.added_at, n.size, n.mime, n.blob_sha256 AS content_version, \
     COALESCE(m.thumbs_state = 'ready', false) AS has_cover, lower(t.title) AS sort_key";

/// Track order inside an album.
pub(crate) const ALBUM_ORDER: &str =
    "t.disc_no NULLS LAST, t.track_no NULLS LAST, lower(t.title), t.node_id";

#[derive(Debug, Clone, PartialEq, Eq, FromRow)]
pub struct TrackRecord {
    pub node_id: Uuid,
    pub owner_id: Uuid,
    pub title: String,
    pub artist_id: Uuid,
    pub artist: String,
    pub album_id: Uuid,
    pub album: String,
    pub album_artist_id: Uuid,
    pub album_artist: String,
    pub disc_no: Option<i32>,
    pub track_no: Option<i32>,
    pub duration_ms: i64,
    pub year: Option<i32>,
    pub genre: Option<String>,
    pub codec: String,
    pub bitrate_kbps: Option<i32>,
    pub added_at: OffsetDateTime,
    pub size: i64,
    pub mime: Option<String>,
    /// The blob hash: changes only when the content does.
    pub content_version: Option<String>,
    /// Whether the file has a cover (thumbnails of the node).
    pub has_cover: bool,
    /// The lowercased title, as the title order compares it.
    pub sort_key: String,
}

#[derive(Debug, Clone, PartialEq, Eq, FromRow)]
pub struct AlbumRecord {
    pub id: Uuid,
    pub owner_id: Uuid,
    pub title: String,
    pub artist_id: Uuid,
    pub artist: String,
    pub year: Option<i32>,
    pub track_count: i64,
    pub duration_ms: i64,
    /// The first track (in album order) with a cover.
    pub cover_node_id: Option<Uuid>,
    /// When its newest track was added.
    pub added_at: OffsetDateTime,
    /// The lowercased title, as the title order compares it.
    pub sort_key: String,
}

#[derive(Debug, Clone, PartialEq, Eq, FromRow)]
pub struct ArtistRecord {
    pub id: Uuid,
    pub name: String,
    pub album_count: i64,
    pub track_count: i64,
    /// A cover of one of their albums.
    pub cover_node_id: Option<Uuid>,
    /// The lowercased name, as the listing order compares it.
    pub sort_key: String,
}

/// How album and track listings are sorted.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Sort {
    /// Alphabetical (case ignored).
    Title,
    /// Newest first.
    Recent,
}

/// Where a listing resumes. `key` is the lowercased name for [`Sort::Title`]
/// and ignored for [`Sort::Recent`], which uses `at`.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Cursor {
    pub key: String,
    pub at: OffsetDateTime,
    pub id: Uuid,
}

fn album_select() -> String {
    format!(
        "SELECT al.id, al.owner_id, al.title, al.artist_id, ar.name AS artist, \
                max(t.year) AS year, count(*) AS track_count, \
                sum(t.duration_ms)::bigint AS duration_ms, \
                (array_agg(t.node_id ORDER BY {ALBUM_ORDER}) \
                   FILTER (WHERE m.thumbs_state = 'ready'))[1] AS cover_node_id, \
                max(t.added_at) AS added_at, lower(al.title) AS sort_key \
           FROM music_albums al \
           JOIN music_artists ar ON ar.id = al.artist_id \
           JOIN music_tracks t ON t.album_id = al.id \
           JOIN nodes n ON n.id = t.node_id AND n.deleted_at IS NULL \
           LEFT JOIN media m ON m.sha256 = n.blob_sha256 "
    )
}

/// A page of `owner_id`'s albums (of `artist_id` only, if given).
pub async fn albums(
    pool: &PgPool,
    owner_id: Uuid,
    artist_id: Option<Uuid>,
    sort: Sort,
    after: Option<&Cursor>,
    limit: u32,
) -> Result<Page<AlbumRecord>, DbError> {
    let mut sql = QueryBuilder::<Postgres>::new(album_select());
    sql.push("WHERE al.owner_id = ").push_bind(owner_id);
    if let Some(artist_id) = artist_id {
        sql.push(" AND al.artist_id = ").push_bind(artist_id);
    }
    if let (Sort::Title, Some(after)) = (sort, after) {
        sql.push(" AND (lower(al.title), al.id) > (")
            .push_bind(after.key.clone())
            .push(", ")
            .push_bind(after.id)
            .push(")");
    }
    sql.push(" GROUP BY al.id, ar.name");
    if let (Sort::Recent, Some(after)) = (sort, after) {
        sql.push(" HAVING (max(t.added_at), al.id) < (")
            .push_bind(after.at)
            .push(", ")
            .push_bind(after.id)
            .push(")");
    }
    sql.push(match sort {
        Sort::Title => " ORDER BY lower(al.title), al.id",
        Sort::Recent => " ORDER BY max(t.added_at) DESC, al.id DESC",
    });
    sql.push(" LIMIT ").push_bind(i64::from(limit) + 1);
    let rows = sql.build_query_as::<AlbumRecord>().fetch_all(pool).await?;
    Ok(Page::from_overfetch(rows, limit))
}

/// Albums `ids` whoever owns them, in the order of `ids` (missing or empty
/// ones left out): only for ids the caller may see.
pub async fn albums_by_ids(pool: &PgPool, ids: &[Uuid]) -> Result<Vec<AlbumRecord>, DbError> {
    if ids.is_empty() {
        return Ok(Vec::new());
    }
    let sql = format!(
        "{} WHERE al.id = ANY($1) GROUP BY al.id, ar.name",
        album_select()
    );
    let rows = sqlx::query_as::<_, AlbumRecord>(&sql)
        .bind(ids)
        .fetch_all(pool)
        .await?;
    Ok(in_order(ids, rows, |album| album.id))
}

/// Album `id` (access checked by the caller), `None` once it has no live track.
pub async fn album(pool: &PgPool, id: Uuid) -> Result<Option<AlbumRecord>, DbError> {
    Ok(albums_by_ids(pool, &[id]).await?.into_iter().next())
}

/// The live tracks of album `id`, in album order.
pub async fn album_tracks(pool: &PgPool, id: Uuid) -> Result<Vec<TrackRecord>, DbError> {
    let sql = format!(
        "SELECT {TRACK_COLUMNS} {TRACK_FROM} WHERE t.album_id = $1 ORDER BY {ALBUM_ORDER} LIMIT $2"
    );
    Ok(sqlx::query_as::<_, TrackRecord>(&sql)
        .bind(id)
        .bind(MAX_ALBUM_TRACKS)
        .fetch_all(pool)
        .await?)
}

fn artist_select() -> &'static str {
    "SELECT ar.id, ar.name, count(DISTINCT al.id) AS album_count, count(*) AS track_count, \
            (array_agg(t.node_id ORDER BY al.title, t.disc_no NULLS LAST, t.track_no NULLS LAST) \
               FILTER (WHERE m.thumbs_state = 'ready'))[1] AS cover_node_id, \
            lower(ar.name) AS sort_key \
       FROM music_artists ar \
       JOIN music_albums al ON al.artist_id = ar.id \
       JOIN music_tracks t ON t.album_id = al.id \
       JOIN nodes n ON n.id = t.node_id AND n.deleted_at IS NULL \
       LEFT JOIN media m ON m.sha256 = n.blob_sha256 "
}

/// A page of `owner_id`'s artists (album artists with a live track), by name.
pub async fn artists(
    pool: &PgPool,
    owner_id: Uuid,
    after: Option<&Cursor>,
    limit: u32,
) -> Result<Page<ArtistRecord>, DbError> {
    let mut sql = QueryBuilder::<Postgres>::new(artist_select());
    sql.push("WHERE ar.owner_id = ").push_bind(owner_id);
    if let Some(after) = after {
        sql.push(" AND (lower(ar.name), ar.id) > (")
            .push_bind(after.key.clone())
            .push(", ")
            .push_bind(after.id)
            .push(")");
    }
    sql.push(" GROUP BY ar.id ORDER BY lower(ar.name), ar.id LIMIT ")
        .push_bind(i64::from(limit) + 1);
    let rows = sql.build_query_as::<ArtistRecord>().fetch_all(pool).await?;
    Ok(Page::from_overfetch(rows, limit))
}

/// `owner_id`'s artist `id`, `None` without a live track.
pub async fn artist(
    pool: &PgPool,
    owner_id: Uuid,
    id: Uuid,
) -> Result<Option<ArtistRecord>, DbError> {
    let sql = format!(
        "{} WHERE ar.owner_id = $1 AND ar.id = $2 GROUP BY ar.id",
        artist_select()
    );
    Ok(sqlx::query_as::<_, ArtistRecord>(&sql)
        .bind(owner_id)
        .bind(id)
        .fetch_optional(pool)
        .await?)
}

/// A page of `owner_id`'s live tracks.
pub async fn tracks(
    pool: &PgPool,
    owner_id: Uuid,
    sort: Sort,
    after: Option<&Cursor>,
    limit: u32,
) -> Result<Page<TrackRecord>, DbError> {
    let mut sql = QueryBuilder::<Postgres>::new(format!("SELECT {TRACK_COLUMNS} {TRACK_FROM}"));
    sql.push(" WHERE t.owner_id = ").push_bind(owner_id);
    match (sort, after) {
        (Sort::Title, Some(after)) => {
            sql.push(" AND (lower(t.title), t.node_id) > (")
                .push_bind(after.key.clone())
                .push(", ")
                .push_bind(after.id)
                .push(")");
        }
        (Sort::Recent, Some(after)) => {
            sql.push(" AND (t.added_at, t.node_id) < (")
                .push_bind(after.at)
                .push(", ")
                .push_bind(after.id)
                .push(")");
        }
        (_, None) => {}
    }
    sql.push(match sort {
        Sort::Title => " ORDER BY lower(t.title), t.node_id",
        Sort::Recent => " ORDER BY t.added_at DESC, t.node_id DESC",
    });
    sql.push(" LIMIT ").push_bind(i64::from(limit) + 1);
    let rows = sql.build_query_as::<TrackRecord>().fetch_all(pool).await?;
    Ok(Page::from_overfetch(rows, limit))
}

/// Live tracks `ids` visible to `user_id`, in the order of `ids`.
pub async fn tracks_by_ids(
    pool: &PgPool,
    user_id: Uuid,
    ids: &[Uuid],
) -> Result<Vec<TrackRecord>, DbError> {
    if ids.is_empty() {
        return Ok(Vec::new());
    }
    let sql = format!(
        "SELECT {TRACK_COLUMNS} {TRACK_FROM} WHERE t.node_id = ANY($1) AND {}",
        super::visible_track("$2")
    );
    let rows = sqlx::query_as::<_, TrackRecord>(&sql)
        .bind(ids)
        .bind(user_id)
        .fetch_all(pool)
        .await?;
    Ok(in_order(ids, rows, |track| track.node_id))
}

/// How much `owner_id`'s library holds (live tracks).
#[derive(Debug, Clone, Copy, PartialEq, Eq, FromRow)]
pub struct Counts {
    pub tracks: i64,
    pub albums: i64,
    pub artists: i64,
}

pub async fn counts(pool: &PgPool, owner_id: Uuid) -> Result<Counts, DbError> {
    Ok(sqlx::query_as::<_, Counts>(
        "SELECT count(*) AS tracks, count(DISTINCT al.id) AS albums, \
                count(DISTINCT al.artist_id) AS artists \
           FROM music_tracks t \
           JOIN nodes n ON n.id = t.node_id AND n.deleted_at IS NULL \
           JOIN music_albums al ON al.id = t.album_id \
          WHERE t.owner_id = $1",
    )
    .bind(owner_id)
    .fetch_one(pool)
    .await?)
}

/// Files in `owner_id`'s Music root not (yet) in the library: being indexed,
/// or not readable as audio.
pub async fn pending_count(pool: &PgPool, owner_id: Uuid) -> Result<i64, DbError> {
    Ok(sqlx::query_scalar(
        "SELECT count(*) FROM nodes n \
          WHERE n.owner_id = $1 AND n.section = 'music' AND n.kind = 'file' \
            AND n.deleted_at IS NULL \
            AND NOT EXISTS (SELECT 1 FROM music_tracks t WHERE t.node_id = n.id) \
            AND NOT EXISTS (SELECT 1 FROM media m WHERE m.sha256 = n.blob_sha256 \
                               AND m.metadata_state IN ('failed', 'unsupported'))",
    )
    .bind(owner_id)
    .fetch_one(pool)
    .await?)
}

/// Re-orders `rows` to follow `ids`, dropping those not found.
pub(crate) fn in_order<T>(ids: &[Uuid], rows: Vec<T>, id_of: impl Fn(&T) -> Uuid) -> Vec<T> {
    let mut by_id: std::collections::HashMap<Uuid, T> =
        rows.into_iter().map(|row| (id_of(&row), row)).collect();
    ids.iter().filter_map(|id| by_id.remove(id)).collect()
}
