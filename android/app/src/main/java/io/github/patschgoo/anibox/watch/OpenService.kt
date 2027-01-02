package io.github.patschgoo.anibox.watch

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import io.github.patschgoo.anibox.debug.DebugLog

/**
 * Opens a service from the Where to watch box. A direct link (AniList's, e.g. Crunchyroll's show page) goes to
 * whatever app takes it (the service's own app when it's installed). Without one, the service's app is opened
 * when this device has it (a TV rarely has a browser for TMDB's page), else TMDB's page in a browser.
 */
object OpenService {
    /** The apps of the bigger services: TV app first, then the phone app (checked in this order). */
    val PACKAGES: Map<String, List<String>> = mapOf(
        "netflix" to listOf("com.netflix.ninja", "com.netflix.mediaclient"),
        "crunchyroll" to listOf("com.crunchyroll.crunchyroid"),
        "disneyplus" to listOf("com.disney.disneyplus"),
        "primevideo" to listOf("com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient"),
        "appletv" to listOf("com.apple.atve.androidtv.appletv", "com.apple.atve.amazon.appletv"),
        "plex" to listOf("com.plexapp.android"),
        "youtube" to listOf("com.google.android.youtube.tv", "com.google.android.youtube"),
        "paramountplus" to listOf("com.cbs.ott", "com.cbs.app"),
        "max" to listOf("com.wbd.stream", "com.hbo.hbonow"),
        "hulu" to listOf("com.hulu.livingroomplus", "com.hulu.plus"),
        "joyn" to listOf("de.prosiebensat1digital.seventv"),
        "rtlplus" to listOf("de.cbc.vp2gen"),
        "wow" to listOf("de.sky.online"),
        "hidive" to listOf("com.hidive.android.tv", "com.hidive.hidive"),
        "pluto" to listOf("tv.pluto.android"),
        "tubi" to listOf("com.tubitv"),
    )

    fun packagesFor(name: String): List<String> {
        val k = Where.siteKey(name)
        return PACKAGES.entries.firstOrNull { (key, _) -> k == key || k.startsWith(key) }?.value.orEmpty()
    }

    /** True when it opened something. */
    fun open(context: Context, name: String, url: String, direct: Boolean): Boolean {
        val pm = context.packageManager
        if (direct && url.startsWith("https://") && view(context, url)) return true
        for (p in packagesFor(name)) {
            val launch = try { pm.getLeanbackLaunchIntentForPackage(p) ?: pm.getLaunchIntentForPackage(p) } catch (_: Exception) { null }
            if (launch != null) {
                try {
                    context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    DebugLog.i("where", "Opened the app of $name")
                    return true
                } catch (_: Exception) {
                }
            }
        }
        return url.startsWith("https://") && view(context, url)
    }

    private fun view(context: Context, url: String): Boolean = try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
