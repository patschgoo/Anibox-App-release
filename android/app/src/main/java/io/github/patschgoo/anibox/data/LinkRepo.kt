package io.github.patschgoo.anibox.data

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.content.edit
import io.github.patschgoo.anibox.BuildConfig
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.net.Secrets
import io.github.patschgoo.anibox.net.ShareAccess
import io.github.patschgoo.anibox.net.link.LinkAbout
import io.github.patschgoo.anibox.net.link.LinkCrypto
import io.github.patschgoo.anibox.net.link.LinkDoctor
import io.github.patschgoo.anibox.net.link.LinkNode
import io.github.patschgoo.anibox.net.link.LinkRemote
import io.github.patschgoo.anibox.net.link.LinkWire
import io.github.patschgoo.anibox.net.link.Upnp
import io.github.patschgoo.anibox.sync.HostInfo
import io.github.patschgoo.anibox.sync.LinkSync
import io.github.patschgoo.anibox.sync.QrCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.InetSocketAddress

/** What Settings → AniBox Link shows. */
data class LinkState(
    val linked: Boolean = false,
    val on: Boolean = true,
    val running: Boolean = false,
    val meetingPoint: Boolean = true,
    val relay: Boolean = false,
    val openPort: Boolean = false,
    val keepOn: Boolean = false,
    val port: Int = 0,
    val public: String = "",
    val router: Upnp.Result? = null,
    val meetingOk: Boolean = false,
    val meetingError: String = "",
    val meetingLast: Long = 0,
    val members: List<LinkNode.Member> = emptyList(),
    val error: String = "",
    /** 0.43.0: the key keeper's name ("" = none) and whether it's this device. */
    val keeperName: String = "",
    val keeperMe: Boolean = false,
    /** 0.49.0, Max linked devices: the limit (0: none), devices in the link now, full, and who sets it. */
    val maxDevices: Int = 0,
    val deviceCount: Int = 1,
    val full: Boolean = false,
    val canSetMax: Boolean = false,
    val maxDecider: String = "",
    val maxDeciderKeeper: Boolean = false,
    /** 0.50.0: asks to become key keeper waiting for this person, this device's own ask, and who decides without a keeper. */
    val keeperAsks: List<LinkNode.KeeperAsk> = emptyList(),
    val myKeeperAsk: LinkNode.MyKeeperAsk? = null,
    val keeperDecider: String = "",
    /** 0.54.0: offline linked devices not seen for 30 days and not hidden (notice), and the first start of this version. */
    val stale: List<LinkNode.Member> = emptyList(),
    val seenSince: Long = 0L,
    /** 0.54.0: Stop using the key keeper: why not ("" = it can, "running" = under way), this device's drop, its last result, asks to answer. */
    val dropWhy: String = "no_keeper",
    val dropOut: LinkNode.DropOutInfo? = null,
    val dropResult: String = "",
    val dropAsks: List<LinkNode.DropAsk> = emptyList(),
)

/**
 * Link from anywhere (0.47.0, map I46): [code] shown here ("" = off) with [left] seconds, [state] waiting / linked,
 * [linked] the device that linked; [join] the result of a typed code (looking, ok, notfound, off, unreachable, code).
 */
data class RemoteState(
    val code: String = "",
    val left: Int = 0,
    val state: String = "",
    val linked: String = "",
    val join: String = "",
    val joinName: String = "",
)

/**
 * AniBox Link on the phone and the Shield (0.40.0, map I42): keeps the group key (encrypted with the Android Keystore,
 * never in the Sync folder), the linked devices, and the [LinkNode] while AniBox is in use (the Shield keeps it on all
 * the time: [LinkService]). What this device offers: `host:<id>` (its Share my files server) and `smb:<address>` (the
 * Shield's own shared drives, when they answer on this device's home address).
 */
