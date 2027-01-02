package io.github.patschgoo.anibox.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

/** 0.86.0, the kids lock: the same rules as the PC (app/tests/test_kidslock.py). */
class KidsRulesTest {
    private val hash = "pbkdf2_sha256\$1000\$" + "a".repeat(32) + "\$" + "b".repeat(64)
    private val alex = ProfileInfo("main", "Alex", pin = hash)
    private val sam = ProfileInfo("p00000002", "Sam")
    private val mia = ProfileInfo("p00000003", "Mia", kids = true, shows = emptySet())

    @Test fun leavingKidsAsksAnyGrownupsPin() {
        assertEquals("grownup", KidsRules.pinKind(sam, mia, listOf(hash)))
        assertEquals("grownup", KidsRules.pinKind(alex, mia, listOf(hash)))
        // like the PC: no grown-up has a PIN, nothing to ask
        assertEquals("", KidsRules.pinKind(sam, mia, emptyList()))
        // between grown-ups: only the target's own PIN
        assertEquals("own", KidsRules.pinKind(alex, sam, listOf(hash)))
        assertEquals("", KidsRules.pinKind(sam, alex, listOf(hash)))
        assertEquals("", KidsRules.pinKind(mia, alex, listOf(hash)))
        assertEquals("", KidsRules.pinKind(mia, mia, listOf(hash)))
    }

    @Test fun grownupHashesComeFromTheListAndThePinProfiles() {
        assertEquals(listOf(hash), KidsRules.grownupHashes(listOf(alex, sam, mia), emptyList()))
        assertEquals(listOf(hash), KidsRules.grownupHashes(listOf(mia), listOf(hash, "nonsense")))
        assertTrue(KidsRules.grownupHashes(listOf(mia.copy(pin = hash)), emptyList()).isEmpty()) // a kid's own PIN doesn't count
    }

    @Test fun fiveWrongPinsMeanAMinutesWait() {
        var f = KidsRules.Fails()
        repeat(4) { f = KidsRules.wrong(f, 100.0 + it) }
        assertEquals(0, KidsRules.waitLeft(f, 104.0))
        f = KidsRules.wrong(f, 105.0)
        assertEquals(60, KidsRules.waitLeft(f, 105.0))
        assertEquals(0, KidsRules.waitLeft(f, 166.0))
        // older than ten minutes: forgotten
        var g = KidsRules.Fails()
        repeat(4) { g = KidsRules.wrong(g, 0.0) }
        g = KidsRules.wrong(g, 700.0)
        assertEquals(0, KidsRules.waitLeft(g, 700.0))
    }

    @Test fun easyPins() {
        for (p in listOf("0000", "1111", "1234", "4321", "123456", "987654", "1212", "2580", "121212")) assertTrue(p, KidsRules.easyPin(p))
        for (p in listOf("4831", "2749", "905172")) assertFalse(p, KidsRules.easyPin(p))
    }

    @Test fun bedtimeRunsUntilTheMorning() {
        fun at(h: Int, m: Int = 0) = LocalDateTime.of(2026, 12, 12, h, m)
        assertEquals("bedtime", KidsRules.blocked("20:00", 0, 0.0, 0.0, at(20)))
        assertEquals("bedtime", KidsRules.blocked("20:00", 0, 0.0, 0.0, at(23, 59)))
        assertEquals("bedtime", KidsRules.blocked("20:00", 0, 0.0, 0.0, at(5, 59)))
        assertNull(KidsRules.blocked("20:00", 0, 0.0, 0.0, at(6)))
        assertNull(KidsRules.blocked("20:00", 0, 0.0, 0.0, at(19, 59)))
        assertNull(KidsRules.blocked("", 0, 99_999.0, 0.0, at(23)))
        // after midnight
        assertEquals("bedtime", KidsRules.blocked("01:00", 0, 0.0, 0.0, at(2)))
        assertNull(KidsRules.blocked("01:00", 0, 0.0, 0.0, at(23)))
    }

