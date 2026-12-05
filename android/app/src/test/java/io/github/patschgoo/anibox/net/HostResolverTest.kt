package io.github.patschgoo.anibox.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections

class HostResolverTest {
    private val calls: MutableList<String> = Collections.synchronizedList(ArrayList())

    private fun resolver(
        saved: Map<String, List<String>> = emptyMap(),
        dns: Map<String, List<String>> = emptyMap(),
        netbios: String? = null,
        up: Set<String> = emptySet(),
        slow: Map<String, Long> = emptyMap(),
    ) = HostResolver(
        saved = { calls += "saved $it"; saved[it].orEmpty() },
        dns = { calls += "dns $it"; dns[it].orEmpty() },
        netbios = { calls += "netbios $it"; netbios },
        reachable = { calls += "try $it"; slow[it]?.let { ms -> Thread.sleep(ms) }; it in up },
    )

    private fun tries() = calls.filter { it.startsWith("try ") }.toSet()

    @Test fun anAddressIsUsedAsItIs() {
        val c = resolver(up = setOf("192.0.2.10")).resolve("192.0.2.10", emptyList())
        assertEquals(Candidate("192.0.2.10", Found.LITERAL), c)
        assertEquals(setOf("try 192.0.2.10"), tries())
    }

    @Test fun savedAndThePcsAddressAreTriedTogether() {
        val c = resolver(saved = mapOf("MEDIABOX" to listOf("192.0.2.20")), up = setOf("192.0.2.10")).resolve("MEDIABOX", listOf("192.0.2.10"))
        assertEquals(Candidate("192.0.2.10", Found.PC), c)
        assertTrue("try 192.0.2.10" in tries()) // the saved one may not even have started: the PC's answered first
        assertTrue(calls.none { it.startsWith("dns") }) // a quick one answered: no name lookup
    }

    /** The user's case: the code named the Shield by its home address; away from home its Tailscale one answers. */
    @Test fun anAddressAlsoTriesTheDevicesOtherAddress() {
        val r = resolver(saved = mapOf("192.168.0.20" to listOf("192.168.0.20", "100.101.102.103")), up = setOf("100.101.102.103"))
        assertEquals(Candidate("100.101.102.103", Found.SAVED), r.resolve("192.168.0.20", emptyList()))
    }

    @Test fun atHomeTheHomeAddressWinsEvenWhenTailscaleAnswersFirst() {
        val r = resolver(
            saved = mapOf("MEDIABOX" to listOf("192.168.0.20", "100.101.102.103")),
            up = setOf("192.168.0.20", "100.101.102.103"),
            slow = mapOf("192.168.0.20" to 150),
        )
        assertEquals("192.168.0.20", r.resolve("MEDIABOX", emptyList())!!.address)
    }

    @Test fun atHomeWithTailscaleOffTheHomeAddressIsUsed() {
        val r = resolver(saved = mapOf("MEDIABOX" to listOf("100.101.102.103")), up = setOf("192.168.0.20"), slow = mapOf("100.101.102.103" to 300))
        val began = System.currentTimeMillis()
        assertEquals("192.168.0.20", r.resolve("MEDIABOX", listOf("192.168.0.20"))!!.address)
        assertTrue(System.currentTimeMillis() - began < 250) // didn't wait for the Tailscale address to time out
    }

    @Test fun theCodesTailscaleAddressIsAHintToo() {
        val c = resolver(up = setOf("100.101.102.103")).resolve("MEDIABOX", listOf("192.168.0.20", "100.101.102.103"))
        assertEquals(Candidate("100.101.102.103", Found.PC), c)
    }

    @Test fun thenDnsThenNetbios() {
        val r = resolver(dns = mapOf("MEDIABOX.local" to listOf("192.0.2.30")), netbios = "192.0.2.40", up = setOf("192.0.2.40"))
        val c = r.resolve("MEDIABOX", emptyList())
        assertEquals(Candidate("192.0.2.40", Found.NETBIOS), c)
        assertEquals(
            listOf("saved MEDIABOX", "dns MEDIABOX", "dns MEDIABOX.local", "try 192.0.2.30", "netbios MEDIABOX", "try 192.0.2.40"),
            calls,
        )
    }

