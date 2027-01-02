package io.github.patschgoo.anibox.net

import io.github.patschgoo.anibox.sync.SyncTarget
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.net.ServerSocket

/**
 * 0.90.0: on Android InetAddress.getLoopbackAddress() is ::1, and everything that plays or links over AniBox Link asks
 * 127.0.0.1. Java on a computer answers 127.0.0.1, so no other test can see it: this one reads the code.
 */
class LoopbackTest {
    @Test fun nobodyAsksAndroidForItsLoopback() {
        val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val bad = main.walkTopDown().filter { it.extension == "kt" && it.name != "Loopback.kt" }
            .filter { f -> f.readLines().any { l -> "getLoopbackAddress()" in l && !l.trim().startsWith("*") && !l.trim().startsWith("//") } }
            .map { it.name }.toList()
        assertEquals("use Loopback.V4", emptyList<String>(), bad)
        assertEquals("127.0.0.1", Loopback.V4.hostAddress)
    }

    private fun device(port: Int, host: String = "127.0.0.1") = NearbyDevice("pc-1", "PC", NearbyInfo.KIND_PC, host, null as SyncTarget?, askPort = port)

    /** One PC announced with two addresses: the one that answers is asked. */
    @Test fun anAddressThatLeadsNowhereIsPassedOver() {
        ServerSocket(0, 4, Loopback.V4).use { s ->
            val gone = ServerSocket(0, 1, Loopback.V4).use { it.localPort }
            val good = device(s.localPort)
            val other = device(s.localPort).copy(id = "pc-2")
            assertEquals(good, LinkAsk.answering(device(gone), listOf(other, good), 500))
            assertEquals(device(gone), LinkAsk.answering(device(gone), emptyList(), 500)) // only one: asked as before
        }
    }

    @Test fun `a device on two networks names both addresses`() {
        val ips = listOf("192.168.1.21", "192.168.1.20", "100.101.102.103")
        val txt = NearbyInfo.txt("tv1", NearbyInfo.KIND_TV, "Shield", "0.90.0", null, askPort = 4567, ips = ips)
        assertEquals("192.168.1.20,192.168.1.21", txt["ips"])
        assertEquals(null, NearbyInfo.txt("tv1", NearbyInfo.KIND_TV, "Shield", "0.90.0", null, askPort = 4567, ips = ips.take(1))["ips"])
    }
}
