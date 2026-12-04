**Find your AniBoxes through Tailscale.** Update your PC to AniBox 1.86.0 too.

- Your other AniBoxes on your own Tailscale network now show up under Your devices like the ones on the Wi-Fi, at home or away, and link with one tap. Devices shared in from someone else's network are left out.
- The PC finds them through its own Tailscale program, and links the phone and the Shield. The phone and the Shield need nothing extra.
- Optional: Settings → Devices and link → Find my devices through Tailscale → Add a key, so the phone lists them by itself. Use a read-only OAuth client from the Tailscale admin console (Settings → Trust credentials, Devices → Core: Read); paste its Client ID and secret. The key stays on this device.
- Typing or scanning a code is still there, under "Other ways to link".