    @Test fun dailyLimitAndTheGrownupsThirtyMinutes() {
        val t = LocalDateTime.of(2026, 12, 12, 15, 0)
        assertNull(KidsRules.blocked("", 120, 119 * 60.0, 0.0, t))
        assertEquals("limit", KidsRules.blocked("", 120, 120 * 60.0, 0.0, t))
        val g = KidsRules.grant(120 * 60.0)
        assertNull(KidsRules.blocked("", 120, 140 * 60.0, g, t))
        assertEquals("limit", KidsRules.blocked("", 120, 150 * 60.0, g, t))
        assertNull(KidsRules.blocked("15:00", 0, 0.0, KidsRules.grant(0.0), t)) // also past bedtime
    }

    @Test fun theDayStartsInTheMorning() {
        assertEquals("2026-12-11", KidsRules.watchDay(LocalDateTime.of(2026, 12, 12, 1, 30)))
        assertEquals("2026-12-12", KidsRules.watchDay(LocalDateTime.of(2026, 12, 12, 6, 0)))
    }

    @Test fun watchTimeAddsEveryDevicesNewestLine() {
        fun w(dev: String, secs: Int, day: String = "2026-12-12", who: String = mia.id) =
            Decision(1.0, dev, Decision.WATCH, value = secs.toString(), name = day, profile = who)
        val lines = listOf(w("Shield", 600), w("Shield", 1200), w("Pixel 8", 300), w("Pixel 8", 900, day = "2026-12-11"), w("Phone", 500), w("Shield", 50, who = "other"))
        assertEquals(100.0 + 1200 + 300 + 30, KidsRules.watchedToday(mia.id, "2026-12-12", 100.0, "Phone", lines, 30.0), 0.01)
    }

    @Test fun kidsLinesGoAndComeBack() {
        val w = Decision(5.0, "Shield", Decision.WATCH, value = "1200", name = "2026-12-12", profile = mia.id, who = mia.id)
        assertEquals(w, DecisionFormat.decode(String(DecisionFormat.encode(w), Charsets.UTF_8).trim()))
        val p = Decision(6.0, "Shield", Decision.PIN, profile = alex.id, who = alex.id, pin = hash, copy = hash)
        assertEquals(p, DecisionFormat.decode(String(DecisionFormat.encode(p), Charsets.UTF_8).trim()))
        assertNull(DecisionFormat.decode("""{"t":1,"device":"x","kind":"watch","value":"12","name":"yesterday","profile":"p1"}"""))
        assertNull(DecisionFormat.decode("""{"t":1,"device":"x","kind":"pin","value":"","profile":"main","pin":"1234"}"""))
    }

    @Test fun aNewPinCountsAtOnceForTheGrownupOnly() {
        val lib = Library(1, "1.112.0", 1.0, "PC", emptyList(), emptyList(), null, emptyList(), profiles = listOf(sam, mia), pinProfiles = listOf(alex))
        val other = "pbkdf2_sha256\$1000\$" + "c".repeat(32) + "\$" + "d".repeat(64)
        val out = Decisions.overlay(lib, listOf(Decision(2.0, "Pixel", Decision.PIN, profile = alex.id, who = alex.id, pin = other, copy = other)))
        assertEquals(other, out.pinProfiles.first { it.id == alex.id }.pin)
        // made by someone else: left out
        val not = Decisions.overlay(lib, listOf(Decision(2.0, "Pixel", Decision.PIN, profile = alex.id, who = mia.id, pin = other)))
        assertEquals(hash, not.pinProfiles.first { it.id == alex.id }.pin)
    }

    @Test fun pinHashesTheWayThePcChecksThem() {
        val h = Pin.hash("4831", 1000)
        assertTrue(Pin.looksRight(h))
        assertTrue(Pin.check(h, "4831"))
        assertFalse(Pin.check(h, "4832"))
    }

