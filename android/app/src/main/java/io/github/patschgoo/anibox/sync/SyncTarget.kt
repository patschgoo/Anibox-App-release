package io.github.patschgoo.anibox.sync

import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.net.Reach
import io.github.patschgoo.anibox.ui.Txt
import org.json.JSONException
import org.json.JSONObject

/**
 * Where the "AniBox Sync" folder is: [host] and [share] as AniBox on the PC sees them, [path] the folder
 * itself relative to the share's top folder (forward slashes), [pc] the computer that writes it.
 * [address] is the IPv4 address the PC found for [host] (newer AniBox versions put it in the QR code),
 * [tailscale] the host's Tailscale address (100.64/10) when the code carries one.
 */
data class SyncTarget(
    val host: String,
    val share: String,
    val path: String,
    val pc: String = "",
    val address: String = "",
    val tailscale: String = "",
) {
    /** The addresses the code gave, home first. */
    val hints: List<String> get() = listOf(address, tailscale).filter { it.isNotEmpty() }

    /**
     * 0.52.0: the Sync folder is in this device's own storage ([path] is then the folder's full path on this device);
     * other devices get its files over AniBox Link, not over a share.
     */
    val isHere: Boolean get() = host == HERE && share == HERE

    /** The folder itself, for [isHere]. */
    val hereDir: java.io.File? get() = if (isHere && path.startsWith("/")) java.io.File(path) else null

    /** How people know the place from Windows: \\HOST\Share\folder (0.52.0: [isHere]: "Internal storage/…"). */
    val display: String get() = if (isHere) hereDisplay(path)
        else "\\\\$host\\$share" + if (path.isEmpty()) "" else "\\" + path.replace('/', '\\')

    companion object {
        const val SYNC_DIR = "AniBox Sync"
        const val QR_TYPE = "anibox-sync"
        /** 0.52.0: host and share of a Sync folder in this device's own storage. */
        const val HERE = "@here"

        /** A Sync folder at [dir] in this device's own storage. */
        fun here(dir: java.io.File): SyncTarget = SyncTarget(HERE, HERE, dir.absolutePath)

        /**
         * How a place on this device reads: "Internal storage/Android/data/…/AniBox Sync", "USB drive 1A2B-3C4D/…",
         * else the path as it is.
         */
        fun hereDisplay(path: String): String {
            val m = Regex("^/storage/emulated/\\d+(/.*)?$").find(path)
            if (m != null) return "Internal storage" + m.groupValues[1]
            val v = Regex("^/storage/([0-9A-Fa-f]{4}-[0-9A-Fa-f]{4})(/.*)?$").find(path)
            if (v != null) return "USB drive " + v.groupValues[1] + v.groupValues[2]
            return path
        }

        /** The folder the user typed: like the PC, "Anime" means "Anime/AniBox Sync"; "…/AniBox Sync" stays. */
        fun syncFolder(typed: String): String {
            val parts = cleanPath(typed)
            if (parts.isEmpty()) return SYNC_DIR
            return if (parts.substringAfterLast('/').equals(SYNC_DIR, ignoreCase = true)) parts else "$parts/$SYNC_DIR"
        }

        fun cleanPath(path: String): String =
            // ".." and names with a colon, "?" or "*" never come from a real folder (final review #3)
            path.replace('\\', '/').split('/').map { it.trim() }
                .filter { it.isNotEmpty() && it != "." && it != ".." && it.none { c -> c in ":?*\"<>|" } }.joinToString("/")

        /** An episode's path from library.json: slashes tidied, but names kept exactly (a folder may end in a space). */
        fun filePath(path: String): String =
            path.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")
    }
}

/** What reading a QR code (or pasted text) gave. */
sealed class QrResult {
    data class Ok(val target: SyncTarget) : QrResult()
    data class Bad(val message: String) : QrResult()
}

object QrCode {
    private val ipv4 = Regex("^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$")

    fun isIpv4(text: String): Boolean = ipv4.matches(text.trim())

    /**
     * The QR code's text: `{"v":1,"type":"anibox-sync","host","share","path","pc"}` (+ optional
     * `"address"` = home address, `"tailscale"` = Tailscale address). Also takes a share path pasted by hand: `\\HOST\Share\folder` or `smb://HOST/Share/folder`.
     */
    fun parse(text: String): QrResult {
        val t = text.trim().removePrefix("\uFEFF")
        if (t.isEmpty()) return QrResult.Bad(Txt.sOr(R.string.err_qr_empty, "There's nothing to read. Scan the code again or paste its text."))
        if (t.startsWith("\\\\") || t.startsWith("//") || t.startsWith("smb://", ignoreCase = true)) return fromSharePath(t)
        val o = try {
            JSONObject(t)
        } catch (_: JSONException) {
            return QrResult.Bad(Txt.sOr(R.string.err_qr_foreign, "That isn't AniBox's code. Open AniBox on the PC: Settings → Devices and link → Link a device shows the right one."))
        }
        if (o.str("type") != QR_TYPE_NAME) {
            return QrResult.Bad(Txt.sOr(R.string.err_qr_foreign, "That isn't AniBox's code. Open AniBox on the PC: Settings → Devices and link → Link a device shows the right one."))
        }
        val v = o.int("v") ?: 1
        if (v > 1) return QrResult.Bad(Txt.sOr(R.string.err_qr_newer, "This code comes from a newer AniBox on the PC. Update this app, then scan it again."))
        val host = o.str("host").trim().trim('\\', '/')
        val share = o.str("share").trim().trim('\\', '/')
        if (host.isEmpty() || share.isEmpty()) {
            return QrResult.Bad(Txt.sOr(R.string.err_qr_no_share, "The code has no share in it. On the PC, pick the sync folder on one of the Shield's drives first."))
        }
        val path = SyncTarget.cleanPath(o.str("path"))
        // Either address may be the Tailscale one (an older Shield put whatever it was on into "address").
        val given = listOf(o.str("address"), o.str("tailscale")).map { it.trim() }.filter { isIpv4(it) }
        val address = given.firstOrNull { !Reach.isTailscale(it) } ?: ""
        val tailscale = given.firstOrNull { Reach.isTailscale(it) } ?: ""
        return QrResult.Ok(SyncTarget(host, share, path, o.str("pc").trim(), address, tailscale))
    }

    private const val QR_TYPE_NAME = SyncTarget.QR_TYPE

    private fun fromSharePath(t: String): QrResult {
        val rest = t.removePrefix("smb://").removePrefix("SMB://").replace('\\', '/').trimStart('/')
        val parts = rest.split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return QrResult.Bad(Txt.sOr(R.string.err_whole_path, "Type the whole path, like \\\\MEDIABOX\\Drive A\\AniBox Sync."))
        return QrResult.Ok(SyncTarget(parts[0], parts[1], SyncTarget.syncFolder(parts.drop(2).joinToString("/"))))
    }
}
