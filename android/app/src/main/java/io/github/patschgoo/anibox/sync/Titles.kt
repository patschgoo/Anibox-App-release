package io.github.patschgoo.anibox.sync

/** A show's own title language (the PC's 1.53 title switch), worked out on this device until the PC has it. */
object Titles {
    val PICKS = listOf("", "original", "english", "german")

    /** The language a show's title is in: its own pick, else its library's. */
    fun lang(s: Show): String = s.titlePick.ifEmpty { s.libraryLang }

    /** [s] with the pick [pick] ("" = the library's): its title follows unless your own typed title wins. */
    fun pick(s: Show, pick: String): Show {
        val lang = pick.ifEmpty { s.libraryLang }
        val title = when {
            s.ownTitle || s.titles.isEmpty() -> s.title
            else -> s.titles[lang] ?: s.titles["original"] ?: s.title
        }
        return s.copy(titlePick = pick, title = title)
    }

    /** True when the PC told this show's title in [lang] (romaji always counts). */
    fun has(s: Show, lang: String): Boolean = lang == "" || lang == "original" || s.titles[lang] != null
}