    @Test fun dnsWins() {
        val c = resolver(dns = mapOf("MEDIABOX" to listOf("192.0.2.30")), netbios = "192.0.2.40", up = setOf("192.0.2.30", "192.0.2.40"))
            .resolve("MEDIABOX", emptyList())
        assertEquals(Found.DNS, c!!.how)
        assertEquals(listOf("saved MEDIABOX", "dns MEDIABOX", "try 192.0.2.30"), calls) // NetBIOS isn't asked
    }

    @Test fun nothingAnswersThenAsk() {
        assertNull(resolver(saved = mapOf("MEDIABOX" to listOf("192.0.2.20")), netbios = "192.0.2.20").resolve("MEDIABOX", listOf("192.0.2.20")))
        assertEquals(1, calls.count { it == "try 192.0.2.20" }) // each address once
    }

    @Test fun anAddressIsntLookedUpByName() {
        assertNull(resolver().resolve("192.0.2.10", emptyList()))
        assertTrue(calls.none { it.startsWith("dns") || it.startsWith("netbios") })
    }

    @Test fun aFullNameIsntTriedWithLocal() {
        resolver().resolve("mediabox.example.org", emptyList())
        assertEquals(listOf("saved mediabox.example.org", "dns mediabox.example.org", "netbios mediabox.example.org"), calls)
    }

    @Test fun failingLookupsDontStopIt() {
        val r = HostResolver({ throw IllegalStateException() }, { throw RuntimeException() }, { "192.0.2.40" }, { true })
        assertEquals(Found.NETBIOS, r.resolve("MEDIABOX", emptyList())!!.how)
    }

    @Test fun anAddressThatIsntTheDeviceIsLeftOut() {
        val r = resolver(up = setOf("192.168.0.20", "100.101.102.103"))
        val hints = listOf("192.168.0.20", "100.101.102.103")
        assertEquals("192.168.0.20", r.resolve("MEDIABOX", hints)!!.address)
        assertEquals("100.101.102.103", r.resolve("MEDIABOX", hints, skip = setOf("192.168.0.20"))!!.address)
        assertNull(r.resolve("MEDIABOX", hints, skip = hints.toSet()))
    }

    @Test fun theWrongDeviceAtTheHomeAddressMakesItTryTheOtherOne() {
        // Someone else's Wi-Fi: another box holds the Shield's home address and answers, but refuses the sign-in.
        val r = resolver(up = setOf("192.168.0.20", "100.101.102.103"))
        val hints = listOf("192.168.0.20", "100.101.102.103")
        val first = r.resolve("MEDIABOX", hints)!!
        val opened = ArrayList<String>()
        val (at, what) = r.openAt(first, "MEDIABOX", hints, { it is IllegalAccessException }) { c ->
            opened += c.address
            if (c.address == "192.168.0.20") throw IllegalAccessException("sign-in refused") else "open"
        }
        assertEquals("100.101.102.103", at.address)
        assertEquals("open", what)
        assertEquals(listOf("192.168.0.20", "100.101.102.103"), opened)
        // The right device and a wrong password: every address says no, and the first one's answer is shown.
        val e = runCatching { r.openAt(first, "MEDIABOX", hints, { true }) { throw IllegalAccessException(it.address) } }.exceptionOrNull()!!
        assertEquals("192.168.0.20", e.message)
        // A dropped connection says nothing about whose address it is: nothing else is tried.
        val tried = ArrayList<String>()
        assertTrue(runCatching { r.openAt(first, "MEDIABOX", hints, { false }) { tried += it.address; throw java.io.IOException() } }.isFailure)
        assertEquals(listOf("192.168.0.20"), tried)
        // It opens at once: nothing else is asked.
        calls.clear()
        assertEquals(first, r.openAt(first, "MEDIABOX", hints, { true }) { "open" }.first)
        assertTrue(calls.isEmpty())
    }
}
