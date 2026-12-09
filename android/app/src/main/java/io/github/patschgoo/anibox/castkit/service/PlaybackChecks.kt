package io.github.patschgoo.anibox.castkit.service

/** The parts of CastApp 4.10's PlaybackChecks the castkit code needs (Chromecast sound rules). */
object PlaybackChecks {
    /**
     * Sound most Chromecasts don't decode themselves: AC-3 and E-AC-3 (Dolby Digital, Dolby Digital Plus).
     * They only pass it on over HDMI, so the video is silent when the TV or sound bar can't take it.
     */
    fun castPassesOnSound(mime: String?): Boolean = when (mime?.lowercase()) {
        "audio/ac3", "audio/ac-3", "audio/eac3", "audio/e-ac-3", "audio/eac3-joc" -> true
        else -> false
    }

    /** Containers a Chromecast can't take as they are: converted first, with the sound made fresh. */
    fun castCantTakeContainer(mime: String, title: String, uri: String): Boolean {
        val m = mime.lowercase().substringBefore(';').trim()
        if (m in REMUX_MIMES) return true
        val ends = listOf(title, uri.substringBefore('?')).map { it.substringAfterLast('/').substringAfterLast('.', "").lowercase() }
        return ends.any { it in REMUX_ENDINGS }
    }

    /**
     * The sound of a conversion is made fresh (decoded and encoded as AAC) instead of copied for the
     * containers of [castCantTakeContainer]: AAC from TV recordings changes its channel layout mid-way,
     * which a copied track can't follow (the Chromecast then plays the picture without sound).
     */
    fun freshSound(mime: String, title: String, uri: String): Boolean = castCantTakeContainer(mime, title, uri)

    private val REMUX_MIMES = setOf(
        "video/mp2t", "video/mpeg", "video/x-msvideo", "video/avi", "video/msvideo", "video/x-flv", "video/x-ms-wmv",
        "video/x-ms-asf", "video/mp2p", "video/vnd.dlna.mpeg-tts",
    )
    private val REMUX_ENDINGS = setOf("ts", "m2ts", "mts", "avi", "mpg", "mpeg", "vob", "flv", "wmv", "asf")
}
