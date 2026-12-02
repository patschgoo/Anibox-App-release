package io.github.patschgoo.anibox.sync

import io.github.patschgoo.anibox.home.Matcher
import io.github.patschgoo.anibox.home.TitleEntry
import io.github.patschgoo.anibox.library.Review
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionsTest {
    private val a = Show("Anime\\Star Pirates", "Anime", "Star Pirates", "Star Pirates", malId = "21", certain = false, review = "needs")
    private val b = Show("Anime\\Moon Cats", "Anime", "Moon Cats", "Moon Cats", malId = "5", certain = true, lock = "locked", ask = true, review = "locked")
    private val c = Show("Films\\Old Film", "Films", "Old Film", "Old Film", lock = "open")
    private fun lib(vararg shows: Show, read: Map<String, Long> = emptyMap()) =
        Library(1, "1.40.0", 100.0, "PC", listOf(LibrarySection("Anime", "anime"), LibrarySection("Films", "movies")), emptyList(), null, shows.toList(), decisionsRead = read)
    private fun d(kind: String, show: String = "", value: String = "", t: Double = 1.0, library: String = "", yes: Boolean = false) =
        Decision(t, "Shield", kind, show, library, value, yes)

    @Test fun linesGoAndComeBackTheSame() {
        val x = d(Decision.LOCK, a.id, "semi", t = 12.5, yes = true)
        val line = String(DecisionFormat.encode(x), Charsets.UTF_8)
        assertTrue(line.endsWith("\n"))
        assertEquals(x, DecisionFormat.decode(line.trim()))
        assertNull(DecisionFormat.decode("""{"kind":"lock","show":"x","value":"shut"}"""))
        assertNull(DecisionFormat.decode("""{"kind":"match","show":"x","value":"abc"}"""))
        assertNull(DecisionFormat.decode("""{"kind":"library","value":"open"}"""))
        assertNull(DecisionFormat.decode("""{"kind":"delete","show":"x"}"""))
        assertNull(DecisionFormat.decode("not json"))
        assertEquals("", DecisionFormat.decode("""{"kind":"match","show":"x","value":""}""")!!.value)
    }

    @Test fun overlayFollowsThePcsRules() {
        val l = Decisions.overlay(lib(a, b, c), listOf(
            d(Decision.MATCH, a.id, "99", t = 1.0),
            d(Decision.LOCK, b.id, "open", t = 2.0), // asks first, no yes: stays locked
            d(Decision.LOCK, c.id, "semi", t = 3.0),
        ))
        val sa = l.show(a.id)!!
        assertEquals("99", sa.malId)
        assertTrue(sa.certain && sa.manual)
        assertEquals("locked", l.show(b.id)!!.lock)
        assertEquals("semi", l.show(c.id)!!.lock)
        val yes = Decisions.overlay(lib(b), listOf(d(Decision.LOCK, b.id, "open", yes = true)))
        assertEquals("open", yes.show(b.id)!!.lock)
        assertEquals("needs", yes.show(b.id)!!.review)
        // tighter is always fine; Ask first off needs a yes too
        assertEquals("locked", Decisions.overlay(lib(c), listOf(d(Decision.LOCK, c.id, "locked"))).show(c.id)!!.lock)
        assertTrue(Decisions.overlay(lib(b), listOf(d(Decision.ASK, b.id, "0"))).show(b.id)!!.ask)
        assertFalse(Decisions.overlay(lib(b), listOf(d(Decision.ASK, b.id, "0", yes = true))).show(b.id)!!.ask)
    }

    @Test fun orderIsByTimeAndLibraryLocksSkipAskFirstShows() {
        val l = Decisions.overlay(lib(a, b), listOf(
            d(Decision.LOCK, a.id, "open", t = 5.0),
            d(Decision.LOCK, a.id, "locked", t = 4.0),
            d(Decision.LIBRARY, library = "Anime", value = "semi", t = 6.0),
        ))
        assertEquals("semi", l.show(a.id)!!.lock)
        assertEquals("locked", l.show(b.id)!!.lock) // asks first
        val all = Decisions.overlay(lib(a, b), listOf(d(Decision.LIBRARY, library = "Anime", value = "open", yes = true)))
        assertEquals(listOf("open", "open"), all.shows.map { it.lock })
    }

    @Test fun reviewPilesAndApprove() {
        val l = lib(a, b, c)
        assertEquals(listOf(a.id), Review.pile(l, Review.Pile.NEEDS).map { it.id })
        val later = Decisions.overlay(l, listOf(d(Decision.LATER, a.id, "1")))
        assertEquals(listOf(a.id), Review.pile(later, Review.Pile.LATER).map { it.id })
        assertTrue(Review.pile(later, Review.Pile.NEEDS).isEmpty())
        val back = Decisions.overlay(l, listOf(d(Decision.LATER, a.id, "1", t = 1.0), d(Decision.LATER, a.id, "0", t = 2.0)))
        assertEquals(listOf(a.id), Review.pile(back, Review.Pile.NEEDS).map { it.id })
        val ok = Decisions.overlay(l, listOf(d(Decision.APPROVE, a.id, "21")))
        assertEquals(listOf(a.id), Review.pile(ok, Review.Pile.APPROVED).map { it.id })
        // a show found on the Shield (no pile from the PC): needs a look while the match isn't sure
        val home = Show("Anime\\New One", "Anime", "New One", "New One", malId = "7", by = "home")
        assertEquals(1, Review.pile(lib(home), Review.Pile.NEEDS).size)
        assertTrue(Review.pile(lib(home.copy(certain = true)), Review.Pile.NEEDS).isEmpty())
    }

    @Test fun onlyWhatThePcHasNotReadIsShown() {
        val f = FakeFolder()
        val one = String(DecisionFormat.encode(d(Decision.LOCK, a.id, "locked", t = 1.0)), Charsets.UTF_8)
        val two = String(DecisionFormat.encode(d(Decision.ASK, a.id, "1", t = 2.0)), Charsets.UTF_8)
        f.put("decisions/android-shield-ab12.jsonl", one + two + """{"kind":"lock","sh""")
        f.put("decisions/.hidden.jsonl", one)
        val all = Decisions.unread(f, emptyMap())
        assertEquals(listOf(Decision.LOCK, Decision.ASK), all.map { it.kind })
        val rest = Decisions.unread(f, mapOf("android-shield-ab12.jsonl" to one.toByteArray().size.toLong()))
        assertEquals(listOf(Decision.ASK), rest.map { it.kind })
        // read further than the file is long: the device wrote it anew, read it from the start
        assertEquals(2, Decisions.unread(f, mapOf("android-shield-ab12.jsonl" to 99_999L)).size)
    }

    @Test fun candidatesPutTheCurrentEntryFirst() {
        val titles = mapOf(
            "21" to TitleEntry("21", "Star Pirates", "TV", 24, 2001),
            "22" to TitleEntry("22", "Star Pirates Movie", "MOVIE", 1, 2003),
            "23" to TitleEntry("23", "Star Pirates 2", "TV", 12, 2005),
            "30" to TitleEntry("30", "Moon Cats", "TV", 12, 2010),
        )
        val show = a.copy(episodes = (1..12).map { Episode("Anime\\Star Pirates\\$it.mkv", "$it.mkv") })
        val got = Review.candidates(show, titles, Matcher(titles))
        assertEquals("21", got.first().id)
        assertEquals(setOf("21", "22", "23"), got.map { it.id }.toSet())
        assertEquals("23", got[1].id) // 12 files fit 12 episodes; the film has only 1
    }

    @Test fun pinsMadeOnThePcAreChecked() {
        // store.hash_pin's shape, made with Python's hashlib.pbkdf2_hmac("sha256", b"2468", bytes(range(16)), 1000)
        val hash = "pbkdf2_sha256\$1000\$000102030405060708090a0b0c0d0e0f\$da0af9c4241f45ec5701b0f2e490f9c794db8f2aacca766c6081a721d04be295"
        assertTrue(Pin.looksRight(hash))
        assertTrue(Pin.check(hash, "2468"))
        assertFalse(Pin.check(hash, "2469"))
        assertFalse(Pin.check(hash, "24"))
        assertFalse(Pin.check("plain", "2468"))
    }

    @Test fun pinProfilesAreReadAndNeedThePin() {
        val text = """{"format":1,"profiles":[{"id":"kid","name":"Mia","kids":true,"shows":[]}],
            "pinProfiles":[{"id":"main","name":"Me","pin":"pbkdf2_sha256${'$'}1000${'$'}000102030405060708090a0b0c0d0e0f${'$'}da0af9c4241f45ec5701b0f2e490f9c794db8f2aacca766c6081a721d04be295"},
            {"id":"bad","name":"No hash"}],
            "decisionsRead":{"android-x.jsonl":120},"shows":[]}"""
        val l = (LibraryParser.parse(text) as LibraryResult.Ok).library
        assertEquals(listOf("kid", "main"), l.allProfiles.map { it.id })
        assertTrue(l.allProfiles[1].hasPin)
        assertEquals(mapOf("android-x.jsonl" to 120L), l.decisionsRead)
        assertEquals("kid", l.pickProfile("main")!!.id) // the PIN wasn't typed yet
        assertEquals("main", l.pickProfile("main", setOf("main"))!!.id)
    }

    @Test fun titlesCollectionsAndHidingFromThePhone() {
        val t = a.copy(titles = mapOf("original" to "Hoshi no Kaizoku", "english" to "Star Pirates"), libraryLang = "original", title = "Hoshi no Kaizoku")
        val col = CollectionInfo("c0000aaaa", "Space", false, listOf(c.id))
        val kid = ProfileInfo("k1", "Kid", kids = true)
        val base = lib(t, b, c).copy(collections = listOf(col), profiles = listOf(kid))
        val newId = Decision.newCollectionId()
        assertTrue(Decision.collectionId(newId))
        val l = Decisions.overlay(base, listOf(
            d(Decision.TITLE, t.id, "english", t = 1.0),
            d(Decision.TITLE, b.id, "english", t = 1.1), // locked: stays
            Decision(2.0, "Shield", Decision.COLLECTION, t.id, "", "add", false, col = col.id),
            Decision(3.0, "Shield", Decision.COLLECTION, "", "", "new", false, col = newId, name = "Later"),
            Decision(3.1, "Shield", Decision.COLLECTION, c.id, "", "add", false, col = newId),
            Decision(3.2, "Shield", Decision.COLLECTION, "", "", "pin", false, col = newId),
            Decision(4.0, "Shield", Decision.HIDE, c.id, "", "1", false, profile = "k1"),
        ))
        assertEquals("Star Pirates", l.show(t.id)!!.title)
        assertEquals("english", l.show(t.id)!!.titlePick)
        assertEquals("", l.show(b.id)!!.titlePick)
        assertEquals(listOf(c.id, t.id), l.collections.first { it.id == col.id }.shows)
        val made = l.collections.first { it.id == newId }
        assertEquals("Later", made.name)
        assertTrue(made.pinned)
        assertEquals(listOf(c.id), made.shows)
        val k = l.profiles.first { it.id == "k1" }
        assertTrue(c.id in k.hidden)
        assertFalse(l.forProfile(k).shows.any { it.id == c.id })
        // lines go and come back the same, bad ones are dropped
        for (x in listOf(
            Decision(5.0, "Shield", Decision.COLLECTION, "", "", "rename", false, col = col.id, name = "Space!"),
            Decision(5.0, "Shield", Decision.HIDE, c.id, "", "0", false, profile = "k1"),
            d(Decision.TITLE, t.id, "german"),
        )) assertEquals(x, DecisionFormat.decode(String(DecisionFormat.encode(x), Charsets.UTF_8).trim()))
        assertNull(DecisionFormat.decode("""{"kind":"title","show":"x","value":"klingon"}"""))
        assertNull(DecisionFormat.decode("""{"kind":"collection","value":"add","col":"c0000aaaa"}"""))
        assertNull(DecisionFormat.decode("""{"kind":"collection","value":"new","col":"../x","name":"A"}"""))
        assertNull(DecisionFormat.decode("""{"kind":"hide","show":"x","value":"1"}"""))
    }
}
