package io.github.patschgoo.anibox.net

import java.net.InetAddress

/**
 * This device itself, always as 127.0.0.1 (0.90.0, test runs of 2 Jan 2027). On Android
 * `InetAddress.getLoopbackAddress()` is ::1, and a server socket bound there refuses connections to 127.0.0.1. AniBox
 * Link's local ports were bound that way while the player, the shares and the code check asked 127.0.0.1, so playing
 * over the link and "Link from anywhere" never worked from a phone or TV. Never use getLoopbackAddress() in the app
 * (LoopbackTest checks the source): both ends of a local connection take [V4].
 */
object Loopback {
    val V4: InetAddress = InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))
}
