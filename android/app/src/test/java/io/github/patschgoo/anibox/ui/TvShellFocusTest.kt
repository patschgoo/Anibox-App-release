package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 0.79.0: the remote's focus on the TV frame (Robolectric screenshots never show the focus ring, so this checks it).
 * The user's reports: Left from Play went down to "More in Discover"; pressed buttons sent the focus to Home.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w960dp-h540dp-land")
class TvShellFocusTest {
    @get:Rule val compose = createComposeRule()

    private fun Modifier.spot(tag: String) = this.testTag(tag).focusRing().focusable()

    private fun shell(page: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            val im = LocalInputModeManager.current
            LaunchedEffect(Unit) { im.requestInputMode(InputMode.Keyboard) }
            CompositionLocalProvider(LocalTv provides true) {
                TvShell(menu = { f ->
                    Column(Modifier.width(160.dp)) {
                        Spacer(Modifier.height(60.dp))
                        Text("Home", Modifier.focusRequester(f).spot("home").size(140.dp, 40.dp))
                        Text("Search", Modifier.spot("search").size(140.dp, 40.dp))
                    }
                }) { page() }
            }
        }
    }

    @Test fun leftFromPlayGoesToTheMenu() {
        shell {
            LazyColumn {
                item {
                    Row(Modifier.padding(16.dp)) {
                        Spacer(Modifier.size(100.dp, 140.dp)) // the poster: not focusable
                        Text("Play", Modifier.spot("play").size(90.dp, 40.dp))
                        Text("Episodes", Modifier.spot("episodes").size(90.dp, 40.dp))
                    }
                }
                item { Spacer(Modifier.height(200.dp)) }
                item { Text("More in Discover", Modifier.padding(start = 8.dp).spot("more").size(140.dp, 40.dp)) }
            }
        }
        compose.onNodeWithTag("play").requestFocus()
        compose.onNodeWithTag("play").assertIsFocused()
        compose.onNodeWithTag("play").performKeyInput { pressKey(Key.DirectionLeft) }
        compose.waitForIdle()
        compose.onNodeWithTag("home").assertIsFocused()
        // Right goes back to Play
        compose.onNodeWithTag("home").performKeyInput { pressKey(Key.DirectionRight) }
        compose.waitForIdle()
        compose.onNodeWithTag("play").assertIsFocused()
    }

    @Test fun leftStaysInItsRow() {
        shell {
            Row(Modifier.padding(16.dp)) {
                Text("Play", Modifier.spot("play").size(90.dp, 40.dp))
                Text("Episodes", Modifier.spot("episodes").size(90.dp, 40.dp))
            }
        }
        compose.onNodeWithTag("episodes").requestFocus()
        compose.onNodeWithTag("episodes").performKeyInput { pressKey(Key.DirectionLeft) }
        compose.waitForIdle()
        compose.onNodeWithTag("play").assertIsFocused()
    }

    @Test fun aButtonThatGoesAwayLeavesTheFocusOnThePage() {
        var checking by mutableStateOf(false)
        shell {
            Column(Modifier.padding(16.dp)) {
                Text("About", Modifier.spot("about").size(200.dp, 40.dp))
                if (checking) Text("Looking …", Modifier.size(200.dp, 40.dp))
                else Text("Look for an update", Modifier.spot("check").size(200.dp, 40.dp))
                Spacer(Modifier.height(20.dp))
                Text("Licences", Modifier.spot("licences").size(200.dp, 40.dp))
            }
        }
        compose.onNodeWithTag("check").requestFocus()
        compose.onNodeWithTag("check").performKeyInput { pressKey(Key.Enter) }
        checking = true
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        // nearest on the page, never Home in the menu
        compose.onNodeWithTag("about").assertIsFocused()
    }

    @Test fun aButtonThatTurnsOffKeepsTheFocus() {
        var busy by mutableStateOf(false)
        shell {
            Column(Modifier.padding(16.dp)) {
                Text("About", Modifier.spot("about").size(200.dp, 40.dp))
                PrimaryButton("Scan now", Modifier.testTag("scan"), enabled = !busy) { busy = true }
            }
        }
        compose.onNodeWithTag("scan").requestFocus()
        compose.onNodeWithTag("scan").assertIsFocused()
        busy = true
        compose.waitForIdle()
        compose.onNodeWithTag("scan").assertIsFocused()
    }
}
