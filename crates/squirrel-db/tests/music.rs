//! The Music root: one per user, outside the tree, and nothing crosses into
//! or out of it.

mod common;

use common::{admin, invited, raw_file, raw_folder, root};
use sqlx::PgPool;
use squirrel_core::MediaKind;
use squirrel_db::music::catalog::{self, AudioTags};
use squirrel_db::music::playlists;
use squirrel_db::{media, music};
use uuid::Uuid;

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn every_user_has_one_hidden_music_root(pool: PgPool) {
    let alice = admin(&pool).await;
    let bob = invited(&pool, &alice, "bob").await;
    let alices = music::root_id(&pool, alice.id).await.unwrap();
    let bobs = music::root_id(&pool, bob.id).await.unwrap();
    assert_ne!(alices, bobs);
    let roots = squirrel_db::nodes::list_children(&pool, alice.id, None, None, 10)
        .await
        .unwrap();
    let names: Vec<_> = roots.items.iter().map(|n| n.name.as_str()).collect();
    assert_eq!(names, ["Documents", "Files", "Photos"]);
    assert!(
        squirrel_db::access::node(&pool, alice.id, alices)
            .await
            .unwrap()
            .is_none(),
        "folder routes never reach it"
    );
    let second = sqlx::query(
        "INSERT INTO nodes (id, owner_id, parent_id, name, kind, section) \
         VALUES (gen_random_uuid(), $1, NULL, 'Music 2', 'folder', 'music')",
    )
    .bind(alice.id)
    .execute(&pool)
    .await;
    assert!(second.is_err(), "one Music root per user");
}

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn nodes_inherit_their_section_and_never_change_it(pool: PgPool) {
    let alice = admin(&pool).await;
    let music_root = music::root_id(&pool, alice.id).await.unwrap();
    let files = root(&pool, alice.id, "Files").await.id;
    let track = raw_file(&pool, alice.id, music_root, "a.mp3", 'a', 3).await;
    let section: Option<String> = sqlx::query_scalar("SELECT section FROM nodes WHERE id = $1")
        .bind(track)
        .fetch_one(&pool)
        .await
        .unwrap();
    assert_eq!(section.as_deref(), Some("music"));

    let out = sqlx::query("UPDATE nodes SET parent_id = $2 WHERE id = $1")
        .bind(track)
        .bind(files)
        .execute(&pool)
        .await;
    assert!(out.is_err(), "a Music file cannot leave Music");
    let folder = raw_folder(&pool, alice.id, files, "Inbox").await;
    let into = sqlx::query("UPDATE nodes SET parent_id = $2 WHERE id = $1")
        .bind(folder)
        .bind(music_root)
        .execute(&pool)
        .await;
    assert!(into.is_err(), "nothing moves into Music");
    let relabel = sqlx::query("UPDATE nodes SET section = 'music' WHERE id = $1")
        .bind(folder)
        .execute(&pool)
        .await;
    assert!(relabel.is_err());
}

/// A Music file catalogued with these tags.
async fn track(pool: &PgPool, owner: Uuid, fill: char, tags: AudioTags) -> Uuid {
    let root = music::root_id(pool, owner).await.unwrap();
    let id = raw_file(pool, owner, root, &format!("{fill}.mp3"), fill, 3).await;
    let sha = common::hash(fill).as_str().to_owned();
    let mut tx = pool.begin().await.unwrap();
    media::ensure(&mut tx, &sha, MediaKind::Audio)
        .await
        .unwrap();
    catalog::save_tags(&mut tx, &sha, &tags).await.unwrap();
    tx.commit().await.unwrap();
    assert!(catalog::catalog_node(pool, id).await.unwrap());
    id
}

fn tags(title: &str, artist: &str, album_artist: Option<&str>) -> AudioTags {
    AudioTags {
        title: Some(title.into()),
        artist: Some(artist.into()),
        album_artist: album_artist.map(Into::into),
        album: Some("Mix".into()),
        codec: "mp3".into(),
        ..AudioTags::default()
    }
}

async fn count(pool: &PgPool, table: &str) -> i64 {
    sqlx::query_scalar(&format!("SELECT count(*) FROM {table}"))
        .fetch_one(pool)
        .await
        .unwrap()
}

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn the_last_track_takes_its_album_and_both_artists_along(pool: PgPool) {
    let alice = admin(&pool).await;
    let id = track(
        &pool,
        alice.id,
        'a',
        tags("One", "Nina", Some("Various Artists")),
    )
    .await;
    assert_eq!(count(&pool, "music_artists").await, 2);
    sqlx::query("DELETE FROM nodes WHERE id = $1")
        .bind(id)
        .execute(&pool)
        .await
        .unwrap();
    assert_eq!(count(&pool, "music_albums").await, 0);
    assert_eq!(count(&pool, "music_artists").await, 0);
}

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn deleting_a_user_takes_their_library(pool: PgPool) {
    let alice = admin(&pool).await;
    let bob = invited(&pool, &alice, "bob").await;
    let first = track(
        &pool,
        bob.id,
        'a',
        tags("One", "Nina", Some("Various Artists")),
    )
    .await;
    track(
        &pool,
        bob.id,
        'b',
        tags("Two", "Max", Some("Various Artists")),
    )
    .await;
    let list = playlists::create(&pool, bob.id, "Mine").await.unwrap();
    playlists::add_items(&pool, bob.id, list, &[first], None)
        .await
        .unwrap();
    sqlx::query("DELETE FROM users WHERE id = $1")
        .bind(bob.id)
        .execute(&pool)
        .await
        .unwrap();
    for table in ["music_tracks", "music_albums", "music_artists", "playlists"] {
        assert_eq!(count(&pool, table).await, 0, "{table}");
    }
}

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn playlist_order_survives_moves_to_the_top_and_renumbering(pool: PgPool) {
    let alice = admin(&pool).await;
    let a = track(&pool, alice.id, 'a', tags("A", "X", None)).await;
    let b = track(&pool, alice.id, 'b', tags("B", "X", None)).await;
    let c = track(&pool, alice.id, 'c', tags("C", "X", None)).await;
    let list = playlists::create(&pool, alice.id, "List").await.unwrap();
    playlists::add_items(&pool, alice.id, list, &[a, b, c], None)
        .await
        .unwrap();
    let order = |pool: PgPool| async move {
        playlists::items(&pool, list, None, 500)
            .await
            .unwrap()
            .items
            .into_iter()
            .map(|item| (item.item_id, item.track.title))
            .collect::<Vec<_>>()
    };
    // Moves to the top push positions to zero and below.
    for _ in 0..3 {
        let items = order(pool.clone()).await;
        let last = items.last().unwrap().0;
        playlists::move_item(&pool, alice.id, list, last, None)
            .await
            .unwrap();
    }
    let titles = |items: &[(Uuid, String)]| items.iter().map(|i| i.1.clone()).collect::<Vec<_>>();
    assert_eq!(titles(&order(pool.clone()).await), ["A", "B", "C"]);
    // Inserting again and again at one place renumbers, negatives included.
    let first = order(pool.clone()).await[0].0;
    for _ in 0..15 {
        playlists::add_items(&pool, alice.id, list, &[c], Some(first))
            .await
            .unwrap();
    }
    let all = titles(&order(pool.clone()).await);
    assert_eq!(all.len(), 18);
    assert_eq!(all[0], "A");
    assert!(all[1..16].iter().all(|t| t == "C"));
    assert_eq!(&all[16..], ["B", "C"]);
}
