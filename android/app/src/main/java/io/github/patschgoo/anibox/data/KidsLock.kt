package io.github.patschgoo.anibox.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.sync.Decision
import io.github.patschgoo.anibox.sync.KidsRules
import io.github.patschgoo.anibox.sync.Pin
import io.github.patschgoo.anibox.sync.ProfileInfo
import io.github.patschgoo.anibox.sync.ProgressStore
import io.github.patschgoo.anibox.ui.Txt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.time.LocalDateTime

/**
 * 0.86.0, the kids lock (the user's picks of 12 Dec 2026, the same rules as the PC 1.112):
 * - leaving a kids profile needs the PIN of any grown-up (1 A), asked again on every switch (2 A);
 * - five wrong PINs in ten minutes: a minute's wait, kept over a restart (3 A);
 * - back to the kids profile after 30 minutes nobody used AniBox, when the screen goes off and when AniBox starts (5 A);
 * - bedtime and a daily limit per kids profile, counted on every device, 30 more minutes with a grown-up's PIN (9 A);
 * - History lines for a grown-up's PIN and for wrong PINs, and a note for the next grown-up (10 A);
 * - a grown-up changes their own PIN here, with a warning for an easy one (11 B, 12 A).
 * What other devices need goes out as decisions (watch, pinlog, pin) with the next sync.
 */
