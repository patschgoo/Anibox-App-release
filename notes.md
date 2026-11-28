AniBox for Android 0.3.1: fixes from the second review.

- Profiles with a PIN on the PC (main too) aren't offered on the phone, and a profile the PC no longer lists falls back to the most limited one, never to the whole library.
- Play on TV keeps working when Android closes AniBox in the background ("Playing on TV" notification with Stop), opening it again and cancelling doesn't break what plays, and long folder or subtitle names no longer make CastApp refuse the queue.
- Downloads, Play on TV and the player each use their own share connection; removing a running download really stops it.
- The progress file keeps each profile's own line, the journal on the Shield's drive can't be lost while it's rewritten, and the debug report's log names no host, share, address, drive or show.
- On the Shield without an "All files access" page, the setup explains where to allow it.
