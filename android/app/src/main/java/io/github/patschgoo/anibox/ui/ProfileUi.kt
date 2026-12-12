package io.github.patschgoo.anibox.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.data.LookPrefs
import io.github.patschgoo.anibox.extras.WatchStats
import io.github.patschgoo.anibox.sync.ProfileInfo
import io.github.patschgoo.anibox.sync.ProfileLook
import java.text.DateFormat
import java.util.Date

/*
 * How a profile looks on the phone and the TV (0.30.0, the PC's 1.55 ideas from Frostbox): the photo as avatar
 * with its frame, the banner, the greeting on Home and the profile page with a few numbers and the look.
 * Photo, frame, banner and colour are picked on the PC; light/dark, text size and Simple mode here too.
 */

private val Gold = Color(0xFFF0C674)
private val Frost = Color(0xFFDDF3FF)

/** The profile's own colour, or AniBox's blue. */
fun profileColor(p: ProfileInfo?): Color = p?.look?.color?.let { AniLook.parse(it) } ?: DarkPalette.acc

/** A poster-folder picture (photo, banner) as a bitmap, or null while there's none. */
@Composable
private fun picture(name: String): ImageBitmap? {
    val loader = LocalPosters.current
    val image by produceState(if (name.isEmpty()) null else PosterMemory.get(name), name) {
        if (name.isNotEmpty() && value == null) value = loader.load(name)
    }
    return image
}

/** The round avatar: the photo, else the emoji (or a person symbol) on the profile's colour, in its frame. */
@Composable
fun Avatar(p: ProfileInfo?, size: Dp, modifier: Modifier = Modifier) {
    val look = p?.look ?: ProfileLook()
    val color = profileColor(p)
    val ring = when (look.frame) { "gold" -> Gold; "frost" -> Frost; "none" -> null; else -> color }
    val photo = picture(look.photo)
    val w = if (size >= 72.dp) 3.dp else 2.dp
    Box(
        modifier.size(size).then(if (ring != null) Modifier.border(w, ring, CircleShape).padding(w + 2.dp) else Modifier)
            .clip(CircleShape).background(lerp(color, Color.Black, 0.55f)),
        contentAlignment = Alignment.Center,
    ) {
        if (photo != null) {
            Image(photo, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            val emoji = p?.emoji?.ifEmpty { null }
            // No emoji: a person symbol, not the name's first letter (user, 2026-12-01; same as the PC)
            if (emoji != null) Text(emoji, color = Color.White, style = if (size >= 72.dp) MaterialTheme.typography.displaySmall else MaterialTheme.typography.titleMedium)
            else Icon(Icons.Filled.Person, contentDescription = null, tint = Color.White, modifier = Modifier.fillMaxSize(0.62f))
        }
    }
}

/** The banner presets (the PC's profiles.css), made from gradients; "picture" uses the profile's own picture. */
fun bannerBrush(banner: String, color: Color): Brush = when (banner) {
    "aurora" -> Brush.linearGradient(listOf(Color(0xFF1C5A47), Color(0xFF0C1A22), Color(0xFF3F3670), Color(0xFF070B12)))
    "ice" -> Brush.linearGradient(listOf(Color(0xFF2D6C8C), Color(0xFF12304A), Color(0xFF0A1826)))
    "night" -> Brush.verticalGradient(listOf(Color(0xFF0A1030), Color(0xFF05070F)))
    "ember" -> Brush.linearGradient(listOf(Color(0xFF1A0E0A), Color(0xFF5A2410), Color(0xFF7A2E22)))
    "sakura" -> Brush.linearGradient(listOf(Color(0xFF2A1222), Color(0xFF6E2E55), Color(0xFF120A12)))
    else -> Brush.linearGradient(listOf(lerp(color, Color(0xFF0B1018), 0.55f), Color(0xFF0B1018)))
}

/** The profile's banner behind [content] (white text on it, like the PC). */
@Composable
fun BannerBox(p: ProfileInfo?, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val look = p?.look ?: ProfileLook()
    val pic = if (look.banner == "picture") picture(look.bannerPicture) else null
    val shape = RoundedCornerShape(18.dp)
    Box(modifier.clip(shape).background(bannerBrush(look.banner, profileColor(p))).border(1.dp, Color.White.copy(alpha = 0.08f), shape)) {
        if (pic != null) {
            Image(pic, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(listOf(Color(0xD105070C), Color(0x5905070C)))))
        }
        if (look.banner == "night") Stars(Modifier.matchParentSize())
        content()
    }
}

@Composable
private fun Stars(modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val pts = listOf(0.2f to 0.3f, 0.6f to 0.2f, 0.8f to 0.6f, 0.35f to 0.7f, 0.9f to 0.25f, 0.12f to 0.8f, 0.5f to 0.5f, 0.72f to 0.85f)
        for ((x, y) in pts) drawCircle(Color.White.copy(alpha = 0.8f), radius = 1.5.dp.toPx(), center = androidx.compose.ui.geometry.Offset(size.width * x, size.height * y))
    }
}

/** "Good evening" by the time of day (the PC's words). */
fun greetingRes(hour: Int): Int = when (hour) {
    in 5..10 -> R.string.greet_morning
    in 11..16 -> R.string.greet_day
    in 17..21 -> R.string.greet_evening
    else -> R.string.greet_night
}

