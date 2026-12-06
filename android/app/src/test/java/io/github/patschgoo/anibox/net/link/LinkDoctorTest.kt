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
}
