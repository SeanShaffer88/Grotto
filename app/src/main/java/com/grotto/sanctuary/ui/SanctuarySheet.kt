package com.grotto.sanctuary.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.grotto.sanctuary.scene.Palettes
import com.grotto.sanctuary.settings.FrameCap
import com.grotto.sanctuary.settings.GrottoSettings
import com.grotto.sanctuary.settings.MushroomPalette
import com.grotto.sanctuary.settings.Presence
import com.grotto.sanctuary.settings.SettingsStore
import com.grotto.sanctuary.settings.SleepTimer
import kotlinx.coroutines.delay

object GrottoColors {
    val Sheet = Color(0xD90A0F24)
    val Text = Color(0xFFDCE6FF)
    val Muted = Color(0x99B8C6EE)
    val Accent = Color(0xFF7FC4FF)
    val Amber = Color(0xFFF2B36A)
    val Line = Color(0x1FFFFFFF)
}

private fun set(f: (GrottoSettings) -> GrottoSettings) = SettingsStore.update(f)

@Composable
fun DragHandle() {
    Box(
        Modifier
            .padding(top = 10.dp, bottom = 6.dp)
            .size(width = 36.dp, height = 4.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.18f))
    )
}

@Composable
fun SanctuarySheet(s: GrottoSettings, onSetWallpaper: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 22.dp)
            .padding(bottom = 16.dp)
    ) {
        Pills(listOf("Creatures", "Light", "Sound", "Display"), tab) { tab = it }
        Spacer(Modifier.height(14.dp))
        Crossfade(targetState = tab, animationSpec = tween(250), label = "tab") { t ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                when (t) {
                    0 -> CreaturesTab(s)
                    1 -> LightTab(s)
                    2 -> SoundTab(s)
                    else -> DisplayTab(s, onSetWallpaper)
                }
            }
        }
    }
}

@Composable
private fun CreaturesTab(s: GrottoSettings) {
    Label("Who drifts here")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Tile("Axolotl", "a slow glowing swimmer", s.axolotl, Color(0xFFFF7AD0), Modifier.weight(1f)) { v -> set { it.copy(axolotl = v) } }
        Tile("Spirits", "small quiet companions", s.spirits, Color(0xFFE8EEFF), Modifier.weight(1f)) { v -> set { it.copy(spirits = v) } }
    }
    Spacer(Modifier.height(10.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Tile("Jellyfish", "drifting through the air", s.jellyfish, Color(0xFF9A8CFF), Modifier.weight(1f)) { v -> set { it.copy(jellyfish = v) } }
        Tile("Minnows", "tiny lights in the pool", s.minnows, Color(0xFF7CF0FF), Modifier.weight(1f)) { v -> set { it.copy(minnows = v) } }
    }
    Spacer(Modifier.height(18.dp))
    Label("Presence")
    Pills(Presence.entries.map { it.label }, s.presence.ordinal) { i -> set { it.copy(presence = Presence.entries[i]) } }
    Hint("Tap the water to send out a ripple. Tap the air to stir the spores.")
}

@Composable
private fun LightTab(s: GrottoSettings) {
    Label("Mushroom glow")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (p in MushroomPalette.entries) {
            Swatch(p, p == s.palette, Modifier.weight(1f)) { set { it.copy(palette = p) } }
        }
    }
    Spacer(Modifier.height(12.dp))
    SliderRow("Glow", s.glow, "soft", "bright") { v -> set { it.copy(glow = v) } }
    SliderRow("Spores & fireflies", s.motes, "none", "many") { v -> set { it.copy(motes = v) } }
    SliderRow("Water", s.ripples, "still", "rippling") { v -> set { it.copy(ripples = v) } }
    ToggleRow("Follow the clock", "deepest night around 1am", s.followClock) { v -> set { it.copy(followClock = v) } }
    if (!s.followClock) {
        SliderRow("Night depth", s.night, "twilight", "deep night") { v -> set { it.copy(night = v) } }
    }
}

@Composable
private fun SoundTab(s: GrottoSettings) {
    ToggleRow("Soundscape", "gentle synthesised ambience", s.soundOn) { v -> set { it.copy(soundOn = v) } }
    val enabled = s.soundOn
    SliderRow("Water lapping", s.water, enabled = enabled) { v -> set { it.copy(water = v) } }
    SliderRow("Cavern resonance", s.cavern, enabled = enabled) { v -> set { it.copy(cavern = v) } }
    SliderRow("Soft rain", s.rain, enabled = enabled) { v -> set { it.copy(rain = v) } }
    SliderRow("Warm pads", s.pads, enabled = enabled) { v -> set { it.copy(pads = v) } }
    ToggleRow("Keep playing in the background", "continues with the screen off, with a quiet notification", s.backgroundAudio) { v -> set { it.copy(backgroundAudio = v) } }
    Spacer(Modifier.height(6.dp))
    Label("Fade out after")
    val endAt by SleepTimer.endAt.collectAsState()
    var remaining by remember { mutableLongStateOf(SleepTimer.remainingMs()) }
    LaunchedEffect(endAt) {
        while (true) {
            remaining = SleepTimer.remainingMs()
            if (endAt == 0L) break
            delay(15_000)
        }
    }
    val options = listOf(0, 15, 30, 60, 90)
    val selected = if (endAt == 0L) 0 else -1
    Pills(options.map { if (it == 0) "Off" else "$it min" }, selected) { i ->
        if (options[i] == 0) SleepTimer.cancel() else SleepTimer.start(options[i])
    }
    if (endAt != 0L) {
        val mins = ((remaining + 59_999) / 60_000).toInt()
        Hint("Fading out in about $mins min.")
    }
    ToggleRow("Dim the grotto too", "the screen fades to black with the sound", s.sleepDims) { v -> set { it.copy(sleepDims = v) } }
}

