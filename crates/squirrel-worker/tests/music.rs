//! A file uploaded to Music: one sandbox read for its tags and cover, then it
//! joins the library. Copies are catalogued from the stored tags.

mod common;

use common::{Fixture, admin, invited, job, queued_kinds, root};
use serde_json::json;
use sqlx::PgPool;
use squirrel_db::media::{self, MediaState};
use squirrel_db::music::library::{self, Sort};
use squirrel_media::testutil::audio::{track_01_mp3, untagged_wav};
use squirrel_worker::{process, thumbnails};
use uuid::Uuid;

async fn process(fx: &Fixture, node: Uuid) {
    process::run(&fx.ctx, job("process_media", json!({ "node_id": node })))
        .await
        .unwrap();
}

async fn thumbnails(fx: &Fixture, sha: &str) {
    thumbnails::run(&fx.ctx, job("thumbnails", json!({ "sha256": sha })))
        .await
        .unwrap();
}

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn a_music_file_is_read_once_and_joins_the_library(pool: PgPool) {
    let fx = Fixture::new(pool);
    let alice = admin(fx.pool()).await;
    let music = squirrel_db::music::root_id(fx.pool(), alice.id)
        .await
        .unwrap();
    let mp3 = track_01_mp3();
    let node = fx.store_file(alice.id, music, "track.mp3", &mp3).await;
    process(&fx, node.id).await;
    // Tags and cover come from one job.
    assert_eq!(
        queued_kinds(fx.pool()).await,
        vec![("thumbnails".to_owned(), 80)]
    );
    let sha = node.blob_sha256.clone().unwrap();
    thumbnails(&fx, &sha).await;

    let row = media::find(fx.pool(), &sha).await.unwrap().unwrap();
    assert_eq!(row.metadata_state(), MediaState::Ready);
    assert_eq!(row.thumbs_state(), MediaState::Ready);
    let tracks = library::tracks(fx.pool(), alice.id, Sort::Title, None, 10)
        .await
        .unwrap()
        .items;
    assert_eq!(tracks.len(), 1);
    let track = &tracks[0];
    assert_eq!(
        (
            track.title.as_str(),
            track.artist.as_str(),
            track.album.as_str()
        ),
        ("Winter Storage", "The Squirrels", "Acorn Songs")
    );
    assert_eq!(track.track_no, Some(1));
    assert_eq!(track.codec, "mp3");
    assert!(track.duration_ms > 1_900, "{}", track.duration_ms);
    assert!(track.has_cover);

    // Bob uploads the same file: catalogued at once from the stored tags.
    let bob = invited(fx.pool(), &alice, "bob").await;
    let bobs_music = squirrel_db::music::root_id(fx.pool(), bob.id)
        .await
        .unwrap();
    let copy = fx.store_file(bob.id, bobs_music, "copy.mp3", &mp3).await;
    process(&fx, copy.id).await;
    let bobs = library::tracks(fx.pool(), bob.id, Sort::Title, None, 10)
        .await
        .unwrap()
        .items;
    assert_eq!(bobs.len(), 1);
    assert_ne!(
        bobs[0].album_id, track.album_id,
        "each library has its own albums"
    );
}

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn untagged_audio_is_filed_under_its_name_and_audio_in_files_is_not(pool: PgPool) {
    let fx = Fixture::new(pool);
    let alice = admin(fx.pool()).await;
    let music = squirrel_db::music::root_id(fx.pool(), alice.id)
        .await
        .unwrap();
    let node = fx
        .store_file(alice.id, music, "Field recording.wav", &untagged_wav())
        .await;
    process(&fx, node.id).await;
    let sha = node.blob_sha256.clone().unwrap();
    thumbnails(&fx, &sha).await;
    let row = media::find(fx.pool(), &sha).await.unwrap().unwrap();
    assert_eq!(row.thumbs_state(), MediaState::Unsupported, "no cover");
    let tracks = library::tracks(fx.pool(), alice.id, Sort::Title, None, 10)
        .await
        .unwrap()
        .items;
    assert_eq!(tracks[0].title, "Field recording");
    assert_eq!(tracks[0].artist, "Unknown artist");
    assert_eq!(tracks[0].album, "Unknown album");

    // The same audio in Files stays a plain file.
    let files = root(fx.pool(), alice.id, "Files").await;
    let plain = fx
        .store_file(alice.id, files, "memo.wav", &untagged_wav())
        .await;
    process(&fx, plain.id).await;
    let counts = library::counts(fx.pool(), alice.id).await.unwrap();
    assert_eq!(counts.tracks, 1);
}

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn a_damaged_file_never_joins_and_is_not_pending(pool: PgPool) {
    let fx = Fixture::new(pool);
    let alice = admin(fx.pool()).await;
    let music = squirrel_db::music::root_id(fx.pool(), alice.id)
        .await
        .unwrap();
    let mut broken = track_01_mp3();
    broken.truncate(64);
    let node = fx.store_file(alice.id, music, "broken.mp3", &broken).await;
    process(&fx, node.id).await;
    assert_eq!(
        library::pending_count(fx.pool(), alice.id).await.unwrap(),
        1
    );
    thumbnails(&fx, node.blob_sha256.as_deref().unwrap()).await;
    let row = media::find(fx.pool(), node.blob_sha256.as_deref().unwrap())
        .await
        .unwrap()
        .unwrap();
    assert_ne!(row.metadata_state(), MediaState::Pending);
    assert_eq!(
        library::counts(fx.pool(), alice.id).await.unwrap().tracks,
        0
    );
    assert_eq!(
        library::pending_count(fx.pool(), alice.id).await.unwrap(),
        0
    );
}

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn a_failed_cataloguing_is_done_on_retry(pool: PgPool) {
    let fx = Fixture::new(pool);
    let alice = admin(fx.pool()).await;
    let music = squirrel_db::music::root_id(fx.pool(), alice.id)
        .await
        .unwrap();
    let node = fx
        .store_file(alice.id, music, "track.mp3", &track_01_mp3())
        .await;
    process(&fx, node.id).await;
    let sha = node.blob_sha256.clone().unwrap();
    thumbnails(&fx, &sha).await;
    // As if cataloguing had failed after the tags and cover were stored.
    sqlx::query("DELETE FROM music_tracks WHERE node_id = $1")
        .bind(node.id)
        .execute(fx.pool())
        .await
        .unwrap();
    assert_eq!(
        library::pending_count(fx.pool(), alice.id).await.unwrap(),
        1
    );
    thumbnails(&fx, &sha).await;
    assert_eq!(
        library::counts(fx.pool(), alice.id).await.unwrap().tracks,
        1
    );
    assert_eq!(
        library::pending_count(fx.pool(), alice.id).await.unwrap(),
        0
    );
}
