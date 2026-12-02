package io.github.patschgoo.anibox.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.AppSettings
import io.github.patschgoo.anibox.library.Spoilers
import io.github.patschgoo.anibox.sync.LanguagePrefs

/**
 * Labs and spoiler-free mode as the screens see them right now (0.35.0, like the PC's 1.63). MainActivity sets
 * [on] and [spoilerFree] from the settings (this device's choice, else the PC's); Labs off hides the newer
 * features' buttons (movie night, Surprise me, More like this, Where to watch, picture upscaling, 24 Hz …).
 */
object Labs {
    var on by mutableStateOf(true)
    var spoilerFree by mutableStateOf(false)

    /** Episodes revealed with "Show" while spoiler-free mode is on (until the app closes). */
    val revealed = mutableStateMapOf<String, Boolean>()

    /** Title, picture and description of this episode stay hidden. */
    fun hides(key: String, watched: Boolean): Boolean = Spoilers.hide(spoilerFree, watched, revealed[key] == true)
}

/** Settings → Look: the Labs switch and, while Labs is on, spoiler-free mode. */
@Composable
fun LabsCard(settings: AppSettings, pc: LanguagePrefs?, version: Int) {
    val labs = remember(version, pc) { settings.labsOn(pc) }
    val spoil = remember(version, pc) { settings.spoilerFree(pc) }
    Card {
        Kicker(stringResource(R.string.labs_kicker))
        Gap(8)
        SwitchRow(stringResource(R.string.labs_title), stringResource(R.string.labs_note), labs) { v ->
            settings.labsMode = if (v) "on" else "off"
            Labs.on = v
        }
        if (labs) {
            SwitchRow(stringResource(R.string.labs_spoiler), stringResource(R.string.labs_spoiler_note), spoil) { v ->
                settings.spoilerMode = if (v) "on" else "off"
                Labs.spoilerFree = v
                Labs.revealed.clear()
            }
        }
    }
}
