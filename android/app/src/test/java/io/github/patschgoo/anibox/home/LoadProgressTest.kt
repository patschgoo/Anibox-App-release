package io.github.patschgoo.anibox.home

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The PC's cases (app/tests/shared/loadprogress.json): both apps give the same percent and time left. */
class LoadProgressTest {
    private fun shared(): JSONObject {
        val f = listOf("../../app/tests/shared/loadprogress.json", "../app/tests/shared/loadprogress.json", "app/tests/shared/loadprogress.json")
            .map { File(it) }.first { it.exists() }
        return JSONObject(f.readText())
    }

    @Test fun sharedCases() {
        val cases = shared().getJSONArray("cases")
        for (c in 0 until cases.length()) {
            val case = cases.getJSONObject(c)
            var t = 0L
            val steps = case.getJSONArray("steps").let { a -> (0 until a.length()).map { a.getJSONArray(it).let { s -> s.getString(0) to s.getDouble(1) } } }
            val tim = case.getJSONObject("timings").let { o -> o.keys().asSequence().associateWith { o.getDouble(it) } }
            val lp = LoadProgress(steps, tim) { t }
            val events = case.getJSONArray("events")
            for (e in 0 until events.length()) {
                val ev = events.getJSONObject(e)
                t = (ev.getDouble("t") * 1000).toLong()
                if (ev.getString("do") == "start") lp.start(ev.getString("key"))
                else lp.update(ev.getDouble("done"), ev.getDouble("total"), ev.optBoolean("about", false))
                val snap = lp.snapshot()
                val expect = ev.optJSONObject("expect") ?: continue
                val label = "${case.getString("name")} @ ${ev.get("t")}"
                for (k in expect.keys()) {
                    val want: Any? = if (expect.isNull(k)) null else expect.get(k)
                    val got: Any? = when (k) {
                        "percent" -> snap.percent
                        "left" -> snap.left
                        "about" -> snap.about
                        "step" -> snap.step
                        "steps" -> snap.steps
                        else -> error(k)
                    }
                    assertEquals("$label $k", want, got)
                }
            }
        }
    }

    @Test fun leftTexts() {
        val a = shared().getJSONArray("left_text")
        for (i in 0 until a.length()) {
            val pair = a.getJSONArray(i)
            val left = if (pair.isNull(0)) null else pair.getInt(0)
            assertEquals("$left", pair.getString(1), LoadProgress.leftText(left))
        }
    }

    @Test fun timingsRoundTrip() {
        val d = Files.createTempDirectory("lp").toFile()
        val f = File(d, "t.json")
        assertEquals(0, LoadProgress.load(f).files)
        LoadProgress.save(f, LoadProgress.Timings(mapOf("read" to 4.0), 10))
        assertEquals(10, LoadProgress.load(f).files)
        assertEquals(4.0, LoadProgress.load(f).steps["read"]!!, 0.0)
        assertEquals(mapOf("read" to 16.0, "match" to 3.0), LoadProgress.merge(mapOf("read" to 10.0), mapOf("read" to 20.0, "match" to 3.0)))
        d.deleteRecursively()
    }
}
