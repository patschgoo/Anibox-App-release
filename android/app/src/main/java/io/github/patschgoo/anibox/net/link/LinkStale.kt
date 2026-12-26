package io.github.patschgoo.anibox.net.link

/**
 * 0.54.0 / PC 1.84.0 (uninstall follow-ups, point 2): Android gives no signal on uninstall, so a device uninstalled
 * without Reset stays listed on the others. Each linked device keeps when a channel to it was last open (members list
 * `ls`, Unix seconds); an offline one not seen for [DAYS] days is offered for removal ("Not seen since <date>. Remove
 * it?"), never removed by itself. A device never seen since this version counts from its first start ([since]), so an
 * update raises no false alarm. Shared cases: app/tests/shared/linkstale.json.
 */
object LinkStale {
    const val DAYS = 30
    const val SECONDS = DAYS * 86_400L

    /** The time the 30 days count from: the last time it was seen, or this version's first start when that is later. */
    fun basis(lastSeenS: Long, sinceS: Long): Long = maxOf(lastSeenS, sinceS)

    /** True when an offline linked device should be offered for removal. */
    fun stale(nowS: Long, lastSeenS: Long, sinceS: Long, connected: Boolean, days: Int = DAYS): Boolean {
        if (connected) return false
        val b = basis(lastSeenS, sinceS)
        return b > 0 && nowS - b >= days * 86_400L
    }
}
