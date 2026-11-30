//! Music fixtures generated in code: a WAV sine, a FLAC sine (verbatim
//! subframes), MP3 silence, and tags (with a cover) written by lofty.

use std::f32::consts::TAU;
use std::io::Cursor;

use lofty::config::WriteOptions;
use lofty::file::{AudioFile, TaggedFileExt};
use lofty::picture::{MimeType, Picture, PictureType};
use lofty::probe::Probe;
use lofty::tag::items::Timestamp;
use lofty::tag::{Accessor, ItemKey, Tag, TagType};

const TONE_HZ: f32 = 440.0;
const AMPLITUDE: f32 = 8000.0;

/// What [`with_tags`] writes; `None` fields are left out.
#[derive(Debug, Clone, Default)]
pub struct TrackTags {
    pub title: Option<&'static str>,
    pub artist: Option<&'static str>,
    pub album_artist: Option<&'static str>,
    pub album: Option<&'static str>,
    pub genre: Option<&'static str>,
    pub track_no: Option<u32>,
    pub disc_no: Option<u32>,
    pub year: Option<u16>,
    /// A JPEG or PNG, stored as the front cover.
    pub cover: Option<Vec<u8>>,
}

fn sine(sample_rate: u32, millis: u32) -> Vec<i16> {
    let count = u64::from(sample_rate) * u64::from(millis) / 1000;
    (0..count)
        .map(|n| {
            let t = n as f32 / sample_rate as f32;
            (AMPLITUDE * (TAU * TONE_HZ * t).sin()) as i16
        })
        .collect()
}

/// A mono 16-bit PCM WAV of a 440 Hz sine, no tags.
pub fn wav_sine(sample_rate: u32, millis: u32) -> Vec<u8> {
    let samples = sine(sample_rate, millis);
    let data_len = u32::try_from(samples.len() * 2).expect("short fixture");
    let mut wav = Vec::with_capacity(44 + samples.len() * 2);
    wav.extend_from_slice(b"RIFF");
    wav.extend_from_slice(&(36 + data_len).to_le_bytes());
    wav.extend_from_slice(b"WAVEfmt ");
    wav.extend_from_slice(&16u32.to_le_bytes());
    wav.extend_from_slice(&1u16.to_le_bytes()); // PCM
    wav.extend_from_slice(&1u16.to_le_bytes()); // mono
    wav.extend_from_slice(&sample_rate.to_le_bytes());
    wav.extend_from_slice(&(sample_rate * 2).to_le_bytes()); // byte rate
    wav.extend_from_slice(&2u16.to_le_bytes()); // block align
    wav.extend_from_slice(&16u16.to_le_bytes()); // bits per sample
    wav.extend_from_slice(b"data");
    wav.extend_from_slice(&data_len.to_le_bytes());
    for sample in samples {
        wav.extend_from_slice(&sample.to_le_bytes());
    }
    wav
}

/// MPEG-1 Layer III, 128 kb/s, 44.1 kHz, mono: 417-byte frames of silence
/// (zero side information, no main data). 39 frames last about a second.
pub fn mp3_silence(frames: usize) -> Vec<u8> {
    const FRAME_BYTES: usize = 417;
    const HEADER: [u8; 4] = [0xFF, 0xFB, 0x90, 0xC0];
    let mut frame = vec![0u8; FRAME_BYTES];
    frame[..4].copy_from_slice(&HEADER);
    frame.repeat(frames)
}

const FLAC_BLOCK: usize = 4096;
/// The frame header's sample-rate code for each rate a fixture uses.
fn flac_rate_code(sample_rate: u32) -> u8 {
    match sample_rate {
        8_000 => 0b0100,
        16_000 => 0b0101,
        22_050 => 0b0110,
        24_000 => 0b0111,
        32_000 => 0b1000,
        44_100 => 0b1001,
        48_000 => 0b1010,
        other => panic!("no FLAC code for {other} Hz in the fixtures"),
    }
}

/// A mono 16-bit FLAC of a 440 Hz sine: STREAMINFO, then fixed-size frames
/// of verbatim subframes (valid, uncompressed), no tags.
pub fn flac_sine(sample_rate: u32, millis: u32) -> Vec<u8> {
    let samples = sine(sample_rate, millis);
    let mut flac = b"fLaC".to_vec();
    flac.extend_from_slice(&[0x80, 0, 0, 34]); // last block, STREAMINFO, 34 bytes
    flac.extend_from_slice(&streaminfo(sample_rate, samples.len() as u64));
    for (number, block) in samples.chunks(FLAC_BLOCK).enumerate() {
        flac.extend_from_slice(&flac_frame(number, block, sample_rate));
    }
    flac
}

fn streaminfo(sample_rate: u32, total_samples: u64) -> [u8; 34] {
    let block = u16::try_from(FLAC_BLOCK).expect("block size");
    let mut info = [0u8; 34];
    info[0..2].copy_from_slice(&block.to_be_bytes());
    info[2..4].copy_from_slice(&block.to_be_bytes());
    // Frame sizes (bytes 4..10) and the MD5 (18..34): 0, unknown.
    // 20 bits rate, 3 bits channels - 1 (0), 5 bits depth - 1 (15), 36 bits samples.
    let packed: u64 = (u64::from(sample_rate) << 44) | (15 << 36) | total_samples;
    info[10..18].copy_from_slice(&packed.to_be_bytes());
    info
}

