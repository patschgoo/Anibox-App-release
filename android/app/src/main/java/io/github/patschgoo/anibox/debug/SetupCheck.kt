package io.github.patschgoo.anibox.debug

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Environment
import android.text.format.Formatter
import androidx.core.app.NotificationManagerCompat
import io.github.patschgoo.anibox.AppGraph
import io.github.patschgoo.anibox.BuildConfig
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.cast.TvCast
import io.github.patschgoo.anibox.data.AppUpdate
import io.github.patschgoo.anibox.graph
import io.github.patschgoo.anibox.live.TunerServer
import io.github.patschgoo.anibox.net.LocalDrives
import io.github.patschgoo.anibox.net.Use
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A text of the app with what goes into it, said later in the phone's language (the card) or in English (the report). */
class Say(val id: Int, vararg val args: Any?) {
    fun text(c: Context): String {
        val a = args.map { v ->
            when (v) {
                is Say -> v.text(c)
                is Date -> SimpleDateFormat("d MMM yyyy, HH:mm", c.resources.configuration.locales[0] ?: Locale.ENGLISH).format(v)
                is Size -> Formatter.formatShortFileSize(c, v.bytes)
                else -> v
            }
        }
        return c.getString(id, *a.toTypedArray())
    }

    /** A number of bytes, written as Android writes sizes ("3.2 GB"). */
    class Size(val bytes: Long)
}

data class CheckLine(val state: CheckState, val title: Say, val detail: Say)

/**
 * "Check my setup": looks at how this device is set up (the sync folder, each share's sign-in and the address in
 * use, permissions, space, the tuner, the version, CastApp). It only reads and asks; nothing is changed. The report
 * is in English with names and addresses replaced ([DebugReport.Placeholders]), so it can be sent to someone else.
 */
object SetupCheck {
    /** How many checks [run] makes (steps for percent and time left). */
    const val CHECKS = 9

    /** Runs every check (seconds; call it off the screen's thread). A check that fails by itself becomes a note. */
    fun run(context: Context, step: (Int) -> Unit = {}): List<CheckLine> {
        val g = context.graph
        val checks = listOf<(Context, AppGraph) -> List<CheckLine>>(
            ::syncFolder, ::shares, ::drives, ::notifications, ::camera, ::space, ::tuner, ::version, ::castApp,
        )
        val out = ArrayList<CheckLine>()
        for ((i, c) in checks.withIndex()) {
            step(i) // 0.67.1: for percent and time left
            try {
                out += c(context, g)
            } catch (e: Exception) {
                DebugLog.w("check", "A setup check failed by itself", e)
                out += CheckLine(CheckState.NOTE, Say(R.string.check_t_failed), Say(R.string.check_plain, e.javaClass.simpleName))
            }
        }
        DebugLog.i("check", "Setup check: ${out.count { it.state == CheckState.PROBLEM }} problem(s), ${out.count { it.state == CheckState.NOTE }} note(s)")
        return out
    }

    private fun via(address: String?): Say = Say(
        when (address?.let { SetupRules.via(it) }) {
            "home" -> R.string.check_via_home
            "tailscale" -> R.string.check_via_ts
            else -> R.string.check_via_other
        },
    )

    private fun syncFolder(context: Context, g: AppGraph): List<CheckLine> {
        val title = Say(R.string.check_t_sync)
        val t = g.settings.target ?: return listOf(CheckLine(CheckState.NOTE, title, Say(R.string.check_sync_none)))
        val lib = g.sync.library.value
        val made = Date(((lib?.generated ?: 0.0) * 1000).toLong())
        val age = SetupRules.libraryAge(System.currentTimeMillis() / 1000.0, lib?.generated ?: 0.0)
        g.home.syncFolder(t)?.let { dir ->
            if (!File(dir, "library.json").isFile) return listOf(CheckLine(CheckState.PROBLEM, title, Say(R.string.check_sync_missing, Say(R.string.check_via_local))))
            return listOf(CheckLine(age, title, Say(if (age == CheckState.OK) R.string.check_sync_ok else R.string.check_sync_old, Say(R.string.check_via_local), made)))
        }
        return try {
            val conn = g.shares.connection(t.host, t.share, g.sync.hints(t.host), Use.SYNC)
            val size = conn.sizeOrNull(listOf(t.path, "library.json").filter { it.isNotEmpty() }.joinToString("/"))
            val how = via(g.shares.inUse(t.host)?.address)
            when {
                size == null -> listOf(CheckLine(CheckState.PROBLEM, title, Say(R.string.check_sync_missing, how)))
                else -> listOf(CheckLine(age, title, Say(if (age == CheckState.OK) R.string.check_sync_ok else R.string.check_sync_old, how, made)))
            }
        } catch (e: java.io.IOException) {
            listOf(CheckLine(CheckState.PROBLEM, title, Say(R.string.check_sync_bad, e.message ?: e.javaClass.simpleName)))
        }
    }

