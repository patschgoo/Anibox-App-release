package io.github.patschgoo.anibox.player

/**
 * Two subtitle languages at once (0.28.0, like the PC's 1.52 `dualsubs.py`): the normal subtitles at the bottom and a
 * second language at the top (mpv's `secondary-sid`). The setting holds the language ("en"; "" = off), and the switch
 * in the player's subtitle list turns the second line on or off without forgetting the language.
 */
object SecondSubs {
    /** Languages offered in Settings (two-letter codes). */
    val CHOICES = listOf("en", "de", "ja", "es", "fr", "it", "pt")

    /** The track id for the second line: the first subtitle track in [lang] that isn't [primary] nor signs only, or null. */
    fun pick(tracks: List<Track>, primary: Int?, lang: String): Int? {
        val want = Languages.two(lang)
        if (want.isEmpty()) return null
        return tracks.firstOrNull { it.type == "sub" && it.id != primary && !it.forced && !signsOnly(it.title) && Languages.two(it.lang) == want }?.id
    }

    /** The track mpv should show at the top now, or null = none. [current] is the one at the top now (mpv marks it selected too). */
    fun wanted(tracks: List<Track>, lang: String, on: Boolean, current: Int?): Int? {
        if (!on) return null
        val primary = tracks.firstOrNull { it.type == "sub" && it.selected && it.id != current }?.id
        return pick(tracks, primary, lang)
    }

    /** The list as the player shows it: the top line's track isn't ticked as the normal subtitles. */
    fun forList(tracks: List<Track>, current: Int?): List<Track> =
        if (current == null) tracks else tracks.map { if (it.type == "sub" && it.id == current) it.copy(selected = false) else it }

    private fun signsOnly(title: String): Boolean {
        val t = title.lowercase()
        return "sign" in t || "song" in t || "forced" in t
    }
}
