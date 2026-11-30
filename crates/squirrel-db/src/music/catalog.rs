//! Worker side: tags read from an audio blob, and the library rows of the
//! Music files holding it.

use sqlx::{FromRow, PgConnection, PgPool};
use uuid::Uuid;

use crate::DbError;

pub const UNKNOWN_ARTIST: &str = "Unknown artist";
pub const UNKNOWN_ALBUM: &str = "Unknown album";
/// Longest name kept (the schema's limit).
const MAX_NAME_CHARS: usize = 500;

/// What an audio file's tags and stream say, per blob.
#[derive(Debug, Clone, Default, PartialEq, Eq, FromRow)]
pub struct AudioTags {
    pub title: Option<String>,
    pub artist: Option<String>,
    pub album_artist: Option<String>,
    pub album: Option<String>,
    pub genre: Option<String>,
    pub track_no: Option<i32>,
    pub disc_no: Option<i32>,
    pub year: Option<i32>,
    pub duration_ms: i64,
    pub codec: String,
    pub bitrate_kbps: Option<i32>,
}

/// Stores the tags of blob `sha256` (its media row must exist) and marks its
/// metadata step ready.
pub async fn save_tags(
    conn: &mut PgConnection,
    sha256: &str,
    tags: &AudioTags,
) -> Result<(), DbError> {
    sqlx::query(
        "UPDATE media SET metadata_state = 'ready', last_error = NULL, updated_at = now() \
          WHERE sha256 = $1",
    )
    .bind(sha256)
    .execute(&mut *conn)
    .await?;
    sqlx::query(
        "INSERT INTO audio_tags (sha256, title, artist, album_artist, album, genre, track_no, \
                                 disc_no, year, duration_ms, codec, bitrate_kbps) \
         VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12) \
         ON CONFLICT (sha256) DO UPDATE SET title = $2, artist = $3, album_artist = $4, \
             album = $5, genre = $6, track_no = $7, disc_no = $8, year = $9, \
             duration_ms = $10, codec = $11, bitrate_kbps = $12",
    )
    .bind(sha256)
    .bind(clip(tags.title.as_deref()))
    .bind(clip(tags.artist.as_deref()))
    .bind(clip(tags.album_artist.as_deref()))
    .bind(clip(tags.album.as_deref()))
    .bind(clip(tags.genre.as_deref()))
    .bind(tags.track_no.filter(|n| *n >= 0))
    .bind(tags.disc_no.filter(|n| *n >= 0))
    .bind(tags.year.filter(|y| (0..=9999).contains(y)))
    .bind(tags.duration_ms.max(0))
    .bind(if tags.codec.is_empty() {
        "unknown"
    } else {
        tags.codec.as_str()
    })
    .bind(tags.bitrate_kbps.filter(|n| *n >= 0))
    .execute(conn)
    .await?;
    Ok(())
}

/// The stored tags of blob `sha256`.
pub async fn tags(pool: &PgPool, sha256: &str) -> Result<Option<AudioTags>, DbError> {
    Ok(sqlx::query_as::<_, AudioTags>(
        "SELECT title, artist, album_artist, album, genre, track_no, disc_no, year, \
                duration_ms, codec, bitrate_kbps FROM audio_tags WHERE sha256 = $1",
    )
    .bind(sha256)
    .fetch_optional(pool)
    .await?)
}

/// Music files (live or trashed) holding blob `sha256`, to catalogue once its
/// tags are known.
pub async fn music_nodes_of_blob(pool: &PgPool, sha256: &str) -> Result<Vec<Uuid>, DbError> {
    Ok(sqlx::query_scalar(
        "SELECT id FROM nodes WHERE blob_sha256 = $1 AND section = 'music' AND kind = 'file'",
    )
    .bind(sha256)
    .fetch_all(pool)
    .await?)
}

