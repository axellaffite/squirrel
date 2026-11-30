//! The Music root: one per user, outside the tree, and nothing crosses into
//! or out of it.

mod common;

use common::{admin, invited, raw_file, raw_folder, root};
use sqlx::PgPool;
use squirrel_db::music;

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
