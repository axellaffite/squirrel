# Squirrel

**A home drive you run yourself.** Squirrel keeps your family's files and photos on a small
computer at home: a web app to browse, search and share them, and a phone app that backs up
your camera roll. Nothing leaves the house unless you share it, not even to recognise faces
or understand what is in a photo.

![The photo timeline](docs/screenshots/photos.jpg)

## What it does

**Files.** Folders, uploads of any size (resumed after a lost connection), rename, move, and a
trash that keeps things 30 days. Images, videos, PDFs and text open in the browser; text files
can be edited by several people at once. Each user has their own space, with an optional
quota.

![Files, folders first, sorted by any column](docs/screenshots/files.png)

**Photos.** Every photo and video in your drive lands on one timeline, grouped by month and day,
with the date, camera and place they were taken (places come from an offline map, no request
leaves the server). Albums you fill by hand, or that fill themselves from a rule ("everything
from Québec in 2026"). Near-identical copies are found and grouped so you can keep the best
one. HEIC photos from iPhones are supported.

![A photo in the viewer](docs/screenshots/lightbox.jpg)

![Albums](docs/screenshots/albums.png)

**Music.** A music library of its own, kept apart from your files: albums, artists and covers
come from the files' tags. Make playlists, like tracks and albums, and find what you played or
added last. On the web, a player keeps playing while you browse. The Android app streams your
music or keeps albums and playlists on the phone for offline listening. In the car, Squirrel
is an Android Auto app: browse, search or say "play … on Squirrel". Its home shows the playlists
you played last and the music you added last, each playlist opens on a Play and a Shuffle
button, and the player has Shuffle and Repeat (the whole playlist, or the track playing). Share an
album or a playlist, read-only, with someone on the server.

**Search that understands photos.** Photos are tagged ("beach", "dog", "snow") and
searchable by what they show, in any language ("dog on the beach", "chien sur la plage").
Faces are grouped into people you can name. It all runs on the server's own processor, and
each user can turn faces off.

**Search in documents.** File names, PDFs and text files are searched by their content.

**Sharing.** Share a folder or an album with others on the server, to read or to edit, and
comment on photos together; notifications tell you when something is shared with you or
commented on. To share with someone who has no account, make a **public link** to a folder,
a file or an album, with an optional expiry date and password. Links are served through
[Tailscale Funnel](https://tailscale.com/kb/1223/funnel), on a separate address that opens
nothing but the link pages.

![Sharing a folder with a public link](docs/screenshots/share.png)

| A shared photo | A shared folder |
| --- | --- |
| ![A public link to a photo](docs/screenshots/public-file.jpg) | ![A public link to a folder](docs/screenshots/public-folder.png) |

**Phone app.** An Android and iOS app backs up your camera roll in the background. It only ever
adds: deleting a photo on the phone never deletes it from the server. Each phone can be
signed out from the web. On Android it also plays your music, at home and in the car.

**Private by design.** Invitation-only accounts, everything served over HTTPS inside your
[Tailscale](https://tailscale.com) network, files stored once however many times they are
uploaded, and untrusted files decoded in sandboxed processes with memory and time limits.

## Install

Squirrel runs on a Linux mini PC or any always-on machine with Docker: one image runs the web
server and the background worker next to Postgres.

1. Follow [`deploy/README.md`](deploy/README.md): prepare the server, create the settings
   file, then take `docker-compose.yml` from the
   [latest release](https://github.com/axellaffite/squirrel/releases/latest) and run
   `docker compose up -d`. Docker pulls the image (`ghcr.io/axellaffite/squirrel`) for your
   machine. To run your own build instead, `deploy/ship.sh <ssh-host>` builds and starts it.
2. Open the address Tailscale gives the server, enter the setup code from the settings file,
   and create the administrator account.
3. Invite everyone else from Settings › Invitations, and install the phone app
   ([`mobile/README.md`](mobile/README.md)).

The image comes with everything, machine learning models included; nothing is downloaded at
run time. Public links are optional: the deploy guide covers them.

### Android Auto with the APK

Android Auto only lists apps installed from the Play Store. If you installed Squirrel from the
APK on the [releases page](https://github.com/axellaffite/squirrel/releases), allow it once:

1. On the phone, open Android Auto's settings: search for "Android Auto" in Settings (on a
   Samsung: Settings › Connected devices › Android Auto).
2. Scroll to the bottom and tap **Version** about ten times, then accept: developer mode is on.
3. In the **⋮** menu › **Developer settings**, tick **Unknown sources**.
4. Restart Android Auto: force-stop it (Settings › Apps › Android Auto › Force stop) or
   disconnect from the car and connect again. It reads its list of apps when it starts.

Squirrel then shows with the car's media apps. If an update of Android Auto turns Unknown
sources off again, Squirrel disappears from the car until you tick it again.

## Documentation

| | |
| --- | --- |
| [`deploy/README.md`](deploy/README.md) | Installing on a home server, updates, backups, public links |
| [`docs/configuration.md`](docs/configuration.md) | Every setting, the data directory, administration, media processing and machine learning |
| [`docs/development.md`](docs/development.md) | Running from source, tests, the phone app build, the API contract |
| [`MASTER.md`](MASTER.md) | The design system |
| [`docs/plans/`](docs/plans/) | Design documents, one per feature |

## Built with

Rust ([axum](https://github.com/tokio-rs/axum), [sqlx](https://github.com/launchbadge/sqlx)) and
Postgres with [pgvector](https://github.com/pgvector/pgvector) on the server;
[Svelte](https://svelte.dev) for the web app, built into the server binary; Kotlin
Multiplatform and Compose for the phone app; [ONNX Runtime](https://onnxruntime.ai) with
SigLIP2, YuNet and SFace for machine learning; libvips, libheif and pdfium for previews.

The screenshots show public-domain photos from Wikimedia Commons
([sources](docs/screenshots/SOURCES.md)).

## Licence

[MIT](LICENSE). The machine learning models, ONNX Runtime, pdfium and the GeoNames place names
are fetched or bundled under their own licences, kept next to each of them.