/// Adds or refreshes the track of Music file `node_id` from its blob's tags.
/// `false` when there is nothing to do: not a Music file, gone, or its tags
/// are not known yet.
pub async fn catalog_node(pool: &PgPool, node_id: Uuid) -> Result<bool, DbError> {
    #[derive(FromRow)]
    struct Row {
        owner_id: Uuid,
        name: String,
        #[sqlx(flatten)]
        tags: AudioTags,
    }
    let mut tx = pool.begin().await?;
    // The owner lock orders this after any trash purge or deletion running
    // for them, so an album never loses its last track under a new one.
    let owner: Option<Uuid> = sqlx::query_scalar("SELECT owner_id FROM nodes WHERE id = $1")
        .bind(node_id)
        .fetch_optional(&mut *tx)
        .await?;
    let Some(owner) = owner else {
        return Ok(false);
    };
    crate::quota::lock_owner(&mut tx, owner).await?;
    let row = sqlx::query_as::<_, Row>(
        "SELECT n.owner_id, n.name, a.title, a.artist, a.album_artist, a.album, a.genre, \
                a.track_no, a.disc_no, a.year, a.duration_ms, a.codec, a.bitrate_kbps \
           FROM nodes n JOIN audio_tags a ON a.sha256 = n.blob_sha256 \
          WHERE n.id = $1 AND n.section = 'music' AND n.kind = 'file' FOR NO KEY UPDATE OF n",
    )
    .bind(node_id)
    .fetch_optional(&mut *tx)
    .await?;
    let Some(row) = row else {
        return Ok(false);
    };
    let entry = Entry::from_tags(&row.tags, &row.name);
    let artist_id = upsert_artist(&mut tx, row.owner_id, &entry.artist).await?;
    let album_artist_id = if entry.album_artist.eq_ignore_ascii_case(&entry.artist) {
        artist_id
    } else {
        upsert_artist(&mut tx, row.owner_id, &entry.album_artist).await?
    };
    let album_id = upsert_album(&mut tx, row.owner_id, album_artist_id, &entry.album).await?;
    let tags = &row.tags;
    sqlx::query(
        "INSERT INTO music_tracks (node_id, owner_id, album_id, artist_id, title, disc_no, \
                                   track_no, duration_ms, year, genre, codec, bitrate_kbps, \
                                   search) \
         VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, \
                 to_tsvector('squirrel_text', translate($13, '._-/', '    '))) \
         ON CONFLICT (node_id) DO UPDATE SET album_id = $3, artist_id = $4, title = $5, \
             disc_no = $6, track_no = $7, duration_ms = $8, year = $9, genre = $10, \
             codec = $11, bitrate_kbps = $12, \
             search = to_tsvector('squirrel_text', translate($13, '._-/', '    '))",
    )
    .bind(node_id)
    .bind(row.owner_id)
    .bind(album_id)
    .bind(artist_id)
    .bind(&entry.title)
    .bind(tags.disc_no)
    .bind(tags.track_no)
    .bind(tags.duration_ms)
    .bind(tags.year)
    .bind(&tags.genre)
    .bind(&tags.codec)
    .bind(tags.bitrate_kbps)
    .bind(entry.search_text())
    .execute(&mut *tx)
    .await?;
    tx.commit().await?;
    Ok(true)
}

/// The names a track is filed under, with the fallbacks for missing tags.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Entry {
    pub title: String,
    pub artist: String,
    pub album_artist: String,
    pub album: String,
}

impl Entry {
    /// Missing title: the file name without its extension. Missing artist:
    /// the album artist, else [`UNKNOWN_ARTIST`]. Missing album artist: the
    /// artist. Missing album: [`UNKNOWN_ALBUM`].
    pub fn from_tags(tags: &AudioTags, file_name: &str) -> Self {
        let present = |value: &Option<String>| {
            value
                .as_deref()
                .map(str::trim)
                .filter(|v| !v.is_empty())
                .map(|v| truncate(v).to_owned())
        };
        let title = present(&tags.title).unwrap_or_else(|| truncate(stem(file_name)).to_owned());
        let artist = present(&tags.artist)
            .or_else(|| present(&tags.album_artist))
            .unwrap_or_else(|| UNKNOWN_ARTIST.to_owned());
        let album_artist = present(&tags.album_artist).unwrap_or_else(|| artist.clone());
        let album = present(&tags.album).unwrap_or_else(|| UNKNOWN_ALBUM.to_owned());
        Self {
            title,
            artist,
            album_artist,
            album,
        }
    }

