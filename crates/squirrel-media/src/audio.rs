//! Music files: tags, properties and the embedded cover, read with `lofty`
//! (pure Rust, no `execve`: it runs in the media sandbox like every decoder).

use std::fs::File;
use std::io::{BufReader, Cursor};
use std::path::Path;

use lofty::config::{GlobalOptions, ParseOptions, ParsingMode, apply_global_options};
use lofty::error::FileParseError;
use lofty::file::{AudioFile, FileType, TaggedFile, TaggedFileExt};
use lofty::mp4::{Mp4Codec, Mp4File};
use lofty::picture::{Picture, PictureType};
use lofty::probe::Probe;
use lofty::tag::{Accessor, ItemKey, Tag};
use serde::{Deserialize, Serialize};

use crate::render::{Rendered, render_variants};
use crate::thumbs::{DecodeLimits, ThumbError, decode};

/// Embedded covers larger than this are ignored.
pub const MAX_COVER_BYTES: usize = 16 * 1024 * 1024;
/// Longest tag value kept, in characters.
pub const MAX_TAG_CHARS: usize = 500;
/// Largest single allocation lofty may make: a cover at the cap, with room to spare.
const ALLOCATION_LIMIT: usize = 2 * MAX_COVER_BYTES;

/// What a music file says about itself. Text fields are trimmed, without NUL
/// characters, at most [`MAX_TAG_CHARS`] long, and `None` rather than empty.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct AudioInfo {
    pub title: Option<String>,
    pub artist: Option<String>,
    pub album_artist: Option<String>,
    pub album: Option<String>,
    pub genre: Option<String>,
    pub track_no: Option<u32>,
    pub disc_no: Option<u32>,
    pub year: Option<i32>,
    /// 0 when unknown.
    pub duration_ms: u64,
    pub bitrate_kbps: Option<u32>,
    pub sample_rate: Option<u32>,
    pub channels: Option<u8>,
    /// Short and lowercase: "mp3", "flac", "aac", "alac", "vorbis", "opus", "wav", "aiff"…
    pub codec: String,
}

