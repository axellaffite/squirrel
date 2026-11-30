//! `ExecRequest::Audio` on generated music files: tags, properties, covers,
//! and damaged or hostile input failing cleanly.

use std::path::{Path, PathBuf};

use lofty::tag::TagType;
use squirrel_media::audio::{AudioInfo, MAX_COVER_BYTES};
use squirrel_media::exec::{ExecRequest, ExecResponse, execute};
use squirrel_media::render::{PREVIEW_FILE, THUMB_FILE};
use squirrel_media::testutil::audio::{
    ALBUM, ALBUM_ARTIST, TrackTags, fixture_cover, mp3_silence, track_01_mp3, track_02_flac,
    untagged_wav, wav_sine, with_tags,
};
use squirrel_media::thumbs::DecodeLimits;

/// Runs an `Audio` request on `bytes` saved without an extension, as blobs are.
fn inspect(bytes: &[u8]) -> (ExecResponse, tempfile::TempDir) {
    let input_dir = tempfile::tempdir().unwrap();
    let input = input_dir.path().join("blob");
    std::fs::write(&input, bytes).unwrap();
    let out = tempfile::tempdir().unwrap();
    let request = request(input, out.path().into());
    (execute(&request), out)
}

fn request(input: PathBuf, out_dir: PathBuf) -> ExecRequest {
    ExecRequest::Audio {
        input,
        out_dir,
        limits: DecodeLimits::default(),
    }
}

fn files_in(dir: &Path) -> Vec<String> {
    let mut names: Vec<String> = std::fs::read_dir(dir)
        .unwrap()
        .map(|entry| entry.unwrap().file_name().to_string_lossy().into_owned())
        .collect();
    names.sort();
    names
}

fn assert_cover_rendered(response: &ExecResponse, out: &Path) {
    let ExecResponse::Audio {
        rendered: Some(rendered),
        ..
    } = response
    else {
        panic!("no cover in {response:?}");
    };
    assert_eq!((rendered.width, rendered.height), (600, 600));
    assert!(!rendered.blurhash.is_empty());
    assert_eq!(
        files_in(out),
        [PREVIEW_FILE, THUMB_FILE],
        "only the variants"
    );
    let thumb = image::open(out.join(THUMB_FILE)).unwrap();
    assert_eq!(thumb.height(), 360);
}

fn info_of(response: &ExecResponse) -> &AudioInfo {
    match response {
        ExecResponse::Audio { info, .. } => info,
        other => panic!("unexpected {other:?}"),
    }
}

#[test]
fn an_mp3_gives_its_id3_tags_duration_and_cover() {
    let (response, out) = inspect(&track_01_mp3());
    let info = info_of(&response);
    assert_eq!(info.title.as_deref(), Some("Winter Storage"));
    assert_eq!(info.artist.as_deref(), Some(ALBUM_ARTIST));
    assert_eq!(info.album_artist.as_deref(), Some(ALBUM_ARTIST));
    assert_eq!(info.album.as_deref(), Some(ALBUM));
    assert_eq!(info.genre.as_deref(), Some("Folk"));
    assert_eq!(
        (info.track_no, info.disc_no, info.year),
        (Some(1), Some(1), Some(2025))
    );
    assert_eq!(info.codec, "mp3");
    assert!(
        (1900..=2100).contains(&info.duration_ms),
        "{}",
        info.duration_ms
    );
    assert_eq!(info.bitrate_kbps, Some(128));
    assert_eq!((info.sample_rate, info.channels), (Some(44_100), Some(1)));
    assert_cover_rendered(&response, out.path());
}

#[test]
fn a_flac_gives_its_vorbis_comments_duration_and_cover() {
    let (response, out) = inspect(&track_02_flac());
    let info = info_of(&response);
    assert_eq!(info.title.as_deref(), Some("Hazelnut Waltz"));
    assert_eq!(info.artist.as_deref(), Some("Hazel"));
    assert_eq!(info.album_artist.as_deref(), Some(ALBUM_ARTIST));
    assert_eq!(info.album.as_deref(), Some(ALBUM));
    assert_eq!(
        (info.track_no, info.disc_no, info.year),
        (Some(2), Some(1), Some(2025))
    );
    assert_eq!(info.codec, "flac");
    assert_eq!(info.duration_ms, 2000);
    assert_eq!((info.sample_rate, info.channels), (Some(22_050), Some(1)));
    assert_cover_rendered(&response, out.path());
}

#[test]
fn an_untagged_wav_has_properties_only() {
    let (response, out) = inspect(&untagged_wav());
    let ExecResponse::Audio { info, rendered } = &response else {
        panic!("unexpected {response:?}");
    };
    assert_eq!(rendered, &None);
    assert_eq!(
        (&info.title, &info.artist, &info.album_artist, &info.album),
        (&None, &None, &None, &None)
    );
    assert_eq!((info.track_no, info.disc_no, info.year), (None, None, None));
    assert_eq!(info.codec, "wav");
    assert_eq!(info.duration_ms, 1500);
    assert_eq!(info.bitrate_kbps, Some(353), "22.05 kHz × 16 bits, rounded");
    assert!(files_in(out.path()).is_empty());
}

