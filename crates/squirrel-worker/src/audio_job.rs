//! One sandbox run over an audio file for both of its steps: the tags
//! (metadata) and the embedded cover (thumbnails). Then the Music files
//! holding it are catalogued ([`squirrel_db::music::catalog`]).

use squirrel_core::ContentHash;
use squirrel_db::blobs;
use squirrel_db::media::{MediaState, Step};
use squirrel_db::music::catalog::{self, AudioTags};
use squirrel_jobs::{JobContext, JobError};
use squirrel_media::audio::AudioInfo;
use squirrel_media::exec::{ExecRequest, ExecResponse, MAX_AUDIO_BYTES};

use crate::context::MediaContext;
use crate::{outcome, pdf_job, thumbnails};

const STEPS: [Step; 2] = [Step::Metadata, Step::Thumbs];
pub const NO_COVER: &str = "no embedded cover";

pub async fn run(ctx: &MediaContext, job: &JobContext, hash: &ContentHash) -> Result<(), JobError> {
    let sha256 = hash.as_str();
    let Some(blob) = blobs::find(&ctx.pool, hash)
        .await
        .map_err(JobError::retry)?
    else {
        return Ok(()); // collected meanwhile
    };
    if u64::try_from(blob.size).unwrap_or(u64::MAX) > MAX_AUDIO_BYTES {
        let reason = thumbnails::TOO_LARGE;
        return outcome::mark_all(ctx, sha256, &STEPS, MediaState::Unsupported, reason).await;
    }
    let derived = ctx.storage.derived().clone();
    let scratch = tokio::task::spawn_blocking(move || derived.scratch())
        .await
        .map_err(JobError::retry)?
        .map_err(JobError::retry)?;
    let request = ExecRequest::Audio {
        input: ctx.storage.blob_path(hash),
        out_dir: scratch.path().to_owned(),
        limits: ctx.decode_limits,
    };
    let (info, rendered) = match ctx.executor.run(request).await {
        Ok(ExecResponse::Audio { info, rendered }) => (info, rendered),
        other => return pdf_job::settle_failure(ctx, job, sha256, &STEPS, other).await,
    };
    let mut tx = ctx.pool.begin().await.map_err(JobError::retry)?;
    catalog::save_tags(&mut tx, sha256, &tags_of(&info))
        .await
        .map_err(JobError::retry)?;
    tx.commit().await.map_err(JobError::retry)?;
    match rendered {
        Some(rendered) => thumbnails::install(ctx, hash, scratch, &rendered).await?,
        None => {
            drop(scratch);
            outcome::mark(ctx, sha256, Step::Thumbs, MediaState::Unsupported, NO_COVER).await?;
        }
    }
    catalogue_blob(ctx, sha256).await
}

/// Catalogues every Music file holding blob `sha256` (idempotent). One file
/// failing does not stop the others; the job is retried for it.
pub(crate) async fn catalogue_blob(ctx: &MediaContext, sha256: &str) -> Result<(), JobError> {
    let nodes = catalog::music_nodes_of_blob(&ctx.pool, sha256)
        .await
        .map_err(JobError::retry)?;
    let mut failure = None;
    for node_id in nodes {
        if let Err(err) = catalog::catalog_node(&ctx.pool, node_id).await {
            tracing::warn!(node_id = %node_id, error = %err, "could not catalogue a music file");
            failure = Some(err);
        }
    }
    match failure {
        Some(err) => Err(JobError::retry(err)),
        None => Ok(()),
    }
}

fn tags_of(info: &AudioInfo) -> AudioTags {
    let small = |n: Option<u32>| n.and_then(|n| i32::try_from(n).ok());
    AudioTags {
        title: info.title.clone(),
        artist: info.artist.clone(),
        album_artist: info.album_artist.clone(),
        album: info.album.clone(),
        genre: info.genre.clone(),
        track_no: small(info.track_no),
        disc_no: small(info.disc_no),
        year: info.year,
        duration_ms: i64::try_from(info.duration_ms).unwrap_or(i64::MAX),
        codec: info.codec.clone(),
        bitrate_kbps: small(info.bitrate_kbps),
    }
}
