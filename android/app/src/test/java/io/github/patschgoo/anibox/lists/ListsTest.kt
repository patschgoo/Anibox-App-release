package io.github.patschgoo.anibox.lists

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress

class ListsTest {
    /** Answers by "METHOD url-start"; records what was sent. */
    private class Fake(val routes: Map<String, Answer>) : Transport {
        val sent = ArrayList<Triple<String, String, String?>>()
        override fun send(method: String, url: String, headers: Map<String, String>, body: String?): Answer {
            sent += Triple(method, url, body)
            return routes.entries.firstOrNull { (k, _) -> "$method $url".startsWith(k) }?.value ?: Answer(404, "")
        }
    }

    @Test fun watchedOnlyCountsUp() {
        assertEquals(Change(status = "watching", progress = 3), Rules.watched(null, 3, 12))
        assertEquals(Change(status = "completed", progress = 12), Rules.watched(null, 12, 12))
        assertNull(Rules.watched(Entry("watching", 5, 12), 4, 12))
        assertEquals(Change(status = null, progress = 6), Rules.watched(Entry("watching", 5, 12), 6, 12))
        assertEquals(Change(status = "watching", progress = 2), Rules.watched(Entry("plan_to_watch", 0, 12), 2, 12))
        assertNull(Rules.watched(Entry("completed", 12, 12), 3, 12))
        assertEquals(Change(status = "completed", progress = 12, rewatching = false, repeat = 2), Rules.watched(Entry("completed", 4, 12, rewatching = true, repeat = 1), 12, 12))
        assertNull(Rules.watched(Entry("watching", 0, 12), 0, 12))
    }

    @Test fun pastedAddresses() {
        assertEquals("abc123", Pasted.malCode("http://127.0.0.1:43210/oauth/mal?code=abc123&state=s1", "s1"))
        assertNull(Pasted.malCode("http://127.0.0.1:43210/oauth/mal?code=abc123&state=other", "s1"))
        assertNull(Pasted.malCode("hello", "s1"))
        val t = Pasted.anilistToken("http://127.0.0.1:43210/oauth/anilist#access_token=tok%2Ben&token_type=Bearer&expires_in=3600")
        assertEquals("tok+en", t?.access)
        assertTrue(t!!.expires > System.currentTimeMillis())
        assertNull(Pasted.anilistToken("http://127.0.0.1/oauth/anilist?error=denied"))
    }

    @Test fun malEntryAndSave() {
        val web = Fake(mapOf(
            "GET https://mal.test/anime/21" to Answer(200, """{"num_episodes":24,"my_list_status":{"status":"watching","num_episodes_watched":5,"is_rewatching":false,"num_times_rewatched":0,"score":8}}"""),
            "PATCH https://mal.test/anime/21/my_list_status" to Answer(200, "{}"),
        ))
        val mal = Mal(web, "https://mal.test")
        val (e, total) = mal.entry("21", Token("a"))
        assertEquals(24, total)
        assertEquals(Entry("watching", 5, 24, score = 8), e)
        mal.save("21", Token("a"), e, Change(progress = 6))
        assertEquals("num_watched_episodes=6", web.sent.last().third)
    }

    @Test fun malSignInRefused() {
        val mal = Mal(Fake(mapOf("POST https://auth.test/token" to Answer(400, "{}"))), "https://mal.test", "https://auth.test")
        try { mal.exchange("id", "code", "v"); fail() } catch (e: SiteError) { assertTrue(e.auth) }
        assertTrue(mal.authorizeUrl("id", "v", "s").contains("code_challenge_method=plain"))
    }

    @Test fun anilistEntryAndSave() {
        val web = Fake(mapOf("POST https://al.test" to Answer(200, """{"data":{"Media":{"id":777,"episodes":12,"mediaListEntry":{"status":"REPEATING","progress":3,"repeat":1,"score":80}}}}""")))
        val al = AniList(web, "https://al.test")
        val (e, total) = al.entry("21", Token("a"))
        assertEquals(12, total)
        assertEquals(Entry("watching", 3, 12, rewatching = true, repeat = 1, score = 80, siteId = "777"), e)
        al.save("21", Token("a"), e, Change(progress = 4))
        val v = JSONObject(web.sent.last().third!!).getJSONObject("variables")
        assertEquals(777, v.getInt("media"))
        assertEquals("REPEATING", v.getString("status")) // a rewatch stays a rewatch
        assertEquals(4, v.getInt("progress"))
    }

    @Test fun anilistBusyIsRetried() {
        val al = AniList(Fake(mapOf("POST https://al.test" to Answer(429, """{"errors":[{"message":"Too Many Requests.","status":429}],"data":null}"""))), "https://al.test")
        try { al.entry("21", Token("a")); fail() } catch (e: SiteError) { assertTrue(e.retry) }
    }

    @Test fun plexPinAndServers() {
        val web = Fake(mapOf(
            "POST https://plex.test/api/v2/pins" to Answer(201, """{"id":42,"code":"ABCD"}"""),
            "GET https://plex.test/api/v2/pins/42" to Answer(200, """{"authToken":"tok"}"""),
            "GET https://plex.test/api/v2/resources" to Answer(200, """[{"name":"Shield","provides":"server","owned":true,"accessToken":"srv",
              "connections":[{"uri":"https://192-168-0-9.x.plex.direct:32400","address":"192.168.0.9","port":32400,"local":true},
                             {"uri":"https://relay.plex.direct:8443","relay":true},{"uri":"https://[fe80::1]:32400","IPv6":true}]},
              {"name":"Player","provides":"player"}]"""),
        ))
        val link = PlexLink("client", web, "https://plex.test")
        val pin = link.pin()
        assertEquals(PlexLink.Pin(42, "ABCD"), pin)
        assertEquals("tok", link.poll(pin))
        val s = link.servers("tok").single()
        assertEquals("srv", s.token)
        assertEquals(listOf("https://192-168-0-9.x.plex.direct:32400", "https://relay.plex.direct:8443"), s.urls)
    }

