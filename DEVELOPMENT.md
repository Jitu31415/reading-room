# Reading Room: developer notes

How the app is built, released and put together. For what it does and how to install it, see the [README](README.md).

Reading Room started as an on-device port of a self-hosted FastAPI "Content Aggregator", with the same design and no
server. NewPipe is the model for how YouTube is handled: it uses NewPipeExtractor, so there is no API key or quota.

## Build

1. Android Studio (current stable) with JDK 17, or any JDK 17 plus the Android SDK (API 36).
2. Open this folder. Let Gradle sync. If a version is rejected, bump it in `gradle/libs.versions.toml`;
   that file is the only place versions live.
3. Run the `app` configuration, or `./gradlew assembleDebug`. Unit tests: `./gradlew test`.

The Gradle wrapper pins Gradle 8.14.3 with AGP 8.13. Newer AGP 9.x needs a newer Gradle and changes
how Kotlin is applied, so it was deliberately not used.

### Versions that belong together

- **NewPipeExtractor** (`com.github.teamnewpipe:NewPipeExtractor`, JitPack) is the part YouTube breaks most often.
  `NewPipeClient.kt` is the only file that calls it. The app checks GitHub for a newer extractor about once a day
  and shows a banner; to apply it, bump `newpipeExtractor`, rebuild, and release an app update (below).
- **Kotlin** must be new enough for the extractor: v0.27.2 is compiled with Kotlin 2.5, so the project uses 2.5.0.
- **KSP** 2.3+ has its own version numbers and no longer has to match Kotlin exactly.

## App updates

The app updates itself from this repository's GitHub releases (`update/AppUpdater.kt`). At launch and twice a day it
reads `update.json` from the latest release. If its `versionCode` is higher, the APK is downloaded (automatically on
unmetered networks, otherwise after a tap), checked against its size, SHA-256, package name and signing key, and offered
on Home and in Settings → App updates. On Android 12+ it can also install by itself while the app is closed. The first
time, Android asks the user to allow installs from Reading Room, and Play Protect may offer to scan the app.

The repository is set by `updateRepo` in `gradle.properties` and has to be **public**, or the app cannot read its releases.

### Releasing an update

1. Once per computer: create `keystore.properties` in this folder (git-ignored, never commit it):

   ```
   storeFile=C:/path/to/the/key
   storePassword=...
   keyAlias=key0
   keyPassword=...
   ```

   Always use the **same key**. Android refuses an update signed with another one, so back the key file up.
2. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
3. Run `./gradlew buildUpdate -Pnotes="What changed"`. It writes `dist/ReadingRoom.apk` and `dist/update.json`.
4. On GitHub, create a release (tag such as `v1.6`, not a pre-release) and attach **both** files, names unchanged. Drop
   them on the "Attach binaries" box, not on the release notes.

## How the web app maps to Android

| Web app | Android |
|---|---|
| FastAPI + Jinja pages | Jetpack Compose screens, type-safe Navigation (`ui/Routes.kt`) |
| Turso/libsql | Room (SQLite). Dates are epoch milliseconds |
| cron + `worker.py` | WorkManager periodic job + "Sync now" (`ingest/Scheduler.kt`, `IngestRunner.kt`) |
| feedparser / BeautifulSoup | `ingest/FeedParser.kt` and `Sanitizer.kt` (jsoup) |
| YouTube Data API + Invidious | NewPipeExtractor (`youtube/NewPipeClient.kt`) |
| `edu_filter.py` | `youtube/EduFilter.kt` (same keyword lists and Shorts cutoff) |
| `courses.py` | `youtube/CoursesRepository.kt` (10 courses, 300 lessons, progress kept on refresh) |
| `reader.py` + allowlist | `reader/` (same host allowlist, public-DNS check, redirect re-validation, 3 MB cap, light/strict trim) |
| sandbox middleware | `ArticleWebView`: JavaScript off, https-only sub-resources, link guard |
| per-device read state | the whole database is per device, so no `device_id` |
| themes + text size | `ui/theme/Tokens.kt` drives both Compose and the HTML in WebViews |
| admin endpoints | Settings screen (sync now, Substack cookie, sources editor) |
| `sources.json` | bundled in `assets/`, copied to app storage, add/remove in-app (Settings → Edit sources: feeds are test-fetched, YouTube channels accept a link, @handle or ID); raw JSON editor under “JSON” |

Screens: Home, Library (papers/blogs), News (tabs), Substack, YouTube (tabs, educational search,
Courses toggle), Playlist, My courses, Course (player + lessons + progress), Watch history, Saved,
Search (optional full-text), Reader, Settings, Sources editor.

## YouTube playback (read this)

Playback is **native first**: NewPipeExtractor resolves direct stream URLs and Media3 plays them,
with a media notification and background play. If the stream can't be resolved or played (YouTube
changes its delivery rules often; PoToken enforcement is the usual cause), the app **falls back to the
official YouTube iframe player** automatically. "Trouble playing?" under the video does the same by hand, and
Settings → Player can force the embed. YouTube refuses some streams (HTTP 403), so expect to see the fallback now and then.
Streams are read in 1 MB range requests (`player/ChunkedDataSource.kt`), because YouTube throttles or refuses one long request.
The embed identifies itself with the app's own origin, which YouTube requires.
The embed WebView is the only one in the app with JavaScript enabled and it refuses all navigation.

