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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import io.github.patschgoo.anibox.debug.RouteUsed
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
    // audit PROD-003 (decision 10 A): the Device test (10 steps) shares these answers
    var deviceMode by remember { mutableStateOf(false) }
    if (deviceMode && data.device != null) {
        DeviceTestCard(data, tv, de, answers, { save(it) }, prefs) { deviceMode = false }
        return
    }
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
            if (data.device != null) QuietButton(stringResource(R.string.device_test_open)) { deviceMode = true }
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
                                if (a?.result != r) keepRoute(prefs, s.id, tv)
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
                listOf("Route used" to routeLines(prefs), "Device tests" to prefs.getString("tests", "").orEmpty(),
                    "Check my setup" to prefs.getString("setup", "").orEmpty()), Date().toString())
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

/** Decision 2 A (audit PROD-004): answering dt7/dt8 on the phone keeps the way the last episode came (RouteUsed). */
private fun keepRoute(prefs: android.content.SharedPreferences, id: String, tv: Boolean) {
    if (tv || id !in FullTest.AWAY) return
    val r = RouteUsed.last
    if (r.isNotEmpty()) prefs.edit().putString("route_$id", r).apply()
}

private fun routes(prefs: android.content.SharedPreferences): Map<String, String> =
    FullTest.AWAY.mapNotNull { id -> prefs.getString("route_$id", null)?.takeIf { it.isNotEmpty() }?.let { id to it } }.toMap()

private fun routeLines(prefs: android.content.SharedPreferences): String =
    routes(prefs).entries.sortedBy { it.key }.joinToString("\n") { "${it.key}: ${it.value}" }

