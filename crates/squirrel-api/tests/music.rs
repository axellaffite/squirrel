//! Music: the hidden Music root, the library read from tags, playlists,
//! favourites, plays, and read-only sharing of albums and playlists.
//! Indexing is the worker's: here tags are recorded as it would.

mod common;

use axum::http::StatusCode;
use axum_test::TestServer;
use common::files::{code, root_id, start_upload, upload, user_id};
use common::{CSRF, Instance, csrf, two_users};
use serde_json::{Value, json};
use sqlx::PgPool;
use squirrel_core::MediaKind;
use squirrel_db::music::catalog::{self, AudioTags};
use squirrel_db::{media, nodes};
use uuid::Uuid;

struct Track<'a> {
    title: &'a str,
    artist: &'a str,
    album: &'a str,
    track_no: i32,
}

/// Uploads `track` into the caller's Music root and catalogues it as the
/// worker would. Returns the track's id.
async fn add_track(
    instance: &Instance,
    browser: &TestServer,
    me: &Value,
    track: &Track<'_>,
) -> Uuid {
    let overview: Value = browser.get("/api/music").await.json();
    let root: Uuid = overview["upload_folder_id"]
        .as_str()
        .unwrap()
        .parse()
        .unwrap();
    let content = format!("ID3 {} {} {}", track.title, track.artist, track.album).into_bytes();
    let name = format!("{}.mp3", track.title);
    let node = upload(browser, me, root, &name, &content).await;
    let id: Uuid = node["id"].as_str().unwrap().parse().unwrap();
    index(&instance.state.pool, id, track).await;
    id
}

async fn index(pool: &PgPool, id: Uuid, track: &Track<'_>) {
    let sha = nodes::find_any(pool, id)
        .await
        .unwrap()
        .unwrap()
        .blob_sha256
        .unwrap();
    let mut tx = pool.begin().await.unwrap();
    media::ensure(&mut tx, &sha, MediaKind::Audio)
        .await
        .unwrap();
    let tags = AudioTags {
        title: Some(track.title.into()),
        artist: Some(track.artist.into()),
        album: Some(track.album.into()),
        track_no: Some(track.track_no),
        duration_ms: 180_000,
        codec: "mp3".into(),
        ..AudioTags::default()
    };
    catalog::save_tags(&mut tx, &sha, &tags).await.unwrap();
    tx.commit().await.unwrap();
    assert!(catalog::catalog_node(pool, id).await.unwrap());
}

fn ids(list: &Value, key: &str) -> Vec<String> {
    list.as_array()
        .unwrap()
        .iter()
        .map(|item| item[key].as_str().unwrap().to_owned())
        .collect()
}

const AUTUMN: Track = Track {
    title: "Falling Leaves",
    artist: "The Squirrels",
    album: "Autumn",
    track_no: 2,
};
const ACORN: Track = Track {
    title: "Acorn Song",
    artist: "The Squirrels",
    album: "Autumn",
    track_no: 1,
};
const WINTER: Track = Track {
    title: "Snow",
    artist: "Nina",
    album: "Winter",
    track_no: 1,
};

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn the_music_root_is_hidden_from_files_and_takes_only_audio(pool: PgPool) {
    let instance = Instance::new(pool);
    let ((alice, me), _) = two_users(&instance).await;
    let roots: Value = alice.get("/api/nodes").await.json();
    assert!(!roots["items"].to_string().contains("\"Music\""), "{roots}");
    let overview: Value = alice.get("/api/music").await.json();
    let music: Uuid = overview["upload_folder_id"]
        .as_str()
        .unwrap()
        .parse()
        .unwrap();
    let listing = alice.get(&format!("/api/nodes?parent_id={music}")).await;
    listing.assert_status(StatusCode::NOT_FOUND);

    // Only audio: a name that is not is refused at once, content that is
    // not once it is known.
    for name in [
        "a.mp3", "b.flac", "c.m4a", "d.ogg", "e.opus", "f.wav", "g.aac", "h.aiff",
    ] {
        start_upload(&alice, &me, music, name, name.as_bytes())
            .await
            .assert_status(StatusCode::CREATED);
    }
    let named = start_upload(&alice, &me, music, "notes.txt", b"just text").await;
    named.assert_status(StatusCode::UNPROCESSABLE_ENTITY);
    let png = b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR\0\0\0\x01\0\0\0\x01\x08\x06\0\0\0";
    let image = upload_refused(&alice, &me, music, "fake.mp3", png).await;
    assert_eq!(image, StatusCode::UNPROCESSABLE_ENTITY);

    let track = add_track(&instance, &alice, &me, &ACORN).await;
    // Not a file of the tree: no node route, no folder, no search, no share.
    alice
        .get(&format!("/api/nodes/{track}"))
        .await
        .assert_status(StatusCode::NOT_FOUND);
    let files = root_id(&instance, &me, "Files").await;
    alice
        .patch(&format!("/api/nodes/{track}"))
        .add_header(CSRF, csrf(&me))
        .json(&json!({ "parent_id": files }))
        .await
        .assert_status(StatusCode::NOT_FOUND);
    alice
        .post("/api/shares")
        .add_header(CSRF, csrf(&me))
        .json(&json!({ "node_id": track, "username": "bob", "permission": "read" }))
        .await
        .assert_status(StatusCode::NOT_FOUND);
    let found: Value = alice.get("/api/search/documents?q=acorn").await.json();
    assert_eq!(found["items"], json!([]), "{found}");
    // An upload into Files cannot target the Music root's files either.
    let into_track = start_upload(&alice, &me, track, "x.mp3", b"ID3 x").await;
    into_track.assert_status(StatusCode::NOT_FOUND);

    // It streams, with ranges.
    let content = alice.get(&format!("/api/files/{track}/content")).await;
    content.assert_status_ok();
    let ranged = alice
        .get(&format!("/api/files/{track}/content"))
        .add_header(axum::http::header::RANGE, "bytes=0-2")
        .await;
    ranged.assert_status(StatusCode::PARTIAL_CONTENT);
    assert_eq!(ranged.as_bytes().as_ref(), b"ID3");
}

