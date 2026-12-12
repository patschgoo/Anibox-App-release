package io.github.patschgoo.anibox.data

import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.lists.SignInServer
import io.github.patschgoo.anibox.lists.SignInServer.Companion.esc
import io.github.patschgoo.anibox.lists.Transport
import io.github.patschgoo.anibox.lists.Web
import io.github.patschgoo.anibox.net.SealedText
import io.github.patschgoo.anibox.subs.Jimaku
import io.github.patschgoo.anibox.subs.OpenSubtitles
import io.github.patschgoo.anibox.subs.SubError
import io.github.patschgoo.anibox.subs.SubResult
import io.github.patschgoo.anibox.subs.SubSites
import io.github.patschgoo.anibox.sync.Episode
import io.github.patschgoo.anibox.sync.Show
import io.github.patschgoo.anibox.ui.Txt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** What the Settings card shows. [pageUrl]: the phone page while it's open. */
data class SubsState(
    val jimaku: Boolean = false,
    val openSubtitles: Boolean = false,
    val osUser: String = "",
    val pageUrl: String = "",
    val pageError: String = "",
    val pageDone: Boolean = false,
)

/**
 * Subtitles online on this device, with your own free keys (like the PC's Settings → Subtitles online). The keys are
 * typed on your phone (a small page on this device, home network only) and kept sealed with the Android Keystore in
 * `filesDir/subs/accounts.json` (out of backups, never in the sync folder). Downloaded files stay in this app's own
 * storage (`filesDir/subs/files/`), never next to your videos, and the player adds them to the episode.
 */
class SubtitlesRepo(private val dir: File, private val ownAddress: () -> String, private val web: Transport = Web) {
    private val accountsFile get() = File(dir, "accounts.json")
    private val _state = MutableStateFlow(SubsState())
    val state: StateFlow<SubsState> = _state.asStateFlow()
    private var server: SignInServer? = null

    init { refresh() }

    private fun accounts(): JSONObject = try { JSONObject(accountsFile.readText()) } catch (_: Exception) { JSONObject() }

    private fun secret(o: JSONObject, name: String): String = o.optString(name).takeIf { it.isNotEmpty() }?.let { SealedText.open(it) }.orEmpty()

    private fun refresh() {
        val o = accounts()
        _state.update { it.copy(jimaku = o.optString("jimaku").isNotEmpty(), openSubtitles = o.optString("osKey").isNotEmpty(), osUser = o.optString("osUser")) }
    }

