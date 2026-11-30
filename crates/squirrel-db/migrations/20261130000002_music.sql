-- FROZEN once merged: never edit; add a new migration instead.
-- Music: a hidden per-user root holding audio files, the library built from
-- their tags, playlists, favourites, plays, and read-only sharing of albums
-- and playlists. Plan: docs/plans/2026-11-30-music.md.

-- The section a node belongs to, outside the file tree: 'music' for the
-- hidden Music root and everything in it. Inherited from the parent on insert;
-- a node never changes section.
ALTER TABLE nodes ADD COLUMN section TEXT CHECK (section IN ('music'));

CREATE FUNCTION nodes_inherit_section() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.parent_id IS NOT NULL THEN
        NEW.section := (SELECT section FROM nodes WHERE id = NEW.parent_id);
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER nodes_inherit_section BEFORE INSERT ON nodes
    FOR EACH ROW EXECUTE FUNCTION nodes_inherit_section();

CREATE FUNCTION nodes_keep_section() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.section IS DISTINCT FROM OLD.section
       OR (NEW.parent_id IS DISTINCT FROM OLD.parent_id AND NEW.parent_id IS NOT NULL
           AND (SELECT section FROM nodes WHERE id = NEW.parent_id)
               IS DISTINCT FROM NEW.section) THEN
        RAISE EXCEPTION 'a node cannot change section' USING ERRCODE = 'check_violation',
            CONSTRAINT = 'nodes_section_fixed';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER nodes_keep_section BEFORE UPDATE OF parent_id, section ON nodes
    FOR EACH ROW EXECUTE FUNCTION nodes_keep_section();

-- One Music root per user.
CREATE UNIQUE INDEX nodes_section_root_key ON nodes (owner_id, section)
    WHERE parent_id IS NULL AND section IS NOT NULL;

INSERT INTO nodes (id, owner_id, parent_id, name, kind, section)
SELECT gen_random_uuid(), u.id, NULL, 'Music', 'folder', 'music'
  FROM users u
 WHERE NOT EXISTS (SELECT 1 FROM nodes n
                    WHERE n.owner_id = u.id AND n.parent_id IS NULL AND n.section = 'music');

-- Audio files get a media row (cover thumbnails) and their tags, per blob.
ALTER TABLE media DROP CONSTRAINT media_kind_check;
ALTER TABLE media ADD CONSTRAINT media_kind_check
    CHECK (kind IN ('image', 'pdf', 'text', 'audio'));

CREATE TABLE audio_tags (
    sha256        TEXT PRIMARY KEY REFERENCES media (sha256) ON DELETE CASCADE,
    title         TEXT CHECK (char_length(title) <= 500),
    artist        TEXT CHECK (char_length(artist) <= 500),
    album_artist  TEXT CHECK (char_length(album_artist) <= 500),
    album         TEXT CHECK (char_length(album) <= 500),
    genre         TEXT CHECK (char_length(genre) <= 500),
    track_no      INTEGER CHECK (track_no >= 0),
    disc_no       INTEGER CHECK (disc_no >= 0),
    year          INTEGER CHECK (year BETWEEN 0 AND 9999),
    duration_ms   BIGINT NOT NULL DEFAULT 0 CHECK (duration_ms >= 0),
    codec         TEXT NOT NULL CHECK (char_length(codec) BETWEEN 1 AND 32),
    bitrate_kbps  INTEGER CHECK (bitrate_kbps >= 0)
);

-- The library. Names are matched per owner on `lower(name)`.
CREATE TABLE music_artists (
    id          UUID PRIMARY KEY,
    owner_id    UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name        TEXT NOT NULL CHECK (char_length(name) BETWEEN 1 AND 500),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT music_artists_id_owner_key UNIQUE (id, owner_id)
);
CREATE UNIQUE INDEX music_artists_name_key ON music_artists (owner_id, lower(name));