#[derive(Debug, thiserror::Error)]
pub enum AudioError {
    /// No audio format lofty knows.
    #[error("unknown audio format")]
    UnknownFormat,
    /// A known format, but broken or truncated.
    #[error("unreadable audio file: {0}")]
    Unreadable(String),
    #[error("i/o error: {0}")]
    Io(#[from] std::io::Error),
}

/// The tags and properties of `input`, and its embedded cover rendered into
/// `out_dir` as `thumb.webp` and `preview.webp` ([`render_variants`]: a
/// cover has no original to render a preview from on request). A cover that
/// does not decode gives `None`; only writing the variants can fail.
pub fn inspect(
    input: &Path,
    out_dir: &Path,
    limits: DecodeLimits,
) -> Result<(AudioInfo, Option<Rendered>), AudioError> {
    let (file, mp4_codec) = read(input)?;
    let tags = ordered_tags(&file);
    let info = audio_info(&file, &tags, mp4_codec);
    let rendered = match cover(&tags) {
        Some(picture) => render_cover(picture.data(), out_dir, limits)?,
        None => None,
    };
    Ok((info, rendered))
}

/// Reads `input` with its covers; when that fails (a cover past lofty's
/// allocation limit, a broken picture frame), once more without them.
fn read(input: &Path) -> Result<(TaggedFile, Option<Mp4Codec>), AudioError> {
    apply_global_options(
        GlobalOptions::new()
            .use_custom_resolvers(false)
            .allocation_limit(ALLOCATION_LIMIT),
    );
    let with_covers = ParseOptions::new().parsing_mode(ParsingMode::BestAttempt);
    match read_with(input, with_covers) {
        Err(AudioError::Unreadable(_)) => {
            let without_covers = ParseOptions::new()
                .parsing_mode(ParsingMode::BestAttempt)
                .read_cover_art(false);
            read_with(input, without_covers)
        }
        result => result,
    }
}

fn read_with(
    input: &Path,
    options: ParseOptions,
) -> Result<(TaggedFile, Option<Mp4Codec>), AudioError> {
    // The blob has no extension: the format comes from the bytes alone.
    let probe = Probe::new(BufReader::new(File::open(input)?))
        .options(options)
        .guess_file_type()
        .map_err(|err| match err.kind() {
            std::io::ErrorKind::UnexpectedEof => AudioError::UnknownFormat,
            _ => AudioError::Io(err),
        })?;
    match probe.file_type() {
        None => Err(AudioError::UnknownFormat),
        // Read directly: the codec is only on the MP4-specific properties.
        Some(FileType::Mp4) => {
            let mut reader = probe.into_inner();
            let mp4 = Mp4File::read_from(&mut reader, options).map_err(unreadable)?;
            let codec = mp4.properties().codec();
            Ok((mp4.into(), codec))
        }
        Some(_) => probe.read().map(|file| (file, None)).map_err(unreadable),
    }
}

fn unreadable(err: FileParseError) -> AudioError {
    if err.is_unknown_format() {
        return AudioError::UnknownFormat;
    }
    // The innermost cause says what was wrong ("not enough data…"); no paths in it.
    let mut reason = err.to_string();
    let mut source = std::error::Error::source(&err);
    while let Some(cause) = source {
        reason = format!("{err}: {cause}");
        source = cause.source();
    }
    AudioError::Unreadable(reason)
}

/// The primary tag first, then the others in file order.
fn ordered_tags(file: &TaggedFile) -> Vec<&Tag> {
    let primary = file.primary_tag();
    primary
        .into_iter()
        .chain(
            file.tags()
                .iter()
                .filter(|tag| Some(tag.tag_type()) != primary.map(Tag::tag_type)),
        )
        .collect()
}

fn audio_info(file: &TaggedFile, tags: &[&Tag], mp4_codec: Option<Mp4Codec>) -> AudioInfo {
    let text = |get: fn(&Tag) -> Option<String>| tags.iter().find_map(|tag| get(tag));
    let number = |key: ItemKey| tags.iter().find_map(|tag| leading_number(tag, key));
    let properties = file.properties();
    AudioInfo {
        title: text(|tag| clean(tag.title().as_deref())),
        artist: text(|tag| clean(tag.artist().as_deref())),
        album_artist: text(|tag| clean(tag.get_string(ItemKey::AlbumArtist))),
        album: text(|tag| clean(tag.album().as_deref())),
        genre: text(|tag| clean(tag.genre().as_deref())),
        track_no: number(ItemKey::TrackNumber),
        disc_no: number(ItemKey::DiscNumber),
        year: tags
            .iter()
            .find_map(|tag| tag.date())
            .map(|date| i32::from(date.year))
            .filter(|year| *year > 0),
        duration_ms: u64::try_from(properties.duration().as_millis()).unwrap_or(u64::MAX),
        bitrate_kbps: properties
            .audio_bitrate()
            .or(properties.overall_bitrate())
            .filter(|rate| *rate > 0),
        sample_rate: properties.sample_rate().filter(|rate| *rate > 0),
        channels: properties.channels().filter(|count| *count > 0),
        codec: codec_name(file.file_type(), mp4_codec),
    }
}

/// "3" from "3", "03" or "3/12"; `None` for 0 or anything else.
fn leading_number(tag: &Tag, key: ItemKey) -> Option<u32> {
    let value = tag.get_string(key)?;
    let head = value.split('/').next()?.trim();
    head.parse::<u32>().ok().filter(|n| *n > 0)
}

/// Trimmed, without NUL characters, at most [`MAX_TAG_CHARS`]; `None` when empty.
pub fn clean(value: Option<&str>) -> Option<String> {
    let without_nul: String = value?.chars().filter(|c| *c != '\0').collect();
    let capped: String = without_nul.trim().chars().take(MAX_TAG_CHARS).collect();
    let trimmed = capped.trim_end();
    (!trimmed.is_empty()).then(|| trimmed.to_owned())
}

pub fn codec_name(file_type: FileType, mp4_codec: Option<Mp4Codec>) -> String {
    let name = match file_type {
        FileType::Mpeg => "mp3",
        FileType::Flac => "flac",
        FileType::Aac => "aac",
        FileType::Mp4 => match mp4_codec {
            Some(Mp4Codec::ALAC) => "alac",
            Some(Mp4Codec::MP3) => "mp3",
            Some(Mp4Codec::FLAC) => "flac",
            _ => "aac",
        },
        FileType::Vorbis => "vorbis",
        FileType::Opus => "opus",
        FileType::Wav => "wav",
        FileType::Aiff => "aiff",
        FileType::Ape => "ape",
        FileType::Mpc => "mpc",
        FileType::Speex => "speex",
        FileType::WavPack => "wavpack",
        FileType::Custom(name) => return name.to_lowercase(),
        other => return format!("{other:?}").to_lowercase(),
    };
    name.to_owned()
}

/// The front cover, else the first picture, of any tag; never one past [`MAX_COVER_BYTES`].
fn cover<'a>(tags: &[&'a Tag]) -> Option<&'a Picture> {
    let pictures = || tags.iter().flat_map(|tag| tag.pictures());
    pictures()
        .find(|picture| picture.pic_type() == PictureType::CoverFront)
        .or_else(|| pictures().next())
        .filter(|picture| !picture.data().is_empty() && picture.data().len() <= MAX_COVER_BYTES)
}

/// `Ok(None)` when the cover does not decode (or is past `limits`); an error
/// only when the variants cannot be written.
fn render_cover(
    bytes: &[u8],
    out_dir: &Path,
    limits: DecodeLimits,
) -> Result<Option<Rendered>, AudioError> {
    let decoded = match decode(Cursor::new(bytes), limits) {
        Ok(decoded) => decoded,
        Err(ThumbError::Io(err)) => return Err(AudioError::Io(err)),
        Err(_) => return Ok(None),
    };
    match render_variants(&decoded.upright(), out_dir) {
        Ok(rendered) => Ok(Some(rendered)),
        Err(ThumbError::Io(err)) => Err(AudioError::Io(err)),
        Err(_) => Ok(None),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tag_text_is_cleaned_and_capped_on_a_char_boundary() {
        assert_eq!(clean(None), None);
        assert_eq!(clean(Some("  \0 ")), None);
        assert_eq!(clean(Some(" Ab\0ba ")).as_deref(), Some("Abba"));
        let long = "é".repeat(MAX_TAG_CHARS + 20);
        let capped = clean(Some(&long)).unwrap();
        assert_eq!(capped.chars().count(), MAX_TAG_CHARS);
    }

    #[test]
    fn codecs_have_short_lowercase_names() {
        assert_eq!(codec_name(FileType::Mpeg, None), "mp3");
        assert_eq!(codec_name(FileType::Mp4, None), "aac");
        assert_eq!(codec_name(FileType::Mp4, Some(Mp4Codec::ALAC)), "alac");
        assert_eq!(codec_name(FileType::Vorbis, None), "vorbis");
        assert_eq!(codec_name(FileType::WavPack, None), "wavpack");
    }
}
