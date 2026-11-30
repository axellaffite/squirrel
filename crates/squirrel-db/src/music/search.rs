//! Searching one's own library: every word must start a word of a track's
//! title, artist, album artist or album (accents and case ignored, as in
//! document search).

use sqlx::PgPool;
use uuid::Uuid;

use super::library::{
    AlbumRecord, ArtistRecord, TRACK_COLUMNS, TRACK_FROM, TrackRecord, albums_by_ids,
};
use crate::DbError;
use crate::documents::search_terms;

/// Results per group, at most.
pub const MAX_RESULTS: i64 = 50;

#[derive(Debug, Clone, Default)]
pub struct MusicResults {
    pub artists: Vec<ArtistRecord>,
    pub albums: Vec<AlbumRecord>,
    pub tracks: Vec<TrackRecord>,
}

/// `$2` (the [`search_terms`]) as a prefix tsquery.
const QUERY: &str = "to_tsquery('squirrel_text', (
    SELECT string_agg(
               '''' || replace(replace(u.lexeme, '\\', '\\\\'), '''', '''''') || ''''
               || CASE WHEN length(u.lexeme) >= 3 THEN ':*' ELSE '' END, ' & ')
      FROM unnest(to_tsvector('squirrel_text', $2)) AS u
     WHERE length(u.lexeme) >= 2))";

fn vector(expression: &str) -> String {
    format!("to_tsvector('squirrel_text', translate({expression}, '._-/', '    '))")
}

/// `owner_id`'s artists, albums and tracks matching `query`; empty when the
/// query has no word to search for.
pub async fn search(pool: &PgPool, owner_id: Uuid, query: &str) -> Result<MusicResults, DbError> {
    let Some(terms) = search_terms(query) else {
        return Ok(MusicResults::default());
    };
    let mut tx = pool.begin().await?;
    sqlx::query("SET LOCAL statement_timeout = '5s'")
        .execute(&mut *tx)
        .await?;
    let tracks_sql = format!(
        "SELECT {TRACK_COLUMNS} {TRACK_FROM} \
          WHERE t.owner_id = $1 AND t.search @@ {QUERY} \
          ORDER BY lower(t.title), t.node_id LIMIT $3"
    );
    let tracks = sqlx::query_as::<_, TrackRecord>(&tracks_sql)
        .bind(owner_id)
        .bind(&terms)
        .bind(MAX_RESULTS)
        .fetch_all(&mut *tx)
        .await?;
    let albums_sql = format!(
        "SELECT al.id FROM music_albums al JOIN music_artists ar ON ar.id = al.artist_id \
          WHERE al.owner_id = $1 AND {} @@ {QUERY} \
            AND EXISTS (SELECT 1 FROM music_tracks t \
                          JOIN nodes n ON n.id = t.node_id AND n.deleted_at IS NULL \
                         WHERE t.album_id = al.id) \
          ORDER BY lower(al.title), al.id LIMIT $3",
        vector("al.title || ' ' || ar.name")
    );
    let album_ids: Vec<Uuid> = sqlx::query_scalar(&albums_sql)
        .bind(owner_id)
        .bind(&terms)
        .bind(MAX_RESULTS)
        .fetch_all(&mut *tx)
        .await?;
    let artists_sql = format!(
        "SELECT ar.id FROM music_artists ar \
          WHERE ar.owner_id = $1 AND {} @@ {QUERY} \
          ORDER BY lower(ar.name), ar.id LIMIT $3",
        vector("ar.name")
    );
    let artist_ids: Vec<Uuid> = sqlx::query_scalar(&artists_sql)
        .bind(owner_id)
        .bind(&terms)
        .bind(MAX_RESULTS)
        .fetch_all(&mut *tx)
        .await?;
    tx.commit().await?;
    let mut artists = Vec::with_capacity(artist_ids.len());
    for id in artist_ids {
        if let Some(artist) = super::library::artist(pool, owner_id, id).await? {
            artists.push(artist);
        }
    }
    Ok(MusicResults {
        artists,
        albums: albums_by_ids(pool, &album_ids).await?,
        tracks,
    })
}