class LinkRepo(
    private val app: Context,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    private val home: HomeBase,
    private val share: ShareMyFiles,
) {
    private val prefs = app.getSharedPreferences("link", Context.MODE_PRIVATE)

    /**
     * 0.54.0: this version's first start (Unix s): a linked device never seen since counts from then ("not seen for 30
     * days" and the key keeper's 7 days), so an update raises no false alarm. Kept through Leave (a new link counts too).
     */
    val seenSince: Long = prefs.getLong("seen_since", 0L).takeIf { it > 0 }
        ?: (System.currentTimeMillis() / 1000).also { t -> prefs.edit(commit = true) { putLong("seen_since", t) } }
    private val membersFile = java.io.File(app.filesDir, "link-members.json")
    private val tv = app.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    private val _state = MutableStateFlow(LinkState())
    val state: StateFlow<LinkState> = _state.asStateFlow()
    @Volatile private var node: LinkNode? = null
    @Volatile private var smbSelf: String = ""
    @Volatile private var router: Upnp.Result? = null
    private var background: Job? = null
    private var visible = 0
    private var stopJob: Job? = null

    /** Something still uses the link with AniBox in the background (a download): phones keep it on until done. */
    @Volatile var busy: () -> Boolean = { false }

    // -- settings (defaults: the Shield keeps it on, opens the port and passes data along; phones don't) ----------
    var on: Boolean
        get() = prefs.getBoolean("on", true)
        set(v) {
            prefs.edit { putBoolean("on", v) }
            if (!v) { anywhereOff(); cancelJoin() } // 0.48.0 (review): switched off: no code stays shown, no search goes on
            sync(true)
            runCatching { onSwitch() }
        }

    /** 0.46.0: called when the link is switched on or off (the one-tap question server follows it). */
    @Volatile var onSwitch: () -> Unit = {}
    var meetingPoint: Boolean
        get() = prefs.getBoolean("meeting_point", true)
        set(v) { prefs.edit { putBoolean("meeting_point", v) }; sync(true) }
    var relay: Boolean
        get() = prefs.getBoolean("relay", tv)
        set(v) { prefs.edit { putBoolean("relay", v) }; sync(true) }
    var openPort: Boolean
        get() = prefs.getBoolean("open_port", tv && home.available())
        set(v) { prefs.edit { putBoolean("open_port", v) }; sync(true) }
    var keepOn: Boolean
        get() = prefs.getBoolean("keep_on", tv)
        set(v) { prefs.edit { putBoolean("keep_on", v) }; sync(true) }

    /**
     * 0.89.0: reads a secret Android's Keystore may refuse for a moment (it happens right after a restart). Tried a few
     * times; null when it can't be read. [lost]: it can't be read any more at all (the Keystore works, but not for this
     * value: its key is gone), so a new one may take its place. Before, one refusal made a new device key, and the
     * linked devices no longer knew this one after the next key change.
     */
    private fun readSecret(name: String, lost: (Boolean) -> Unit = {}): ByteArray? {
        val s = prefs.getString(name, "").orEmpty()
        if (s.isEmpty()) { lost(true); return null }
        for (i in 0 until 4) {
            LinkCrypto.unhex(Secrets.decrypt(s))?.takeIf { it.size == 32 }?.let { return it }
            if (i < 3) Thread.sleep(150)
        }
        val works = runCatching { Secrets.decrypt(Secrets.encrypt("anibox")) == "anibox" }.getOrDefault(false)
        DebugLog.w("link", "The saved $name can't be read" + if (works) " any more (its Keystore key is gone)" else ": Android's Keystore doesn't answer")
        lost(works)
        return null
    }

    /** Whether a link key is saved here (readable right now or not). */
    fun hasKey(): Boolean = !prefs.getString("key", "").isNullOrEmpty()

    /** A saved link key Android's Keystore refuses right now ([syncNow] tries again). */
    private fun keyUnreadable(): Boolean = hasKey() && key() == null

    fun key(): ByteArray? = prefs.getString("key", "")?.takeIf { it.isNotEmpty() }?.let { Secrets.decrypt(it) }
        ?.let { LinkCrypto.unhex(it) }?.takeIf { it.size == 32 }

    private fun saveKey(g: ByteArray) = prefs.edit(commit = true) { putString("key", Secrets.encrypt(LinkCrypto.hex(g))) }

    /** This device's own device key for the link (0.42.0; private, encrypted with the Keystore: INFO carries its public half). */
    private fun identity(): ByteArray = synchronized(this) {
        var lost = false
        readSecret("identity") { lost = it }
            ?: if (!lost) throw java.io.IOException("Android's Keystore doesn't answer") // syncNow tries again
            else LinkCrypto.random(32).also { k -> prefs.edit(commit = true) { putString("identity", Secrets.encrypt(LinkCrypto.hex(k))) } }
    }

    /** Old link keys kept for devices that were off when a device was removed, and the removed ids (0.42.0; encrypted). */
    private fun catchup(): JSONObject = prefs.getString("catchup", "")?.takeIf { it.isNotEmpty() }
        ?.let { s -> runCatching { JSONObject(Secrets.decrypt(s)) }.getOrNull() } ?: JSONObject()

    private fun saveCatchup(c: JSONObject) = prefs.edit(commit = true) { putString("catchup", Secrets.encrypt(c.toString())) }

    /** The key, made now when this device has none (it is the first of a new group). */
    fun keyOrNew(): ByteArray = synchronized(this) {
        var lost = false
        key() ?: readSecret("key") { lost = it } ?: if (!lost) throw java.io.IOException("Android's Keystore doesn't answer") else LinkCrypto.random(32).also { saveKey(it); setJoined(newGroup = true); DebugLog.i("link", "A new link key was made for your devices") }
    }

    // -- Max linked devices (0.49.0, as routes_link.py 1.79) -------------------------------------------------------------
    /** When this device joined its link (Unix s): decides who sets the limit. [newGroup]: another link, its limit is learned anew. */
    private fun setJoined(newGroup: Boolean = false) = prefs.edit(commit = true) {
        putLong("joined", System.currentTimeMillis() / 1000)
        if (newGroup) remove("limit")
    }

    private fun joined(): Long = prefs.getLong("joined", 0L)

    private fun limit(): JSONObject? = prefs.getString("limit", "")?.takeIf { it.isNotEmpty() }?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun saveLimit(l: JSONObject) = prefs.edit(commit = true) { putString("limit", l.toString()) }

    /**
     * Whether this device's link already has as many devices as it may. [who]: the nearby id of the device that wants
     * in; one that's linked already isn't counted twice (it may be linking again). 0.53.0 / PC 1.83.0: [name] and [kind]
     * of that device: a linked device that isn't connected with the same name and kind is probably its old self (a
     * reinstall) and doesn't count ([io.github.patschgoo.anibox.net.LinkAsk.twinFull], shared cases `twin_full`).
     */
    fun full(who: String = "", name: String = "", kind: String = ""): Boolean {
        if (key() == null) return false
        val m = members()
        if (who.isNotEmpty() && m.has(LinkCrypto.hex(LinkCrypto.deviceId(who)))) return false
        val n = node
        val max = n?.limit?.n ?: LinkNode.Limit.of(limit()).n
        val list = n?.members()?.map { io.github.patschgoo.anibox.net.LinkAsk.Linked(it.name, it.kind, it.connected) }
            ?: m.keys().asSequence().map { k ->
                val e = m.optJSONObject(k) ?: JSONObject()
                io.github.patschgoo.anibox.net.LinkAsk.Linked(e.optString("name"), e.optString("kind"), false)
            }.toList()
        return io.github.patschgoo.anibox.net.LinkAsk.twinFull(max, list, name, kind)
    }

    /**
     * 0.53.0: offline linked devices that look like the old self of [name] of [kind] (same rule as [full]): with the
     * link full, the new device is let in once ([LinkNode.admit]) since its old self doesn't count.
     */
    private fun twinsOf(name: String, kind: String): List<String> {
        if (name.isBlank()) return emptyList()
        val list = node?.members()?.map { Triple(it.id, it.name to it.kind, it.connected) }
            ?: members().let { m -> m.keys().asSequence().map { k -> val e = m.optJSONObject(k) ?: JSONObject(); Triple(k, e.optString("name") to e.optString("kind"), false) }.toList() }
        return list.filter { !it.third && io.github.patschgoo.anibox.net.link.OldSelf.same(it.second.first, it.second.second, name, kind) }.map { it.first }
    }

    /** 0.53.0: old selves to flag in the device list after a link that was accepted by itself: old id -> the new name. */
    private val _flagged = MutableStateFlow<Map<String, String>>(emptyMap())
    val flagged: StateFlow<Map<String, String>> = _flagged.asStateFlow()

    /** 0.53.0: [name] of [kind] linked by itself (Always accept) while an old self of it is listed: show "Old …? Remove it". */
    fun flagTwins(name: String, kind: String) {
        val ids = twinsOf(name, kind)
        if (ids.isEmpty()) return
        _flagged.update { f -> f + ids.associateWith { name } }
        DebugLog.i("link", "A device linked by itself (Always accept) while ${ids.size} old entry/entries with its name are listed")
    }

    /** 0.53.0: removed or gone: no longer flagged. */
    private fun unflag(ids: Collection<String>) {
        if (ids.isNotEmpty()) _flagged.update { f -> f - ids.toSet() }
    }

    /** Linked with others and full: a new device can't link from here (the screens say so before asking anyone). */
    fun fullForJoin(who: String = ""): Boolean = members().length() > 0 && full(who)

    /** Max linked devices (0: no limit). Null when it was set, else the name of the device that decides (or "" when the link isn't running). */
    fun setMaxDevices(n: Int): String? {
        val nd = node ?: return ""
        return nd.setLimit(n).also { refreshState() }
    }

    private fun members(): JSONObject = try { JSONObject(membersFile.readText()) } catch (_: Exception) { JSONObject() }

    // -- 0.66.0 (user, 2026-12-06): shows of devices that left the link stay greyed out, with Hide / Show again ---------
    /** Every linked device's name ever seen here (lower case), so a device that left can be told from a NAS's name. */
    fun knownNames(): Set<String> = prefs.getStringSet("known_names", emptySet()).orEmpty() + memberNames()

    private fun rememberNames(m: JSONObject) {
        val names = m.keys().asSequence().mapNotNull { k -> m.optJSONObject(k)?.optString("name")?.trim()?.lowercase()?.ifEmpty { null } }.toSet()
        val known = knownNames()
        if (!known.containsAll(names)) prefs.edit { putStringSet("known_names", known + names) }
    }

    /** The names (lower case) of the devices linked right now (offline ones too). */
    fun memberNames(): Set<String> = members().let { m ->
        m.keys().asSequence().mapNotNull { k -> m.optJSONObject(k)?.optString("name")?.trim()?.lowercase()?.ifEmpty { null } }.toSet()
    }

    /** Devices that left whose shows are hidden here (lower-case names). */
    fun hiddenGone(): Set<String> = prefs.getStringSet("hidden_gone", emptySet()).orEmpty()

    fun setHiddenGone(name: String, hide: Boolean) {
        val n = name.trim().lowercase()
        prefs.edit { putStringSet("hidden_gone", if (hide) hiddenGone() + n else hiddenGone() - n) }
        onGoneChanged()
    }

    /** What the Link card lists: (name as shown, shows, hidden). Set by AniBoxApp when the library is shown. */
    val gone = kotlinx.coroutines.flow.MutableStateFlow<List<Triple<String, Int, Boolean>>>(emptyList())
    /** Shows the library again after Hide / Show again (AniBoxApp: SyncRepository.reshow). */
    @Volatile var onGoneChanged: () -> Unit = {}

    private fun saveMembers(m: JSONObject) {
        rememberNames(m)
        val before = memberNames()
        try {
            val tmp = java.io.File(membersFile.parentFile, membersFile.name + ".tmp")
            tmp.writeText(m.toString())
            tmp.renameTo(membersFile)
        } catch (e: Exception) {
            DebugLog.w("link", "The device list wasn't saved", e)
        }
        if (memberNames() != before) runCatching { onGoneChanged() } // 0.66.0: a device left or came back
    }

    /** 0.87.0 (V6 audit SEC-007): the app was opened, so a device missing for long is looked for often again. */
    fun appOpened() {
        node?.lookAgain()
    }

    /**
     * Linking gave this key ([nearbyId], [name], [kind], [address]: the device linked with). When it differs from this
     * device's key, the devices connected now get it too ([LinkNode.handOver]), so joining two groups keeps them together.
     */
    fun adopt(g: ByteArray, nearbyId: String = "", name: String = "", kind: String = "", address: String = "") {
        if (g.size != 32) return
        scope.launch {
            synchronized(this@LinkRepo) {
                val same = g.contentEquals(key())
                if (same && nearbyId.isEmpty()) {
                    // 0.48.0 (review): the same key and nothing new: no restart, just look for the other device often
                    node?.meetSoon() ?: run { burstNext = true }
                    return@launch
                }
                if (!same) {
                    node?.let { n -> runCatching { n.handOver(g) } }
                    // 0.43.0: another group: the old group's key keeper no longer counts here (the new one's, if any, does)
                    catchup().let { c -> if (c.has("keeper")) { c.remove("keeper"); saveCatchup(c) } }
                    saveKey(g)
                    setJoined(newGroup = true) // 0.49.0: joined another link now (its limit comes from its devices)
                    prefs.edit(commit = true) { putLong("adopted", System.currentTimeMillis() / 1000) } // 0.50.0: learns its key keeper
                    DebugLog.i("link", "This device now uses the link key of ${name.ifEmpty { "the other device" }}")
                }
                if (nearbyId.isNotEmpty()) {
                    val m = members()
                    val id = LinkCrypto.hex(LinkCrypto.deviceId(nearbyId))
                    val e = m.optJSONObject(id) ?: JSONObject()
                    // linked again by hand: its device key is learned anew, and a removal of it no longer counts here
                    e.remove("pk")
                    val c = catchup()
                    if (c.optJSONObject("banned")?.has(id) == true) { c.getJSONObject("banned").remove(id); saveCatchup(c) }
                    if (e.optString("name").isEmpty()) e.put("name", name.take(60))
                    if (e.optString("kind").isEmpty()) e.put("kind", kind)
                    val addrs = org.json.JSONArray()
                    if (QrCode.isIpv4(address)) addrs.put("$address:${LinkWire.PORT}")
                    e.optJSONArray("addrs")?.let { a -> for (i in 0 until a.length()) if (addrs.length() < 8) addrs.put(a.optString(i)) }
                    e.put("addrs", addrs)
                    m.put(id, e)
                    saveMembers(m)
                }
                burstNext = true // the new node looks often for a few minutes, not the one it replaces (0.48.0)
                syncNow(true)
            }
        }
    }

    /** Is the device with this nearby id in this device's link group? (0.44.0: "Linked" in the lists) */
    fun isMember(nearbyId: String): Boolean = key() != null && members().has(LinkCrypto.hex(LinkCrypto.deviceId(nearbyId)))

    /**
     * Whether this device may take [g] from a device it just linked with (0.48.0, security review #3): its own key, or
     * any key while it is linked with nobody. A device with linked devices never moves them over to another key.
     */
    fun canTake(g: ByteArray, merge: Boolean = false): Boolean {
        val mine = key()
        // 0.52.0: "Put the two links together": this device asked for exactly that, so it takes the other link's key
        // and moves its own devices over (adopt → LinkNode.handOver)
        return mine == null || g.contentEquals(mine) || members().length() == 0 || merge
    }

    /**
     * 0.52.0 (map I51): this device's link has a key keeper that is another device: two links are put together only
     * from there. Its name, or null.
     */
    fun otherKeeper(): String? {
        val k = node?.keeper() ?: refreshKeeperSaved() ?: return null
        return if (k.me) null else k.name
    }

    private fun refreshKeeperSaved(): LinkNode.KeeperInfo? =
        catchup().optJSONObject("keeper")?.optString("id")?.takeIf { it.length == 16 }?.let { id ->
            val me = LinkCrypto.hex(LinkCrypto.deviceId(settings.nearbyId))
            LinkNode.KeeperInfo(id, members().optJSONObject(id)?.optString("name")?.ifEmpty { null } ?: id, id == me)
        }

    /** How many devices this device is linked with (besides itself). */
    fun memberCount(): Int = members().length()

    /**
     * 0.52.0 (map I51): linked devices that are probably the old self of a device called [name] of [kind] (not
     * connected now, same name and kind); [except]: that device's own link id.
     */
    fun oldSelves(name: String, kind: String, except: String = ""): List<LinkNode.Member> {
        val list = node?.members() ?: run { refreshState(); _state.value.members }
        return list.filter { !it.connected && it.id != except && io.github.patschgoo.anibox.net.link.OldSelf.same(it.name, it.kind, name, kind) }
    }

    /**
     * 0.52.0: removes [oldId] once the device [newNearbyId] that replaced it is connected (it then gets the new key at
     * once), at the latest after [waitMs]. Runs in the background.
     */
    fun removeOldSelf(oldId: String, newNearbyId: String, waitMs: Long = 120_000) {
        val newHex = LinkCrypto.hex(LinkCrypto.deviceId(newNearbyId))
        scope.launch {
            val end = System.currentTimeMillis() + waitMs
            while (System.currentTimeMillis() < end && node?.members()?.any { it.id == newHex && it.connected } != true) delay(2_000)
            // 0.53.0 (as the PC, release2-wire-changes.md point 8): only once the new device really connected (it gets the
            // new key at once); otherwise nothing is removed and the list keeps offering "Old …? Remove it"
            if (node?.members()?.any { it.id == newHex && it.connected } != true) {
                DebugLog.i("link", "The device that linked again didn't connect within ${waitMs / 1000} s: its old self stays listed")
                return@launch
            }
            val r = remove(listOf(oldId))
            DebugLog.i("link", "The old self of a device that linked again was removed: ${if (r == null) "link not running" else "reached ${r.reached.size}, missed ${r.missed.size}"}")
        }
    }

    /** (this device's key, how many devices it's linked with) for a code check it makes, or null (no key, or off). */
    fun offer(): Pair<ByteArray, Int>? {
        if (!on) return null
        val g = key() ?: return null
        return g to members().length()
    }

    /**
     * The key to hand to a device whose code fitted here. [offer]/[count]: that device's own key and how many devices
     * it's linked with. 0.48.0 (security review #3): the count is only the other side's word, so a group is never moved
     * over to another key by it: a device linked with nobody joins the other group, and when both have linked devices
     * nothing is linked ([io.github.patschgoo.anibox.net.BothLinked]).
     */
    fun keyFor(offer: ByteArray?, count: Int, who: String = "", merge: Boolean = false, name: String = "", kind: String = ""): ByteArray? {
        if (!on) return null
        val mine = key()
        if (count > 0 && offer != null && offer.size == 32 && !offer.contentEquals(mine)) {
            if (mine != null && members().length() > 0) {
                if (!merge) throw io.github.patschgoo.anibox.net.BothLinked()
                // 0.52.0: put the two links together: this device hands over its own key; the asker's devices come along
                val max = node?.limit?.n ?: LinkNode.Limit.of(limit()).n
                if (io.github.patschgoo.anibox.net.LinkAsk.mergeFull(max, members().length(), count)) throw io.github.patschgoo.anibox.net.LinkFull()
                return mine.also { sync() }
            }
            adopt(offer)
            return offer
        }
        if (full(who, name, kind)) throw io.github.patschgoo.anibox.net.LinkFull() // 0.49.0: Max linked devices reached
        // 0.53.0: the link counts as full only with the old self of this device in it: the new one is let in (its old
        // self is offered for removal in the device list)
        if (who.isNotEmpty() && full(who) && twinsOf(name, kind).isNotEmpty()) node?.admit(LinkCrypto.hex(LinkCrypto.deviceId(who)))
        return runCatching { keyOrNew() }.getOrNull()?.also { sync() }
    }

    /** The QR code's link fields (lk = the key, li = this device's id), or null while the link is off. */
    fun qrFields(): Pair<String, String>? = if (!on || full()) null else runCatching { LinkCrypto.hex(keyOrNew()) to settings.nearbyId }.getOrNull() // 0.49.0: not while full

    /** A QR code's text: adopt its key when it carries one. */
    fun fromQr(text: String) {
        val o = try { JSONObject(text) } catch (_: Exception) { return }
        val g = LinkCrypto.unhex(o.optString("lk"))?.takeIf { it.size == 32 } ?: return
        if (!on) return
        adopt(g, o.optString("li"), o.optString("pc"), o.optString("lt").ifEmpty { "pc" }, o.optString("address"))
    }

    /** [qr] (this device's QR text) with the link fields added (lk, li, lt), or as it is while the link is off. */
    fun withQr(qr: String?): String? {
        if (qr == null) return null
        val (k, id) = qrFields() ?: return qr
        return try {
            JSONObject(qr).put("lk", k).put("li", id).put("lt", if (tv) "tv" else "phone").toString().also { sync() }
        } catch (_: Exception) { qr }
    }

    // -- running it ---------------------------------------------------------------------------------------------------
    /** The app is in use (an activity is visible): phones run the link only then (and 5 minutes after). */
    fun watch(application: Application) {
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) { synchronized(this@LinkRepo) { visible++; stopJob?.cancel() }; sync() }
            override fun onActivityStopped(a: Activity) {
                synchronized(this@LinkRepo) {
                    visible = (visible - 1).coerceAtLeast(0)
                    if (visible == 0 && !keepOn) {
                        stopJob?.cancel()
                        stopJob = scope.launch {
                            delay(5 * 60_000L)
                            while (runCatching { busy() }.getOrDefault(false)) delay(60_000L) // a download still uses it
                            synchronized(this@LinkRepo) { stopJob = null }
                            sync()
                        }
                    }
                }
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    private fun wanted(): Boolean = on && key() != null && (keepOn || visible > 0 || stopJob?.isActive == true)

    /** Starts or stops the link to match the settings (off the main thread: starting binds sockets). */
    fun sync(restart: Boolean = false) {
        scope.launch { syncNow(restart) }
    }

    @Synchronized
    private fun syncNow(restart: Boolean) {
        // 0.89.0: right after a restart the Keystore may refuse the key once; without another try the link stayed off
        // until someone opened AniBox (on the Shield: maybe for weeks)
        // (a link that runs already goes on). After ten tries the key counts as gone, as before.
        if (on && retries < 10 && keyUnreadable()) {
            LinkService.update(app, keepOn || remoteBusy()) // keeps Android from ending AniBox before the next try
            retryLater(restart)
            return
        }
        val want = wanted()
        var n = node
        if (n != null && (restart || !want)) {
            n.stop()
            if (!want) closeRouterPort(n.port) // switched off: the router's port is taken back (0.41.0)
            node = null
            n = null
            background?.cancel()
        }
        if (want && n == null && joined() == 0L) setJoined() // linked before 0.49.0: counted from now on
        if (want && n == null) {
            val g = key() ?: return
            try {
                n = LinkNode(
                    g, settings.nearbyId, home.displayName(), if (tv) "tv" else "phone", BuildConfig.VERSION_NAME,
                    targets = ::target, offersFn = ::offers, onMembers = ::saveMembers, onKey = { nk -> saveKey(nk); runCatching { share.renewKey() } }, // 0.66.0 (R3): removed device's share key goes too
                    members = members(), meetingPoint = meetingPoint, relay = relay,
                    identity = identity(), catchup = catchup(), onCatchup = ::saveCatchup,
                    joined = joined(), limit = limit(), onLimit = ::saveLimit,
                    newcomerUntil = prefs.getLong("adopted", 0L).let { if (it > 0) it + 600 else 0L },
                    onKeeperAsk = { scope.launch { refreshState() } },
                    aboutFn = ::aboutBody,
                    preamble = { t -> if (t == LinkSync.TARGET) LinkSync.preamble(syncToken) else null },
                    seenSince = seenSince,
                )
                if (burstNext) { burstNext = false; n.meetSoon() }
                n.start()
                node = n
                _state.value = _state.value.copy(error = "")
                retries = 0
                background = scope.launch { backgroundLoop(n) }
            } catch (e: Exception) {
                DebugLog.w("link", "AniBox Link couldn't start", e)
                _state.value = _state.value.copy(error = e.message ?: e.toString())
                retryLater(false)
            }
        }
        // 0.41.0: on every device with "Keep the link on" (phones too: without the service Android stops the app
        // soon after it's closed, and the switch did nothing there)
        // 0.48.0 (review): also while a Link from anywhere code shows or a code is looked for, so a phone put away
        // meanwhile keeps answering
        LinkService.update(app, (want && keepOn) || remoteBusy())
        refreshState()
    }

    private var retries = 0
    private var retryJob: Job? = null

    /** 0.89.0: the link should run here but couldn't start: tried again after 15 s, 30 s, 1 minute … at most 15 minutes. */
    private fun retryLater(restart: Boolean) {
        if (retryJob?.isActive == true) return
        val wait = minOf(15_000L shl minOf(retries, 6), 900_000L)
        retries++
        DebugLog.i("link", "AniBox Link is tried again in ${wait / 1000} s")
        retryJob = scope.launch {
            delay(wait)
            retryJob = null
            syncNow(restart)
        }
    }

    /** Takes the router's port back when this device had it opened (in the background). */
    private fun closeRouterPort(port: Int) {
        if (router?.state !in listOf("open", "double") || port <= 0) return // 0.48.0: "double" added a mapping too
        router = null
        scope.launch { runCatching { Upnp.closePort(port) } }
    }

    /** Is [port] a local port of the link that still works (one [smbVia] or [hostVia] gave out)? */
    fun forwardAlive(port: Int): Boolean = node?.forwardAlive(port) == true

    @Volatile private var routerSaid = ""
    @Volatile private var routerSaidAt = 0L

    private suspend fun backgroundLoop(n: LinkNode) {
        while (scope.isActive && n.running) {
            try {
                val own = home.ownAddress()
                smbSelf = if (home.available() && QrCode.isIpv4(own) && ShareAccess.answers(own, 1500)) own else ""
                if (openPort && QrCode.isIpv4(own)) {
                    val r = Upnp.openPort(n.port, own)
                    router = r
                    n.mapped = if (r.open && r.outside.isNotEmpty()) InetSocketAddress(r.outside, n.port) else null
                    // 0.67.1: the same refusal every 5 minutes filled the Shield's log; logged when it changes, else hourly
                    val now = System.currentTimeMillis()
                    if (!r.open && (r.state != routerSaid || now - routerSaidAt > 3_600_000L)) {
                        DebugLog.i("link", "Router port: ${r.state} (${r.error})")
                        routerSaid = r.state
                        routerSaidAt = now
                    } else if (r.open) routerSaid = ""
                } else {
                    if (router?.state in listOf("open", "double")) Upnp.closePort(n.port) // turned off: the port is taken back at once
                    router = null
                    n.mapped = null
                }
            } catch (e: Exception) {
                DebugLog.w("link", "Link background check: ${e.message}")
            }
            for (i in 0 until 30) {
                if (!n.running) return
                refreshState()
                delay(10_000)
            }
        }
    }

    fun refreshState() {
        val n = node
        val m = n?.meeting ?: JSONObject()
        // the key keeper: from the running link, else as saved
        val kp = if (n != null) n.keeper() else catchup().optJSONObject("keeper")?.optString("id")?.takeIf { it.length == 16 }?.let { id ->
            val me = LinkCrypto.hex(LinkCrypto.deviceId(settings.nearbyId))
            LinkNode.KeeperInfo(id, members().optJSONObject(id)?.optString("name")?.ifEmpty { null } ?: id, id == me)
        }
        _state.value = LinkState(
            linked = key() != null, on = on, running = n?.running == true, meetingPoint = meetingPoint, relay = relay,
            openPort = openPort, keepOn = keepOn, port = n?.port ?: 0, public = n?.public?.let { LinkWire.addrText(it) }.orEmpty(),
            router = router, meetingOk = LinkDoctor.meetingFresh(m.optDouble("ok", 0.0), System.currentTimeMillis() / 1000.0),
            meetingError = m.optString("error"), meetingLast = (m.optDouble("last", 0.0) * 1000).toLong(),
            members = n?.members() ?: members().let { o -> o.keys().asSequence().map { k ->
                val e = o.optJSONObject(k) ?: JSONObject()
                LinkNode.Member(k, e.optString("name").ifEmpty { k }, e.optString("kind"), "offline", false, "", emptyList(),
                    LinkAbout.fromJson(e.optJSONObject("about")), maxOf(0L, e.optLong("ls", 0L)))
            }.toList() },
            error = _state.value.error,
            keeperName = kp?.name.orEmpty(), keeperMe = kp?.me == true,
        ).let { st ->
            val li = n?.limitInfo()
            if (li != null) st.copy(maxDevices = li.max, deviceCount = li.count, full = li.full, canSetMax = li.canSet,
                maxDecider = li.deciderName, maxDeciderKeeper = li.deciderKeeper,
                keeperAsks = n?.keeperAsksNow().orEmpty(), myKeeperAsk = n?.myKeeperAsk(), keeperDecider = if (li.deciderKeeper) "" else li.deciderName)
            else {
                val mx = LinkNode.Limit.of(limit()).n
                val count = 1 + st.members.size
                st.copy(maxDevices = mx, deviceCount = count, full = mx > 0 && count >= mx)
            }
        }.let { st ->
            // 0.54.0: not seen for 30 days (the notice leaves out the ones hidden), and Stop using the key keeper
            val nowS = System.currentTimeMillis() / 1000
            val hidden = prefs.getStringSet("stale_hidden", emptySet()).orEmpty()
            st.copy(
                stale = st.members.filter { it.id !in hidden && io.github.patschgoo.anibox.net.link.LinkStale.stale(nowS, it.lastSeen, seenSince, it.connected) },
                seenSince = seenSince,
                dropWhy = n?.dropCan()?.first ?: "not_running",
                dropOut = n?.dropOutNow(), dropResult = n?.dropResultNow().orEmpty(), dropAsks = n?.dropAsksNow().orEmpty(),
            )
        }
    }

    /** 0.54.0: whether a linked device is offered for removal ("Not seen since <date>. Remove it?"). */
    fun isStale(m: LinkNode.Member): Boolean =
        io.github.patschgoo.anibox.net.link.LinkStale.stale(System.currentTimeMillis() / 1000, m.lastSeen, seenSince, m.connected)

    /** 0.54.0: hides the "not seen for 30 days" notice for this device (it stays in the list, with its Remove offer). */
    fun hideStale(id: String) {
        val now = prefs.getStringSet("stale_hidden", emptySet()).orEmpty()
        prefs.edit { putStringSet("stale_hidden", now + id) }
        refreshState()
    }

    // -- 0.54.0: Stop using a key keeper that is gone for good (net/link/KeeperDrop.kt) ----------------------------------
    /** Starts asking the other devices; "" when started, else why not (see [LinkNode.dropCan]; "not_running"). */
    fun startDrop(): String = (node?.startDrop() ?: "not_running").also { refreshState() }

    /** Finish now: with at least one yes. Blocking (up to 4 s). */
    fun finishDrop(): Boolean = (node?.finishDrop() == true).also { refreshState() }

    fun cancelDrop() { node?.cancelDrop(); refreshState() }

    /** Accept or Decline another device's ask to stop using the key keeper. */
    fun answerDrop(id: String, yes: Boolean): Boolean = (node?.answerDrop(id, yes) == true).also { refreshState() }

    /**
     * "This device keeps the keys" (0.43.0). Blocking (up to ~13 s: another keeper is asked to hand over); null while the
     * link isn't running here.
     */
    fun setKeeper(on: Boolean): LinkNode.KeeperResult? {
        val n = node ?: return null
        return n.setKeeper(on).also { refreshState() }
    }

    /** 0.50.0: Accept or Decline another device's ask to become the key keeper; false when it isn't waiting any more. */
    fun answerKeeperAsk(id: String, yes: Boolean): Boolean = (node?.answerKeeperAsk(id, yes) == true).also { refreshState() }

    private fun offers(): List<String> {
        val out = ArrayList<String>()
        if (share.state.value.running) out += "host:" + share.id
        if (smbSelf.isNotEmpty()) out += "smb:$smbSelf"
        if (runCatching { syncServer() }.getOrNull() != null) out += LinkSync.TARGET // 0.52.0
        return out
    }

    // -- 0.52.0 (map I50, I52): ABOUT and the own Sync folder over the link --------------------------------------------
    /** This device's libraries (name, shows) and its Sync folder's place, for ABOUT (set by AppGraph). */
    @Volatile var aboutNow: () -> Pair<List<Pair<String, Int>>, String> = { Pair(emptyList(), "") }

    /** The libraries or the Sync folder changed: linked devices are told (at most once a minute). */
    fun aboutChanged() { node?.aboutChanged() }

    private fun aboutBody(): ByteArray? {
        val (libs, place) = aboutNow()
        return LinkAbout.encode(libs, place, System.currentTimeMillis() / 1000)
    }

    /** Known only to this run's link node and the `sync` server: the first line of every `sync` connection. */
    val syncToken: String = LinkCrypto.hex(LinkCrypto.random(16))

    /** Where the `sync` server listens (127.0.0.1), or null: no own Sync folder to offer (set by AppGraph). */
    @Volatile var syncServer: () -> InetSocketAddress? = { null }

    /** Connected linked devices that offer their Sync folder: (hex id, name). */
    fun syncPeers(): List<Pair<String, String>> = node?.offering(LinkSync.TARGET)?.map { it.hexId to it.label() }.orEmpty()

    /** A local port that leads to that device's `sync` server, or null. */
    fun syncPort(peerHex: String): Int? = node?.forward(peerHex, LinkSync.TARGET)

    private fun target(name: String): InetSocketAddress? = when {
        name == LinkSync.TARGET -> runCatching { syncServer() }.getOrNull()
        name == "host:" + share.id && share.state.value.running ->
            InetSocketAddress(io.github.patschgoo.anibox.net.Loopback.V4, io.github.patschgoo.anibox.net.HostShareServer.PORT)
        name.startsWith("smb:") && smbSelf.isNotEmpty() && name.substring(4) == smbSelf -> InetSocketAddress(smbSelf, 445)
        else -> null
    }

    /** A local port that leads to the shares of [host] (its home addresses [hints]) through a linked device, or null. */
    fun smbVia(host: String, hints: List<String>): Int? {
        val n = node ?: return null
        val addrs = (listOf(host) + hints).map { it.trim() }.filter { QrCode.isIpv4(it) }.distinct()
        for (a in addrs) {
            val p = n.offering("smb:$a").firstOrNull() ?: n.knownOffering("smb:$a").firstOrNull() ?: continue
            n.want(p.hexId)
            DebugLog.i("link", "The shares of $host are reached through ${p.label()} (AniBox Link)")
            return n.forward(p.hexId, "smb:$a")
        }
        return null
    }

    /** A local port that leads to [h]'s Share my files server through AniBox Link, or null. */
    fun hostVia(h: HostInfo): Int? {
        val n = node ?: return null
        val p = n.offering("host:" + h.id).firstOrNull() ?: n.knownOffering("host:" + h.id).firstOrNull() ?: return null
        n.want(p.hexId)
        return n.forward(p.hexId, "host:" + h.id)
    }

    /** Removes devices; returns the names reached, missed and (of the missed) the ones that catch up later. Blocking (up to 4 s). */
    fun remove(ids: List<String>): LinkNode.Removed? {
        val n = node ?: return null
        return n.remove(ids).also { r ->
            unflag(ids)
            // 0.60.0 (review A6): a removed device isn't linked again by itself (Plex account, Always accept)
            if (r.error.isEmpty()) runCatching { onRemoved(ids) }
            refreshState()
        }
    }

    /** 0.66.0 (risk check R4): a much smaller library.json a linked device sent, held back until answered (OwnSync). */
    val held = kotlinx.coroutines.flow.MutableStateFlow<io.github.patschgoo.anibox.sync.LinkSync.Held?>(null)
    /** 0.66.0: Take it (true) / Keep mine (false); wired to OwnSync.answerHeld. */
    @Volatile var answerHeld: suspend (Boolean) -> Boolean = { false }

    /** 0.60.0 (review A6): devices removed here ([remove]) or left behind ([leave]); wired to PlexLinkRepo.block. */
    @Volatile var onRemoved: (List<String>) -> Unit = {}
    /** 0.60.0 (review A6): whether the device (hex id) was linked through the Plex account (Remove then names Plex's list). */
    @Volatile var linkedByPlex: (String) -> Boolean = { false }

    /** The hex ids of the linked devices (saved list). */
    fun memberIds(): List<String> = members().keys().asSequence().toList()

    /**
     * 0.53.0 / PC 1.83.0: Leave the link. [tell]: the linked devices are told first ([LinkNode.leave]: the usual removal
     * naming this device), then this device forgets the key and the list ([forget]). Blocking (up to ~17 s). Returns
     * what happened (null: nobody was asked to be told); error "keeper_me": nothing was done, this device keeps the keys
     * (hand the role over first, or call again with [tell] false); "not_running": the link isn't running, nobody told.
     */
    fun leave(tell: Boolean): LinkNode.Removed? {
        var r: LinkNode.Removed? = null
        if (tell && key() != null && memberCount() > 0) {
            r = node?.leave() ?: LinkNode.Removed(emptyList(), emptyList(), emptyList(), "not_running")
            if (r.error == "keeper_me") return r
            DebugLog.i("link", "Leaving the link: told ${r.reached.size}, missed ${r.missed.size}" +
                (if (r.viaKeeper) " (through the key keeper)" else "") + (if (r.error.isNotEmpty()) " (${r.error})" else ""))
        }
        // 0.60.0 (review A6): the devices left behind don't link this one again by themselves
        runCatching { onRemoved(memberIds()) }
        forget()
        _flagged.value = emptyMap()
        // 0.72.0 (gap review G12): the devices left behind knew this device's Share my files key: a new one, so they
        // can't list or play its files any more (also the ones that were off and never heard of the Leave)
        runCatching { share.renewKey() }
        return r
    }

    /** 0.53.0: whether this device keeps the keys (Leave and Reset warn first). */
    fun keeperIsMe(): Boolean = (node?.keeper() ?: refreshKeeperSaved())?.me == true

    /** Leaves the link on this device (the key and the device list are deleted here only). */
    @Synchronized
    fun forget() {
        anywhereOff()
        cancelJoin() // 0.48.0 (review): a search still running can't link this device again after Leave
        node?.let { it.stop(); closeRouterPort(it.port) }
        node = null
        background?.cancel()
        prefs.edit(commit = true) { remove("key"); remove("catchup"); remove("joined"); remove("limit") }
        membersFile.delete()
        sync()
    }

    // -- link from anywhere with a code (0.47.0, map I46) ----------------------------------------------------------------
    private val _remote = MutableStateFlow(RemoteState())
    val remote: StateFlow<RemoteState> = _remote.asStateFlow()
    @Volatile private var host: LinkRemote.Host? = null

    @Volatile private var hostGen = 0
    @Volatile private var joinStop: java.util.concurrent.atomic.AtomicBoolean? = null
    @Volatile private var burstNext = false

    private fun remoteBusy(): Boolean = host?.state.let { it == "waiting" || it == "giving" } || _remote.value.join == "looking"

    /** The code and the time left now (the screen asks every second while a code is shown). */
    fun refreshRemote() {
        val h = host
        _remote.update { r ->
            r.copy(
                code = if (h != null && (h.state == "waiting" || h.state == "giving" || (h.state == "linked" && System.currentTimeMillis() - h.linkedAt < 120_000)))
                    LinkRemote.spaced(h.code) else "",
                left = h?.left() ?: 0, state = h?.state?.let { if (it == "giving") "waiting" else it }.orEmpty(), linked = h?.linked.orEmpty(),
            )
        }
    }

    /**
     * "Link from anywhere": shows a code for 10 minutes (until a device linked, or [anywhereOff]). False while the link
     * is off or the meeting point is (0.48.0: the devices find each other only there).
     */
    fun anywhereOn(): Boolean {
        if (!on) return false
        if (!meetingPoint) { _remote.update { it.copy(join = LinkRemote.NO_MEETING) }; return false }
        anywhereOff()
        val gen = synchronized(this) { ++hostGen }
        scope.launch {
            val h = try {
                LinkRemote.Host(home.displayName(), if (tv) "tv" else "phone", BuildConfig.VERSION_NAME,
                    linkKey = { o, n, w -> keyFor(o, n, w) }, onDone = { refreshRemote(); sync() })
            } catch (e: Exception) {
                DebugLog.w("link", "Link from anywhere couldn't start", e)
                null
            }
            synchronized(this@LinkRepo) {
                // 0.48.0 (review): a second press or Stop meanwhile: this one is closed, never left running unseen
                if (gen != hostGen) { h?.close(); return@launch }
                host = h
            }
            refreshRemote()
            sync()
            while (h != null && host === h && (h.state == "waiting" || h.state == "giving")) delay(5_000)
            sync() // the window ended by itself: the background service may stop
        }
        return true
    }

    fun anywhereOff() {
        val h = synchronized(this) { hostGen++; host.also { host = null } }
        h?.close()
        refreshRemote()
        sync()
    }

    private fun cancelJoin() {
        joinStop?.set(true)
    }

    /** Stops looking for the device that shows a typed code. */
    fun joinCancel() = cancelJoin()

    /** Types another device's Link from anywhere code: looked for in the background (up to ~2 minutes). */
    fun join(typed: String): Boolean {
        if (LinkRemote.normalize(typed).isEmpty()) { _remote.update { it.copy(join = LinkRemote.CODE) }; return false }
        if (!on) return false
        if (!meetingPoint) { _remote.update { it.copy(join = LinkRemote.NO_MEETING) }; return false }
        if (fullForJoin()) { _remote.update { it.copy(join = LinkRemote.FULL_HERE) }; return false } // 0.49.0
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        synchronized(this) {
            if (_remote.value.join == "looking") return false
            joinStop = stop
            _remote.update { it.copy(join = "looking", joinName = "") }
        }
        sync()
        scope.launch {
            var r = try {
                LinkRemote.join(typed, home.displayName(), if (tv) "tv" else "phone", BuildConfig.VERSION_NAME, cancelled = { stop.get() })
            } catch (e: Exception) {
                DebugLog.w("link", "Link from anywhere", e)
                LinkRemote.JoinResult(LinkRemote.UNREACHABLE)
            }
            if (r.result == LinkRemote.OK && r.key != null && !canTake(r.key!!)) r = LinkRemote.JoinResult(LinkRemote.BOTH, null, r.name)
            if (stop.get() || !on) r = LinkRemote.JoinResult(LinkRemote.CANCELLED, null, r.name)
            else if (r.result == LinkRemote.OK && r.key != null) adopt(r.key!!, name = r.name)
            _remote.update { it.copy(join = r.result, joinName = r.name) }
            sync()
        }
        return true
    }

    /** "Start a link here": the first device of a new group. */
    fun startHere() {
        runCatching { keyOrNew() }
        sync(true)
    }
}
