package io.github.patschgoo.anibox.debug

/** How one line of "Check my setup" came out. */
enum class CheckState { OK, NOTE, PROBLEM }

/**
 * The rules of "Check my setup" that need no Android (the JVM tests run them): when something is a note or a
 * problem, and how the report is put together.
 */
object SetupRules {
    /** A library.json older than this gets a note: the PC (or this device) hasn't written one for a while. */
    const val OLD_DAYS = 14
    const val LOW_SPACE = 1024L * 1024 * 1024
    const val NO_SPACE = 200L * 1024 * 1024

    /** library.json made at [generated] (unix seconds; 0 = unknown), looked at [now]. */
    fun libraryAge(now: Double, generated: Double): CheckState =
        if (generated <= 0 || now - generated > OLD_DAYS * 86400.0) CheckState.NOTE else CheckState.OK

    fun space(free: Long): CheckState = when {
        free < NO_SPACE -> CheckState.PROBLEM
        free < LOW_SPACE -> CheckState.NOTE
        else -> CheckState.OK
    }

    /** The kind of address a device is reached at: home | tailscale | other. */
    fun via(address: String): String {
        val p = address.trim().split('.').map { it.toIntOrNull() ?: -1 }
        if (p.size != 4 || p.any { it !in 0..255 }) return "other"
        return when {
            p[0] == 100 && p[1] in 64..127 -> "tailscale"
            p[0] == 10 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168) || (p[0] == 169 && p[1] == 254) -> "home"
            else -> "other"
        }
    }

    /** The worst state of [states] (nothing checked = fine). */
    fun worst(states: List<CheckState>): CheckState = states.maxByOrNull { it.ordinal } ?: CheckState.OK

    /**
     * The report as text: [header] lines, then one line per check ("[ok] Sync folder: …"), problems first so they
     * aren't missed. Every line goes through [scrub] (names and addresses become placeholders), since the report
     * may be sent to someone else.
     */
    fun text(header: List<String>, lines: List<Triple<CheckState, String, String>>, scrub: (String) -> String): String {
        val out = StringBuilder()
        header.forEach { out.append(scrub(it)).append('\n') }
        val n = lines.count { it.first == CheckState.PROBLEM }
        val notes = lines.count { it.first == CheckState.NOTE }
        out.append("Result: ").append(if (n == 0 && notes == 0) "everything fine" else "$n problem(s), $notes note(s)").append(" in ${lines.size} checks\n\n")
        for ((state, title, detail) in lines.sortedByDescending { it.first.ordinal }) {
            val mark = when (state) { CheckState.OK -> "[ok]"; CheckState.NOTE -> "[note]"; CheckState.PROBLEM -> "[PROBLEM]" }
            out.append(mark).append(' ').append(scrub("$title: $detail")).append('\n')
        }
        return out.toString()
    }
}