CREATE TABLE music_albums (
    id          UUID PRIMARY KEY,
    owner_id    UUID NOT NULL,
    artist_id   UUID NOT NULL,
    title       TEXT NOT NULL CHECK (char_length(title) BETWEEN 1 AND 500),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT music_albums_id_owner_key UNIQUE (id, owner_id),
    CONSTRAINT music_albums_artist_fkey FOREIGN KEY (artist_id, owner_id)
        REFERENCES music_artists (id, owner_id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX music_albums_title_key ON music_albums (owner_id, artist_id, lower(title));
CREATE INDEX music_albums_artist_idx ON music_albums (artist_id);

-- One row per live or trashed file of a Music root. Visible while its node is live.
CREATE TABLE music_tracks (
    node_id      UUID PRIMARY KEY,
    owner_id     UUID NOT NULL,
    album_id     UUID NOT NULL,
    artist_id    UUID NOT NULL,
    title        TEXT NOT NULL CHECK (char_length(title) BETWEEN 1 AND 500),
    disc_no      INTEGER CHECK (disc_no >= 0),
    track_no     INTEGER CHECK (track_no >= 0),
    duration_ms  BIGINT NOT NULL DEFAULT 0 CHECK (duration_ms >= 0),
    year         INTEGER,
    genre        TEXT,
    codec        TEXT NOT NULL,
    bitrate_kbps INTEGER,
    added_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    search       TSVECTOR NOT NULL,
    CONSTRAINT music_tracks_node_fkey FOREIGN KEY (node_id, owner_id)
        REFERENCES nodes (id, owner_id) ON DELETE CASCADE,
    -- Cascades: an album or artist is deleted only once it has no track
    -- (the trigger below) or with its owner, whatever the cascade order.
    CONSTRAINT music_tracks_album_fkey FOREIGN KEY (album_id, owner_id)
        REFERENCES music_albums (id, owner_id) ON DELETE CASCADE,
    CONSTRAINT music_tracks_artist_fkey FOREIGN KEY (artist_id, owner_id)
        REFERENCES music_artists (id, owner_id) ON DELETE CASCADE
);
CREATE INDEX music_tracks_album_idx ON music_tracks (album_id, disc_no, track_no);
CREATE INDEX music_tracks_artist_idx ON music_tracks (artist_id);
CREATE INDEX music_tracks_owner_added_idx ON music_tracks (owner_id, added_at DESC, node_id DESC);
CREATE INDEX music_tracks_owner_title_idx ON music_tracks (owner_id, lower(title), node_id);
CREATE INDEX music_tracks_search_idx ON music_tracks USING GIN (search);

-- Albums and artists left without tracks go with their last track.
-- Cataloguing takes the owner lock (as the trash does), so a track being
-- added to an album never races the deletion of its last other track.
CREATE FUNCTION music_tracks_drop_orphans() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    album_artist UUID := (SELECT artist_id FROM music_albums WHERE id = OLD.album_id);
BEGIN
    DELETE FROM music_albums al
     WHERE al.id = OLD.album_id
       AND NOT EXISTS (SELECT 1 FROM music_tracks t WHERE t.album_id = OLD.album_id);
    DELETE FROM music_artists ar
     WHERE ar.id IN (OLD.artist_id, album_artist)
       AND NOT EXISTS (SELECT 1 FROM music_tracks t WHERE t.artist_id = ar.id)
       AND NOT EXISTS (SELECT 1 FROM music_albums a WHERE a.artist_id = ar.id);
    RETURN NULL;
END $$;
CREATE TRIGGER music_tracks_drop_orphans AFTER DELETE OR UPDATE OF album_id, artist_id
    ON music_tracks FOR EACH ROW EXECUTE FUNCTION music_tracks_drop_orphans();

CREATE TABLE playlists (
    id          UUID PRIMARY KEY,
    owner_id    UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    name        TEXT NOT NULL CHECK (char_length(name) BETWEEN 1 AND 100),
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT playlists_id_owner_key UNIQUE (id, owner_id)
);
CREATE INDEX playlists_owner_idx ON playlists (owner_id, updated_at DESC, id DESC);

-- A track may appear more than once. `position` leaves gaps (1024 apart).
CREATE TABLE playlist_items (
    id           UUID PRIMARY KEY,
    playlist_id  UUID NOT NULL,
    owner_id     UUID NOT NULL,
    node_id      UUID NOT NULL,
    position     BIGINT NOT NULL,
    added_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT playlist_items_playlist_fkey FOREIGN KEY (playlist_id, owner_id)
        REFERENCES playlists (id, owner_id) ON DELETE CASCADE,
    CONSTRAINT playlist_items_track_fkey FOREIGN KEY (node_id)
        REFERENCES music_tracks (node_id) ON DELETE CASCADE,
    -- Checked at commit: renumbering rewrites every position in one statement.
    CONSTRAINT playlist_items_position_key UNIQUE (playlist_id, position)
        DEFERRABLE INITIALLY DEFERRED
);
CREATE INDEX playlist_items_node_idx ON playlist_items (node_id);

CREATE TABLE music_favourites (
    user_id     UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    node_id     UUID REFERENCES music_tracks (node_id) ON DELETE CASCADE,
    album_id    UUID REFERENCES music_albums (id) ON DELETE CASCADE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT music_favourites_one_subject CHECK ((node_id IS NULL) <> (album_id IS NULL))
);
CREATE UNIQUE INDEX music_favourites_track_key ON music_favourites (user_id, node_id)
    WHERE node_id IS NOT NULL;
CREATE UNIQUE INDEX music_favourites_album_key ON music_favourites (user_id, album_id)
    WHERE album_id IS NOT NULL;
CREATE INDEX music_favourites_user_idx ON music_favourites (user_id, created_at DESC);

CREATE TABLE music_plays (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    node_id     UUID NOT NULL REFERENCES music_tracks (node_id) ON DELETE CASCADE,
    played_at   TIMESTAMPTZ NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX music_plays_once_key ON music_plays (user_id, node_id, played_at);
CREATE INDEX music_plays_user_idx ON music_plays (user_id, played_at DESC);
CREATE INDEX music_plays_node_idx ON music_plays (node_id);
CREATE INDEX music_plays_purge_idx ON music_plays (played_at);

-- Read-only shares of music albums and playlists. Exactly one subject.
ALTER TABLE shares ADD COLUMN music_album_id UUID;
ALTER TABLE shares ADD COLUMN playlist_id UUID;
ALTER TABLE shares DROP CONSTRAINT shares_one_subject;
ALTER TABLE shares ADD CONSTRAINT shares_one_subject CHECK (
    num_nonnulls(node_id, album_id, music_album_id, playlist_id) = 1);
ALTER TABLE shares ADD CONSTRAINT shares_music_read_only CHECK (
    (music_album_id IS NULL AND playlist_id IS NULL) OR permission = 'read');
ALTER TABLE shares ADD CONSTRAINT shares_music_album_fkey FOREIGN KEY (music_album_id, owner_id)
    REFERENCES music_albums (id, owner_id) ON DELETE CASCADE;
ALTER TABLE shares ADD CONSTRAINT shares_playlist_fkey FOREIGN KEY (playlist_id, owner_id)
    REFERENCES playlists (id, owner_id) ON DELETE CASCADE;
CREATE UNIQUE INDEX shares_music_album_recipient_key ON shares (music_album_id, recipient_id)
    WHERE music_album_id IS NOT NULL;
CREATE UNIQUE INDEX shares_playlist_recipient_key ON shares (playlist_id, recipient_id)
    WHERE playlist_id IS NOT NULL;

ALTER TABLE notifications ADD COLUMN music_album_id UUID
    REFERENCES music_albums (id) ON DELETE CASCADE;
ALTER TABLE notifications ADD COLUMN playlist_id UUID REFERENCES playlists (id) ON DELETE CASCADE;
ALTER TABLE notifications DROP CONSTRAINT notifications_one_subject;
ALTER TABLE notifications ADD CONSTRAINT notifications_one_subject CHECK (
    num_nonnulls(node_id, album_id, music_album_id, playlist_id) = 1);
CREATE INDEX notifications_music_album_idx ON notifications (music_album_id)
    WHERE music_album_id IS NOT NULL;
CREATE INDEX notifications_playlist_idx ON notifications (playlist_id) WHERE playlist_id IS NOT NULL;
