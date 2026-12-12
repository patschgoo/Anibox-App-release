package io.github.patschgoo.anibox.debug

/**
 * Audit PROD-004 (decision 2 A): the way the last episode came, for the Device test's report after dt7/dt8 ("Route
 * used: Tailscale"). The player sets [last] when an episode opens; the words follow the PC's fulltest.route_name
 * (shared cases: app/tests/shared/route_used.json). Nothing is saved: it is only what this run of the app saw.
 */
object RouteUsed {
    /** The words for the last episode's way, "" while none played in this run. */
    @Volatile var last: String = ""

    /**
     * [kind]: "share" (the address its share was opened at), "link" (an AniBox Link state: "Tailscale", "direct",
     * "through X", "home network", "offline"), "plex", "local" (a download or this device's own drive).
     */
    fun name(kind: String, value: String = ""): String {
        val v = value.trim()
        return when (kind) {
            "plex" -> "Plex"
            "local" -> "this device"
            "link" -> when {
                v == "Tailscale" -> "Tailscale"
                v == "direct" -> "AniBox Link meeting point"
                v.startsWith("through ") -> "AniBox Link $v"
                v == "home network" -> "home network"
                else -> ""
            }
            else -> {
                if (v.isEmpty()) return ""
                val p = v.split('.')
                val n = p.map { it.toIntOrNull() ?: -1 }
                if (p.size != 4 || n.any { it !in 0..255 } || p.any { it.isEmpty() || !it.all(Char::isDigit) }) return "another address"
                when {
                    n[0] == 100 && n[1] in 64..127 -> "Tailscale"
                    n[0] == 10 || (n[0] == 172 && n[1] in 16..31) || (n[0] == 192 && n[1] == 168) || (n[0] == 169 && n[1] == 254) -> "home network"
                    else -> "another address"
                }
            }
        }
    }

    /** Called by the player once an episode opened: remembers its way (an empty name keeps the old one). */
    fun note(kind: String, value: String = "") {
        val n = name(kind, value)
        if (n.isNotEmpty()) {
            last = n
            DebugLog.i("route", "The episode came by: $n")
        }
    }
}