async fn upload_refused(
    browser: &TestServer,
    me: &Value,
    parent: Uuid,
    name: &str,
    content: &[u8],
) -> StatusCode {
    let started = start_upload(browser, me, parent, name, content).await;
    started.assert_status(StatusCode::CREATED);
    let session: Value = started.json();
    let id = session["upload_id"].as_str().unwrap();
    common::files::put_chunk(browser, me, id, 0, content)
        .await
        .assert_status(StatusCode::NO_CONTENT);
    common::files::complete(browser, me, id).await.status_code()
}

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn the_library_lists_albums_artists_and_tracks_from_tags(pool: PgPool) {
    let instance = Instance::new(pool);
    let ((alice, me), (bob, _)) = two_users(&instance).await;
    let falling = add_track(&instance, &alice, &me, &AUTUMN).await;
    let acorn = add_track(&instance, &alice, &me, &ACORN).await;
    add_track(&instance, &alice, &me, &WINTER).await;

    let overview: Value = alice.get("/api/music").await.json();
    assert_eq!(overview["counts"]["tracks"], 3);
    assert_eq!(overview["counts"]["albums"], 2);
    assert_eq!(overview["counts"]["artists"], 2);
    assert_eq!(overview["counts"]["pending"], 0);
    assert_eq!(overview["recently_added"].as_array().unwrap().len(), 2);

    let albums: Value = alice.get("/api/music/albums?sort=title").await.json();
    let titles: Vec<&str> = albums["items"]
        .as_array()
        .unwrap()
        .iter()
        .map(|a| a["title"].as_str().unwrap())
        .collect();
    assert_eq!(titles, ["Autumn", "Winter"]);
    let autumn = albums["items"][0]["id"].as_str().unwrap();
    let detail: Value = alice
        .get(&format!("/api/music/albums/{autumn}"))
        .await
        .json();
    assert_eq!(
        ids(&detail["tracks"], "id"),
        [acorn.to_string(), falling.to_string()],
        "album order follows track numbers"
    );
    assert_eq!(detail["album"]["artist"], "The Squirrels");
    assert_eq!(detail["album"]["duration_ms"], 360_000);

    let artists: Value = alice.get("/api/music/artists").await.json();
    let names: Vec<&str> = artists["items"]
        .as_array()
        .unwrap()
        .iter()
        .map(|a| a["name"].as_str().unwrap())
        .collect();
    assert_eq!(names, ["Nina", "The Squirrels"]);

    // Pages of one: every track once.
    let mut seen = Vec::new();
    let mut cursor: Option<String> = None;
    loop {
        let url = match &cursor {
            Some(c) => format!("/api/music/tracks?limit=1&cursor={c}"),
            None => "/api/music/tracks?limit=1".to_owned(),
        };
        let page: Value = alice.get(&url).await.json();
        seen.extend(ids(&page["items"], "title"));
        match page["next_cursor"].as_str() {
            Some(next) => cursor = Some(next.to_owned()),
            None => break,
        }
    }
    assert_eq!(seen, ["Acorn Song", "Falling Leaves", "Snow"]);

    let found: Value = alice.get("/api/music/search?q=squir").await.json();
    assert_eq!(found["artists"][0]["name"], "The Squirrels");
    assert_eq!(found["tracks"].as_array().unwrap().len(), 2);
    let found: Value = alice.get("/api/music/search?q=snow").await.json();
    assert_eq!(ids(&found["tracks"], "title"), ["Snow"]);

    // Another library stays private.
    let theirs: Value = bob.get("/api/music/albums").await.json();
    assert_eq!(theirs["items"], json!([]));
    bob.get(&format!("/api/music/albums/{autumn}"))
        .await
        .assert_status(StatusCode::NOT_FOUND);
    bob.get(&format!("/api/files/{acorn}/content"))
        .await
        .assert_status(StatusCode::NOT_FOUND);
}

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn deleted_tracks_go_to_the_trash_and_come_back(pool: PgPool) {
    let instance = Instance::new(pool);
    let ((alice, me), _) = two_users(&instance).await;
    let track = add_track(&instance, &alice, &me, &WINTER).await;
    let deleted: Value = alice
        .post("/api/music/tracks/delete")
        .add_header(CSRF, csrf(&me))
        .json(&json!({ "track_ids": [track] }))
        .await
        .json();
    assert_eq!(deleted["changed"], 1);
    let albums: Value = alice.get("/api/music/albums").await.json();
    assert_eq!(albums["items"], json!([]));
    alice
        .get(&format!("/api/files/{track}/content"))
        .await
        .assert_status(StatusCode::NOT_FOUND);

    let trash: Value = alice.get("/api/trash").await.json();
    assert_eq!(trash["items"][0]["node"]["id"], track.to_string());
    assert_eq!(trash["items"][0]["node"]["section"], "music");
    alice
        .post(&format!("/api/trash/{track}/restore"))
        .add_header(CSRF, csrf(&me))
        .await
        .assert_status_success();
    let albums: Value = alice.get("/api/music/albums").await.json();
    assert_eq!(albums["items"][0]["title"], "Winter");

    // Deleted for good: the album and artist go with their last track.
    alice
        .post("/api/music/tracks/delete")
        .add_header(CSRF, csrf(&me))
        .json(&json!({ "track_ids": [track] }))
        .await
        .assert_status_ok();
    alice
        .delete(&format!("/api/trash/{track}"))
        .add_header(CSRF, csrf(&me))
        .await
        .assert_status_success();
    let left: i64 = sqlx::query_scalar("SELECT count(*) FROM music_albums")
        .fetch_one(&instance.state.pool)
        .await
        .unwrap();
    assert_eq!(left, 0);
}

