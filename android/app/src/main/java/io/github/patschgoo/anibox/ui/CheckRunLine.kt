package io.github.patschgoo.anibox.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.patschgoo.anibox.debug.CheckRun
import kotlinx.coroutines.delay

/** 0.67.1: the bar, percent, step and time left of a running check ([CheckRun]), redrawn twice a second. */
@Composable
fun CheckRunLine(run: CheckRun, phase: String) {
    var snap by remember(run) { mutableStateOf(run.progress.snapshot()) }
    LaunchedEffect(run) {
        while (true) {
            snap = run.progress.snapshot()
            delay(500)
        }
    }
    LoadLine(phase, snap.percent, snap.left, snap.about, snap.step, snap.steps)
}