    @Test fun backToTheKidsProfileUsedLast() {
        val ben = ProfileInfo("p00000004", "Ben", kids = true)
        assertEquals(ben, KidsRules.backTo(listOf(alex, mia, ben), ben.id))
        assertEquals(mia, KidsRules.backTo(listOf(alex, mia, ben), ""))
        assertNull(KidsRules.backTo(listOf(alex, sam), ""))
    }

    // -- round 2 (12 Dec): ask a grown-up for a show (2 A) --------------------------------------------------------

    @Test fun askAndAllowLinesGoAndComeBack() {
        val a = Decision(7.0, "Shield", Decision.ASKSHOW, show = "Anime\\Dragon Saga", profile = mia.id, who = mia.id)
        assertEquals(a, DecisionFormat.decode(String(DecisionFormat.encode(a), Charsets.UTF_8).trim()))
        val y = Decision(8.0, "Pixel", Decision.ALLOW, show = "Anime\\Dragon Saga", value = "1", profile = mia.id, who = alex.id)
        assertEquals(y, DecisionFormat.decode(String(DecisionFormat.encode(y), Charsets.UTF_8).trim()))
        assertNull(DecisionFormat.decode("""{"t":1,"device":"x","kind":"allow","value":"maybe","show":"A\\\\B","profile":"p1"}"""))
        assertNull(DecisionFormat.decode("""{"t":1,"device":"x","kind":"askshow","show":"A\\\\B"}"""))
    }

    @Test fun aGrownupsAllowShowsAtOnceAKidsDoesNot() {
        val dragon = Show("Anime\\Dragon Saga", "Anime", "Dragon Saga", "Dragon Saga")
        val kid = mia.copy(locked = setOf(dragon.id))
        val lib = Library(1, "1.112.0", 1.0, "PC", emptyList(), emptyList(), null, listOf(dragon), profiles = listOf(sam, kid), pinProfiles = listOf(alex))
        assertTrue(lib.forProfile(kid).shows.isEmpty())
        val yes = Decisions.overlay(lib, listOf(Decision(2.0, "Pixel", Decision.ALLOW, show = dragon.id, value = "1", profile = kid.id, who = alex.id)))
        val now = yes.profiles.first { it.id == kid.id }
        assertEquals(listOf(dragon.id), yes.forProfile(now).shows.map { it.id })
        val self = Decisions.overlay(lib, listOf(Decision(2.0, "Shield", Decision.ALLOW, show = dragon.id, value = "1", profile = kid.id, who = kid.id)))
        assertTrue(self.forProfile(self.profiles.first { it.id == kid.id }).shows.isEmpty())
    }

    @Test fun anAgeLimitLetsOnlyAllowedShowsThroughOnOtherDevices() {
        val own = Show("Shield\\Own", "Anime", "Own", "Own")
        val allowed = Show("Shield\\Ok", "Anime", "Ok", "Ok")
        val rule = KidsRule(emptySet(), true, "PG-13", setOf(allowed.id))
        assertFalse(rule.allows(own))
        assertTrue(rule.allows(allowed))
        assertTrue(KidsRule(emptySet(), true).allows(own)) // no age limit: as before
    }

    @Test fun everyWrongPinReachesTheNote() { // 0.88.0
        var f = KidsRules.Fails()
        var t = 1000.0
        var noted = 0
        fun wrong() { val n = KidsRules.wrong(f, t); noted += KidsRules.toNote(f, n, t); f = n }
        repeat(3) { wrong(); t += 1 }
        assertEquals(0, noted) // the count goes on: noted with the right PIN, the fifth wrong one, or when they get old
        t += KidsRules.FAIL_WINDOW_S
        wrong()
        assertEquals(3, noted)
        repeat(4) { t += 1; wrong() }
        assertEquals(3 + KidsRules.MAX_FAILS, noted)
    }
}