    fn search_text(&self) -> String {
        format!(
            "{} {} {} {}",
            self.title, self.artist, self.album_artist, self.album
        )
    }
}

fn stem(file_name: &str) -> &str {
    let stem = match file_name.rsplit_once('.') {
        Some((stem, _)) if !stem.trim().is_empty() => stem,
        _ => file_name,
    };
    if stem.trim().is_empty() {
        "Untitled"
    } else {
        stem.trim()
    }
}

fn truncate(value: &str) -> &str {
    match value.char_indices().nth(MAX_NAME_CHARS) {
        Some((end, _)) => &value[..end],
        None => value,
    }
}

fn clip(value: Option<&str>) -> Option<&str> {
    value.map(str::trim).filter(|v| !v.is_empty()).map(truncate)
}

async fn upsert_artist(
    conn: &mut PgConnection,
    owner_id: Uuid,
    name: &str,
) -> Result<Uuid, DbError> {
    Ok(sqlx::query_scalar(
        "INSERT INTO music_artists (id, owner_id, name) VALUES ($1, $2, $3) \
         ON CONFLICT (owner_id, lower(name)) DO UPDATE SET name = music_artists.name \
         RETURNING id",
    )
    .bind(Uuid::now_v7())
    .bind(owner_id)
    .bind(name)
    .fetch_one(conn)
    .await?)
}

async fn upsert_album(
    conn: &mut PgConnection,
    owner_id: Uuid,
    artist_id: Uuid,
    title: &str,
) -> Result<Uuid, DbError> {
    Ok(sqlx::query_scalar(
        "INSERT INTO music_albums (id, owner_id, artist_id, title) VALUES ($1, $2, $3, $4) \
         ON CONFLICT (owner_id, artist_id, lower(title)) DO UPDATE SET title = music_albums.title \
         RETURNING id",
    )
    .bind(Uuid::now_v7())
    .bind(owner_id)
    .bind(artist_id)
    .bind(title)
    .fetch_one(conn)
    .await?)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tags() -> AudioTags {
        AudioTags {
            codec: "mp3".into(),
            ..AudioTags::default()
        }
    }

    #[test]
    fn missing_tags_fall_back_to_the_file_name_and_unknowns() {
        let entry = Entry::from_tags(&tags(), "01 - Intro.mp3");
        assert_eq!(entry.title, "01 - Intro");
        assert_eq!(entry.artist, UNKNOWN_ARTIST);
        assert_eq!(entry.album_artist, UNKNOWN_ARTIST);
        assert_eq!(entry.album, UNKNOWN_ALBUM);
    }

    #[test]
    fn album_artist_defaults_to_the_artist_and_the_other_way_round() {
        let only_artist = AudioTags {
            artist: Some(" Nina ".into()),
            ..tags()
        };
        let entry = Entry::from_tags(&only_artist, "a.flac");
        assert_eq!(
            (entry.artist.as_str(), entry.album_artist.as_str()),
            ("Nina", "Nina")
        );
        let only_album_artist = AudioTags {
            album_artist: Some("Band".into()),
            ..tags()
        };
        let entry = Entry::from_tags(&only_album_artist, "a.flac");
        assert_eq!(
            (entry.artist.as_str(), entry.album_artist.as_str()),
            ("Band", "Band")
        );
    }

    #[test]
    fn blank_and_dot_names_get_a_title() {
        assert_eq!(Entry::from_tags(&tags(), ".mp3").title, ".mp3");
        assert_eq!(Entry::from_tags(&tags(), "noext").title, "noext");
        let blank = AudioTags {
            title: Some("   ".into()),
            ..tags()
        };
        assert_eq!(Entry::from_tags(&blank, "Song.ogg").title, "Song");
    }

    #[test]
    fn long_names_are_cut_on_a_char_boundary() {
        let long = AudioTags {
            title: Some("é".repeat(600)),
            ..tags()
        };
        assert_eq!(
            Entry::from_tags(&long, "x").title.chars().count(),
            MAX_NAME_CHARS
        );
    }
}