## Wi-Fi sync

Settings → Wi-Fi sync copies sources and saved items between two devices on the same network, with no server
(`lansync/`). Both devices do the same steps: tick what to share, find the other one, compare a number, tick what to add.

- `LanSync.kt` announces the device and lists others (DNS-SD, `_readingroom._tcp`), and listens on port 47321, or any free
  port if that is taken. It runs only while the screen is open, and refuses addresses outside home-network ranges.
- `SecureLink.kt` is the encryption: throwaway P-256 keys, a 6-digit number both people compare (with a commitment, as in
  Bluetooth pairing, so someone in between cannot force a match), then AES-256-GCM.
- `Exchange.kt` is the conversation. Nothing is sent before both sides confirm the number. If the messages change in a way
  older versions cannot read, change `MAGIC` in `SecureLink.kt`.
- `Offer.kt` holds choosing, comparing and merging, with no Android in it. Incoming data is checked there and its HTML is
  sanitised again before it is stored.
- It only ever adds. Un-saving an item or removing a source on one device does not carry over. The Substack cookie,
  `reader_hosts`, read marks, history and courses are not part of it.
- **Backup** (`Backup.kt`, Settings → Backup) is the same `Offer` written to a JSON file, including article text, through
  Android's file picker. Restore goes through the same checks and tick list. The file has a `version`; old files must stay
  readable, so only add optional fields, and do not rename `SyncGroup` entries.
- To try it without a second phone, install the app twice on one emulator with different `applicationIdSuffix` values.

## Deliberate differences from the web app

- Epoch-millisecond dates, no `device_id`, no `system_state` table (prefs hold that state).
- No YouTube "Education" category-ID filter or Invidious fallback: search is query augmentation plus the
  heuristic filter. Search results carry real durations, so the Shorts cutoff applies to every result.
- Substack bodies keep lists, emphasis, quotes and code (the web app kept only `p/h1/h2/a`).
- News feeds accept an optional `"tab"`; without one they go to the "country" tab.
- A dotted Substack author (e.g. `example.com`) is treated as a custom domain.
- `http://` feed URLs are upgraded to `https://` (arXiv still publishes http links).
- A feed URL that returns a web page instead of RSS/Atom is reported as an error in the sync log.
- `allowBackup=false`, cleartext traffic off, minification off.

## Default sources worth a look

- Checked on 26 December 2026. Wiley (*Water Resources Research*, *Earth Surface Processes and Landforms*) and ASCE
  (*Journal of Water Resources Planning & Management*) refuse automated requests, so open journals took their place.
- Phones that installed before 1.6 keep their own list; only the two newspaper addresses that were web pages are
  repaired (`SourcesJson.repair`). Sources → JSON → Reset brings in the new list.
- New Age and bdnews24 offered no feed at the addresses tried. The Financial Express feed works but is abandoned: a few
  undated old stories, which the app would show as new.
- `henrikkarlsson.xyz` is in the Substack list but looks like a domain. It is handled as a custom domain,
  but if it is really the Substack slug (`henrikkarlsson`), change it.

## Privacy, security and terms

- The Substack cookie (`substack.sid`) is stored in app-private SharedPreferences. It is protected by
  the Android app sandbox, **not encrypted at rest**, and is sent only to Substack hosts. Using a login cookie to
  fetch subscriber content may violate Substack's terms; use it for your own subscriptions only.
- Scraping YouTube (what NewPipe does) is against YouTube's terms of service. That is a risk you take with
  this design, and it is also why the embed fallback exists.
- The reader only opens hosts from your own sources (plus `reader_hosts`), over http(s) ports 80/443, never
  IP literals or credentials, re-checking every redirect and requiring a public DNS answer.

## Layout

```
app/src/main/java/app/readingroom/
  data/      Room entities, DAOs, repositories, prefs, sources.json handling
  ingest/    feed parsing, sanitising, per-source ingest, sync runner, WorkManager
  youtube/   NewPipe wrapper, educational filter, search cache, courses
  reader/    allowlist, hardened fetch, article extraction, reader HTML
  player/    Media3 player, MediaSession service
  lansync/   Wi-Fi sync between two devices, backup file
  update/    in-app updates from GitHub releases, NewPipeExtractor version check
  ui/        theme, navigation, components, screens
docs/          the website (GitHub Pages)
app/src/test/  JVM unit tests (filter, course ids, dates, feed parser, sanitizer, reader security, sources, Wi-Fi sync, backup)
```

## Not done

- No instrumented/UI tests, no CI, no proguard rules beyond the stub.
- No migration plan beyond schema v1: add a Room `Migration` before changing any entity (destructive
  migration is off because saved items live in the database).

## License

The code in this repository is under the [MIT License](LICENSE).

The app is built with [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor), which is licensed under
GPL-3.0. The MIT license covers this project's own code only: a built APK contains NewPipeExtractor, so the APK as a
whole is distributed under the terms of GPL-3.0. The source for each release is in this repository.
