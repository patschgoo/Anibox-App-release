package io.github.patschgoo.anibox.player

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.patschgoo.anibox.R
import io.github.patschgoo.anibox.extras.ChCard
import io.github.patschgoo.anibox.extras.ChNextCard
import kotlinx.coroutines.delay
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.random.Random

/** What the channel puts over the picture (made by [PlayerActivity] from the channel's options, drawn by [ChannelOverlay]). */
data class ChannelScreen(
    val number: Int,
    val name: String,
    /** The channel's number in the corner, or [logoPicture] (a picture from your clips). */
    val logo: Boolean = false,
    val logoPicture: String? = null,
    /** A whole-screen card: a break without a clip here, off air, the pause screen. */
    val card: ChCard? = null,
    /** A whole-screen picture (a picture clip in a break, off air, the pause screen). */
    val picture: String? = null,
    /** The show's name at the start ("CH 3 · now"). */
    val title: String? = null,
    val next: ChNextCard? = null,
    /** off | scanlines | vhs | 43 */
    val tv: String = "off",
    /** Seconds behind the channel (0: live). */
    val behind: Int = 0,
    /** In a break: part, of, seconds left. */
    val breakInfo: Triple<Int, Int, Int>? = null,
    /** A short note ("Live channel: no pausing"), as a string resource. */
    val note: Int? = null,
)

private fun hm(ts: Double): String =
    DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochSecond(ts.toLong()).atZone(ZoneId.systemDefault()))

/** The big and small lines of a built-in card (the PC's channelbreaks.card_text). */
@Composable
private fun cardLines(c: ChCard, s: ChannelScreen, now: Long): Pair<String, String> {
    val tag = stringResource(R.string.chb_tag, s.number.toString(), s.name.uppercase())
    return when (c.kind) {
        "id" -> "CH ${s.number}" to s.name
        "signon" -> stringResource(R.string.chb_welcome, s.name) to (if (c.nx.isNotEmpty()) stringResource(R.string.chb_coming_up, c.nx) else tag)
        "signoff" -> stringResource(R.string.chb_signoff) to (if (c.until > 0) stringResource(R.string.chb_back_at, hm(c.until)) else tag)
        "pause" -> stringResource(R.string.chb_stand_by) to stringResource(R.string.chb_press_play)
        "offair" -> tag to (if (c.until > 0) stringResource(R.string.chb_back_at_caps, hm(c.until)) else stringResource(R.string.chb_off_air_caps))
        "clock" -> hm(now / 1000.0) to (if (c.until > 0) stringResource(R.string.chb_back_at_caps, hm(c.until)) else stringResource(R.string.chb_off_air_caps))
        else -> stringResource(R.string.chb_back) to (if (c.nx.isNotEmpty()) stringResource(R.string.chb_coming_up, c.nx) else tag)
    }
}

@Composable
private fun rememberPicture(path: String?): ImageBitmap? = remember(path) {
    path?.let { p -> runCatching { BitmapFactory.decodeFile(File(p).path)?.asImageBitmap() }.getOrNull() }
}

@Composable
fun ChannelOverlay(s: ChannelScreen) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(s.card?.kind) {
        while (s.card?.kind == "clock") { now = System.currentTimeMillis(); delay(1000) }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val big = maxWidth > 700.dp
        // A picture over the whole screen (a picture clip, the pause picture).
        rememberPicture(s.picture)?.let { Image(it, null, Modifier.fillMaxSize().background(Color.Black), contentScale = ContentScale.Fit) }
        s.card?.let { c ->
            val (l1, l2) = cardLines(c, s, now)
            val back = if (c.kind == "pause") Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Black.copy(alpha = 0.7f)))
                else Brush.verticalGradient(listOf(Color(0xFF101A3A), Color(0xFF05070D)))
            Column(
                Modifier.fillMaxSize().background(back),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(l1, color = Color.White, fontWeight = FontWeight.Bold, fontSize = if (big) 44.sp else 28.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp))
                Text(l2, color = Color(0xFFB9C6E8), fontSize = if (big) 22.sp else 16.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp, start = 32.dp, end = 32.dp))
            }
        }
        // 4:3: black bars at the sides (mpv crops the picture to 4:3 too).
        if (s.tv == "43") {
            val bar = (maxWidth - maxHeight * 4f / 3f) / 2
            if (bar > 0.dp) {
                Box(Modifier.align(Alignment.CenterStart).width(bar).fillMaxHeight().background(Color.Black))
                Box(Modifier.align(Alignment.CenterEnd).width(bar).fillMaxHeight().background(Color.Black))
            }
        }
        if (s.tv == "scanlines" || s.tv == "vhs") OldTv(s.tv == "vhs")
        // The logo: your picture, else the number.
        if (s.logo) {
            val pic = rememberPicture(s.logoPicture)
            Box(Modifier.align(Alignment.TopEnd).padding(top = 20.dp, end = 24.dp)) {
                if (pic != null) Image(pic, null, Modifier.size(width = 96.dp, height = 54.dp), contentScale = ContentScale.Fit)
                else Text(s.number.toString(), color = Color.White.copy(alpha = 0.75f), fontWeight = FontWeight.Bold, fontSize = if (big) 30.sp else 20.sp)
            }
        }
        // The show's name at the start, then Up next / Coming up.
        val lower = s.title?.let { stringResource(R.string.chb_now, s.number.toString()) to it }
            ?: s.next?.let { n ->
                when (n.kind) {
                    "comingUp" -> stringResource(R.string.chb_next_coming)
                    "afterBreak" -> stringResource(R.string.chb_next_after)
                    else -> stringResource(R.string.chb_next_up, hm(n.at))
                } to n.text
            }
        lower?.let { (kicker, line) ->
            Column(
                Modifier.align(Alignment.BottomStart).padding(start = 40.dp, bottom = 48.dp)
                    .clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 18.dp, vertical = 10.dp),
            ) {
                Text(kicker.uppercase(), color = Color(0xFF7FD3FF), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Text(line, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        s.note?.let { id ->
            Text(
                stringResource(id), color = Color.White, style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 72.dp).clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

/** Scan lines and a darker edge; with [vhs] also some moving noise lines. Drawn over the picture. */
@Composable
private fun OldTv(vhs: Boolean) {
    var frame by remember { mutableIntStateOf(0) }
    if (vhs) LaunchedEffect(Unit) { while (true) { delay(80); frame++ } }
    Canvas(Modifier.fillMaxSize()) {
        val step = 3.dp.toPx().coerceAtLeast(3f)
        var y = 0f
        val line = Color.Black.copy(alpha = if (vhs) 0.22f else 0.28f)
        while (y < size.height) {
            drawRect(line, Offset(0f, y), Size(size.width, step / 3f))
            y += step
        }
        drawRect(Brush.radialGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f)), center = center, radius = size.maxDimension * 0.7f))
        if (vhs) {
            val r = Random(frame)
            repeat(3) {
                val ny = r.nextFloat() * size.height
                drawRect(Color.White.copy(alpha = 0.05f + r.nextFloat() * 0.06f), Offset(0f, ny), Size(size.width, 2f + r.nextFloat() * 4f))
            }
            drawRect(Color(0x10FF0040), Offset(0f, 0f), size)
        }
    }
}