fn flac_frame(number: usize, block: &[i16], sample_rate: u32) -> Vec<u8> {
    let number = u8::try_from(number).expect("under 128 frames: one-byte frame number");
    assert!(number < 0x80, "one-byte frame number");
    let block_len = u16::try_from(block.len() - 1).expect("block size");
    let mut frame = vec![
        0xFF,
        0xF8,                               // sync, fixed block size
        0x70 | flac_rate_code(sample_rate), // block size in 16 bits at the end
        0x08,                               // mono, 16 bits per sample
        number,
    ];
    frame.extend_from_slice(&block_len.to_be_bytes());
    frame.push(crc8(&frame));
    frame.push(0x02); // verbatim subframe, no wasted bits
    for sample in block {
        frame.extend_from_slice(&sample.to_be_bytes());
    }
    let crc = crc16(&frame);
    frame.extend_from_slice(&crc.to_be_bytes());
    frame
}

fn crc8(bytes: &[u8]) -> u8 {
    bytes.iter().fold(0u8, |crc, byte| {
        (0..8).fold(crc ^ byte, |c, _| {
            if c & 0x80 != 0 {
                (c << 1) ^ 0x07
            } else {
                c << 1
            }
        })
    })
}

fn crc16(bytes: &[u8]) -> u16 {
    bytes.iter().fold(0u16, |crc, byte| {
        (0..8).fold(crc ^ (u16::from(*byte) << 8), |c, _| {
            if c & 0x8000 != 0 {
                (c << 1) ^ 0x8005
            } else {
                c << 1
            }
        })
    })
}

/// `audio` with `tags` written into its native tag (ID3v2 for MP3, Vorbis
/// comments for FLAC, RIFF INFO for WAV), or `tag_type` when given.
pub fn with_tags(audio: &[u8], tag_type: Option<TagType>, tags: &TrackTags) -> Vec<u8> {
    let mut cursor = Cursor::new(audio.to_vec());
    let mut file = Probe::new(&mut cursor)
        .guess_file_type()
        .expect("probe")
        .read()
        .expect("generated audio parses");
    let tag_type = tag_type.unwrap_or_else(|| file.primary_tag_type());
    file.insert_tag(tag_of(tag_type, tags));
    cursor.set_position(0);
    file.save_to(&mut cursor, WriteOptions::default())
        .expect("tags written");
    cursor.into_inner()
}

fn tag_of(tag_type: TagType, tags: &TrackTags) -> Tag {
    let mut tag = Tag::new(tag_type);
    if let Some(v) = tags.title {
        tag.set_title(v.into());
    }
    if let Some(v) = tags.artist {
        tag.set_artist(v.into());
    }
    if let Some(v) = tags.album_artist {
        tag.insert_text(ItemKey::AlbumArtist, v.into());
    }
    if let Some(v) = tags.album {
        tag.set_album(v.into());
    }
    if let Some(v) = tags.genre {
        tag.set_genre(v.into());
    }
    if let Some(v) = tags.track_no {
        tag.set_track(v);
    }
    if let Some(v) = tags.disc_no {
        tag.set_disk(v);
    }
    if let Some(year) = tags.year {
        tag.set_date(Timestamp {
            year,
            ..Timestamp::default()
        });
    }
    if let Some(cover) = &tags.cover {
        tag.push_picture(cover_picture(cover.clone()));
    }
    tag
}

/// `bytes` as a front cover, typed from its signature.
pub fn cover_picture(bytes: Vec<u8>) -> Picture {
    let mime = if bytes.starts_with(b"\x89PNG") {
        MimeType::Png
    } else {
        MimeType::Jpeg
    };
    Picture::unchecked(bytes)
        .pic_type(PictureType::CoverFront)
        .mime_type(mime)
        .build()
}

/// The cover the tagged fixtures embed: a 600 × 600 generated scene.
pub fn fixture_cover() -> Vec<u8> {
    super::scene_jpeg(7, 600, 600, 85)
}

pub const ALBUM: &str = "Acorn Songs";
pub const ALBUM_ARTIST: &str = "The Squirrels";
pub const YEAR: u16 = 2025;

/// `track-01.mp3`: two seconds of MP3 silence, ID3v2 tags and a cover.
pub fn track_01_mp3() -> Vec<u8> {
    let tags = TrackTags {
        title: Some("Winter Storage"),
        artist: Some(ALBUM_ARTIST),
        album_artist: Some(ALBUM_ARTIST),
        album: Some(ALBUM),
        genre: Some("Folk"),
        track_no: Some(1),
        disc_no: Some(1),
        year: Some(YEAR),
        cover: Some(fixture_cover()),
    };
    with_tags(&mp3_silence(77), None, &tags)
}

/// `track-02.flac`: a two-second sine, Vorbis comments, a guest artist and a cover.
pub fn track_02_flac() -> Vec<u8> {
    let tags = TrackTags {
        title: Some("Hazelnut Waltz"),
        artist: Some("Hazel"),
        album_artist: Some(ALBUM_ARTIST),
        album: Some(ALBUM),
        genre: Some("Folk"),
        track_no: Some(2),
        disc_no: Some(1),
        year: Some(YEAR),
        cover: Some(fixture_cover()),
    };
    with_tags(&flac_sine(22_050, 2_000), None, &tags)
}

/// `untagged.wav`: a 1.5-second sine, no tags at all.
pub fn untagged_wav() -> Vec<u8> {
    wav_sine(22_050, 1_500)
}
