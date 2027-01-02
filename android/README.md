# AniBox for Android

The phone and Shield app of AniBox (one APK; on the Shield it runs with the remote). Since step 1 (below, kept
for the details of the sync format) it has grown into the full app; the in-app **Help** (English and German)
describes every feature, and its "What's new" lists each version. In short, it now also does:

- **Without a PC**: set up on the Shield or a phone alone, pick drives and folders, scan the library on the
  device (one show per folder or every video folder), find matches, write info files for Plex.
- **Every device a host**: copies of the Sync folder on several devices, device tags, and **Shared with** per
  library (Only this device / My devices / My devices + friends).
- **AniBox Link**: linked devices reach each other from any network (**Settings → Devices and link**; on the
  TV the same group in the Settings rail); the Shield keeps it on with a background service and opens one
  router port. Linking: one tap on the same Wi-Fi with 6 check digits and Accept, a code (6 digits at home, or
  **Link from anywhere** for 10 minutes on any network), the same Plex account, or Tailscale. Key keeper, Max
  linked devices, Always accept and Remove are in the same place. Wire formats: `../docs/anibox-link.md`,
  `../docs/release2-wire-changes.md`, `../docs/keeper-drop-wire.md`.
- **Share with friends**: only the ticked libraries, with one device of one friend, as its own small link
  (`../docs/guest-link.md`).
- **Library types**: Home video (never looked up online, by date) and Documentary, picked per library.
- **Settings** in the same 8 groups as on the PC, **Tools and fixes**, and **Reset to clean install**.
- **Playing**: mpv with Media3 as fallback, skip intro, fillers, spoiler-free, 24 Hz frame-rate match, Skip time
  and hold to rewind/fast-forward, Even loudness, subtitles from speech (whisper.cpp, offline), downloads for
  offline, channels with breaks, Plex Live TV tuner on the Shield, Plex's 720p stream away from home.
- **Play on TV** by itself, no CastApp needed: Chromecast, smart TVs (DLNA), CastApp TV, Roku and Apple TV, with
  a Playing on TV bar and notification; files a TV can't play are converted on the way.
- **Extras**: openings, endings, trailers and bonus videos on the show page; online extras open in the
  YouTube app. **Where to watch**, Discover, More like this, Surprise me, profiles with PINs and looks.
- **Kids lock**: a grown-up's PIN to leave a kids profile on every device, age limit, bedtime and a daily
  limit over all linked devices (+30 min with a grown-up's PIN), **This device starts as** a kids profile
  (Settings → Watching), and **Ask a grown-up** for a hidden show (Allow once / Always).
- **Updates by themselves** (switch **Install updates by themselves**, on by default): every few hours on Wi-Fi or
  cable the app looks for a new release in `patschgoo/Anibox-App-release`, downloads it, checks its SHA-256 against the
  release's `.sha256` file and that it is signed with the same key as the installed app, and installs it while
  you aren't using AniBox (Android 12 and newer without a question; older Android, like the Shield, shows Install the next time you open AniBox).

## Step 1: the phone at home (the original design)

The phone app of AniBox. There is no server: AniBox on the Windows PC writes an **AniBox Sync** folder onto
one of the Shield's drives (PC then: Settings → Phone app; today: Settings → Devices and link → Sync folder,
and every device keeps its own copy, swapped over AniBox Link). This app reads that folder over the Shield's SMB share,
plays the episodes straight from the Shield's shares with **mpv**, and writes its own watch progress next to it,
which AniBox on the PC imports on its next sync.

What it does now:

- **Setup**: scan the PC's QR code (CameraX + ZXing, no Google Play services; the camera is asked for only
  then), paste the code's text, or type host / share / folder (`\\MEDIABOX\Drive A\Anime` works too). Then the
  share's user name and password, tested before anything is saved.
- **Finding the Shield** by its Windows name: the address saved on the phone → the address the PC found
  (QR / library.json `address`) → DNS (also `<name>.local`) → a NetBIOS name query on the Wi-Fi network →
  ask for the address (kept per host, editable in Settings). Each candidate is tried on port 445.
- **Library**: Home (Continue watching, then the libraries), Library (Anime with Series / Movies / OVAs /
  Specials / ONAs / Music videos, Series, Movies; search; sort by title, year, recently watched), show page,
  Settings. A copy of `library.json` is kept, so the library opens at once and without the Shield. Posters
  are fetched from `posters/<name>` when shown and kept in a cache (names no longer listed are dropped).
- **Player** (libmpv): full screen landscape, resume 10 s before the saved place, watched at 95 %, next
  episode after a 10 s countdown, audio and subtitle pickers, double-tap to seek, the PC's languages (or your
  own) as `alang`/`slang` + subtitle mode like AniBox on the PC, subtitle files next to the episode
  (`.srt .ass .ssa .vtt .sup`), pause on headphones unplugged and on lost audio focus.
