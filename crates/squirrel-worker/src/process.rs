//! `process_media`: classify a stored file and queue its per-blob work.

use serde::Deserialize;
use squirrel_core::MediaKind;
use squirrel_db::assets;
use squirrel_db::faces;
use squirrel_db::media::MediaState;
use squirrel_db::{media, nodes};
use squirrel_jobs::{JobContext, JobError};
use squirrel_ml::FACE_MODEL_ID;
use time::OffsetDateTime;
use uuid::Uuid;

use crate::context::MediaContext;
use crate::{facts, jobs};

#[derive(Deserialize)]
struct Payload {
    node_id: Uuid,
    #[serde(default)]
    background: bool,
}

pub async fn run(ctx: &MediaContext, job: JobContext) -> Result<(), JobError> {
    let payload: Payload = job.payload()?;
    let Some(node) = nodes::find_any(&ctx.pool, payload.node_id)
        .await
        .map_err(JobError::retry)?
    else {
        return Ok(()); // deleted for good meanwhile
    };
    let (Some(sha), Some(mime)) = (node.blob_sha256.clone(), node.mime.clone()) else {
        return Ok(()); // a folder
    };
    let Some(kind) = MediaKind::for_mime(&mime) else {
        return Ok(());
    };
    let mut tx = ctx.pool.begin().await.map_err(JobError::retry)?;
    let media = media::ensure(&mut tx, &sha, kind)
        .await
        .map_err(JobError::retry)?;
    if kind == MediaKind::Image
        && let Some(target) = assets::blob_node(&mut *tx, node.id)
            .await
            .map_err(JobError::retry)?
    {
        let asset = facts::asset_for(&target, &media, OffsetDateTime::now_utc());
        assets::upsert(&mut tx, &asset)
            .await
            .map_err(JobError::retry)?;
        // The thumbnails step queued `faces` for the owners it saw; a new
        // owner of a rendered photo is queued here.
        if media.thumbs_state() == MediaState::Ready
            && faces::owner_needs_scan(&mut tx, asset.owner_id, &sha, FACE_MODEL_ID)
                .await
                .map_err(JobError::retry)?
        {
            squirrel_jobs::enqueue(&mut tx, &jobs::faces(&sha, payload.background))
                .await
                .map_err(JobError::retry)?;
        }
    }
    if kind == MediaKind::Image {
        // A new copy of a photo already hashed and dated.
        jobs::request_grouping_of_blob(&mut tx, &sha).await?;
    }
    for follow_up in jobs::follow_ups(&media, payload.background) {
        squirrel_jobs::enqueue(&mut tx, &follow_up)
            .await
            .map_err(JobError::retry)?;
    }
    tx.commit().await.map_err(JobError::retry)?;
    if kind == MediaKind::Audio && node.in_section() {
        // A copy of a file already read: catalogued now. Otherwise the
        // thumbnails job catalogues it once the tags are known.
        squirrel_db::music::catalog::catalog_node(&ctx.pool, node.id)
            .await
            .map_err(JobError::retry)?;
    }
    Ok(())
}