/** Home's greeting: the banner with the avatar and "Good evening, Mia"; opens the profile page. */
@Composable
fun Greeting(p: ProfileInfo, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
    val hello = stringResource(greetingRes(hour))
    // The first profile is called "Me" until someone names it: then just the greeting
    val named = p.name.isNotBlank() && !p.name.equals("Me", ignoreCase = true)
    BannerBox(p, modifier.fillMaxWidth().focusRing(18.dp).clickable(onClick = onOpen)) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(p, tvOr(56, 48))
            HGap(14)
            Column {
                Text(if (named) "$hello, ${p.name}" else hello, style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.profile_open), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.75f))
            }
        }
    }
}

/** Settings' first row: your avatar and name, opens the profile page. */
@Composable
fun ProfileRow(p: ProfileInfo, onOpen: () -> Unit) {
    Card {
        Row(Modifier.fillMaxWidth().focusRing(12.dp, inset = true).clickable(onClick = onOpen), verticalAlignment = Alignment.CenterVertically) {
            Avatar(p, 44.dp)
            HGap(12)
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium, color = AniColors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.profile_open), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            }
        }
    }
}

/**
 * Settings → AniBox → Look: light or dark and text size for this profile, and (0.51.0) one switch "Show newer and
 * advanced settings" in place of Simple mode + Labs ([advanced] = Labs on and Simple mode off; MainActivity sets both).
 */
@Composable
fun LookCard(look: LookPrefs, advanced: Boolean, onLook: (LookPrefs) -> Unit, onAdvanced: (Boolean) -> Unit) {
    Card {
        Kicker(stringResource(R.string.look_kicker))
        Gap(6)
        Text(stringResource(R.string.look_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        Gap(10)
        Text(stringResource(R.string.look_colours), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Gap(6)
        ChoiceChips(listOf("dark" to stringResource(R.string.look_dark), "light" to stringResource(R.string.look_light), "system" to stringResource(R.string.look_system)), look.theme) {
            onLook(look.copy(theme = it))
        }
        Gap(12)
        Text(stringResource(R.string.look_text), style = MaterialTheme.typography.titleSmall, color = AniColors.text)
        Gap(6)
        ChoiceChips(listOf("normal" to stringResource(R.string.look_normal), "large" to stringResource(R.string.look_large), "larger" to stringResource(R.string.look_larger)), look.text) {
            onLook(look.copy(text = it))
        }
        Gap(12)
        SwitchRow(stringResource(R.string.look_simple), stringResource(R.string.look_simple_note), advanced, onAdvanced)
    }
}

/** Your profile page (the PC's #/me): banner, avatar, since when, a few numbers, the look. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(p: ProfileInfo?, stats: WatchStats, onBack: () -> Unit, onSettings: (() -> Unit)?,
                  /** Audit item 6 A: "Switch profile" (Who's watching); a kids profile has no Settings to do it from. */
                  onSwitch: (() -> Unit)? = null,
                  /** 0.86.0 (kids lock 12 A): a grown-up changes their own PIN here. */
                  pinCard: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(modifier = Modifier.focusRing(24.dp), onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back), tint = AniColors.text)
            }
            Text(stringResource(R.string.profile_title), style = MaterialTheme.typography.headlineSmall, color = AniColors.text, modifier = Modifier.weight(1f))
        }
        BannerBox(p, Modifier.fillMaxWidth().heightIn(min = 170.dp)) {
            Row(Modifier.padding(22.dp).align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
                Avatar(p, tvOr(110, 88))
                HGap(18)
                Column {
                    Text(stringResource(R.string.profile_kicker), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.8f))
                    Text(p?.name ?: "", style = MaterialTheme.typography.headlineMedium, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val since = p?.look?.since ?: 0.0
                    if (since > 0) {
                        Text(stringResource(R.string.profile_since, DateFormat.getDateInstance(DateFormat.LONG).format(Date((since * 1000).toLong()))),
                            style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat(stats.episodes.toString(), stringResource(R.string.profile_episodes))
            Stat(if (stats.hours < 10) "%.1f".format(stats.hours) else stats.hours.toInt().toString(), stringResource(R.string.profile_hours))
            Stat(stats.finished.toString(), stringResource(R.string.profile_finished))
            Stat(stats.streak.toString(), stringResource(R.string.profile_streak))
        }
        pinCard?.invoke()
        // 0.51.0: the look lives in one place, Settings → AniBox (History of changes: Settings → Tools and fixes)
        if (onSwitch != null) QuietButton(stringResource(R.string.profile_switch), Modifier.focusRing(), onClick = onSwitch)
        if (onSettings != null) {
            Text(stringResource(R.string.profile_on_pc), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
            QuietButton(stringResource(R.string.settings_look_where), Modifier.focusRing(), onClick = onSettings)
            Text(stringResource(R.string.settings_look_where_note), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        } else {
            Text(stringResource(R.string.profile_kids_no_settings), style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
        }
    }
}

@Composable
private fun Stat(big: String, label: String) {
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.widthIn(min = 140.dp).clip(shape).background(AniColors.s1).border(1.dp, AniColors.line, shape).padding(horizontal = 18.dp, vertical = 14.dp)) {
        Text(big, style = MaterialTheme.typography.headlineMedium, color = AniColors.text)
        Text(label, style = MaterialTheme.typography.bodySmall, color = AniColors.muted)
    }
}
