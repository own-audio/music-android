# Changelog

All notable changes to own.audio Music for Android. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [Unreleased]

## [1.0.5] - 2026-12-14

### Added

- **Who Can Listen** on own.audio, for the family's admin: which members may listen to an album
  or to all of an artist's songs, a tick each, **Everyone** or **Nobody**. On an album the admin's
  **Share My Songs with the Family** opens it instead of sharing with everyone (the admin's own
  private songs are shared on saving, only with those ticked); on a shared album and on an artist
  it is in the **More** menu. It writes the server's per-member exceptions, song by song, with
  `GET /api/v1/family/members/{id}/access` read fresh before each
  `PUT /api/v1/family/members/{id}/grants`, keeping each member's other exceptions and storing
  only what differs from their default. These two calls are the app's only `/api/v1` ones: the
  server keeps per-member access on v1 by design. Admins, members not active and pending
  invitations aren't listed. Not on Navidrome or Jellyfin, which have no such model.

## [1.0.4] - 2026-12-06

### Added

- "Not for Me" on own.audio: a thumb down left of the title in the player, opposite the star, as
  in the iOS app. It sends `PUT /api/v2/me/feedback/track/{id}` with `dislike` (the server plays
  the song less often in this listener's mixes and smart playlists, wearing off over months; the
  library and the family are untouched) and moves to the next song. Shown where the source offers
  the new `DISLIKES` capability (own.audio), not offline.
- Uploading music from the device to an own.audio server (hosted or self-hosted), as in the iOS
  app: **Choose Songs…** picks one song or several, **Choose a Folder…** a whole folder with its
  subfolders, in the system's file picker. Each song gets a storage link, its bytes are streamed
  from the picked file, then `POST /api/v2/tracks` makes the song with the song's id as its
  `Idempotency-Key`, so a retry can't make two. Three at a time, in a WorkManager job that goes on
  with the app in the background and after a restart; the picked files' read permission is kept
  until their songs are up. The server reads the tags; songs are private to the uploader.
  **Upload Music** shows progress, the songs that failed and why, **Try Again**, **Stop
  Uploading** and **Clear List**. Home shows a line while songs are going up, and the library
  catches up as they arrive. **Upload** sits next to Shuffle All on Home; the Library tab has an
  upload button and an **Upload Music** row (in the sidebar on a tablet); Settings has **Add
  Music**. Offered for own.audio servers signed in with an account, not the public demo.