    private fun saveAccounts(o: JSONObject) {
        dir.mkdirs()
        val tmp = File(dir, "accounts.json.tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(accountsFile)) { accountsFile.delete(); tmp.renameTo(accountsFile) }
        refresh()
    }

    val ready: Boolean get() = _state.value.jimaku || _state.value.openSubtitles

    fun forget() {
        accountsFile.delete()
        refresh()
    }

    // -- the page on your phone --------------------------------------------------------------------------------------

    fun startPage() {
        stopPage()
        val address = ownAddress()
        if (address.isEmpty()) {
            _state.update { it.copy(pageError = Txt.sOr(R.string.lists_err_network, "This device isn't on the home network."), pageUrl = "") }
            return
        }
        val s = SignInServer { form -> page(form) }
        val port = s.start()
        server = s
        _state.update { it.copy(pageUrl = "http://$address:$port/${s.key}", pageError = "", pageDone = false) }
    }

    fun stopPage() {
        server?.stop()
        server = null
        _state.update { it.copy(pageUrl = "", pageError = "", pageDone = false) }
    }

    private fun page(form: Map<String, String>): String {
        var note = ""
        if (form.containsKey("save")) {
            val o = accounts()
            fun put(name: String, value: String?, sealed: Boolean) {
                val v = value?.trim().orEmpty()
                if (v.isEmpty()) return // an empty box keeps what's there
                if (!sealed) { o.put(name, v.take(120)); return }
                val s = SealedText.seal(v.take(400)) ?: throw IOException(Txt.sOr(R.string.lists_err_keystore, "This device can't keep a sign-in safely."))
                o.put(name, s)
            }
            try {
                put("jimaku", form["jimaku"], true)
                put("osKey", form["osKey"], true)
                put("osUser", form["osUser"], false)
                form["osPassword"]?.let { put("osPassword", it, true) }
                saveAccounts(o)
                DebugLog.i("subs", "Subtitle keys saved: Jimaku ${o.has("jimaku")}, OpenSubtitles ${o.has("osKey")}")
                _state.update { it.copy(pageDone = true) }
                return html("<p>" + esc(Txt.sOr(R.string.subs_page_done, "Saved. You can close this page; the TV is ready.")) + "</p>")
            } catch (e: IOException) {
                note = (e as? SubError)?.shown ?: e.message.orEmpty()
            }
        }
        val o = accounts()
        fun have(name: String) = if (o.optString(name).isNotEmpty()) " (" + esc(Txt.sOr(R.string.subs_page_kept, "saved; leave empty to keep it")) + ")" else ""
        val b = StringBuilder()
        b.append("<p>").append(esc(Txt.sOr(R.string.subs_page_intro, "Both are free and optional. Your keys stay on the TV, sealed; they don't go to the PC or the sync folder."))).append("</p>")
        b.append("<form method=post><input type=hidden name=save value=1>")
        b.append("<h2>Jimaku</h2><p class=m>").append(esc(Txt.sOr(R.string.subs_page_jimaku, "Japanese subtitles for anime. Sign up on jimaku.cc, open your account page and create an API key."))).append("</p>")
        b.append("<label>API key").append(have("jimaku")).append("<input name=jimaku autocomplete=off></label>")
        b.append("<h2>OpenSubtitles</h2><p class=m>").append(esc(Txt.sOr(R.string.subs_page_os, "Many languages. Sign up on opensubtitles.com, open opensubtitles.com/consumers, add a consumer (any name) and copy its API key. Downloads also need your user name and password."))).append("</p>")
        b.append("<label>API key").append(have("osKey")).append("<input name=osKey autocomplete=off></label>")
        b.append("<label>").append(esc(Txt.sOr(R.string.subs_page_user, "User name"))).append("<input name=osUser autocomplete=off value=\"").append(esc(o.optString("osUser"))).append("\"></label>")
        b.append("<label>").append(esc(Txt.sOr(R.string.subs_page_password, "Password"))).append(have("osPassword")).append("<input name=osPassword type=password autocomplete=off></label>")
        b.append("<button>").append(esc(Txt.sOr(R.string.subs_page_save, "Save"))).append("</button></form>")
        if (note.isNotEmpty()) b.append("<p class=e>").append(esc(note)).append("</p>")
        return html(b.toString())
    }

    private fun html(body: String) = """<!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
<title>AniBox · Subtitles online</title><style>body{background:#07090C;color:#E9EEF4;font:16px/1.5 system-ui,sans-serif;margin:0;padding:24px;max-width:560px}
h1{font-size:22px}h2{font-size:18px;margin:22px 0 4px}.m{color:#93A0AF;font-size:14px;margin:0 0 8px}label{display:block;font-size:14px;color:#C9D3DE}
button{display:inline-block;background:#7FD3FF;color:#04121B;border:0;border-radius:12px;padding:12px 18px;font-weight:600;font-size:16px}
input{width:100%;box-sizing:border-box;padding:12px;border-radius:10px;border:1px solid #252C37;background:#0F1319;color:#E9EEF4;font-size:16px;margin:4px 0 10px}.e{color:#FF6B6B}</style></head>
<body><h1>AniBox · ${esc(Txt.sOr(R.string.subs_kicker, "Subtitles online"))}</h1>$body</body></html>"""

    // -- search and download (call off the main thread) -------------------------------------------------------------

    /** Results from the sites you have keys for, in your subtitle languages. Errors in words go to [problems]. */
    fun search(show: Show, e: Episode, languages: List<String>, problems: MutableList<String>): List<SubResult> {
        if (show.kind == "homevideo") {  // home videos never go online (PC 1.88)
            problems += Txt.sOr(R.string.subs_homevideo, "This is a home video library: AniBox doesn't search subtitle sites for it.")
            return emptyList()
        }
        val o = accounts()
        val number = e.number?.takeIf { it > 0 && it == Math.floor(it) }?.toInt()
        val title = show.englishTitle.ifEmpty { show.title }
        val out = ArrayList<SubResult>()
        val langs = languages.map { lang2(it) }.filter { it.isNotEmpty() }.distinct()
        if (o.optString("jimaku").isNotEmpty() && (langs.isEmpty() || "ja" in langs)) {
            try {
                out += Jimaku(secret(o, "jimaku"), web).search(show.anilistId, show.title, number)
            } catch (x: IOException) { problems += ((x as? SubError)?.shown ?: x.message.orEmpty()); DebugLog.w("subs", "Jimaku search", x) }
        }
        if (o.optString("osKey").isNotEmpty()) {
            try {
                out += OpenSubtitles(secret(o, "osKey"), o.optString("osUser"), secret(o, "osPassword"), web)
                    .search(title, number, e.season?.takeIf { show.kind == "series" }, langs)
            } catch (x: IOException) { problems += ((x as? SubError)?.shown ?: x.message.orEmpty()); DebugLog.w("subs", "OpenSubtitles search", x) }
        }
        return out
    }

    /** Downloads [r] for [e] into this app's storage; returns the file for the player. */
    fun download(e: Episode, r: SubResult): File {
        val o = accounts()
        val text = when (r.provider) {
            "jimaku" -> Jimaku(secret(o, "jimaku"), web).fetch(r)
            else -> OpenSubtitles(secret(o, "osKey"), o.optString("osUser"), secret(o, "osPassword"), web).fetch(r)
        }
        if (text.isBlank()) throw SubError("The subtitle file was empty.")
        val folder = File(dir, "files/" + folderFor(e.key)).also { it.mkdirs() }
        File(folder, ".key").writeText(e.key)
        val ext = SubSites.ext(r.name).takeIf { it in SubSites.SUB_EXTS } ?: "srt"
        val stem = (r.lang.ifEmpty { "xx" } + "." + r.provider + "." + (if (r.id > 0) r.id.toString() else sha(r.url).take(8))).filter { it.isLetterOrDigit() || it == '.' || it == '-' }
        val f = File(folder, "$stem.$ext")
        f.writeText(text)
        DebugLog.i("subs", "Subtitle saved from ${r.provider} (${r.lang}, ${text.length} characters)")
        return f
    }

    /**
     * 0.77.0: subtitles made from speech on this device ([io.github.patschgoo.anibox.speech.SpeechSubs]): kept with
     * the downloaded ones (same folder, the player adds them the same way), named `<lang>.speech.<model>.srt`.
     */
    fun saveMade(e: Episode, lang: String, model: String, srt: String): File {
        val folder = File(dir, "files/" + folderFor(e.key)).also { it.mkdirs() }
        File(folder, ".key").writeText(e.key)
        val stem = "$lang.speech.$model".filter { it.isLetterOrDigit() || it == '.' || it == '-' }
        val f = File(folder, "$stem.srt")
        f.writeText(srt)
        return f
    }

    /** Subtitle files downloaded for [key] before. */
    fun saved(key: String): List<File> =
        File(dir, "files/" + folderFor(key)).listFiles { f -> SubSites.ext(f.name) in SubSites.SUB_EXTS }?.sortedBy { it.name }.orEmpty()

    private fun folderFor(key: String) = sha(key).take(16)

    private fun sha(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        /** "jpn"/"ger"/"de" … → two letters, as OpenSubtitles takes them. */
        fun lang2(code: String): String {
            val c = code.trim().lowercase()
            if (c.length == 2) return c
            return mapOf("jpn" to "ja", "ger" to "de", "deu" to "de", "eng" to "en", "fre" to "fr", "fra" to "fr", "spa" to "es",
                "ita" to "it", "por" to "pt", "rus" to "ru", "chi" to "zh", "zho" to "zh", "kor" to "ko", "pol" to "pl", "dut" to "nl", "nld" to "nl")[c]
                ?: java.util.Locale.forLanguageTag(c).language.takeIf { it.length == 2 } ?: ""
        }
    }
}
