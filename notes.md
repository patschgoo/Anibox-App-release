AniBox for Android 0.36.3

- **Start without a PC** and **Make the AniBox Sync folder here** work now on the Shield and phones. The cause, found with your debug info: one of the rules that read folder and file names used a flag Android's regex engine refuses, so reading the drives stopped before it began.
- **Copy debug info** next to **Send debug info** (in the setup, in Settings and after an unexpected close): the report goes onto the clipboard to paste anywhere.

Not tried on a device yet.
