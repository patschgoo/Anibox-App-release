AniBox for Android 0.66.0

Safety fixes from the risk check. Update every device (PC 1.94.0 too) and link them again once, also links shared with friends: AniBox Link now uses standard encryption.

- AniBox Link uses standard, well-tested encryption (AES-GCM, X25519 from BouncyCastle).
- Removing a lost device also makes a new Share my files key and lists what else to change (drives' password, Plex, Tailscale).
- A library from a linked device that is much smaller than this one's is held back until you pick Take it or Keep mine. The last 3 libraries are kept as copies.
- Home networks: Share my files and the party page answer only on a home network. This is home, Home for now (1 hour, until tonight, 3 days) and a list with Remove.
- The Plex Live TV tuner answers only Plex on this device, or the address under "Plex on another device".
- Shows of a device that left the link are greyed out, with Hide them and Show again. Nothing is deleted.