#[test]
fn a_wav_falls_back_from_its_id3_chunk_to_riff_info() {
    // ID3v2 (the primary tag of a WAV) has the title only; RIFF INFO has the rest.
    let wav = with_tags(
        &wav_sine(8_000, 500),
        Some(TagType::Id3v2),
        &TrackTags {
            title: Some("  Id3 title\0 "),
            ..TrackTags::default()
        },
    );
    let wav = with_tags(
        &wav,
        Some(TagType::RiffInfo),
        &TrackTags {
            title: Some("Info title"),
            artist: Some("Info artist"),
            track_no: Some(7),
            ..TrackTags::default()
        },
    );
    let (response, _out) = inspect(&wav);
    let info = info_of(&response);
    assert_eq!(info.title.as_deref(), Some("Id3 title"));
    assert_eq!(info.artist.as_deref(), Some("Info artist"));
    assert_eq!(info.track_no, Some(7));
}

#[test]
fn long_tags_are_capped() {
    let long: &'static str = Box::leak("ü".repeat(800).into_boxed_str());
    let mp3 = with_tags(
        &mp3_silence(10),
        None,
        &TrackTags {
            album: Some(long),
            ..TrackTags::default()
        },
    );
    let (response, _out) = inspect(&mp3);
    let album = info_of(&response).album.clone().unwrap();
    assert_eq!(album.chars().count(), 500);
}

#[test]
fn a_cover_past_the_cap_is_ignored() {
    let mut huge = fixture_cover();
    huge.resize(MAX_COVER_BYTES + 1024 * 1024, 0);
    // ID3v2: a FLAC picture block cannot hold more than 16 MiB.
    let mp3 = with_tags(
        &mp3_silence(10),
        None,
        &TrackTags {
            title: Some("Big cover"),
            cover: Some(huge),
            ..TrackTags::default()
        },
    );
    let (response, out) = inspect(&mp3);
    let ExecResponse::Audio { info, rendered } = &response else {
        panic!("unexpected {response:?}");
    };
    assert_eq!(info.title.as_deref(), Some("Big cover"));
    assert_eq!(rendered, &None);
    assert!(files_in(out.path()).is_empty());
}

#[test]
fn a_cover_that_does_not_decode_is_no_cover() {
    let mp3 = with_tags(
        &mp3_silence(10),
        None,
        &TrackTags {
            title: Some("Broken cover"),
            cover: Some(b"\xFF\xD8\xFF not a jpeg at all".to_vec()),
            ..TrackTags::default()
        },
    );
    let (response, out) = inspect(&mp3);
    let ExecResponse::Audio { info, rendered } = &response else {
        panic!("unexpected {response:?}");
    };
    assert_eq!(info.title.as_deref(), Some("Broken cover"));
    assert_eq!(rendered, &None);
    assert!(files_in(out.path()).is_empty());
}

fn fails_cleanly(response: &ExecResponse) -> bool {
    matches!(
        response,
        ExecResponse::Failed {
            retryable: false,
            ..
        } | ExecResponse::Unsupported { .. }
    )
}

#[test]
fn garbage_is_unsupported() {
    let (response, _out) = inspect(b"definitely not music, just some words");
    assert!(
        matches!(response, ExecResponse::Unsupported { .. }),
        "{response:?}"
    );
    let (response, _out) = inspect(b"");
    assert!(fails_cleanly(&response), "{response:?}");
}

#[test]
fn truncated_files_fail_without_panicking() {
    for bytes in [track_01_mp3(), track_02_flac(), untagged_wav()] {
        for len in [4, 12, 40, 200, 1000, bytes.len() / 2] {
            let (response, _out) = inspect(&bytes[..len]);
            assert!(
                fails_cleanly(&response) || matches!(response, ExecResponse::Audio { .. }),
                "{len}: {response:?}"
            );
        }
    }
    // A FLAC header announcing a STREAMINFO it does not have.
    let (response, _out) = inspect(b"fLaC\x80\x00\x00\x22");
    assert!(fails_cleanly(&response), "{response:?}");
}

#[test]
fn a_missing_input_is_worth_retrying() {
    let dir = tempfile::tempdir().unwrap();
    let response = execute(&request(dir.path().join("gone"), dir.path().into()));
    assert!(
        matches!(
            response,
            ExecResponse::Failed {
                retryable: true,
                ..
            }
        ),
        "{response:?}"
    );
}

#[test]
fn audio_requests_and_responses_round_trip_as_json() {
    let request = request("/in".into(), "/out".into());
    let json = serde_json::to_string(&request).unwrap();
    assert!(json.contains("\"op\":\"audio\""), "{json}");
    let back: ExecRequest = serde_json::from_str(&json).unwrap();
    assert!(matches!(back, ExecRequest::Audio { .. }));

    let (response, _out) = inspect(&track_01_mp3());
    let json = serde_json::to_string(&response).unwrap();
    assert!(json.contains("\"status\":\"audio\""), "{json}");
    let back: ExecResponse = serde_json::from_str(&json).unwrap();
    assert_eq!(back, response);
}
