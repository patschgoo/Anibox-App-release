package io.github.patschgoo.anibox.net.link

/**
 * Link doctor (0.60.0, review D2; the PC has its own): local checks of AniBox Link that name the one thing to fix first.
 * No new wire format: it only reads what the link already knows (the node's state, the meeting point's last answer, the
 * router port, each linked device's last contact) and, on a phone, whether Android may stop AniBox in the background.
 */
object LinkDoctor {
    /** ok: true = fine, false = a problem, null = only for information. [id] names the text, [arg] fills it in. */
    data class Check(val id: String, val ok: Boolean?, val arg: String = "")

    data class Device(val name: String, val connected: Boolean, val lastSeen: Long, val how: String,
                      /** 0.72.0 (gap review G11): it called with another AniBox Link version (0: no). */
                      val otherVersion: Int = 0)

    data class Input(
        val on: Boolean,
        val running: Boolean,
        val port: Int,
        val linked: Boolean,
        val meetingPoint: Boolean,
        val meetingOk: Boolean,
        val meetingError: String,
        /** Upnp.Result.state ("open", "double", "taken", "refused", "none"), "" when no port was asked for. */
        val router: String,
        val askedForPort: Boolean,
        val devices: List<Device>,
        /** Phones: Android may stop AniBox in the background (battery optimization on); null on a TV or unknown. */
        val batteryOptimized: Boolean?,
        val now: Long,
    )

    const val ON = "on"
    const val PORT = "port"
    const val MEETING = "meeting"
    const val ROUTER = "router"
    const val BATTERY = "battery"
    const val DEVICE = "device"
    const val NO_DEVICES = "none"
    /** 0.72.0: a device that calls with another AniBox Link version (arg = its name); audit INT-009: an older one. */
    const val VERSION = "version"
    /** Audit INT-009: the other device speaks a newer AniBox Link, so this device runs the older AniBox (arg = its name). */
    const val VERSION_HERE = "version_here"

    /**
     * One Check linking line of the report. 0.67.1 (the Shield's full test of 7 Dec marked linking as a problem while the
     * phone and the PC were only off or not linked again after 0.66): a device not reached and a router that keeps its
     * port closed are notes with the reason, not FAIL. The full test reads "note device" as "not checked".
     */
    fun reportLine(id: String, ok: Boolean?, arg: String): String = when {
        ok == false && id == DEVICE ->
            "  note device: $arg not reached (off, away, or on a version before 0.66: update it and link again)"
        ok == false && id == VERSION ->
            "  FAIL version: $arg runs an older AniBox, another AniBox Link version (update AniBox there, then link again)"
        ok == false && id == VERSION_HERE ->
            "  FAIL version: this device runs an older AniBox, update it ($arg speaks a newer AniBox Link)"
        ok == false && id == ROUTER ->
            "  note router: $arg (only needed away from home; a FRITZ!Box needs \"Permit independent port sharing\" for this device)"
        ok == false && id == BATTERY ->
            "  note battery: battery optimization is on (only slows the link while AniBox is in the background)"
        else -> "  ${when (ok) { true -> "ok  "; false -> "FAIL"; null -> "info" }} $id${if (arg.isNotEmpty()) ": $arg" else ""}"
    }


    /** Every check in the order they matter: the first one that fails is the thing to fix first. */
    fun checks(i: Input, myVersion: Int = LinkWire.VERSION): List<Check> {
        val out = ArrayList<Check>()
        out += Check(ON, i.on)
        if (!i.on) return out
        // 0.62.1 (the Shield's report): with no device linked yet the link doesn't run, so port and meeting point
        // can't be checked; that's no problem, only "nothing linked yet" (the PC's Check linking does the same)
        if (!i.linked) return out + Check(NO_DEVICES, null)
        out += Check(PORT, i.running && i.port > 0, if (i.port > 0) i.port.toString() else "")
        if (i.meetingPoint) out += Check(MEETING, i.meetingOk, i.meetingError)
        when {
            !i.askedForPort -> out += Check(ROUTER, null, "")
            i.router == "open" -> out += Check(ROUTER, true, "open")
            i.router.isNotEmpty() -> out += Check(ROUTER, false, i.router)
        }
        if (i.batteryOptimized != null) out += Check(BATTERY, !i.batteryOptimized)
        if (!i.linked || i.devices.isEmpty()) out += Check(NO_DEVICES, null)
        for (d in i.devices) out += when {
            d.connected || d.otherVersion <= 0 -> Check(DEVICE, d.connected, d.name)
            d.otherVersion > myVersion -> Check(VERSION_HERE, false, d.name) // audit INT-009: this device is the older one
            else -> Check(VERSION, false, d.name)
        }
        return out
    }

    /**
     * 0.71.0 (the user's phone said "meeting point not reached" right under a line saying it answers): the meeting point
     * counts as reached when it answered within 30 minutes, like the PC (one missed visit made it fail before).
     */
    const val MEETING_STALE_S = 30 * 60

    fun meetingFresh(okAtSeconds: Double, nowSeconds: Double): Boolean = okAtSeconds > 0 && nowSeconds - okAtSeconds < MEETING_STALE_S

    /**
     * Only good to know, not "Fix this first" (0.71.0): a router port only matters away from home (relays help), and
     * battery optimization only slows a phone's link in the background.
     */
    fun soft(c: Check): Boolean = c.ok == false && (c.id == ROUTER || c.id == BATTERY)

    /** The one thing to fix first, or null when every check is fine. Unreached devices come after this device's own problems. */
    fun first(checks: List<Check>): Check? = checks.firstOrNull { it.ok == false && !soft(it) }

    /** "Link: N of M devices reached" (null when nothing is linked). */
    fun reached(devices: List<Device>): Pair<Int, Int>? = if (devices.isEmpty()) null else devices.count { it.connected } to devices.size
}