class KidsLock(
    context: Context,
    private val sync: SyncRepository,
    private val settings: AppSettings,
    private val history: HistoryLog,
    /** This device's name as its decisions carry it (HomeBase.deviceName). */
    private val device: () -> String,
) {
    private val prefs: SharedPreferences = context.getSharedPreferences("kids", Context.MODE_PRIVATE)
    private val lock = Any()

    private val now: () -> Double = { System.currentTimeMillis() / 1000.0 }

    // -- who is watching -------------------------------------------------------------------------------------------

    private fun current(): ProfileInfo? = sync.profiles.firstOrNull { ProgressStore.sameProfile(it.id, settings.profile) }

    val anyKids: Boolean get() = sync.profiles.any { it.kids }

    fun activeKids(): Boolean = current()?.kids == true

    /** "", "own" or "grownup": what picking [id] asks for. */
    fun pinKind(id: String): String {
        val target = sync.profiles.firstOrNull { it.id == id } ?: return ""
        return KidsRules.pinKind(target, current(), sync.grownupPins())
    }

    sealed class Check {
        data object Ok : Check()
        data object Wrong : Check()
        data class Wait(val seconds: Int) : Check()
    }

    private fun fails(): KidsRules.Fails = synchronized(lock) {
        val o = try { JSONObject(prefs.getString("fails", "") ?: "") } catch (_: Exception) { JSONObject() }
        val a = o.optJSONArray("times")
        KidsRules.Fails((0 until (a?.length() ?: 0)).map { a!!.optDouble(it) }.filter { !it.isNaN() }, o.optDouble("waitUntil", 0.0))
    }

    private fun keep(f: KidsRules.Fails) = synchronized(lock) {
        prefs.edit { putString("fails", JSONObject().put("times", org.json.JSONArray(f.times)).put("waitUntil", f.waitUntil).toString()) }
    }

    fun waitLeft(): Int = KidsRules.waitLeft(fails(), now())

    /** Checks [pin] for picking [id] (slow: PBKDF2, call it off the main thread) and switches when it's right. */
    fun unlock(id: String, pin: String): Check {
        val left = waitLeft()
        if (left > 0) return Check.Wait(left)
        val kind = pinKind(id)
        val target = sync.profiles.firstOrNull { it.id == id } ?: return Check.Wrong
        val ok = when (kind) {
            "grownup" -> sync.grownupPins().any { Pin.check(it, pin) }
            "own" -> Pin.check(target.pin, pin)
            else -> true
        }
        if (!ok) {
            val f = KidsRules.wrong(fails(), now())
            keep(f)
            if (f.waitUntil > now()) {
                note(Decision.PINLOG, "wrong", target.id, KidsRules.MAX_FAILS.toString(),
                    Txt.sOr(R.string.klock_hist_wrong, "%1\$d wrong PINs", KidsRules.MAX_FAILS))
                return Check.Wait(KidsRules.waitLeft(f, now()))
            }
            return Check.Wrong
        }
        keep(KidsRules.Fails())
        val from = current()
        if (kind == "grownup") note(Decision.PINLOG, "ok", target.id, "", Txt.sOr(R.string.klock_hist_ok, "Grown-up PIN used"),
            Txt.sOr(R.string.klock_hist_ok_detail, "%1\$s → %2\$s", from?.name ?: "", target.name))
        go(id)
        return Check.Ok
    }

    /** Switches without a PIN (no PIN needed, or to a kids profile). */
    fun go(id: String) {
        sync.switchProfile(id)
        sync.profiles.firstOrNull { it.id == id }?.takeIf { it.kids }?.let { prefs.edit { putString("last_kids", it.id) } }
        touched()
    }

    // -- back to the kids profile by itself (5 A) ----------------------------------------------------------------------

    @Volatile private var lastTouch = now()

    /** Someone used AniBox (a tap, a key, playing). */
    fun touched() { lastTouch = now() }

    /** The profile to go back to, when a grown-up is watching on a device that has a kids profile. */
    private fun backTarget(): ProfileInfo? {
        val cur = current()
        if (cur == null || cur.kids || !anyKids) return null
        return startAs() ?: KidsRules.backTo(sync.profiles, prefs.getString("last_kids", "") ?: "")
    }

    /** Back to the kids profile: [why] goes to the debug log. Returns the kids profile's name, or null. */
    fun backToKids(why: String): String? {
        val kid = backTarget() ?: return null
        DebugLog.i("kids", "Back to ${kid.name}: $why")
        go(kid.id)
        return kid.name
    }

    /** 30 minutes nobody used AniBox (checked when the app comes back and every minute while it's open). */
    fun idleCheck(): String? = if (now() - lastTouch >= KidsRules.IDLE_S) backToKids("30 minutes without use") else null

    // -- bedtime and the daily limit (9 A) ------------------------------------------------------------------------------

    private fun today(): String = KidsRules.watchDay(LocalDateTime.now())

    private fun ownSeconds(profile: String, day: String): Double = synchronized(lock) {
        val o = try { JSONObject(prefs.getString("watch", "") ?: "") } catch (_: Exception) { JSONObject() }
        o.optJSONObject(profile)?.optDouble(day, 0.0)?.takeIf { !it.isNaN() } ?: 0.0
    }

    @Volatile private var unsent = 0.0

    /** [seconds] more played by the profile watching now (the player calls it while it plays). */
    fun played(seconds: Double) {
        val p = current() ?: return
        if (!p.kids) return
        val day = today()
        val total = synchronized(lock) {
            val o = try { JSONObject(prefs.getString("watch", "") ?: "") } catch (_: Exception) { JSONObject() }
            val mine = o.optJSONObject(p.id) ?: JSONObject()
            val t = (mine.optDouble(day, 0.0).takeIf { !it.isNaN() } ?: 0.0) + seconds
            // only today and yesterday are kept
            val keepDays = setOf(day, LocalDateTime.now().minusDays(1).toLocalDate().toString())
            val fresh = JSONObject().also { n -> mine.keys().forEach { k -> if (k in keepDays) n.put(k, mine.opt(k)) } }.put(day, t)
            o.put(p.id, fresh)
            prefs.edit { putString("watch", o.toString()) }
            t
        }
        unsent += seconds
        if (unsent >= 300) send(p.id, day, total)
    }

    /** The day so far goes out (every 5 minutes of watching and when the player closes). */
    fun flushWatch() {
        val p = current() ?: return
        if (!p.kids || unsent <= 0) return
        val day = today()
        send(p.id, day, ownSeconds(p.id, day))
    }

    private fun send(profile: String, day: String, total: Double) {
        unsent = 0.0
        sync.record(Decision(now(), device(), Decision.WATCH, value = "%.0f".format(java.util.Locale.ROOT, total), name = day, profile = profile))
    }

    /** Today's watching of [p] on every device (seconds). */
    fun watchedToday(p: ProfileInfo): Double {
        val day = today()
        return KidsRules.watchedToday(p.id, day, ownSeconds(p.id, day), device(), sync.everyDecision(),
            if (p.pcDay == day) p.pcSeconds else 0.0)
    }

    /** "bedtime", "limit" or null for the profile watching now. */
    fun blockedNow(): String? {
        val p = current() ?: return null
        if (!p.kids || (p.bedtime.isEmpty() && p.dailyMinutes <= 0)) return null
        val g = grantFor(p.id)
        return KidsRules.blocked(p.bedtime, p.dailyMinutes, watchedToday(p), g, LocalDateTime.now())
    }

    private fun grantFor(profile: String): Double {
        val o = try { JSONObject(prefs.getString("grant", "") ?: "") } catch (_: Exception) { return 0.0 }
        return if (o.optString("profile") == profile && o.optString("day") == today()) o.optDouble("until", 0.0) else 0.0
    }

    /** A grown-up's PIN on the "Time's up" screen: 30 more minutes today. */
    fun grant(pin: String): Check {
        val left = waitLeft()
        if (left > 0) return Check.Wait(left)
        val p = current() ?: return Check.Wrong
        if (!sync.grownupPins().any { Pin.check(it, pin) }) {
            val f = KidsRules.wrong(fails(), now())
            keep(f)
            return if (f.waitUntil > now()) Check.Wait(KidsRules.waitLeft(f, now())) else Check.Wrong
        }
        keep(KidsRules.Fails())
        prefs.edit { putString("grant", JSONObject().put("profile", p.id).put("day", today()).put("until", KidsRules.grant(watchedToday(p))).toString()) }
        note(Decision.PINLOG, "ok", p.id, "", Txt.sOr(R.string.klock_hist_more, "30 more minutes for %1\$s", p.name))
        return Check.Ok
    }

    // -- PIN notes (10 A) -------------------------------------------------------------------------------------------------

    private fun note(kind: String, value: String, profile: String, count: String, title: String, detail: String = "") {
        history.add(HistoryEntry(HistoryLog.newId(), now(), title, detail.ifEmpty { device() }, profile = settings.profile))
        sync.record(Decision(now(), device(), kind, value = value, name = count, profile = profile))
    }

    /** Wrong PINs on any device since the last grown-up saw the note: (device, when, how many), newest first. */
    fun alerts(): List<Triple<String, Double, Int>> {
        val seen = prefs.getString("alerts_seen", "0")?.toDoubleOrNull() ?: 0.0
        return sync.everyDecision().filter { it.kind == Decision.PINLOG && it.value == "wrong" && it.t > seen }
            .sortedByDescending { it.t }.map { Triple(it.device, it.t, it.name.toIntOrNull() ?: KidsRules.MAX_FAILS) }
    }

    fun alertsSeen() { prefs.edit { putString("alerts_seen", now().toString()) } }

    // -- a grown-up's own PIN (12 A) ----------------------------------------------------------------------------------

    /** The PIN of the grown-up watching now (the first step of changing it), with the same wait after 5 wrong. */
    fun checkOwn(pin: String): Check {
        val left = waitLeft()
        if (left > 0) return Check.Wait(left)
        val p = current() ?: return Check.Wrong
        if (p.kids || (p.hasPin && !Pin.check(p.pin, pin))) {
            val f = KidsRules.wrong(fails(), now())
            keep(f)
            return if (f.waitUntil > now()) Check.Wait(KidsRules.waitLeft(f, now())) else Check.Wrong
        }
        keep(KidsRules.Fails())
        return Check.Ok
    }

    /** Changes the PIN of the grown-up watching now: [old] must fit (when it has one). Slow, off the main thread. */
    fun changePin(old: String, new: String): Check {
        val left = waitLeft()
        if (left > 0) return Check.Wait(left)
        val p = current() ?: return Check.Wrong
        if (p.kids) return Check.Wrong
        if (p.hasPin && !Pin.check(p.pin, old)) {
            val f = KidsRules.wrong(fails(), now())
            keep(f)
            return if (f.waitUntil > now()) Check.Wait(KidsRules.waitLeft(f, now())) else Check.Wrong
        }
        keep(KidsRules.Fails())
        sync.record(Decision(now(), device(), Decision.PIN, profile = p.id, who = p.id,
            pin = Pin.hash(new, Pin.PC_ROUNDS), copy = Pin.hash(new, Pin.COPY_ROUNDS)))
        history.add(HistoryEntry(HistoryLog.newId(), now(), Txt.sOr(R.string.klock_hist_pin, "PIN changed"), p.name, profile = p.id))
        return Check.Ok
    }

    // -- ask a grown-up for a show (round 2, pick 2 A) -----------------------------------------------------------------

    /** The grown-up whose PIN [pin] is ("" when the PC didn't say whose), or null when it's nobody's. Slow. */
    private fun grownupFor(pin: String): String? = sync.grownupPinOwners().firstOrNull { Pin.check(it.first, pin) }?.second

    /** A grown-up's PIN in the Ask a grown-up window: [always] = for good (goes to every device), else once here. */
    fun allowShow(showId: String, title: String, pin: String, always: Boolean): Check {
        val left = waitLeft()
        if (left > 0) return Check.Wait(left)
        val p = current() ?: return Check.Wrong
        val who = grownupFor(pin)
        if (who == null) {
            val f = KidsRules.wrong(fails(), now())
            keep(f)
            if (f.waitUntil > now()) {
                note(Decision.PINLOG, "wrong", p.id, KidsRules.MAX_FAILS.toString(), Txt.sOr(R.string.klock_hist_wrong, "%1\$d wrong PINs", KidsRules.MAX_FAILS))
                return Check.Wait(KidsRules.waitLeft(f, now()))
            }
            return Check.Wrong
        }
        keep(KidsRules.Fails())
        if (always) {
            val by = who.ifEmpty { sync.profiles.firstOrNull { !it.kids }?.id ?: io.github.patschgoo.anibox.sync.ProgressLine.MAIN }
            sync.record(Decision(now(), device(), Decision.ALLOW, show = showId, value = "1", profile = p.id, who = by))
        } else sync.allowOnce(showId)
        history.add(HistoryEntry(HistoryLog.newId(), now(),
            Txt.sOr(if (always) R.string.klock_hist_allowed else R.string.klock_hist_allowed_once, "%1\$s allowed for %2\$s", title, p.name), device(), profile = p.id))
        return Check.Ok
    }

    /** The grown-up a kid's ask goes to: the first grown-up profile (the main one). */
    fun askName(): String = sync.profiles.firstOrNull { !it.kids }?.name ?: ""

    /** No grown-up around: the ask goes to the grown-ups' phones and the PC with the next sync. */
    fun askLater(showId: String, title: String) {
        val p = current() ?: return
        if (!p.kids) return
        sync.record(Decision(now(), device(), Decision.ASKSHOW, show = showId, profile = p.id, who = p.id))
        history.add(HistoryEntry(HistoryLog.newId(), now(), Txt.sOr(R.string.klock_hist_asked, "%1\$s asked for %2\$s", p.name, title), device(), profile = p.id))
    }

    /** Asks no grown-up answered yet (newest first): (kids profile, show id, when). For a grown-up only. */
    fun openAsks(): List<Triple<ProfileInfo, String, Double>> {
        if (activeKids()) return emptyList()
        val all = sync.everyDecision()
        val answered = all.filter { it.kind == Decision.ALLOW }.map { it.profile to it.show }.toSet()
        val kids = sync.profiles.filter { it.kids }.associateBy { it.id }
        return all.filter { it.kind == Decision.ASKSHOW && (it.profile to it.show) !in answered }
            .mapNotNull { d -> kids[d.profile]?.takeIf { d.show in it.locked }?.let { Triple(it, d.show, d.t) } }
            .distinctBy { it.first.id to it.second }.sortedByDescending { it.third }
    }

    /** A grown-up's answer on this device (no PIN: a grown-up is watching here). */
    fun answer(kid: ProfileInfo, showId: String, allow: Boolean) {
        val me = current() ?: return
        if (me.kids) return
        sync.record(Decision(now(), device(), Decision.ALLOW, show = showId, value = if (allow) "1" else "0", profile = kid.id, who = me.id))
    }

    // -- a kids-only device (round 2, pick 1 A) --------------------------------------------------------------------------

    /** The kids profile this device starts as (Settings → Watching), or null (Who's watching?, as before). */
    fun startAs(): ProfileInfo? = settings.startAs.takeIf { it.isNotEmpty() }?.let { id -> sync.profiles.firstOrNull { it.id == id && it.kids } }
}
