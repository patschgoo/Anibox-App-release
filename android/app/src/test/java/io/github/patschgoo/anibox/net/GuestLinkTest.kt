package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.net.link.GuestLink
import io.github.patschgoo.anibox.net.link.GuestServer
import io.github.patschgoo.anibox.net.link.LinkCrypto
import io.github.patschgoo.anibox.stream.MediaSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder
import java.nio.file.Files

/** Shared links (0.59.0, map I57): the same cases as the PC (app/tests/shared/guestlink.json), and the guest server. */
class GuestLinkTest {
    private fun shared(): JSONObject {
        val f = listOf("../../app/tests/shared/guestlink.json", "../app/tests/shared/guestlink.json", "app/tests/shared/guestlink.json")
            .map { File(it) }.first { it.exists() }
        return JSONObject(f.readText())
    }

    /** JSON as plain maps and lists, numbers as doubles, so both sides compare the same. */
    private fun canon(o: Any?): Any? = when (o) {
        is JSONObject -> o.keys().asSequence().toList().sorted().associateWith { canon(o.get(it)) }
        is JSONArray -> (0 until o.length()).map { canon(o.get(it)) }
        is Number -> o.toDouble()
        JSONObject.NULL -> null
        else -> o
    }

    @Test
    fun keysAsThePc() {
        val a = shared().getJSONArray("keys")
        for (i in 0 until a.length()) {
            val c = a.getJSONObject(i)
            val s = LinkCrypto.unhex(c.getString("s"))!!
            assertEquals(c.getString("id"), GuestLink.shareId(s))
            assertEquals(c.getString("files"), GuestLink.filesKey(s))
        }
    }

    @Test
    fun docLeavesOutOtherLibrariesAndPrivateFields() {
        val d = shared().getJSONObject("doc")
        val libs = d.getJSONArray("libs").let { a -> (0 until a.length()).map { a.getString(it) } }
        val got = GuestLink.guestDoc(d.getJSONObject("library"), libs, d.getString("name"), d.getString("kind"))
        assertEquals(canon(d.getJSONObject("want")), canon(got))
        val text = got.toString()
        for (p in listOf("secret-key", "Drive A", "Sam", "malClientId", "folder", "\"path\"", "locked", "Home video")) {
            assertFalse(p, text.contains(p))
        }
        assertEquals(canon(got), canon(GuestLink.cleanDoc(JSONObject(text))))
    }

    @Test
    fun splitAsThePc() {
        val a = shared().getJSONArray("split")
        for (i in 0 until a.length()) {
            val row = a.getJSONArray(i)
            val want = row.opt(1)
            val got = GuestLink.splitKey(row.getString(0))
            if (want == null || want == JSONObject.NULL) assertNull(row.toString(), got)
            else assertEquals(row.toString(), (want as JSONArray).getString(0) to want.getString(1), got)
        }
    }

    @Test
    fun oddDocs() {
        for (o in listOf(null, JSONObject("{\"v\":2,\"shows\":[]}"), JSONObject("{\"v\":1}"), JSONObject("{\"v\":1,\"shows\":\"x\"}"))) {
            assertNull(o?.toString(), GuestLink.cleanDoc(o))
        }
    }

    @Test
    fun posterNames() {
        val t = Files.createTempDirectory("guest").toFile()
        File(t, "posters").mkdirs()
        File(t, "posters/a.jpg").writeText("x")
        assertNotNull(GuestLink.posterFile(t, "a.jpg"))
        assertNotNull(GuestLink.posterFile(t, "posters/a.jpg"))
        for (bad in listOf("../a.jpg", "posters/../a.jpg", ".a", "", "x/a.jpg", "b.jpg")) assertNull(bad, GuestLink.posterFile(t, bad))
        t.deleteRecursively()
    }

    /** 0.60.0 (review A1/B15): names from a friend's device become file names here only when they are plain. */
    @Test
    fun plainNamesOnly() {
        for (ok in listOf("a.jpg", "frieren-1.jpg", "Frieren 01.en.srt", "x_y.png")) assertTrue(ok, GuestLink.safeLeaf(ok))
        for (bad in listOf("", "..", "../a", "a/b", "a\\b", "\\Users\\Public\\x.bat", "D:x", "C:\\x", ".hidden", "a.", "a ",
                "CON", "nul.txt", "COM1.jpg", "lpt9", "a\u0001b", "a*b")) assertFalse(bad, GuestLink.safeLeaf(bad))
        assertTrue(GuestLink.posterOk("frieren-1.jpg"))
        assertFalse(GuestLink.posterOk("Frieren 1.jpg"))
        assertFalse(GuestLink.posterOk("..jpg"))
        val doc = JSONObject().put("v", 1).put("shows", JSONArray().put(JSONObject().put("id", "s1").put("poster", "\\Users\\x.bat")
            .put("episodes", JSONArray().put(JSONObject().put("key", "e1").put("subFiles", JSONArray(listOf("ok.srt", "../x.srt", "a/b.srt", 5)))))))
        val clean = GuestLink.cleanDoc(doc)!!
        val sh = clean.getJSONArray("shows").getJSONObject(0)
        assertFalse(sh.has("poster"))
        assertEquals(listOf("ok.srt"), sh.getJSONArray("episodes").getJSONObject(0).getJSONArray("subFiles").let { a -> (0 until a.length()).map { a.getString(it) } })
    }

