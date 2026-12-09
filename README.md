# AniBox for Android

The phone and TV app for AniBox: your anime library from the AniBox sync folder, played with mpv,
progress shared with AniBox on the PC.

**Download:** [AniBox.apk](https://github.com/patschgoo/Anibox-App-release/releases/latest/download/AniBox.apk)
(on the Shield or another Android TV: the Downloader app with that address). Each release also has the
same file with its version in the name, e.g. `AniBox-0.48.0.apk`, on the
[Releases page](https://github.com/patschgoo/Anibox-App-release/releases).

Signed with the owner's own key since 0.28.1, so updates install over the app you have. Since 0.83.0 the app updates itself in the background (Android 12 and newer without a question; on Android 11, like the Shield, Android asks once when AniBox opens). Since 0.60.0 the
released APK is not debuggable.

Each release also holds the app's source as a zip: AniBox for Android contains
[libmpv](https://github.com/jarnedemeulemeester/libmpv-android) (GPL-3.0-or-later), so the app as a whole
is distributed under GPL-3.0-or-later. Since 0.77.0 it also contains
[whisper.cpp](https://github.com/ggml-org/whisper.cpp) (MIT) for subtitles made from speech on the device.