    /** Every share the library's episodes are on: signed in, and through which address. */
    private fun shares(context: Context, g: AppGraph): List<CheckLine> {
        val lib = g.sync.library.value ?: return emptyList()
        return lib.shares.distinctBy { (it.host + "\\" + it.share).lowercase() }.map { s ->
            val title = Say(R.string.check_t_share, s.share, s.host)
            if (LocalDrives.root(s.share) != null) return@map CheckLine(CheckState.OK, title, Say(R.string.check_share_local))
            try {
                g.shares.connection(s.host, s.share, g.sync.hints(s.host, s.address, s.tailscale), Use.SYNC).share()
                CheckLine(CheckState.OK, title, Say(R.string.check_share_ok, via(g.shares.inUse(s.host)?.address)))
            } catch (e: java.io.IOException) {
                CheckLine(CheckState.PROBLEM, title, Say(R.string.check_plain, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    private fun drives(context: Context, g: AppGraph): List<CheckLine> {
        val title = Say(R.string.check_t_drives)
        val found = LocalDrives.volumes().size
        val allowed = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        return listOf(
            when {
                found > 0 -> CheckLine(CheckState.OK, title, Say(R.string.check_drives_ok, found))
                allowed -> CheckLine(CheckState.OK, title, Say(R.string.check_drives_none))
                // Not allowed and nothing seen: on a phone that's as it should be; on a TV box with drives it's the reason.
                else -> CheckLine(
                    if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) CheckState.NOTE else CheckState.OK,
                    title, Say(R.string.check_drives_no),
                )
            },
        )
    }

    private fun notifications(context: Context, g: AppGraph): List<CheckLine> {
        val on = NotificationManagerCompat.from(context).areNotificationsEnabled()
        return listOf(CheckLine(if (on) CheckState.OK else CheckState.NOTE, Say(R.string.check_t_notif), Say(if (on) R.string.check_allowed else R.string.check_notif_off)))
    }

    private fun camera(context: Context, g: AppGraph): List<CheckLine> {
        val title = Say(R.string.check_t_camera)
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) return listOf(CheckLine(CheckState.OK, title, Say(R.string.check_camera_none)))
        val ok = context.checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        return listOf(CheckLine(CheckState.OK, title, Say(if (ok) R.string.check_allowed else R.string.check_camera_ask)))
    }

    private fun space(context: Context, g: AppGraph): List<CheckLine> {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        val free = dir.usableSpace
        val state = SetupRules.space(free)
        return listOf(CheckLine(state, Say(R.string.check_t_space), Say(if (state == CheckState.OK) R.string.check_space_ok else R.string.check_space_low, Say.Size(free))))
    }

    private fun tuner(context: Context, g: AppGraph): List<CheckLine> {
        val title = Say(R.string.check_t_tuner)
        if (!g.home.available()) return listOf(CheckLine(CheckState.OK, title, Say(R.string.check_tuner_na)))
        val live = g.liveTv
        if (!live.enabled) return listOf(CheckLine(CheckState.OK, title, Say(R.string.check_tuner_off)))
        val address = live.address().removePrefix("http://").ifEmpty { "127.0.0.1:${TunerServer.DEFAULT_PORT}" }
        val problem = live.answers()
        return listOf(
            if (problem == null) CheckLine(CheckState.OK, title, Say(R.string.check_tuner_ok, address))
            else CheckLine(CheckState.PROBLEM, title, Say(R.string.check_tuner_bad, address, problem)),
        )
    }

    private fun version(context: Context, g: AppGraph): List<CheckLine> {
        val title = Say(R.string.check_t_version)
        val mine = BuildConfig.VERSION_NAME
        val latest = g.update.latestNow()
        return listOf(
            when {
                latest == null -> CheckLine(CheckState.NOTE, title, Say(R.string.check_version_unknown, mine))
                AppUpdate.newer(latest, mine) -> CheckLine(CheckState.NOTE, title, Say(R.string.check_version_newer, mine, latest))
                else -> CheckLine(CheckState.OK, title, Say(R.string.check_version_ok, mine))
            },
        )
    }

    private fun castApp(context: Context, g: AppGraph): List<CheckLine> {
        val there = TvCast.castApp(context) != null
        return listOf(CheckLine(CheckState.OK, Say(R.string.check_t_castapp), Say(if (there) R.string.check_castapp_ok else R.string.check_castapp_no)))
    }

    /** The report: English, names and addresses replaced. */
    fun report(context: Context, lines: List<CheckLine>): String {
        val g = context.graph
        val english = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) })
        val names = DebugReport.Placeholders()
        names.learn(g)
        val header = listOf(
            "AniBox for Android: setup check",
            "Made: ${Date()}",
            "App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.APPLICATION_ID}",
            "Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
            "Network now: ${DeviceTests.transport(context)}",
        )
        return SetupRules.text(header, lines.map { Triple(it.state, it.title.text(english), it.detail.text(english)) }, names::scrub)
    }

    /** Android's share sheet with the report as text. */
    fun shareIntent(report: String): Intent = Intent.createChooser(
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "AniBox setup check").putExtra(Intent.EXTRA_TEXT, report),
        io.github.patschgoo.anibox.ui.Txt.sOr(R.string.rvp_setup_share, "Send the AniBox setup check"),
    )
}
