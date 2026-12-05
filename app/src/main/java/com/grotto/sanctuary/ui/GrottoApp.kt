package com.grotto.sanctuary.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.grotto.sanctuary.audio.AudioService
import com.grotto.sanctuary.audio.Soundscape
import com.grotto.sanctuary.render.GrottoSurfaceView
import com.grotto.sanctuary.settings.SettingsStore
import com.grotto.sanctuary.settings.SleepTimer
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GrottoApp(
    sceneView: GrottoSurfaceView,
    foreground: Boolean,
    onSetWallpaper: () -> Unit,
    onNeedNotifications: () -> Unit,
) {
    val s by SettingsStore.state.collectAsState()
    val asleep by SleepTimer.asleep.collectAsState()
    var sheetOpen by remember { mutableStateOf(false) }
    var peekTick by remember { mutableIntStateOf(0) }
    var peeking by remember { mutableStateOf(false) }
    val view = LocalView.current

    LaunchedEffect(s.keepScreenOn, asleep) { view.keepScreenOn = s.keepScreenOn && !asleep }
    val context = LocalContext.current
    LaunchedEffect(s.soundOn, asleep, foreground, s.backgroundAudio) {
        val want = s.soundOn && !asleep
        when {
            !want -> { AudioService.stop(context); Soundscape.stop() }
            s.backgroundAudio -> if (foreground) { onNeedNotifications(); AudioService.start(context) }
            foreground -> { AudioService.stop(context); Soundscape.start(context) }
            else -> Soundscape.stop()
        }
    }
    LaunchedEffect(peekTick) {
        if (peekTick > 0) { peeking = true; delay(4000); peeking = false }
    }
    DisposableEffect(sceneView) {
        sceneView.onTap = {
            if (SleepTimer.asleep.value) SleepTimer.wake()
            peekTick++
        }
        onDispose { sceneView.onTap = null }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { sceneView }, modifier = Modifier.fillMaxSize())

        val showIcon = (!s.hideUi || peeking) && !sheetOpen && !asleep
        val iconAlpha by animateFloatAsState(if (showIcon) 1f else 0f, tween(if (showIcon) 600 else 1200), label = "icon")
        if (iconAlpha > 0.01f) {
            LanternButton(
                onClick = { sheetOpen = true },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(18.dp)
                    .graphicsLayer { alpha = iconAlpha },
            )
        }

        if (sheetOpen) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { sheetOpen = false },
                sheetState = sheetState,
                containerColor = GrottoColors.Sheet,
                contentColor = GrottoColors.Text,
                scrimColor = Color.Black.copy(alpha = 0.2f),
                tonalElevation = 0.dp,
                dragHandle = { DragHandle() },
            ) {
                SanctuarySheet(s, onSetWallpaper)
            }
        }
    }
}

private val LANTERN = arrayOf(
    "..###..",
    ".#...#.",
    "#######",
    ".#***#.",
    ".#*@*#.",
    ".#***#.",
    ".#***#.",
    "#######",
    "..###..",
)

/** Tiny, low-opacity pixel lantern that breathes slowly. Opens the settings sheet. */
@Composable
fun LanternButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val breath by rememberInfiniteTransition(label = "lantern").animateFloat(
        initialValue = 0.28f,
        targetValue = 0.46f,
        animationSpec = infiniteRepeatable(tween(4200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breath",
    )
    Box(
        modifier
            .size(52.dp)
            .semantics { contentDescription = "Open grotto settings" }
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(52.dp)) {
            drawCircle(
                Brush.radialGradient(listOf(GrottoColors.Amber.copy(alpha = breath * 0.45f), Color.Transparent)),
                radius = size.minDimension / 2f,
            )
            val cell = size.minDimension / 14f
            val ox = (size.width - 7 * cell) / 2f
            val oy = (size.height - LANTERN.size * cell) / 2f
            for ((ry, row) in LANTERN.withIndex()) for ((rx, ch) in row.withIndex()) {
                val c = when (ch) {
                    '#' -> Color(0xFFB98A55).copy(alpha = breath)
                    '*' -> Color(0xFFFFD58A).copy(alpha = (breath + 0.12f).coerceAtMost(1f))
                    '@' -> Color(0xFFFFF4D8).copy(alpha = (breath + 0.25f).coerceAtMost(1f))
                    else -> continue
                }
                drawRect(c, Offset(ox + rx * cell, oy + ry * cell), Size(cell + 0.5f, cell + 0.5f))
            }
        }
    }
}
