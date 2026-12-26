package io.github.patschgoo.anibox.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressRoleTest {
    @Test fun onlyAddressesAreOffered() {
        assertTrue(AddressRole.offered("192.168.0.26"))
        assertTrue(AddressRole.offered(" 100.101.102.103 "))
        assertFalse(AddressRole.offered("SHIELD"))
    }

    @Test fun guessByRange() {
        assertEquals(AddressRole.HOME, AddressRole.guess("192.168.0.26"))
        assertEquals(AddressRole.TAILSCALE, AddressRole.guess("100.101.102.103"))
    }

    @Test fun readsWhichFieldHoldsIt() {
        assertEquals(AddressRole.HOME, AddressRole.of("192.168.0.26", "192.168.0.26", ""))
        assertEquals(AddressRole.TAILSCALE, AddressRole.of("192.168.0.26", "", "192.168.0.26"))
        assertEquals(AddressRole.NEITHER, AddressRole.of("192.168.0.26", "192.168.0.9", "100.101.102.103"))
    }

    @Test fun pickingMovesTheAddressAndKeepsTheRest() {
        val h = "192.168.0.26"
        assertEquals(h to "100.101.102.103", AddressRole.apply(AddressRole.HOME, h, "", "100.101.102.103"))
        assertEquals("" to h, AddressRole.apply(AddressRole.TAILSCALE, h, h, ""))
        assertEquals("192.168.0.9" to h, AddressRole.apply(AddressRole.TAILSCALE, h, "192.168.0.9", ""))
        assertEquals("" to "100.101.102.103", AddressRole.apply(AddressRole.NEITHER, h, h, "100.101.102.103"))
    }
}