/**
 * Audit PROD-003/PROD-002/PROD-004 (decisions 10 A, 1 A, 2 A): the Device test (10 steps). dt1-dt10 in one order
 * across the devices, each with a chip naming the device; a step of another device says where it is there and can be
 * answered here, so one report holds all ten. Opening it pauses automatic updates on this device until dt10 is
 * answered (Settings → AniBox → Updates says so and has Resume updates). The Tailscale steps come before dt7.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceTestCard(
    data: FullTest.Data, tv: Boolean, de: Boolean, answers: Map<String, FullTest.Answer>,
    save: (Map<String, FullTest.Answer>) -> Unit, prefs: android.content.SharedPreferences, onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val update = context.graph.update
    val upd by update.state.collectAsState()
    LaunchedEffect(Unit) { update.pauseForTest() } // only the first opening pauses; Resume updates stays resumed
    val steps = remember(data, tv, de) { FullTest.deviceSteps(data, tv, de) }
    val ts = remember(data, tv, de) { FullTest.tailscaleSteps(data, tv, de) }
    val before = data.device?.tailscaleBefore.orEmpty()
    val shownRoutes = remember(answers) { routes(prefs) }
    var said by remember { mutableStateOf<String?>(null) }
    val small = MaterialTheme.typography.bodySmall
    fun pick(s: FullTest.Step, r: FullTest.Result) {
        val a = answers[s.id]
        if (a?.result == r) { save(answers - s.id); return }
        keepRoute(prefs, s.id, tv)
        scope.launch {
            val tail = if (r == FullTest.Result.PROBLEM) withContext(Dispatchers.IO) { logTail(context) } else emptyList()
            save(answers + (s.id to FullTest.hand(r, a?.note.orEmpty(), tail)))
            if (s.id == FullTest.lastDeviceStep(data)) update.resumeAfterTest("dt10 is answered")
        }
    }
    Card {
        Kicker(stringResource(R.string.device_test_open))
        Gap(6)
        Text(stringResource(R.string.device_test_intro), style = small, color = AniColors.muted)
        Gap(6)
        val problems = steps.count { answers[it.step.id]?.result == FullTest.Result.PROBLEM }
        Text(stringResource(R.string.device_test_count, steps.count { it.step.id in answers }, steps.size) +
            if (problems > 0) " · " + context.resources.getQuantityString(R.plurals.full_test_problems, problems, problems) else "",
            style = MaterialTheme.typography.titleSmall, color = if (problems > 0) AniColors.orange else AniColors.text)
        if (upd.paused) Text(stringResource(R.string.device_test_paused, BuildConfig.VERSION_NAME), style = small, color = AniColors.orange)
        Gap(8)
        ButtonRow { QuietButton(stringResource(R.string.device_test_back)) { onBack() } }
        steps.forEachIndexed { i, d ->
            if (d.step.id == before && ts.isNotEmpty()) {
                Gap(14)
                Text(stringResource(R.string.device_test_tailscale), style = MaterialTheme.typography.titleSmall, color = AniColors.acc)
                Text(stringResource(R.string.device_test_tailscale_note), style = small, color = AniColors.muted)
                for (t in ts) DeviceStepRow("·", t, answers[t.step.id], de, "", { r -> pick(t.step, r) }) { n ->
                    answers[t.step.id]?.let { a -> save(answers + (t.step.id to a.copy(note = n.take(FullTest.NOTE_MAX), auto = false))) }
                }
            }
            DeviceStepRow("${i + 1}.", d, answers[d.step.id], de, shownRoutes[d.step.id].orEmpty(), { r -> pick(d.step, r) }) { n ->
                answers[d.step.id]?.let { a -> save(answers + (d.step.id to a.copy(note = n.take(FullTest.NOTE_MAX), auto = false))) }
            }
        }
        Gap(12)
        val copied = stringResource(R.string.check_copied)
        val noShare = stringResource(R.string.check_no_share)
        val report = {
            val v = BuildConfig.VERSION_NAME
            val pause = if (update.state.value.paused) "Test build $v: automatic updates paused for the device test."
                else "Test build $v: automatic updates are not paused."
            FullTest.deviceReport(v, if (tv) "TV" else "phone", steps, ts, before, answers, routes(prefs), pause, Date().toString())
        }
        ButtonRow {
            QuietButton(stringResource(R.string.check_copy)) {
                said = try {
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AniBox device test", report()))
                    copied
                } catch (_: Exception) { noShare }
            }
            QuietButton(stringResource(R.string.check_send)) {
                said = try { context.startActivity(SetupCheck.shareIntent(report())); null } catch (_: Exception) { noShare }
            }
            QuietButton(stringResource(R.string.first_test_reset)) {
                val ids = FullTest.deviceIds(data)
                save(answers.filterKeys { it !in ids })
                prefs.edit().also { e -> FullTest.AWAY.forEach { e.remove("route_$it") } }.apply()
                update.pauseForTest(again = true) // a new run: updates wait again
            }
        }
        DebugOnPhone("", "AniBox device test", report)
        said?.let { Gap(6); Text(it, style = small, color = AniColors.soft) }
    }
}

/** One step of the Device test: the device chip, where it is on another device, Works / Problem / Skip and a note. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DeviceStepRow(
    n: String, d: FullTest.DeviceStep, a: FullTest.Answer?, de: Boolean, route: String,
    onPick: (FullTest.Result) -> Unit, onNote: (String) -> Unit,
) {
    val s = d.step
    val small = MaterialTheme.typography.bodySmall
    Gap(12)
    Text("$n " + s.title(de), style = MaterialTheme.typography.titleSmall,
        color = if (a?.result == FullTest.Result.PROBLEM) AniColors.orange else AniColors.text)
    Text(d.chip + " · " + (listOf(s.id) + s.covers).joinToString(", "), style = small, color = AniColors.acc)
    Text(s.todo(de), style = small, color = AniColors.soft)
    if (!d.here && d.pickup.isNotEmpty()) Text(d.pickup, style = small, color = AniColors.muted)
    if (route.isNotEmpty() && a != null) Text(stringResource(R.string.device_test_route, route), style = small, color = AniColors.green)
    Gap(4)
    ButtonRow {
        if (d.here && s.goto.isNotEmpty()) QuietButton(stringResource(R.string.full_test_goto)) { SettingsNav.go(s.goto) }
        for ((r, label) in listOf(FullTest.Result.OK to R.string.first_test_ok, FullTest.Result.PROBLEM to R.string.first_test_problem, FullTest.Result.SKIP to R.string.first_test_skipped)) {
            FilterChip(
                selected = a?.result == r,
                onClick = { onPick(r) },
                label = { Text(stringResource(label)) },
                modifier = Modifier.focusRing(16.dp),
            )
        }
    }
    if (a != null) {
        OutlinedTextField(
            value = a.note,
            onValueChange = onNote,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(R.string.first_test_note)) },
            singleLine = true,
            colors = fieldColors(),
        )
        if (a.log.isNotEmpty()) Text(LocalContext.current.resources.getQuantityString(R.plurals.full_test_log, a.log.size, a.log.size), style = small, color = AniColors.muted)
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
