Fixes from the last review before the first test on the phone and the Shield, and a few new checks.

- Plex Live TV tuner: one sound format for the whole stream (always AAC), a black picture that matches HEVC channels, no picture for gaps under 2 seconds, a file that can't be read is tried again every 20 seconds, errors no longer end the stream, HE-AAC sound fixed, smoother start, a 72-hour guide, unique channel numbers, a stuck Plex no longer holds a tuner.
- New: Settings → **Test the tuner** and **Check my setup** (with a report to copy).
- Your channels: no reload near the end of an episode, breaks fill their time like on the PC.
- Away from home: a new Wi-Fi counts as a new network; when the home address fails, the Tailscale one is tried by itself; Settings shows which one is in use.
- Updates: the app checks the download's checksum and signature before installing.
- No start at boot on Android 15 and newer (not allowed there); the tuner starts again after an update.

Not tried on a real phone or Shield yet. Pairs with AniBox 1.49.0 on the PC.
