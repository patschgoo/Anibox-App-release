package io.github.patschgoo.anibox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.BuildConfig
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.debug.CheckState
import io.github.patschgoo.anibox.debug.DebugLog
import io.github.patschgoo.anibox.debug.DebugReport
import io.github.patschgoo.anibox.debug.DeviceTests
import io.github.patschgoo.anibox.debug.FullTest
import io.github.patschgoo.anibox.debug.SetupCheck
import io.github.patschgoo.anibox.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date
import java.util.Locale

/**
 * Tools and fixes → Full test (0.67.0, map I60): one step per item of the home checklist this device can test, with
 * Take me there, Works / Problem / Skip and a note. "Run automatic checks" runs Check my setup and every device test
 * and answers the steps those cover. A Problem keeps the last lines of the log. One report with the device tests and
 * Check my setup at the end (Copy, Send, QR code on a TV). Only this app's own settings file keeps the answers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullTestCard() {
    val context = LocalContext.current
    val tv = LocalTv.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("full_test", Context.MODE_PRIVATE) }
    val data = remember { runCatching { FullTest.parse(context.assets.open("fulltest_steps.json").use { it.readBytes().toString(Charsets.UTF_8) }) }.getOrNull() }
    val steps = remember(tv, data) { data?.let { FullTest.stepsFor(it, tv) } ?: emptyList() }
    val de = stringResource(R.string.full_test_lang) == "de"
    var answers by remember { mutableStateOf(FullTest.decode(prefs.getString("answers", null))) }
    var open by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf<String?>(null) }
    var run by remember { mutableStateOf<io.github.patschgoo.anibox.debug.CheckRun?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    fun save(a: Map<String, FullTest.Answer>) { answers = a; prefs.edit().putString("answers", FullTest.encode(a)).apply() }
    val small = MaterialTheme.typography.bodySmall
    if (data == null) return
    Card {
        Kicker(stringResource(R.string.full_test_kicker))
        Gap(6)
        Text(stringResource(R.string.full_test_intro), style = small, color = AniColors.muted)
        Gap(6)
        val problems = steps.count { answers[it.id]?.result == FullTest.Result.PROBLEM }
        Text(stringResource(R.string.first_test_count, steps.count { it.id in answers }, steps.size) +
            if (problems > 0) " · " + context.resources.getQuantityString(R.plurals.full_test_problems, problems, problems) else "",
            style = MaterialTheme.typography.titleSmall, color = if (problems > 0) AniColors.orange else AniColors.text)
        Gap(8)
        val stepNames = mapOf("setup" to stringResource(R.string.full_test_step_setup), "devicetests" to stringResource(R.string.full_test_step_tests))
        ButtonRow {
            PrimaryButton(running?.let { stringResource(R.string.full_test_running, stepNames[it] ?: it) } ?: stringResource(R.string.full_test_auto), enabled = running == null) {
                running = "setup"
                scope.launch {
                    val found = HashMap<String, List<String>>()
                    val (setupReport, testsText) = withContext(Dispatchers.IO) {
                        // 0.67.1: percent and time left over Check my setup and every device test
                        val r = io.github.patschgoo.anibox.debug.CheckRun(java.io.File(context.filesDir, io.github.patschgoo.anibox.debug.CheckRun.FILE),
                            listOf("setup") + DeviceTests.Test.entries.map { it.key })
                        withContext(Dispatchers.Main) { run = r }
                        r.step("setup")
                        val english = englishContext(context)
                        val setup = try {
                            val lines = SetupCheck.run(context)
                            found["setup"] = lines.filter { it.state == CheckState.PROBLEM }.map { "${it.title.text(english)}: ${it.detail.text(english)}" }
                            SetupCheck.report(context, lines)
                        } catch (e: Throwable) {
                            DebugLog.w("fulltest", "Check my setup failed", e)
                            found["setup"] = listOf("Check my setup stopped: ${e.javaClass.simpleName}")
                            ""
                        }
                        withContext(Dispatchers.Main) { running = "devicetests" }
                        val text = try {
                            DeviceTests.run(context, DeviceTests.Test.entries.toList()) { t -> r.step(t.key) }
                        } catch (e: Throwable) {
                            DebugLog.w("fulltest", "Device tests failed", e)
                            "The tests stopped: ${e.javaClass.simpleName}"
                        }
                        r.done()
                        found["devicetests"] = FullTest.problemLines(text, data.problem) + FullTest.softLines(text)
                        val network = FullTest.section(text, DeviceTests.Test.NETWORK.title)
                        found["linking"] = FullTest.problemLines(network, data.problem) + FullTest.softLines(network)
                        // like Device tests: also into the AniBox Sync folder, for the PC's Test report from all devices
                        runCatching { context.graph.sync.saveReport(text.toByteArray()) }
                        setup to text
                    }
                    val tail = withContext(Dispatchers.IO) { logTail(context) }
                    prefs.edit().putString("setup", setupReport).putString("tests", testsText).apply()
                    save(FullTest.applyAuto(steps, answers, found) { tail })
                    DebugLog.i("fulltest", "Automatic checks done: " + found.entries.joinToString { "${it.key} ${it.value.size} problem(s)" })
                    running = null
                    run = null
                    open = true
                }
            }
            QuietButton(stringResource(if (open) R.string.first_test_close else R.string.full_test_open)) { open = !open }
        }
        run?.let { r -> if (running != null) { Gap(8); CheckRunLine(r, stringResource(R.string.full_test_running, running?.let { n -> stepNames[n] ?: n }.orEmpty())) } }
        if (open) {
            steps.forEachIndexed { i, s ->
                val a = answers[s.id]
                Gap(12)
                Text("${i + 1}. " + s.title(de), style = MaterialTheme.typography.titleSmall,
                    color = if (a?.result == FullTest.Result.PROBLEM) AniColors.orange else AniColors.text)
                Text((listOf(s.id) + s.covers).joinToString(", ") +
                    (if (s.auto.isNotEmpty()) " · " + stringResource(if (a?.auto == true) R.string.full_test_checked else R.string.full_test_automatic) else ""),
                    style = small, color = AniColors.muted)
                Text(s.todo(de), style = small, color = AniColors.soft)
                Gap(4)
                ButtonRow {
                    if (s.goto.isNotEmpty()) QuietButton(stringResource(R.string.full_test_goto)) { SettingsNav.go(s.goto) }
                    for ((r, label) in listOf(FullTest.Result.OK to R.string.first_test_ok, FullTest.Result.PROBLEM to R.string.first_test_problem, FullTest.Result.SKIP to R.string.first_test_skipped)) {
                        FilterChip(
                            selected = a?.result == r,
                            onClick = {
                                if (a?.result == r) save(answers - s.id)
                                else if (r == FullTest.Result.PROBLEM) {
                                    // the debug info right away: the log as it is now
                                    scope.launch {
                                        val tail = withContext(Dispatchers.IO) { logTail(context) }
                                        save(answers + (s.id to FullTest.hand(r, a?.note.orEmpty(), tail)))
                                    }
                                } else save(answers + (s.id to FullTest.hand(r, a?.note.orEmpty())))
                            },
                            label = { Text(stringResource(label)) },
                            modifier = Modifier.focusRing(16.dp),
                        )
                    }
                }
                if (a != null) {
                    OutlinedTextField(
                        value = a.note,
                        onValueChange = { save(answers + (s.id to a.copy(note = it.take(FullTest.NOTE_MAX), auto = false))) },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(stringResource(R.string.first_test_note)) },
                        singleLine = true,
                        colors = fieldColors(),
                    )
                    if (a.log.isNotEmpty()) Text(context.resources.getQuantityString(R.plurals.full_test_log, a.log.size, a.log.size), style = small, color = AniColors.muted)
                }
            }
        }
        Gap(12)
        val copied = stringResource(R.string.check_copied)
        val noShare = stringResource(R.string.check_no_share)
        val report = {
            FullTest.report(BuildConfig.VERSION_NAME, if (tv) "TV" else "phone", steps, answers,
                listOf("Device tests" to prefs.getString("tests", "").orEmpty(), "Check my setup" to prefs.getString("setup", "").orEmpty()), Date().toString())
        }
        ButtonRow {
            QuietButton(stringResource(R.string.check_copy)) {
                said = try {
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AniBox full test", report()))
                    copied
                } catch (_: Exception) { noShare }
            }
            QuietButton(stringResource(R.string.check_send)) {
                said = try { context.startActivity(SetupCheck.shareIntent(report())); null } catch (_: Exception) { noShare }
            }
            QuietButton(stringResource(R.string.first_test_reset)) {
                save(emptyMap())
                prefs.edit().remove("setup").remove("tests").apply()
            }
        }
        // on a TV, the report by QR code to the phone
        DebugOnPhone("", "AniBox full test", report)
        said?.let { Gap(6); Text(it, style = small, color = AniColors.soft) }
    }
}

/** This app's texts in English, for the report's problem lines. */
private fun englishContext(context: Context): Context =
    context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) })

/** The last lines of this run's log, keys and names taken out (kept with a Problem). Call it off the screen's thread. */
private fun logTail(context: Context): List<String> {
    val names = runCatching { DebugReport.Placeholders().apply { learn(context.graph) } }.getOrNull()
    return DebugLog.recent().takeLast(FullTest.LOG_LINES).map { line ->
        val s = DebugLog.scrub(line)
        (names?.scrub(s) ?: s).take(300)
    }
}