- **Progress**: kept on the phone; `progress/pc.jsonl` (profile "main") and other devices' journals are
  merged (newer wins, syncing never removes a watched mark: only your own "Mark as not watched" does). The
  phone's own journal `progress/android-<model>-<4 hex>.jsonl` is append-only, in exactly the PC's line format;
  lines wait in a queue while the Shield can't be reached, and the journal is rewritten with one line per
  episode once it passes ~512 KB (temp file + rename). Nothing else in the sync folder is ever written.

Not in this step (later steps): away from home (Tailscale needs nothing extra: same addresses), downloads,
TV / CastApp, MyAnimeList/AniList sync, profiles, the Shield app.

## Build

Needs JDK 17+ and the Android SDK (`platforms;android-37.1`, `build-tools;37.0.0`) with a `local.properties`
holding `sdk.dir=…` (not committed). From this folder:

```
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx2g -Pkotlin.compiler.execution.strategy=in-process :app:testDebugUnitTest
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx3g :app:assembleDebug     # app/build/outputs/apk/debug/app-debug.apk
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx3g :app:assembleRelease   # app/build/outputs/apk/release/app-release.apk
./gradlew --no-daemon -Dorg.gradle.jvmargs=-Xmx3g :app:lintDebug         # must have no errors
```

Screenshots (Robolectric + Roborazzi, opt-in): add `-Pscreenshots -Dorg.gradle.jvmargs=-Xmx3g` to the test
command; the PNGs (made-up data) go to `app/build/outputs/roborazzi/`.

The APKs hold arm64-v8a and armeabi-v7a only (phones). Debug builds are `io.github.patschgoo.anibox.debug`
(so they sit beside a release build) and are also named "AniBox". The published APK is the build type
`published` (`:app:assemblePublished`): the debug build with the same package name and key, but not debuggable
(user, 2026-11-28: no "test" in the name).

## Signing

- **Test key (public on purpose):** `app/anibox-test.keystore` (PKCS12, alias `anibox-test`, store and key
  password `anibox-test`, certificate SHA-256 `9e5a5991…1bcf8a`). It signs every debug build and is the
  release fallback, so builds can be installed over each other. Anyone can sign with it: don't publish with it.
- **Your own key:** set (environment variables, or gradle properties in `~/.gradle/gradle.properties`)
  `ANIBOX_KEYSTORE_FILE` or `ANIBOX_KEYSTORE_BASE64`, `ANIBOX_KEYSTORE_PASSWORD`, `ANIBOX_KEY_ALIAS` and
  optionally `ANIBOX_KEY_PASSWORD` (defaults to the store password). Release builds then use it. Switching
  keys later means uninstalling the app once (Android refuses an update signed by another key).

## Privacy

No account, no analytics, no crash reporter, no Google Play services. The app talks to your own devices (the
Shield's shares, AniBox Link, TVs on your Wi-Fi), its own player server on `127.0.0.1` (random port, random
token, loopback only), and only the online services you use (show lookups, Plex, MyAnimeList/AniList,
subtitle sites, TMDB, GitHub for updates, speech model downloads). The shares'
passwords are encrypted with an Android Keystore key (`signin.json`), left out of Android's backups and
device transfers, never logged and never written to the sync folder.

## Licence

This app is **GPL-3.0** because it links libmpv (`dev.jdtech.mpv:libmpv` 1.1.0: mpv + FFmpeg,
GPL-3.0-or-later). Included: smbj (Apache-2.0), Bouncy Castle (MIT), ZXing core (Apache-2.0), AndroidX /
Compose / CameraX / Media3 / Kotlin (Apache-2.0), Gson (Apache-2.0), Jellyfin's Media3 FFmpeg decoder
(GPL-3.0), whisper.cpp (MIT), Sora and Inter (SIL OFL 1.1; texts in `app/src/main/assets/licenses/`).
Settings → About shows them. Parts of the code come from CastApp (same owner, GPL-3.0): SMB access, the
Keystore encryption, natural sort order, the byte-range server.

## Not tested yet

Everything is checked with JVM tests (no emulator in the build environment). Tried on a real phone and the
Shield so far (Nov/Dec 2026): setup, drive scans and the device tests; most features since then are not. Not
checked in detail yet: the real Shield shares (smbj against the Shield's SMB server, appending and renaming over SMB), the
NetBIOS lookup on a real Wi-Fi network, mpv playback itself (surface, hardware decoding, Hi10P falling back to
software, ASS rendering with the bundled font, external subtitles over the local server), the QR scanner with a
real camera, audio focus / headphones, and the release build's R8 rules at run time.