    /** 0.60.0 (review B2): a friend's answer is read up to a limit, never more. */
    @Test
    fun readLimited() {
        assertEquals(10, GuestLink.readLimited(ByteArrayInputStream(ByteArray(10)), 10).size)
        assertThrows(java.io.IOException::class.java) { GuestLink.readLimited(ByteArrayInputStream(ByteArray(11)), 10) }
    }

    /** 0.60.0 (D10, B2): end dates and a guest document cut to fit. */
    @Test
    fun shareRules() {
        val S = io.github.patschgoo.anibox.data.GuestRepo.Share
        assertFalse(S.ended(0, 1000))
        assertFalse(S.ended(2000, 1000))
        assertTrue(S.ended(1000, 1000))
        assertEquals(0L, S.endsFor(0, 1000))
        assertEquals(1000L + 7 * 86_400L, S.endsFor(7, 1000))
        val shows = JSONArray()
        repeat(100) { shows.put(JSONObject().put("id", "s$it").put("title", "x".repeat(100))) }
        val doc = S.limit(JSONObject().put("v", 1).put("shows", shows), 5_000)
        assertTrue(doc.toString().toByteArray().size <= 5_000)
        assertTrue(doc.getJSONArray("shows").length() > 0)
    }

    private fun get(url: String): Pair<Int, ByteArray> {
        val c = URL(url).openConnection(Proxy.NO_PROXY) as HttpURLConnection
        c.connectTimeout = 5000
        c.readTimeout = 5000
        return try {
            val code = c.responseCode
            code to ((if (code < 400) c.inputStream else c.errorStream)?.readBytes() ?: ByteArray(0))
        } finally {
            c.disconnect()
        }
    }

    @Test
    fun serverGivesOnlySharedFilesWithTheKey() {
        val d = shared().getJSONObject("doc")
        val doc = GuestLink.guestDoc(d.getJSONObject("library"), listOf("Anime"), "Phone", "phone")
        val files = mapOf("Anime\\Frieren\\Frieren 01.mkv" to "0123456789".toByteArray(), "Movies\\Spirited Away\\Spirited Away.mkv" to "secret".toByteArray())
        fun src(b: ByteArray) = object : MediaSource {
            override val length: Long = b.size.toLong()
            override fun open(offset: Long) = ByteArrayInputStream(b, offset.toInt(), b.size - offset.toInt())
        }
        val srv = GuestServer({ k ->
            if (k != "good") null else Triple(doc, { key: String, sub: String ->
                files[key]?.let { b -> if (sub.isEmpty()) src(b) to "x.mkv" else if (sub == "Frieren 01.en.srt") src("1\n".toByteArray()) to sub else null }
            }, { _: String -> null })
        })
        srv.start()
        try {
            val base = "http://127.0.0.1:${srv.port}"
            fun q(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
            assertEquals(403, get("$base/anibox/ping?k=bad").first)
            assertEquals("AniBox", String(get("$base/anibox/ping?k=good").second))
            val (code, body) = get("$base/anibox/guest?k=good")
            assertEquals(200, code)
            assertEquals(canon(doc), canon(JSONObject(String(body))))
            val ep = q("Anime\\Frieren\\Frieren 01.mkv")
            assertEquals("0123456789", String(get("$base/anibox/file?k=good&id=$ep").second))
            assertEquals(404, get("$base/anibox/file?k=good&id=$ep&sub=x.srt").first)
            assertEquals(404, get("$base/anibox/file?k=good&id=$ep&sub=" + q("../Frieren 01.en.srt")).first) // review A1
            assertEquals(200, get("$base/anibox/guest?k=good").first) // the second time from the server's cache (review B1)
            assertEquals(404, get("$base/anibox/file?k=good&id=" + q("Movies\\Spirited Away\\Spirited Away.mkv")).first)
            assertEquals(403, get("$base/anibox/file?k=bad&id=$ep").first)
        } finally {
            srv.stop()
        }
    }
}
