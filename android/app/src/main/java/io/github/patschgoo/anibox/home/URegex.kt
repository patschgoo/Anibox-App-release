package io.github.patschgoo.anibox.home

/**
 * A regex whose \w, \s, \b and \d see letters of every script, like Python's (the PC's rules).
 * Plain Java needs the (?U) flag for that; Android's regex engine (ICU) is Unicode already and refuses (?U)
 * (0.36.3: "Syntax error near index 3" closed "Start without a PC" on the user's phone and Shield), so the
 * flag is only added where the engine takes it.
 */
internal fun uRegex(pattern: String, vararg options: RegexOption): Regex =
    if (unicodeFlag) Regex("(?U)$pattern", options.toSet()) else Regex(pattern, options.toSet())

private val unicodeFlag: Boolean = try {
    Regex("(?U)\\w")
    true
} catch (_: Exception) {
    false
}