@Composable
private fun DisplayTab(s: GrottoSettings, onSetWallpaper: () -> Unit) {
    ToggleRow("Keep screen on", "for the desk or nightstand", s.keepScreenOn) { v -> set { it.copy(keepScreenOn = v) } }
    ToggleRow("Hide the lantern", "tap anywhere to bring it back briefly", s.hideUi) { v -> set { it.copy(hideUi = v) } }
    SliderRow("Dim", s.dim, "off", "very dim") { v -> set { it.copy(dim = v) } }
    Label("Frame rate")
    Pills(FrameCap.entries.map { it.label }, s.frameCap.ordinal) { i -> set { it.copy(frameCap = FrameCap.entries[i]) } }
    Hint("30 fps is plenty for slow drifting and easiest on the battery.")
    Spacer(Modifier.height(16.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, GrottoColors.Accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onSetWallpaper)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text("Set as live wallpaper", color = GrottoColors.Accent, fontSize = 15.sp)
    }
    Hint("The wallpaper uses these same settings, capped at 30 fps.")
}

// ---------------------------------------------------------------- building blocks

@Composable
private fun Label(text: String) {
    Text(
        text.uppercase(),
        color = GrottoColors.Muted,
        fontSize = 11.sp,
        letterSpacing = 1.4.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 6.dp, bottom = 8.dp),
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, color = GrottoColors.Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
}

@Composable
private fun Pills(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.05f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (on) GrottoColors.Accent.copy(alpha = 0.18f) else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelect(i) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (on) GrottoColors.Text else GrottoColors.Muted, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Tile(title: String, sub: String, on: Boolean, glow: Color, modifier: Modifier, onToggle: (Boolean) -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .clip(shape)
            .background(if (on) glow.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.03f))
            .border(1.dp, if (on) glow.copy(alpha = 0.45f) else GrottoColors.Line, shape)
            .clickable(role = Role.Switch) { onToggle(!on) }
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (on) glow else glow.copy(alpha = 0.25f))
            )
            Spacer(Modifier.width(8.dp))
            Text(title, color = if (on) GrottoColors.Text else GrottoColors.Muted, fontSize = 15.sp)
        }
        Spacer(Modifier.height(4.dp))
        Text(sub, color = GrottoColors.Muted, fontSize = 11.sp, lineHeight = 14.sp)
    }
}

@Composable
private fun Swatch(p: MushroomPalette, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val caps = Palettes.of(p).caps
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier
            .clip(shape)
            .background(Color.White.copy(alpha = if (selected) 0.08f else 0.03f))
            .border(1.dp, if (selected) Color(caps[0].bright).copy(alpha = 0.6f) else GrottoColors.Line, shape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy((-4).dp)) {
            for (c in caps) {
                Box(
                    Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(Color(c.glow))
                        .border(1.5.dp, Color(0xFF0A0F24), CircleShape)
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(p.label, color = if (selected) GrottoColors.Text else GrottoColors.Muted, fontSize = 11.sp, maxLines = 2, lineHeight = 13.sp)
    }
}

@Composable
private fun ToggleRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Switch) { onChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = GrottoColors.Text, fontSize = 15.sp)
            Text(sub, color = GrottoColors.Muted, fontSize = 12.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = GrottoColors.Text,
                checkedTrackColor = GrottoColors.Accent.copy(alpha = 0.45f),
                checkedBorderColor = Color.Transparent,
                uncheckedThumbColor = GrottoColors.Muted,
                uncheckedTrackColor = Color.White.copy(alpha = 0.06f),
                uncheckedBorderColor = GrottoColors.Line,
            ),
        )
    }
}

@Composable
private fun SliderRow(
    title: String,
    value: Float,
    left: String? = null,
    right: String? = null,
    enabled: Boolean = true,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(title, color = if (enabled) GrottoColors.Text else GrottoColors.Muted, fontSize = 15.sp, modifier = Modifier.weight(1f))
            if (left != null && right != null) {
                Text("$left · $right", color = GrottoColors.Muted, fontSize = 11.sp)
            }
        }
        Slider(
            value = value,
            onValueChange = onChange,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = GrottoColors.Text,
                activeTrackColor = GrottoColors.Accent.copy(alpha = 0.7f),
                inactiveTrackColor = Color.White.copy(alpha = 0.10f),
                disabledThumbColor = GrottoColors.Muted,
                disabledActiveTrackColor = Color.White.copy(alpha = 0.15f),
                disabledInactiveTrackColor = Color.White.copy(alpha = 0.06f),
            ),
        )
    }
}
