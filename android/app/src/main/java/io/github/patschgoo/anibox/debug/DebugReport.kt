package io.github.patschgoo.anibox.debug

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import io.github.patschgoo.anibox.AppGraph
import io.github.patschgoo.anibox.BuildConfig
import io.github.patschgoo.anibox.graph
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * "Send debug info": one text file with the phone, the app's settings (never a password or user name),
 * the library's numbers and the log ([DebugLog]), handed to Android's share sheet (mail, Messenger, Drive …).
 */
object DebugReport {
    /** Writes the report into the app's cache and returns it. [extra]: lines from the screen it was sent from
     *  (the player's playback info while playing). */
    fun write(context: Context, why: String = "", extra: List<String> = emptyList()): File {
        val g = context.graph
        val dir = File(context.cacheDir, "debug").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // only the newest report is kept
        val stamp = SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.ROOT).format(Date())
        val file = File(dir, "anibox-debug-$stamp.txt")
        file.bufferedWriter().use { w ->
            w.appendLine("AniBox for Android — debug info")
            w.appendLine("Made: ${Date()}${if (why.isNotEmpty()) " ($why)" else ""}")
            w.appendLine()
            val names = Placeholders()
            header(context, g, names).forEach { w.appendLine(it) }
            w.appendLine()
            // 0.61.2: what the last unexpected end left (the crash's stack, or Android's word for a freeze)
            CrashMarker.text().takeIf { it.isNotBlank() }?.let { t ->
                w.appendLine("==== Last time AniBox closed unexpectedly ====")
                t.lineSequence().take(80).forEach { w.appendLine(names.scrub(it)) }
                w.appendLine()
            }
            val playing = extra.ifEmpty { io.github.patschgoo.anibox.player.PlaybackInfo.latest.orEmpty() }
            if (playing.isNotEmpty()) {
                w.appendLine("==== Playing now ====")
                names.learn(g)
                playing.forEach { w.appendLine(names.scrub(it)) }
                w.appendLine()
            }
            w.appendLine("==== Log (older first) ====")
            // the log gets the same placeholders as the header: no share, host, address, drive or show name (R10)
            names.learn(g)
            val files = DebugLog.files()
            if (files.isEmpty()) {
                DebugLog.recent().forEach { w.appendLine(names.scrub(it)) }
            } else {
                for (f in files) f.forEachLine { w.appendLine(names.scrub(DebugLog.scrub(it))) }
            }
        }
        DebugLog.i("debug", "Debug info written (${file.length() / 1024} KB)")
        return file
    }

    /** The share sheet for [file]. */
    fun shareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.debug.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "AniBox debug info")
            .putExtra(Intent.EXTRA_TEXT, "AniBox for Android ${BuildConfig.VERSION_NAME}: debug info attached (${file.name}).")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(file.name, uri)
        return Intent.createChooser(send, "Send AniBox debug info").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Writes the report and opens the share sheet; the report also goes into the sync folder (when one is set)
     *  for the PC's "Test report from all devices" ([DeviceReports]). */
    fun send(context: Context, why: String = "", extra: List<String> = emptyList()) {
        val file = write(context, why, extra)
        val g = context.graph
        g.scope.launch {
            try {
                g.sync.saveReport(file.readBytes())
            } catch (e: java.io.IOException) {
                DebugLog.w("debug", "The debug info couldn't be read back for the sync folder", e)
            }
        }
        // 0.36.2: a TV may have no share sheet; then the copy in the AniBox Sync folder is the way out
        try {
            context.startActivity(shareIntent(context, file).addFlags(if (context is android.app.Activity) 0 else Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: android.content.ActivityNotFoundException) {
            DebugLog.w("debug", "No app to send the debug info with", e)
            throw e
        }
    }

    /**
     * 0.36.3 (user: "also copyable, not just sendable"): the same report as text on the clipboard. A very long
     * log keeps its start and its newest part (the clipboard can't take megabytes).
     */
    fun copy(context: Context, why: String = "") {
        val text = write(context, why).readText()
        val keep = if (text.length <= MAX_COPY) text
        else text.take(6_000) + "\n\n… (older log lines left out) …\n\n" + text.takeLast(MAX_COPY - 6_100)
        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
            ?: throw IllegalStateException("No clipboard on this device")
        cm.setPrimaryClip(ClipData.newPlainText("AniBox debug info", keep))
        DebugLog.i("debug", "Debug info copied (${keep.length} characters)")
    }

    private const val MAX_COPY = 200_000

    @Volatile private var phoneServer: io.github.patschgoo.anibox.lists.SignInServer? = null

    /**
     * 0.60.1 (user on the Shield: "how do I send debug info? I can't find a way"): a TV box has hardly any app to
     * send a file with, so the report is offered as a page on the home network instead. The TV shows the returned
     * address as a QR code; the phone opens it (home network only, random key in the path, gone after 15 minutes or
     * [stopOnPhone]) and copies or saves the text there. Throws when this device isn't on the home network.
     */
    fun onPhone(context: Context, why: String = ""): String = offerOnPhone(context, "AniBox debug info", write(context, why).readText())

    /** 0.61.1 (user: "also QR code other checks like Check my setup"): any report ([text]) offered the same way. */
    fun offerOnPhone(context: Context, title: String, text: String): String {
        val address = context.graph.home.ownAddress()
        if (address.isEmpty()) throw java.io.IOException("This device isn't on the home network.")
        stopOnPhone()
        val name = title.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-') + "-" +
            java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.ROOT).format(java.util.Date()) + ".txt"
        lateinit var server: io.github.patschgoo.anibox.lists.SignInServer
        server = io.github.patschgoo.anibox.lists.SignInServer { _ -> phonePage(text, title, "/${server.key}/file", name) }
        server.file = name to text
        val port = server.start()
        phoneServer = server
        DebugLog.i("debug", "$title offered to a phone on the home network")
        return "http://$address:$port/${server.key}"
    }

    fun stopOnPhone() {
        phoneServer?.stop()
        phoneServer = null
    }

    /** The phone's page: the report in a box, Copy all and Save as file (both work on plain http, unlike the
     *  clipboard and share APIs, which need https). */
    internal fun phonePage(text: String, title: String = "AniBox debug info", fileLink: String = "", fileName: String = "anibox-report.txt"): String {
        val esc = io.github.patschgoo.anibox.lists.SignInServer.esc(text)
        return """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${io.github.patschgoo.anibox.lists.SignInServer.esc(title)}</title><style>body{font-family:sans-serif;background:#0f1115;color:#e8e8ee;margin:16px}
button{font-size:16px;padding:12px 18px;margin:0 8px 12px 0;border-radius:10px;border:0;background:#6fd6e8;color:#062a30}
textarea{width:100%;height:65vh;background:#181b22;color:#e8e8ee;border:1px solid #333;border-radius:8px;font:12px monospace}
p{color:#a9adbb}a.b{display:inline-block;font-size:16px;padding:12px 18px;margin:0 8px 12px 0;border-radius:10px;background:#6fd6e8;color:#062a30;text-decoration:none}</style></head><body><h2>${io.github.patschgoo.anibox.lists.SignInServer.esc(title)}</h2>
<p>Copy it or save it as a file, then send it in your chat with Claude.</p>
<button onclick="var t=document.getElementById('r');t.select();t.setSelectionRange(0,t.value.length);document.execCommand('copy');this.textContent='Copied'">Copy all</button>
${if (fileLink.isNotEmpty()) "<a href=\"${io.github.patschgoo.anibox.lists.SignInServer.esc(fileLink)}\" download=\"${io.github.patschgoo.anibox.lists.SignInServer.esc(fileName)}\" class=\"b\">Save as file</a>" else ""}
<p>Saved files are in your phone's Downloads. If the browser asks whether to keep the file, tap Keep (the page is on your home network only).</p>
<textarea id="r" readonly>$esc</textarea></body></html>"""
    }

    private fun header(context: Context, g: AppGraph, names: Placeholders): List<String> {
        val out = ArrayList<String>()
        out += "App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.APPLICATION_ID}"
        out += "Phone: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
        out += "Processor: ${Build.SUPPORTED_ABIS.joinToString(", ")}${if (Build.VERSION.SDK_INT >= 31) " · SoC ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else ""}"
        out += "Network now: ${DeviceTests.transport(context)}"
        val s = g.settings
        out += "Settings: hardware decoding ${if (s.hardwareDecoding) "on" else "off"}, autoplay ${s.autoplay}, resume ${s.resumeBack} s back"
        // Names and addresses are replaced by placeholders: the report may be sent to someone else.
        out += "Sync folder: ${s.target?.let { if (it.isHere) "in this device's own storage" else "\\\\${names.host(it.host)}\\${names.share(it.share)}\\…" } ?: "none"}"
        out += "Saved addresses: ${s.addresses().joinToString { "${names.host(it.host)} = ${maskAddress(it.address)}${if (it.tailscale.isNotEmpty()) " + Tailscale " + maskAddress(it.tailscale) else ""} (${it.how})" }.ifEmpty { "none" }}"
        out += "Last sync: ${g.sync.status.value}"
        out += "Waiting to be sent: ${g.store.pending().size} bytes"
        val lib = g.sync.library.value
        if (lib == null) {
            out += "Library: none yet"
        } else {
            val posters = g.sync.posterDir.list()?.size ?: 0
            val noPoster = lib.shows.filter { it.poster.isEmpty() }
            out += "Library: ${lib.shows.size} shows, ${lib.shows.sumOf { it.episodes.size }} episodes, written by ${names.scrub(lib.madeOn.ifEmpty { "?" })} (AniBox ${lib.version})"
            out += "Shares: ${lib.shares.joinToString { "${it.id} = \\\\${names.host(it.host)}\\${names.share(it.share)}${if (it.address.isNotEmpty()) " (${maskAddress(it.address)})" else ""}" }}"
            for (sec in lib.libraries) {
                val shows = lib.shows.filter { it.library == sec.name }
                out += "  ${sec.name} (${sec.kind}): ${shows.size} shows, ${shows.count { it.poster.isEmpty() }} without a poster"
            }
            out += "Posters: ${lib.shows.size - noPoster.size} named in library.json, $posters on this phone, ${g.sync.posterMissCount} couldn't be fetched"
            if (noPoster.isNotEmpty()) out += "  Without a poster: ${noPoster.size} (names left out)"
        }
        // 0.61.1 (user: "it freezes and crashes while scanning", nothing in the log): this device's library run, and
        // how the app ended the last times as Android recorded it (a freeze ends as "ANR", an out-of-memory as
        // "low memory"), with the start of the frozen screen's stack
        val s0 = g.settings
        out += "Library on this device: ${if (s0.homeBase) "on" else "off"}, ${s0.homePicks.size} libraries ticked, " +
            "last run ${if (s0.homeLastRun > 0) Date(s0.homeLastRun).toString() else "never"}${if (s0.homeLastResult.isNotEmpty()) " (" + s0.homeLastResult + ")" else ""}, " +
            "now ${g.home.state.value.let { if (it.running) "running: " + it.phase else it.error?.let { e -> "error: $e" } ?: "idle" }}"
        // 0.68.0: "Shared with" per library (counts only, no names)
        s0.sharedWith.let { m ->
            val lv = s0.homePicks.map { it.name }.distinct().map { io.github.patschgoo.anibox.sync.SharedWith.level(m, it) }
            out += "Shared with: ${lv.count { it == "here" }} only this device, ${lv.count { it == "devices" }} my devices, ${lv.count { it == "friends" }} + friends; sharing ${if (g.share.state.value.running) "running" else "off"}"
        }
        out.addAll(exitLines(context).map { names.scrub(it) })
        // Plex Live TV: what the tuner was asked (what Plex did) and what each stream sent; show names and addresses
        // are replaced like everywhere else in this file.
        try {
            names.learn(g)
            g.liveTv.debugLines().forEach { out += names.scrub(it) }
            out += "Subtitles in the picture (test): " + (g.burnIn.debugLine() ?: "never run")
        } catch (e: Exception) {
            out += "Plex Live TV: couldn't be read (${e.javaClass.simpleName})"
        }
        return out
    }

    /** The app's last 5 ends as Android recorded them (Android 11+), with the first lines of a freeze's stack. */
    internal fun exitLines(context: Context): List<String> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        return try {
            val am = context.getSystemService(android.app.ActivityManager::class.java) ?: return emptyList()
            val exits = am.getHistoricalProcessExitReasons(context.packageName, 0, 5)
            if (exits.isEmpty()) return listOf("How the app ended lately: nothing recorded")
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
            val out = ArrayList<String>()
            out += "How the app ended lately (newest first):"
            for ((i, e) in exits.withIndex()) {
                val why = when (e.reason) {
                    android.app.ApplicationExitInfo.REASON_ANR -> "froze (ANR)"
                    android.app.ApplicationExitInfo.REASON_CRASH -> "crashed"
                    android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "crashed (native)"
                    android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
                    android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "used too much"
                    android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "closed by you"
                    android.app.ApplicationExitInfo.REASON_EXIT_SELF -> "ended itself"
                    android.app.ApplicationExitInfo.REASON_SIGNALED -> "stopped by a signal"
                    android.app.ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "a permission changed"
                    11 -> "stopped by you" // REASON_USER_STOPPED (Android 13+)
                    14 -> "frozen by Android in the background" // REASON_FREEZER
                    15 -> "app state changed" // REASON_PACKAGE_STATE_CHANGE
                    16 -> "updated (new version installed)" // REASON_PACKAGE_UPDATED (Android 14+), 0.62.1
                    else -> "reason ${e.reason}"
                }
                out += "  ${fmt.format(Date(e.timestamp))}: $why, memory ${e.pss / 1024} MB${e.description?.let { d -> " ($d)" } ?: ""}"
                // the newest freeze: the main thread's first lines say what it waited for
                if (i == 0 || e.reason == android.app.ApplicationExitInfo.REASON_ANR) {
                    if (e.reason == android.app.ApplicationExitInfo.REASON_ANR) {
                        val trace = runCatching { e.traceInputStream?.bufferedReader()?.use { it.readText() } }.getOrNull().orEmpty()
                        val main = trace.substringAfter("\"main\"", "").lineSequence().take(40).filter { it.isNotBlank() }.toList()
                        if (main.isNotEmpty()) { out += "  The frozen screen was doing:"; main.forEach { out += "    " + it.trim() } }
                    }
                }
            }
            out
        } catch (e: Exception) {
            listOf("How the app ended lately: couldn't be read (${e.javaClass.simpleName})")
        }
    }

    /** host1, share1 … in the order they come up, so lines still say which is the same one. */
    class Placeholders {
        private val hosts = LinkedHashMap<String, String>()
        private val shares = LinkedHashMap<String, String>()
        private val folders = LinkedHashMap<String, String>()
        fun host(h: String): String = hosts.getOrPut(h.lowercase()) { "host${hosts.size + 1}" }
        fun share(s: String): String = shares.getOrPut(s.lowercase()) { "share${shares.size + 1}" }
        fun folder(f: String): String = folders.getOrPut(f.lowercase()) { "show${folders.size + 1}" }

        /** Every host, share and show folder this phone knows, so [scrub] finds them in the log. */
        fun learn(g: AppGraph) {
            g.settings.target?.let { host(it.host); share(it.share) }
            g.settings.addresses().forEach { host(it.host) }
            g.sync.library.value?.let { lib ->
                lib.shares.forEach { host(it.host); share(it.share) }
                // 0.63.5: a show folder named like its library ("One Piece" in One Piece) made the library read "show1042":
                // library names are shown anyway, so such a folder keeps its name
                val libs = lib.libraries.map { it.name.lowercase() }.toSet()
                lib.shows.forEach {
                    if (it.folder.lowercase() in libs) return@forEach
                    folder(it.folder)
                    if (it.title.length >= 4 && it.title.lowercase() !in libs) folders.putIfAbsent(it.title.lowercase(), folder(it.folder))
                }
            }
        }

        private val ordered by lazy {
            (hosts.entries + shares.entries + folders.entries).filter { it.key.length >= 3 }.sortedByDescending { it.key.length }
        }

        fun scrub(line: String): String {
            // 0.62.1 (the user's reports): a host name that is part of the app's id or the device model turned
            // "io.github.patschgoo" into "io.github.host2o" and "NVIDIA SHIELD" into "NVIDIA host2": those stay as they are
            val keep = KEEP.filter { it.length >= 3 && line.contains(it, ignoreCase = true) }
            var t = line
            keep.forEachIndexed { i, k -> t = t.replace(k, "\u0001$i\u0001", ignoreCase = true) }
            for ((name, ph) in ordered) {
                if (t.contains(name, ignoreCase = true)) t = t.replace(name, ph, ignoreCase = true)
            }
            keep.forEachIndexed { i, k -> t = t.replace("\u0001$i\u0001", k) }
            t = IPV4.replace(t) { m -> maskAddress(m.value) }
            t = DRIVE.replace(t, "XXXX-XXXX")
            return t
        }

        companion object {
            private val IPV4 = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b")
            private val DRIVE = Regex("\\b[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}\\b")
            private val KEEP: List<String> by lazy {
                listOf(BuildConfig.APPLICATION_ID, "io.github.patschgoo", Build.MODEL.orEmpty(), Build.MANUFACTURER.orEmpty(), Build.DEVICE.orEmpty())
                    .filter { it.isNotBlank() }.sortedByDescending { it.length }
            }
        }
    }

    /** Keeps what kind of network it is (192.168 home, 100.x Tailscale …), not the address itself. */
    fun maskAddress(a: String): String {
        val p = a.split('.')
        return if (p.size == 4) "${p[0]}.${p[1]}.x.x" else if (a.isEmpty()) "" else "an address"
    }
}
