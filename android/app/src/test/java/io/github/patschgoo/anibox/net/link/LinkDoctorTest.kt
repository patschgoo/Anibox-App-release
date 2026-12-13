package io.github.patschgoo.anibox.net.link

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkDoctorTest {
    private fun input(linked: Boolean, running: Boolean, port: Int) = LinkDoctor.Input(
        on = true, running = running, port = port, linked = linked, meetingPoint = true, meetingOk = false, meetingError = "",
        router = "", askedForPort = false, devices = emptyList(), batteryOptimized = null, now = 0L,
    )

    @Test fun nothingLinkedYetIsNoProblem() {
        // 0.62.1: the Shield's and phone's reports showed FAIL port / FAIL meeting while no device was linked
        val c = LinkDoctor.checks(input(linked = false, running = false, port = 0))
        assertEquals(listOf(LinkDoctor.ON, LinkDoctor.NO_DEVICES), c.map { it.id })
        assertEquals(null, LinkDoctor.first(c))
    }

    @Test fun linkedButNotRunningIsAProblem() {
        val c = LinkDoctor.checks(input(linked = true, running = false, port = 0))
        assertEquals(LinkDoctor.PORT, LinkDoctor.first(c)?.id)
    }

    @Test fun routerAndBatteryAreNotFixThisFirst() {
        // 0.71.0: the Shield said "Fix this first: router" and the phone "battery" while every device was reached
        val c = LinkDoctor.checks(input(linked = true, running = true, port = 49660).copy(
            meetingOk = true, router = "refused", askedForPort = true, batteryOptimized = true,
            devices = listOf(LinkDoctor.Device("PC", true, 0L, "home")),
        ))
        assertEquals(null, LinkDoctor.first(c))
        assertEquals(2, c.count { LinkDoctor.soft(it) })
    }

    @Test fun meetingPointCountsForHalfAnHour() {
        assertEquals(true, LinkDoctor.meetingFresh(1000.0, 1000.0 + 29 * 60))
        assertEquals(false, LinkDoctor.meetingFresh(1000.0, 1000.0 + 31 * 60))
        assertEquals(false, LinkDoctor.meetingFresh(0.0, 10.0))
    }

    @Test fun anotherLinkVersionNamesTheOlderSide() {
        // audit INT-009: "This device runs an older AniBox, update it" when the other speaks a newer AniBox Link
        val base = input(linked = true, running = true, port = 49660).copy(meetingOk = true)
        val newer = LinkDoctor.checks(base.copy(devices = listOf(LinkDoctor.Device("PC", false, 0L, "offline", otherVersion = 4))), myVersion = 3)
        assertEquals(LinkDoctor.VERSION_HERE, newer.last().id)
        assertEquals(LinkDoctor.VERSION_HERE, LinkDoctor.first(newer)?.id)
        val older = LinkDoctor.checks(base.copy(devices = listOf(LinkDoctor.Device("Shield", false, 0L, "offline", otherVersion = 2))), myVersion = 3)
        assertEquals(LinkDoctor.VERSION, older.last().id)
        assertEquals("Shield", older.last().arg)
        val line = LinkDoctor.reportLine(LinkDoctor.VERSION_HERE, false, "PC")
        assertEquals(true, line.contains("this device runs an older AniBox, update it"))
        // reached now: no version line, whatever it sent before
        val fine = LinkDoctor.checks(base.copy(devices = listOf(LinkDoctor.Device("PC", true, 0L, "home", otherVersion = 4))), myVersion = 3)
        assertEquals(LinkDoctor.DEVICE, fine.last().id)
    }
}