- An empty own.audio library shows **Add Your Music** on Home instead of "No Music Yet": own.audio
  has no music of its own; upload from this phone or tablet, or from a computer on the web app
  (app.own.audio for the hosted service, the server's own address otherwise), with **Send Link** to
  send that page to a computer. Shuffle All is hidden while there is nothing to shuffle.

### Changed

- The welcome screen says what own.audio is: it has no music of its own, you upload your files.
- Plays on own.audio are reported the way the server learns taste from them, as in the iOS app:
  every listening of three seconds or more, not only those past the half-song-or-four-minutes
  mark, each with how it ended (`completed` when played out, crossfade and gapless included;
  `skipped` on next, previous or a jump in the queue; `stopped` on Stop; `replaced` when
  something else was started) and the audio actually heard as `listened_ms` (the position moved
  while playing: pauses, seeks and stalls don't count; it was the time since the start). The
  server counts only plays with an ending for a listener's track preference, so until now plays
  from the phone added nothing to smart playlists. A pause no longer ends a listening; one the
  app never saw end (closed meanwhile) is sent at the next launch without a reason. They go
  through `/sync/push` from the outbox, waiting on the device while offline, with `device_kind`
  `android`. Subsonic and Jellyfin servers are reported to exactly as before. The **Report Plays
  to the Server** footer, the guide and the privacy policy say so.

## [1.0.3] - 2026-12-01

- Seeking works in MP3s without a seek table streamed from a server behind Cloudflare. Cloudflare leaves the file's length out of a plain answer, and without it the player refused to move the position: the thumb jumped back. Streams now start with a `Range: bytes=0-` request, whose answer has the length. A song partly in the listening cache from before may need to play on past the cached part once first.

## [1.0.2] - 2026-11-29

- Version 1.0.2, versionCode 10002. The versionCode is in `gradle.properties` now, raised by hand with `app.versionName` (major × 10000 + minor × 100 + patch), instead of the commit count passed at build time, so F-Droid's update check can read it from a tag. `release.yml` refuses a tag that doesn't match `app.versionName` or a versionCode that doesn't follow the rule. The F-Droid metadata (`docs/fdroid/`) reads both from `gradle.properties`, updates itself from new tags and, since the foss APK builds byte for byte the same in F-Droid's build server image as on GitHub, ships the GitHub APK with our signature (`Binaries`, `AllowedAPKSigningKeys`). Release notes for 10002 in `fastlane/metadata/android/*/changelogs/`; docs/release.md says how reproducibility was checked and what keeps it.
- The unused Foojay toolchain resolver plugin is gone from `settings.gradle.kts`: no module asks for a toolchain, and F-Droid's scanner refuses the plugin.

## [1.0.1] - 2026-11-28

- The download notification shows at once when a download starts, and progress updates it at most about once a second and only when the percent changes. Progress twice a second next to the player's own notification went over Android's limit of five a second per app, and the download's notification came seconds late or not at all.
- A file whose audio starts after some junk bytes downloads when the server says it is audio (`audio/*`) or its name has an audio extension: the first 16 KB are searched for a real start (an ID3 tag, two MPEG frames in a row, ADTS, `ftyp`, FLAC, Ogg, WAVE, Matroska). An Audiobookshelf book had MP3s with 384 bytes before the first frame and failed with "The server did not send the file". HTML and JSON error pages are still refused.
- Release bundles ask for the native libraries' symbol tables (`debugSymbolLevel = SYMBOL_TABLE`). The two native libraries in the app today (from AndroidX graphics-path and DataStore) arrive already stripped, so Play's "native code without debug symbols" warning stays until they ship symbols.
- Offline search over downloads matches the starts of words like the catalogue's search: "flow" finds "Blooming Flower", "lower" no longer does; one or two letters are still looked for anywhere.

## [1.0.0] - 2026-11-27

First release on Google Play (closed test).

- On tablets and wide windows (tabs as a rail) the mini player sits above the gesture handle or the navigation buttons instead of under them; on phones nothing moves. The player's tools take equal widths, as many whole ones as fit with the rest scrolled to, and their names shrink to fit: Czech "Ekvalizér" was cut at the screen's edge, and larger text no longer cuts a name either.
- Google Play store graphics in English and Czech: the feature graphic, six phone screenshots with the iOS app's headlines, and four 7" and four 10" tablet screenshots, all from the public demo library. `tools/store-screenshots.py` takes them on emulators, `tools/store-graphics.py` frames them.
- Home-screen widgets redesigned: three instead of one. **Player** (4×1: cover, song, artist, previous, play/pause, next), **Now Playing** (4×2: large cover, progress and the same buttons; **Continue** with the last song when nothing is in the player) and **Recently Played** (4×2: the albums played last as a grid of covers that fills the widget's size). Wallpaper colours (Material You) with the play button and progress in the app's colour, the launcher's corner radius, 14–16 sp titles, 48 dp buttons, responsive sizes, picker previews (a preview layout, an image below Android 12, generated previews from Android 15) and English and Czech descriptions. The buttons work without opening the app: play goes to the media service as the notification's does (and resumes the last queue), pause, previous and next go through a media controller. The players are redrawn on play, pause and another song and once a minute while playing. A Recently Played widget placed before keeps working as the new one. Adds `glance-material3` and, for tests, `glance-appwidget-testing` (docs/dependencies.md).
- Sign in with Apple, in both builds: **Continue with Apple** on the own.audio account sheet, under the server form and on Sign In Again, wherever the own.audio server runs Apple's sign-in in the browser (discovery `auth.apple_web`, or the apple-code grant). It opens the server's page in a Custom Tab and comes back by `audio.own.musicplayer:/apple` with a one-time code, tied to the app with PKCE and a `state`; a sign-in waiting for the browser survives the app being ended. Adds AndroidX Browser. docs/android-foundation.md §10.4 changed here (copied to book-android and podcast-android).
- A server that didn't answer (a NAS restarting, no DNS yet at launch) is asked again while the app is on screen — after 15 s, 30 s, 1 min, 2 min, then every 5 min, and at once on coming back to the app or opening its page — instead of staying "Unreachable" until the network changed or Check Now. Nothing is asked in the background, with the screen locked, offline, or of a server that answers.
- Fixes from the test against an own.audio 1.0.7 server with a large library: an artist with songs only on other artists' albums (compilations) lists those albums and shows their count, instead of an empty page with Play and Shuffle off and "0 albums", and Play or Shuffle on such an artist plays only their own songs from those albums; Home shows the downloaded albums when the network went while another tab was open, instead of the server's newest albums under "Downloaded Albums"; a favourite or rating the server has taken follows the server afterwards, so a change made on another device shows here too instead of the one made here staying for the session.
- Fixes from the emulator test of 2026-11-22 (docs/tests/2026-11-22-emulator.md): every swipe-to-remove row (servers, playlist songs, Up Next, downloads, concert songs) runs its action once per swipe and then closes again, and rows are keyed, so a row that stays never sits open and the one moving up into a removed row's place still asks; own.audio answers are read off the main thread, so a search on a larger library no longer fails with "Something went wrong."; Next on the player's screen moves to a concert's next song when the concert is alone in the queue; the Library tab no longer crashes the app when the window changes between phone and tablet width (a tablet turned, a foldable opened); Back on another tab goes to Home instead of leaving the app; tab names stay on one line at large font sizes; a fresh install uses Saver on mobile data, as the guide and the iOS app say; own.audio servers are listed first in Settings and the server menu; a Subsonic server's page explains that its addresses have to be added by hand.
- An account already added is refused instead of saved twice. The first reading of a large own.audio library is about three times faster and shows its progress on the server page ("Reading the library… 120,000 songs"). Offline song search uses a full-text index (catalogue database version 4) and matches the start of words. Shuffle All and genre shuffles no longer fail when the phone's catalogue can't be read, and their failures are logged.
- Release preparation: a release workflow for tags (both flavours' APKs and the Play bundle, signed when the repository has the key), the guide published by GitHub Pages, store texts in English and Czech with the 512 px icon (also F-Droid's layout), the APK size budget per app, and docs/release.md with the maintainer's steps.
- F9 and M13: a thin scrubber like the iOS app's, TalkBack headings, states and values, layouts that stack at the largest text, a library sidebar and a centred player on tablets, phones upright, keyboard keys; removing a server stops its song; misuse tests. Large libraries browse fast: the catalogue database moves to version 3 (artists, paging and song search use their indexes).
- The user guide (`guide/`, for GitHub Pages): every screen, with screenshots.
- F8 and M12: Android Auto (Recently Played, Recently Added, Downloads, Playlists, Artists, Favorites, search), the Recently Played widget, ownmusic:// links (resume, an album, a playlist, the player), the assistant ("play ‹album›", "play my playlist ‹name›", "continue listening") and a Continue Listening shortcut; the hourly refresh also refreshes the widget.
- Starting a narration can carry an Idempotency-Key (with a multipart boundary made from it), so a retried start never begins a second paid job.
- M10 and M11: on own.audio, your own songs, albums and artists get Choose Cover / Choose Picture, Share with the Family and Identify; concerts show their songs in the player, and the owner can edit them (names and start times); a concert resumes where you left it. Identify Library: runs over the whole library or a folder, the review by album with sure matches, other editions and other recordings, undo and delete.
- Navidrome and other Subsonic/OpenSubsonic servers, and Jellyfin (with Quick Connect and a Music Library choice), can be added and played from; their libraries are kept on the phone and read again every six hours on Wi-Fi or with Update Now. Plays reach each server its own way (now playing, progress, stopped; Last.fm's rule). Instant Mix on Jellyfin. The Playlists tab with playlists, smart playlists and the ready-made ones, the playlist page with its edits (rename, cover, share, delete, remove, reorder on own.audio), Add to Playlist, and the smart playlist rule editor with a live count. A favorite or rating the server refuses is undone on screen.
- F5, F6 and M6: downloads and offline — albums, playlists and songs downloaded in the background (two at a time, resumed after the app is killed, Wi-Fi only if chosen, Keep at Most with the least recently played going first), the Downloads tab, Offline Mode and the offline banner, browsing downloads or the whole library offline, favorites, ratings and plays made offline sent later in one batch, live updates while the app is open, and an hourly refresh in the background.
- The library side of smart playlists, playlist editing (description, reorder), sharing songs, albums and playlists with the family, your own covers and artist pictures (through uploads, by id), concert song marks and MusicBrainz identify (runs, review, live progress), all on own.audio's v2 API.
- M7 and M8 (library side): Subsonic/OpenSubsonic and Jellyfin as music sources — browsing, every album order the server has, favorites, ratings (Subsonic), playlists, lyrics, Instant Mix (Jellyfin), ReplayGain and normalization gain, smaller streams, plays and session reports, and the catalogue on the phone read page by page (the catalogue database moves to version 2 to keep format and gain).
- Players wait through long signal gaps instead of failing as "stuck buffering" after ten minutes.
- M4: the playback service and the music screens — Home (Shuffle All, Recently Played, Recently Added, Playlists), Library (artists, albums with every sort, songs, genres, favorites, concerts), album and artist pages, the song menu (Play Next, Add to Queue, Favorite, Rate), Search, the mini player and the full player with Queue, Sleep Timer, Crossfade and Volume Leveling, Lyrics and Equalizer; Settings gains Streaming and Playback. Plays in the background with the media notification, and the last queue comes back paused after a relaunch.
- A privacy policy (PRIVACY.md), linked from Settings → About.
- The music engine on Media3: playback links asked for when a song opens and renewed when they expire (never in a loop), the storage-route retry, a listening cache keyed by song rather than by link, a gapless queue whose edits never touch the playing song, crossfade on two players, ReplayGain from the server or the file's own tags (boosts through the equalizer's input gain), the 6-band equalizer, audio focus only from the first play, the decoder let go 30 s after a pause, and the last queue kept for the next launch.
- F7: the app shell and the own.audio screens — welcome, own.audio account (sign up, sign in, two-factor, Google in the Play build), Try the Demo Library, Add Server, Settings (servers, accent color, language, about, licences, logs), the server page (status and Check Now, sign in again, delete account, name, connection, addresses), Family with invitations and QR codes, Devices and Listening. Settings rows now use the text colour on their cards.
- M1 and M2: the music library layer — one model over all servers, the catalogue on the phone in Room, and own.audio as a source fed by the sync snapshot and change feed (a failed re-sync leaves the old catalogue usable; a cut snapshot resumes where it stopped).
- The player's logic, ported from the iOS app with its tests: the play queue (shuffle, repeat, Play Next, editing), ReplayGain, the equalizer presets, concert chapters, the play-counting rule, the sleep timer, the storage-route fallback and the audio payload check (which also recognises Matroska/WebM correctly — the iOS check never could).
- F3: `:core:servers` — server records in one encrypted file (the key stays in the Android Keystore), never writing stale tokens back; address scopes, racing by server identity and per-network memory; the network monitor (metered, Data Saver); the offline switch; saved answers for offline use.
- F2: `:kit:ownaudio`, the own.audio /api/v2 client: discovery (needs server 1.0.4), sign-in with password, two-factor and Google, rotating tokens refreshed one at a time, the catalogue, lists, smart playlists, state, playback links, sync snapshot and changes, live events, uploads, household, identify, narration and summaries. No /api/v1 calls.
- F1: the look of the iOS app — tokens, theme, accent choice, the animated own.audio mark, the rotating wordmark, the hero, shared components (cover art, mini player, offline banner, settings rows, download buttons, badges, QR code, Google button, accent picker), a debug design catalogue with screenshot tests, and the launcher icon from the iOS icon's construction.
- `:kit:subsonic` and `:kit:jellyfin`: the Subsonic/OpenSubsonic and Jellyfin clients, ported from the iOS app, with Quick Connect; Ampache is recognised and reported as not accepting token sign-in.
- F0: the build (Gradle 9.9.2, AGP 9.5.2, Kotlin 2.4.21, compileSdk 37), `play` and `foss` flavours, the module layout, five empty tabs in English and Czech, CI, the APK size check and the drift check against the sibling apps.
- Implementation plan and the shared Android foundation document.