async fn create_playlist(browser: &TestServer, me: &Value, name: &str) -> String {
    let created = browser
        .post("/api/music/playlists")
        .add_header(CSRF, csrf(me))
        .json(&json!({ "name": name }))
        .await;
    created.assert_status(StatusCode::CREATED);
    created.json::<Value>()["id"].as_str().unwrap().to_owned()
}

async fn items(browser: &TestServer, playlist: &str) -> Value {
    browser
        .get(&format!("/api/music/playlists/{playlist}/items"))
        .await
        .json::<Value>()["items"]
        .clone()
}

fn titles(items: &Value) -> Vec<String> {
    items
        .as_array()
        .unwrap()
        .iter()
        .map(|item| item["track"]["title"].as_str().unwrap().to_owned())
        .collect()
}

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn playlists_keep_their_order_and_only_hold_your_tracks(pool: PgPool) {
    let instance = Instance::new(pool);
    let ((alice, me), (bob, bob_me)) = two_users(&instance).await;
    let acorn = add_track(&instance, &alice, &me, &ACORN).await;
    let falling = add_track(&instance, &alice, &me, &AUTUMN).await;
    let snow = add_track(&instance, &alice, &me, &WINTER).await;
    let bobs = add_track(&instance, &bob, &bob_me, &WINTER).await;
    let list = create_playlist(&alice, &me, " Road trip ").await;
    let path = format!("/api/music/playlists/{list}/items");

    let added: Value = alice
        .post(&path)
        .add_header(CSRF, csrf(&me))
        .json(&json!({ "track_ids": [snow, acorn, bobs, snow] }))
        .await
        .json();
    assert_eq!(
        added["changed"], 3,
        "bob's track is skipped, a repeat is kept"
    );
    assert_eq!(
        titles(&items(&alice, &list).await),
        ["Snow", "Acorn Song", "Snow"]
    );

    let first = items(&alice, &list).await[0]["item_id"].clone();
    alice
        .post(&path)
        .add_header(CSRF, csrf(&me))
        .json(&json!({ "track_ids": [falling], "after_item_id": first }))
        .await
        .assert_status_ok();
    assert_eq!(
        titles(&items(&alice, &list).await),
        ["Snow", "Falling Leaves", "Acorn Song", "Snow"]
    );

    let current = items(&alice, &list).await;
    let last = current[3]["item_id"].as_str().unwrap();
    alice
        .patch(&format!("{path}/{last}"))
        .add_header(CSRF, csrf(&me))
        .json(&json!({}))
        .await
        .assert_status(StatusCode::NO_CONTENT);
    let acorn_item = current[2]["item_id"].as_str().unwrap();
    alice
        .patch(&format!("{path}/{acorn_item}"))
        .add_header(CSRF, csrf(&me))
        .json(&json!({ "after_item_id": current[1]["item_id"] }))
        .await
        .assert_status(StatusCode::NO_CONTENT);
    assert_eq!(
        titles(&items(&alice, &list).await),
        ["Snow", "Snow", "Falling Leaves", "Acorn Song"]
    );

    let removed: Value = alice
        .post(&format!("{path}/remove"))
        .add_header(CSRF, csrf(&me))
        .json(&json!({ "item_ids": [last] }))
        .await
        .json();
    assert_eq!(removed["changed"], 1);
    let playlist: Value = alice
        .get(&format!("/api/music/playlists/{list}"))
        .await
        .json();
    assert_eq!(playlist["name"], "Road trip");
    assert_eq!(playlist["track_count"], 3);

    // Many inserts at one place renumber the gaps without losing the order.
    for _ in 0..12 {
        alice
            .post(&path)
            .add_header(CSRF, csrf(&me))
            .json(&json!({ "track_ids": [acorn], "after_item_id": first }))
            .await
            .assert_status_ok();
    }
    let all = titles(&items(&alice, &list).await);
    assert_eq!(all.len(), 15);
    assert_eq!(all[0], "Snow");
    assert_eq!(&all[13..], ["Falling Leaves", "Acorn Song"]);

    // Someone else's playlist is not found, and not editable once shared.
    bob.get(&format!("/api/music/playlists/{list}"))
        .await
        .assert_status(StatusCode::NOT_FOUND);
}

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn a_shared_playlist_opens_only_its_tracks_for_reading(pool: PgPool) {
    let instance = Instance::new(pool);
    let ((alice, me), (bob, bob_me)) = two_users(&instance).await;
    let acorn = add_track(&instance, &alice, &me, &ACORN).await;
    let snow = add_track(&instance, &alice, &me, &WINTER).await;
    let list = create_playlist(&alice, &me, "For Bob").await;
    alice
        .post(&format!("/api/music/playlists/{list}/items"))
        .add_header(CSRF, csrf(&me))
        .json(&json!({ "track_ids": [acorn] }))
        .await
        .assert_status_ok();

    let write = alice
        .post("/api/shares")
        .add_header(CSRF, csrf(&me))
        .json(&json!({ "playlist_id": list, "username": "bob", "permission": "write" }))
        .await;
    write.assert_status(StatusCode::UNPROCESSABLE_ENTITY);
    let share = alice
        .post("/api/shares")
        .add_header(CSRF, csrf(&me))
        .json(&json!({ "playlist_id": list, "username": "bob", "permission": "read" }))
        .await;
    share.assert_status(StatusCode::CREATED);
    let share_id = share.json::<Value>()["id"].as_str().unwrap().to_owned();

    let shared: Value = bob.get("/api/shared-with-me").await.json();
    assert_eq!(shared[0]["playlist"]["name"], "For Bob");
    assert_eq!(shared[0]["playlist"]["shared_by"]["username"], "alice");
    let inbox: Value = bob.get("/api/notifications").await.json();
    assert_eq!(inbox["items"][0]["subject"]["kind"], "playlist");
    let home: Value = bob.get("/api/music").await.json();
    assert_eq!(home["shared"][0]["playlist"]["id"], list);
    let by_me: Value = alice.get("/api/shared-by-me").await.json();
    assert_eq!(by_me[0]["playlist"]["id"], list);

    assert_eq!(titles(&items(&bob, &list).await), ["Acorn Song"]);
    bob.get(&format!("/api/files/{acorn}/content"))
        .await
        .assert_status_ok();
    bob.get(&format!("/api/files/{snow}/content"))
        .await
        .assert_status(StatusCode::NOT_FOUND);
    let edit = bob
        .post(&format!("/api/music/playlists/{list}/items"))
        .add_header(CSRF, csrf(&bob_me))
        .json(&json!({ "track_ids": [snow] }))
        .await;
    edit.assert_status(StatusCode::FORBIDDEN);
    assert_eq!(code(&edit), "forbidden");
    let played: Value = bob
        .post("/api/music/plays")
        .add_header(CSRF, csrf(&bob_me))
        .json(&json!({ "plays": [
            { "track_id": acorn, "played_at": "2026-11-30T10:00:00Z" },
            { "track_id": snow, "played_at": "2026-11-30T10:05:00Z" },
        ] }))
        .await
        .json();
    assert_eq!(
        played["changed"], 1,
        "a track bob cannot play is not recorded"
    );

    // Out of the playlist, out of reach.
    let item = items(&alice, &list).await[0]["item_id"].clone();
    alice
        .post(&format!("/api/music/playlists/{list}/items/remove"))
        .add_header(CSRF, csrf(&me))
        .json(&json!({ "item_ids": [item] }))
        .await
        .assert_status_ok();
    bob.get(&format!("/api/files/{acorn}/content"))
        .await
        .assert_status(StatusCode::NOT_FOUND);

    bob.delete(&format!("/api/shares/{share_id}"))
        .add_header(CSRF, csrf(&bob_me))
        .await
        .assert_status(StatusCode::NO_CONTENT);
    bob.get(&format!("/api/music/playlists/{list}"))
        .await
        .assert_status(StatusCode::NOT_FOUND);
}

