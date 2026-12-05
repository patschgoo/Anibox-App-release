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
    fun onPhone(context: Context, why: String = ""): String {
        val text = write(context, why).readText()
        val address = context.graph.home.ownAddress()
        if (address.isEmpty()) throw java.io.IOException("This device isn't on the home network.")
        stopOnPhone()
        val server = io.github.patschgoo.anibox.lists.SignInServer { _ -> phonePage(text) }
        val port = server.start()
        phoneServer = server
        DebugLog.i("debug", "Debug info offered to a phone on the home network")
        return "http://$address:$port/${server.key}"
    }

    fun stopOnPhone() {
        phoneServer?.stop()
        phoneServer = null
    }

    /** The phone's page: the report in a box, Copy all and Save as file (both work on plain http, unlike the
     *  clipboard and share APIs, which need https). */
    internal fun phonePage(text: String): String {
        val esc = io.github.patschgoo.anibox.lists.SignInServer.esc(text)
        return """<!DOCTYPE html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>AniBox debug info</title><style>body{font-family:sans-serif;background:#0f1115;color:#e8e8ee;margin:16px}
button{font-size:16px;padding:12px 18px;margin:0 8px 12px 0;border-radius:10px;border:0;background:#6fd6e8;color:#062a30}
textarea{width:100%;height:65vh;background:#181b22;color:#e8e8ee;border:1px solid #333;border-radius:8px;font:12px monospace}
p{color:#a9adbb}</style></head><body><h2>AniBox debug info</h2>
<p>Copy it or save it as a file, then send it in your chat with Claude.</p>
<button onclick="var t=document.getElementById('r');t.select();t.setSelectionRange(0,t.value.length);document.execCommand('copy');this.textContent='Copied'">Copy all</button>
<button onclick="var b=new Blob([document.getElementById('r').value],{type:'text/plain'});var a=document.createElement('a');a.href=URL.createObjectURL(b);a.download='anibox-debug.txt';a.click()">Save as file</button>
<textarea id="r" readonly>$esc</textarea></body></html>"""
    }

    private fun header(context: Context, g: AppGraph, names: Placeholders): List<String> {
        val out = ArrayList<String>()
        out += "App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.APPLICATION_ID}"
        out += "Phone: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
        out += "Processor: ${Build.SUPPORTED_ABIS.joinToString(", ")}${if (Build.VERSION.SDK_INT >= 31) " · SoC ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}" else ""}"
        out += "Network now: ${AppGraph.link(context)}"
        val s = g.settings
        out += "Settings: hardware decoding ${if (s.hardwareDecoding) "on" else "off"}, autoplay ${s.autoplay}, resume ${s.resumeBack} s back"
        // Names and addresses are replaced by placeholders: the report may be sent to someone else.
        out += "Sync folder: ${s.target?.let { "\\\\${names.host(it.host)}\\${names.share(it.share)}\\…" } ?: "none"}"
        out += "Saved addresses: ${s.addresses().joinToString { "${names.host(it.host)} = ${maskAddress(it.address)}${if (it.tailscale.isNotEmpty()) " + Tailscale " + maskAddress(it.tailscale) else ""} (${it.how})" }.ifEmpty { "none" }}"
        out += "Last sync: ${g.sync.status.value}"
        out += "Waiting to be sent: ${g.store.pending().size} bytes"
        val lib = g.sync.library.value
        if (lib == null) {
            out += "Library: none yet"
        } else {
            val posters = g.sync.posterDir.list()?.size ?: 0
            val noPoster = lib.shows.filter { it.poster.isEmpty() }
            out += "Library: ${lib.shows.size} shows, ${lib.shows.sumOf { it.episodes.size }} episodes, from the PC (AniBox ${lib.version})"
            out += "Shares: ${lib.shares.joinToString { "${it.id} = \\\\${names.host(it.host)}\\${names.share(it.share)}${if (it.address.isNotEmpty()) " (${maskAddress(it.address)})" else ""}" }}"
            for (sec in lib.libraries) {
                val shows = lib.shows.filter { it.library == sec.name }
                out += "  ${sec.name} (${sec.kind}): ${shows.size} shows, ${shows.count { it.poster.isEmpty() }} without a poster from the PC"
            }
            out += "Posters: ${lib.shows.size - noPoster.size} named in library.json, $posters on this phone, ${g.sync.posterMissCount} couldn't be fetched"
            if (noPoster.isNotEmpty()) out += "  Without a poster: ${noPoster.size} (names left out)"
        }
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
                lib.shows.forEach { folder(it.folder); if (it.title.length >= 4) folders.putIfAbsent(it.title.lowercase(), folder(it.folder)) }
            }
        }

        private val ordered by lazy {
            (hosts.entries + shares.entries + folders.entries).filter { it.key.length >= 3 }.sortedByDescending { it.key.length }
        }

        fun scrub(line: String): String {
            var t = line
            for ((name, ph) in ordered) {
                if (t.contains(name, ignoreCase = true)) t = t.replace(name, ph, ignoreCase = true)
            }
            t = IPV4.replace(t) { m -> maskAddress(m.value) }
            t = DRIVE.replace(t, "XXXX-XXXX")
            return t
        }

        companion object {
            private val IPV4 = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b")
            private val DRIVE = Regex("\\b[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}\\b")
        }
    }

    /** Keeps what kind of network it is (192.168 home, 100.x Tailscale …), not the address itself. */
    fun maskAddress(a: String): String {
        val p = a.split('.')
        return if (p.size == 4) "${p[0]}.${p[1]}.x.x" else if (a.isEmpty()) "" else "an address"
    }
}
