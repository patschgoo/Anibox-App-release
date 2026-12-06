package io.github.patschgoo.anibox.home

import java.io.File

/**
 * 0.63.0 (user, 2026-12-05: pictures that are already in the folders, e.g. the ones AniBox on the PC or Plex put
 * there): a show's poster from its own folder, an episode's picture from "<video name>.jpg" next to the video. Read
 * only; nothing in the show folders is ever written or changed here.
 */
object LocalPictures {
    /** Poster names in the order they count (Plex, Kodi, Jellyfin and AniBox use these). */
    val POSTER_NAMES = listOf("poster", "folder", "cover", "show", "movie")
    private val EXTS = listOf("jpg", "jpeg", "png")
    const val MAX_POSTER = 5 * 1024 * 1024
    const val MAX_EPISODE = 600 * 1024

    /** The show folder's own poster, or null. [files] = the folder's file names (one listing, case kept). */
    fun posterIn(dir: File, files: List<String>? = dir.list()?.toList()): File? {
        val byLower = files.orEmpty().associateBy { it.lowercase() }
        for (n in POSTER_NAMES) for (e in EXTS) {
            val name = byLower["$n.$e"] ?: continue
            val f = File(dir, name)
            if (f.isFile && f.length() in 1..MAX_POSTER.toLong()) return f
        }
        return null
    }

    /** "<video name>.jpg" (or -thumb.jpg, as Kodi/Jellyfin write it) next to [video], or null. */
    fun episodePicture(video: File): File? {
        val base = video.name.substringBeforeLast('.')
        for (stem in listOf(base, "$base-thumb")) for (e in EXTS) {
            val f = File(video.parentFile, "$stem.$e")
            if (f.isFile && f.length() in 1..MAX_EPISODE.toLong()) return f
        }
        return null
    }

    /** JPEG or PNG by its first bytes. */
    fun isPicture(b: ByteArray): Boolean =
        (b.size >= 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() && b[2] == 0xFF.toByte()) ||
            (b.size >= 8 && b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() && b[2] == 'N'.code.toByte() && b[3] == 'G'.code.toByte())
}