#[sqlx::test(migrator = "squirrel_db::MIGRATOR")]
async fn a_shared_album_plays_and_can_be_liked(pool: PgPool) {
    let instance = Instance::new(pool);
    let ((alice, me), (bob, bob_me)) = two_users(&instance).await;
    let acorn = add_track(&instance, &alice, &me, &ACORN).await;
    let snow = add_track(&instance, &alice, &me, &WINTER).await;
    let albums: Value = alice.get("/api/music/albums?sort=title").await.json();
    let autumn = albums["items"][0]["id"].as_str().unwrap().to_owned();
    alice
        .post("/api/shares")
        .add_header(CSRF, csrf(&me))
        .json(&json!({ "music_album_id": autumn, "username": "bob", "permission": "read" }))
        .await
        .assert_status(StatusCode::CREATED);

    let detail: Value = bob.get(&format!("/api/music/albums/{autumn}")).await.json();
    assert_eq!(detail["shared_by"]["username"], "alice");
    assert_eq!(detail["album"]["mine"], false);
    assert_eq!(detail["tracks"][0]["mine"], false);
    bob.get(&format!("/api/files/{acorn}/content"))
        .await
        .assert_status_ok();
    bob.get(&format!("/api/files/{snow}/content"))
        .await
        .assert_status(StatusCode::NOT_FOUND);

    bob.put(&format!("/api/music/favourites/albums/{autumn}"))
        .add_header(CSRF, csrf(&bob_me))
        .await
        .assert_status(StatusCode::NO_CONTENT);
    bob.put(&format!("/api/music/favourites/tracks/{acorn}"))
        .add_header(CSRF, csrf(&bob_me))
        .await
        .assert_status(StatusCode::NO_CONTENT);
    bob.put(&format!("/api/music/favourites/tracks/{snow}"))
        .add_header(CSRF, csrf(&bob_me))
        .await
        .assert_status(StatusCode::NOT_FOUND);
    bob.post("/api/music/plays")
        .add_header(CSRF, csrf(&bob_me))
        .json(&json!({ "plays": [{ "track_id": acorn, "played_at": "2026-11-30T10:00:00Z" }] }))
        .await
        .assert_status_ok();
    let home: Value = bob.get("/api/music").await.json();
    assert_eq!(home["favourite_albums"][0]["id"], autumn);
    assert_eq!(home["favourite_tracks"][0]["id"], acorn.to_string());
    assert_eq!(home["favourite_tracks"][0]["favourite"], true);
    assert_eq!(home["recently_played"][0]["id"], autumn);
    assert_eq!(home["shared"][0]["album"]["id"], autumn);
    // Bob's own library is still empty, and he cannot delete alice's music.
    assert_eq!(home["counts"]["tracks"], 0);
    let deleted: Value = bob
        .post("/api/music/tracks/delete")
        .add_header(CSRF, csrf(&bob_me))
        .json(&json!({ "track_ids": [acorn] }))
        .await
        .json();
    assert_eq!(deleted["changed"], 0);
    let _ = user_id(&bob_me);
}