    @Test fun plexMatchMarksOnlyGoOn() {
        val plex = listOf(
            PlexServer.PlexEpisode("1", "5", "/storage/AAAA-BBBB/Anime/Show A/Show A 01.mkv", viewed = true),
            PlexServer.PlexEpisode("2", "5", "/storage/AAAA-BBBB/Anime/Show A/Show A 02.mkv", viewed = false),
            PlexServer.PlexEpisode("3", "6", "/storage/AAAA-BBBB/Old/Show B/Show B 01.mkv", viewed = false),
            PlexServer.PlexEpisode("4", "5", "/storage/AAAA-BBBB/Anime/Show A/Show A 03.mkv", viewed = true),
            PlexServer.PlexEpisode("5", "5", "/storage/AAAA-BBBB/Anime/Show C/Show C 01.mkv", viewed = false),
        )
        val episodes = mapOf(
            "Anime\\Show A\\Show A 01.mkv" to "NVIDIA_SHIELD/Anime/Show A/Show A 01.mkv",
            "Anime\\Show A\\Show A 02.mkv" to "NVIDIA_SHIELD/Anime/Show A/Show A 02.mkv",
            "Anime\\Show A\\Show A 03.mkv" to "NVIDIA_SHIELD/Anime/Show A/Show A 03.mkv",
            "Old\\Show B\\Show B 01.mkv" to "NVIDIA_SHIELD/Old/Show B/Show B 01.mkv",
            "Anime\\Show C\\Show C 01.mkv" to "NVIDIA_SHIELD/Anime/Show C/Show C 01.mkv",
        )
        val plan = PlexMatch.plan(
            plex, episodes,
            watched = setOf("Anime\\Show A\\Show A 02.mkv", "Old\\Show B\\Show B 01.mkv", "Anime\\Show C\\Show C 01.mkv"),
            unmarked = setOf("Anime\\Show A\\Show A 03.mkv"),
            skipToPlex = setOf("Anime\\Show C\\Show C 01.mkv"),
            legacy = setOf("6"),
        )
        assertEquals(5, plan.matched)
        assertEquals(listOf("Anime\\Show A\\Show A 01.mkv"), plan.toAniBox) // 03 was un-marked by hand
        assertEquals(listOf("2"), plan.toPlex.map { it.ratingKey }) // not the legacy library, not the locked show
    }

    @Test fun plexSectionsKnowLegacyAgents() {
        val web = Fake(mapOf("GET https://px.test/library/sections" to Answer(200, """{"MediaContainer":{"Directory":[
            {"key":"1","title":"Anime","type":"show","agent":"com.plexapp.agents.myanimelist","Location":[{"path":"/storage/AAAA-BBBB/Anime"}]},
            {"key":"2","title":"Anime new","type":"show","agent":"tv.plex.agents.series","Location":[{"path":"/storage/AAAA-BBBB/Anime"}]}]}}""")))
        val s = PlexServer("https://px.test", "t", "c", web).sections()
        assertTrue(s[0].legacy)
        assertFalse(s[1].legacy)
        PlexServer("https://px.test", "t", "c", web).scanFolder(s[1], "/storage/AAAA-BBBB/Anime/Show A")
        assertTrue(web.sent.last().second.contains("/library/sections/2/refresh?path=%2Fstorage%2FAAAA-BBBB%2FAnime%2FShow+A"))
    }

    @Test fun signInPageOnlyAtHome() {
        assertTrue(SignInServer.homeNetwork(InetAddress.getByName("192.168.1.20")))
        assertTrue(SignInServer.homeNetwork(InetAddress.getByName("100.101.1.2")))
        assertFalse(SignInServer.homeNetwork(InetAddress.getByName("8.8.8.8")))
        assertEquals(mapOf("pasted" to "http://x/?code=a&b"), SignInServer.parseForm("pasted=http%3A%2F%2Fx%2F%3Fcode%3Da%26b"))
        assertEquals("&lt;b&gt;&amp;&quot;", SignInServer.esc("<b>&\""))
    }

    @Test fun signInPageAnswersWithTheKeyOnly() {
        val forms = ArrayList<Map<String, String>>()
        val s = SignInServer { f -> forms += f; "<p>ok</p>" }
        val port = s.start()
        try {
            fun ask(path: String, body: String? = null): String = java.net.Socket("127.0.0.1", port).use { sock ->
                val req = if (body == null) "GET $path HTTP/1.1\r\nHost: x\r\n\r\n" else "POST $path HTTP/1.1\r\nHost: x\r\nContent-Length: ${body.length}\r\n\r\n$body"
                sock.getOutputStream().write(req.toByteArray())
                sock.getInputStream().readBytes().toString(Charsets.UTF_8)
            }
            assertTrue(ask("/nope").startsWith("HTTP/1.1 404"))
            assertTrue(ask("/${s.key}").contains("<p>ok</p>"))
            ask("/${s.key}", "client=abc")
            assertEquals(mapOf("client" to "abc"), forms.last())
        } finally {
            s.stop()
        }
    }
}
