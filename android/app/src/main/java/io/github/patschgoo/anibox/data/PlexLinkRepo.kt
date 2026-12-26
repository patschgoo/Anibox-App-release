package io.github.patschgoo.anibox.data

import android.content.Context
import androidx.core.content.edit
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.net.LinkAsk
import io.github.patschgoo.anibox.net.NearbyDevice
import io.github.patschgoo.anibox.net.PlexAccountLink
import io.github.patschgoo.anibox.net.Secrets
import io.github.patschgoo.anibox.net.link.LinkCrypto
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Link by Plex account (0.55.0 / PC 1.85.0 routes_plexlink.py, map I55; net/PlexAccountLink.kt): this device's own
 * Plex link key, its sign-in ("AniBox Link" under Plex → Authorized Devices; the token kept with Android Keystore), the
 * account's list, and the look every 45 s while the app is open: a device on the Wi-Fi that announces a key listed on
 * this account, isn't linked yet and has the larger id is asked by itself ([asker], LinkAskRepo.autoAsk).
 */
class PlexLinkRepo(context: Context, private val settings: AppSettings, private val scope: CoroutineScope,
                   private val link: LinkRepo) {
    private val prefs = context.applicationContext.getSharedPreferences("plexlink", Context.MODE_PRIVATE)

    companion object {
        const val LOOK_EVERY_MS = 45_000L
        const val RETRY_AFTER_MS = 600_000L
    }

    data class State(val on: Boolean = false, val signedIn: Boolean = false, val user: String = "", val devices: Int = 0,
                     val checked: Long = 0, val problem: String = "", val note: String = "", val noteName: String = "",
                     val tsHome: Boolean = false, val fp: String = "")

    /** The sign-in: "idle", "waiting" (with [code]), "done", "expired", "error" ([message]: "plex_home", "plex_unreachable"). */
    data class SignIn(val state: String = "idle", val code: String = "", val message: String = "")

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()
    private val _signIn = MutableStateFlow(SignIn())
    val signIn: StateFlow<SignIn> = _signIn.asStateFlow()

    /** Asks a found device by itself (wired to LinkAskRepo.autoAsk in AniBoxApp). */
    @Volatile var asker: (NearbyDevice) -> String = { LinkAsk.UNREACHABLE }
    /** The devices on the Wi-Fi now (Nearby.found). */
    @Volatile var found: () -> List<NearbyDevice> = { emptyList() }
    /** Called when the announced fingerprint changes (Nearby.refresh). */
    @Volatile var onChanged: () -> Unit = {}

    private val tried = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var account: PlexAccountLink.Account? = null
    @Volatile private var loop: Job? = null
    @Volatile private var signJob: Job? = null

    // -- the key and the sign-in -----------------------------------------------------------------------------------

    @Synchronized
    fun key(): Pair<ByteArray, ByteArray> {
        val priv = prefs.getString("priv", "")?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { LinkCrypto.unhex(Secrets.decrypt(it)) }.getOrNull() }?.takeIf { it.size == 32 }
            ?: LinkCrypto.random(32).also { k -> prefs.edit(commit = true) { putString("priv", Secrets.encrypt(LinkCrypto.hex(k))) } }
        return priv to LinkCrypto.publicKey(priv)
    }

    fun fp(): String = PlexAccountLink.fingerprint(key().second)

    private fun token(): String = prefs.getString("token", "")?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { Secrets.decrypt(it) }.getOrNull() }.orEmpty()

    fun active(): Boolean = settings.plexLinkOn && link.on && token().isNotEmpty()

    /** This device's Plex link key for a question while linking by Plex is on (else null: nothing is sent). */
    fun offer(): Pair<ByteArray, ByteArray>? = if (active()) key() else null

    fun txtFp(): String = if (active()) fp() else ""

    private fun acc(): PlexAccountLink.Account? {
        val t = token().ifEmpty { return null }
        account?.takeIf { it.token == t }?.let { return it }
        return PlexAccountLink.Account(t, PlexAccountLink.Tv(PlexAccountLink.clientId(key().second))).also { account = it }
    }

    /** Blocking (may read plex.tv). */
    fun listed(fp: String): Boolean = active() && acc()?.listed(fp) == true

    fun startSignIn() {
        signJob?.cancel()
        _signIn.value = SignIn("waiting")
        signJob = scope.launch(Dispatchers.IO) {
            val tv = PlexAccountLink.Tv(PlexAccountLink.clientId(key().second))
            val (id, code) = try { tv.pin() } catch (e: Exception) { _signIn.value = SignIn("error", message = "plex_unreachable"); return@launch }
            _signIn.value = SignIn("waiting", code)
            val end = System.currentTimeMillis() + 15 * 60_000
            while (isActive && System.currentTimeMillis() < end) {
                delay(2_000)
                val t = runCatching { tv.poll(id, code) }.getOrDefault("")
                if (t == "expired") { _signIn.value = SignIn("expired"); return@launch }
                if (t.isEmpty()) continue
                val user = runCatching { tv.user(t) }.getOrNull()
                if (user == null) { _signIn.value = SignIn("error", message = "plex_unreachable"); return@launch }
                if (!PlexAccountLink.mainAccount(user)) { _signIn.value = SignIn("error", message = "plex_home"); return@launch }
                val name = user.optString("username").ifEmpty { user.optString("title") }.take(60)
                prefs.edit(commit = true) { putString("token", Secrets.encrypt(t)); putString("user", name) }
                settings.plexLinkOn = true
                DebugLog.i("link", "Signed into Plex for linking")
                _signIn.value = SignIn("done")
                acc()?.refresh(force = true)
                changed()
                return@launch
            }
            if (isActive) _signIn.value = SignIn("expired")
        }
    }

    fun closeSignIn() { signJob?.cancel(); _signIn.value = SignIn() }

    fun signOut() {
        prefs.edit(commit = true) { remove("token"); remove("user") }
        settings.plexLinkOn = false
        account = null
        changed()
    }

    fun setOn(on: Boolean) { if (!on || token().isNotEmpty()) { settings.plexLinkOn = on; changed() } }

    fun setTsHome(on: Boolean) { settings.linkTsHome = on; refreshState() }

    private fun changed() {
        refreshState()
        runCatching { onChanged() }
        start()
    }

    // -- devices linked through Plex --------------------------------------------------------------------------------

    private fun members(): JSONObject = runCatching { JSONObject(prefs.getString("members", "{}") ?: "{}") }.getOrDefault(JSONObject())

    fun remember(hexId: String, fp: String) {
        val m = members().put(hexId, fp)
        prefs.edit { putString("members", m.toString()) }
    }

    /** 0.60.0: whether the device (hex id) was linked through the Plex account. */
    fun linkedByPlex(hexId: String): Boolean = members().has(hexId)

    // -- 0.60.0 (review A6 / PC routes_plexlink): removed and left devices stay unlinked ----------------------------------

    private fun blockedMap(): JSONObject = runCatching { JSONObject(prefs.getString("blocked", "{}") ?: "{}") }.getOrDefault(JSONObject())

    /**
     * Devices removed here or left behind by Leave: they are never asked or accepted by themselves again (Plex
     * account or Always accept), by their device id and by their Plex link key, until they are linked by hand.
     */
    @Synchronized
    fun block(hexIds: List<String>) {
        if (hexIds.isEmpty()) return
        val b = PlexAccountLink.Blocked.add(blockedMap(), hexIds, members(), System.currentTimeMillis() / 1000)
        prefs.edit(commit = true) { putString("blocked", b.toString()) }
        DebugLog.i("link", "${hexIds.size} device(s) won't be linked again by themselves (removed or left)")
    }

    /** Linked by hand again: that device may link by itself again. */
    @Synchronized
    fun unblock(hexId: String, fp: String = "") {
        val b = blockedMap()
        if (PlexAccountLink.Blocked.remove(b, hexId, fp)) prefs.edit(commit = true) { putString("blocked", b.toString()) }
    }

    fun blocked(hexId: String, fp: String = ""): Boolean = PlexAccountLink.Blocked.has(blockedMap(), hexId, fp)

    /** The same for an asker (its nearby id and the Plex link key it named). */
    fun blocked(info: LinkAsk.Info): Boolean {
        val fp = LinkCrypto.unhex(info.pk)?.takeIf { it.size == 32 }?.let { PlexAccountLink.fingerprint(it) }.orEmpty()
        return blocked(LinkCrypto.hex(LinkCrypto.deviceId(info.from)), fp)
    }

    /** Linked through Plex, and no longer listed on the account (shown as "Remove it?", never removed by itself). */
    fun gone(hexId: String): Boolean {
        val fp = members().optString(hexId).ifEmpty { return false }
        return acc()?.gone(fp) == true
    }

    /** For LinkAskRepo.decide: the asker named a key on this account (its proof is checked in the question). */
    fun decide(info: LinkAsk.Info): Boolean {
        if (info.pk.isEmpty() || !active()) return false
        if (blocked(info)) return false // 0.60.0 (review A6): removed or left: asks the person
        val pub = LinkCrypto.unhex(info.pk) ?: return false
        return listed(PlexAccountLink.fingerprint(pub))
    }

    // -- looking by itself ---------------------------------------------------------------------------------------

    @Synchronized
    fun start() {
        if (loop?.isActive == true || !active()) return
        loop = scope.launch(Dispatchers.IO) {
            while (isActive && active()) {
                runCatching { lookOnce() }.onFailure { DebugLog.w("link", "Linking by Plex", it) }
                refreshState()
                delay(LOOK_EVERY_MS)
            }
        }
    }

    @Synchronized
    fun stop() { loop?.cancel(); loop = null }

    private var note = "" to ""

    /** One look: asks at most one device by itself. */
    fun lookOnce(): String {
        if (!active()) return ""
        val a = acc() ?: return ""
        val me = settings.nearbyId
        val now = System.currentTimeMillis()
        for (d in found()) {
            if (d.plexFp.isEmpty() || !d.canAsk || link.isMember(d.id)) continue
            if (blocked(LinkCrypto.hex(LinkCrypto.deviceId(d.id)), d.plexFp)) continue // 0.60.0 (review A6)
            if (!PlexAccountLink.shouldAsk(me, d.id) || now - (tried[d.id] ?: 0L) < RETRY_AFTER_MS) continue
            if (!a.listed(d.plexFp)) continue
            tried[d.id] = now
            if (link.fullForJoin(d.id)) { note = "plex_full" to d.name; continue }
            val r = asker(d)
            note = when (r) {
                LinkAsk.OK -> "" to ""
                LinkAsk.BOTH -> "plex_both" to d.name
                LinkAsk.FULL -> "plex_full" to d.name
                else -> note
            }
            return r
        }
        return ""
    }

    fun refreshState() {
        val a = account
        _state.value = State(settings.plexLinkOn, token().isNotEmpty(), prefs.getString("user", "").orEmpty(), a?.count() ?: 0,
            a?.wall ?: 0, a?.problem.orEmpty(), note.first, note.second, settings.linkTsHome, fp().take(8).uppercase())
    }
}
