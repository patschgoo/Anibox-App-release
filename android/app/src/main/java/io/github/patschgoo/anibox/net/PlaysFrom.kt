package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Library
import io.github.patschgoo.anibox.sync.ShareInfo

/**
 * "Plays from" (0.68.0, idea B; user: "is all of it better described and differentiable"): where an episode will
 * play from on this device, in the same order the player tries ([io.github.patschgoo.anibox.player.PlayerActivity]):
 * a download, a drive plugged in here, the drive share with its password, the device that gives the file out (Share
 * my files / "Shared with"), else nothing ([OFF]: that device is off or doesn't share it).
 */
object PlaysFrom {
    const val DOWNLOADED = "downloaded"
    const val HERE = "here"
    const val DRIVE = "drive"
    const val DEVICE = "device"
    const val PASSWORD = "password"
    const val OFF = "off"

    data class Way(val kind: String, val name: String = "")

    fun of(
        lib: Library,
        e: Episode,
        off: Boolean,
        downloaded: Boolean,
        signedIn: (ShareInfo) -> Boolean,
        mounted: (ShareInfo) -> Boolean,
        pcName: String,
    ): Way {
        if (downloaded) return Way(DOWNLOADED)
        val device = DeviceStatus.deviceOf(lib, e, pcName)
        if (off) return Way(OFF, device)
        val share = lib.share(e.share)
        val host = lib.hosted(e)
        if (lib.playable(e) && share != null) {
            if (mounted(share)) return Way(HERE)
            if (signedIn(share)) return Way(DRIVE, share.host.uppercase())
            if (host != null) return Way(DEVICE, host.name)
            return Way(PASSWORD, share.host.uppercase())
        }
        if (host != null) return Way(DEVICE, host.name)
        return Way(OFF, device)
    }
}
