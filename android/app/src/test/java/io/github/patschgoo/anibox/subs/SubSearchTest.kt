package io.github.patschgoo.anibox.subs

import io.github.patschgoo.anibox.lists.Answer
import io.github.patschgoo.anibox.lists.Transport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SubSearchTest {
    private class Fake(val answers: (String, String, Map<String, String>, String?) -> Answer) : Transport {
        val calls = ArrayList<String>()
        override fun send(method: String, url: String, headers: Map<String, String>, body: String?): Answer {
            calls += "$method $url"
            return answers(method, url, headers, body)
        }
    }

    @Test fun jimakuSendsTheAniListNumberAndKeepsOnlyItsOwnSubtitleFiles() {
        val web = Fake { _, url, h, _ ->
            assertEquals("key-1", h["Authorization"])
            when {
                url.contains("/api/entries/search") -> Answer(200, """[{"id":7,"name":"Kaze","english_name":"Wind"}]""")
                url.contains("/api/entries/7/files?episode=3") -> Answer(200, """[
                    {"name":"Kaze 03.ass","url":"https://jimaku.cc/entry/7/download/Kaze 03.ass"},
                    {"name":"Kaze 01-12.zip","url":"https://jimaku.cc/entry/7/download/all.zip"},
                    {"name":"Kaze 03.srt","url":"https://elsewhere.example/Kaze 03.srt"}]""")
                url.startsWith("https://jimaku.cc/entry/7/download/") -> Answer(200, "[Script Info]")
                else -> Answer(404, "")
            }
        }
        val j = Jimaku("key-1", web)
        val r = j.search("1234", "Kaze", 3)
        assertEquals(listOf("Kaze 03.ass"), r.map { it.name })
        assertEquals("ja", r[0].lang)
        assertTrue(web.calls[0].endsWith("anilist_id=1234"))
        assertEquals("[Script Info]", j.fetch(r[0]))
        assertFalse(j.own("https://elsewhere.example/x.srt"))
    }

    @Test fun aWrongKeySaysSo() {
        try {
            Jimaku("bad", Fake { _, _, _, _ -> Answer(401, "") }).search("1", "", 1)
            fail()
        } catch (e: SubError) { assertEquals("no_key", e.reason) }
    }

    @Test fun openSubtitlesSearchesSortedLowerCaseAndDownloadsAfterSigningIn() {
        val web = Fake { m, url, h, body ->
            when {
                m == "GET" && url.contains("/subtitles?") -> Answer(200, """{"data":[
                    {"attributes":{"language":"DE","download_count":5,"release":"r1","files":[{"file_id":11,"file_name":"a.srt"}]}},
                    {"attributes":{"language":"de","download_count":50,"machine_translated":true,"files":[{"file_id":12,"file_name":"b.srt"}]}}]}""")
                m == "POST" && url.endsWith("/login") -> { assertTrue(body!!.contains("\"username\":\"me\"")); Answer(200, """{"token":"t1","base_url":"vip-api.opensubtitles.com"}""") }
                m == "POST" && url == "https://vip-api.opensubtitles.com/api/v1/download" -> { assertEquals("Bearer t1", h["Authorization"]); Answer(200, """{"link":"https://www.opensubtitles.com/dl/b.srt","remaining":4}""") }
                m == "GET" && url == "https://www.opensubtitles.com/dl/b.srt" -> Answer(200, "1\n00:00:01,000 --> 00:00:02,000\nHallo\n")
                else -> Answer(500, "")
            }
        }
        val os = OpenSubtitles("k", "me", "pw", web)
        val r = os.search("Kaze", 3, null, listOf("en", "DE"))
        assertEquals(listOf(12, 11), r.map { it.id }) // most downloaded first
        assertEquals("machine translated", r[0].note)
        assertTrue(web.calls[0], web.calls[0].endsWith("/subtitles?episode_number=3&languages=de%2Cen&query=kaze&type=episode"))
        assertTrue(os.fetch(r[0]).contains("Hallo"))
        assertFalse(os.linkOk("https://evil.example/opensubtitles.com"))
    }

    @Test fun downloadingFromOpenSubtitlesNeedsTheAccount() {
        try {
            OpenSubtitles("k", "", "", Fake { _, _, _, _ -> Answer(500, "") }).fetch(SubResult("opensubtitles", "a", "de", "srt", id = 1))
            fail()
        } catch (e: SubError) { assertEquals("login", e.reason) }
    }
}
