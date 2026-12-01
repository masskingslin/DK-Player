package com.dk.tvplayer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dk.tvplayer.player.UltraAccess
import com.dk.tvplayer.player.BOOST_MIN_PERCENT
import com.dk.tvplayer.player.SoundEffectsSettings
import com.dk.tvplayer.player.SoundEffectsStore
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * "Sound boost & effects" sheet: volume boost up to 200 %, bass boost, surround widening,
 * stereo balance, mono mix-down and left/right swap. Everything is stored in
 * [SoundEffectsStore]; [onChanged] tells the player to re-apply it. Works without anything
 * playing — the settings are applied as soon as audio starts.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SoundEffectsDialog(
    onDismiss: () -> Unit,
    onChanged: () -> Unit
) {
    val s by SoundEffectsStore.state.collectAsState()
    val isUltra by UltraAccess.isUltra.collectAsState()
    val maxBoost = if (isUltra) 200 else UltraAccess.FREE_BOOST_MAX_PERCENT
    val folder by SoundEffectsStore.folderKey.collectAsState()
    val profileActive by SoundEffectsStore.folderProfileActive.collectAsState()

    fun change(block: (SoundEffectsSettings) -> SoundEffectsSettings) {
        SoundEffectsStore.update(block)
        onChanged()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    "Sound boost & effects",
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    SoundEffectsStore.reset()
                    onChanged()
                }) { Text("Reset all") }
            }

            if (!isUltra) {
                Text(
                    "DK Player Ultra unlocks boost up to 200%, night mode and smooth fades.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            // ---- Per-folder profile ----
            if (folder != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Separate settings for this folder", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            folder?.substringAfterLast('/') ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1
                        )
                    }
                    Switch(
                        checked = profileActive,
                        onCheckedChange = { on ->
                            SoundEffectsStore.setFolderProfile(on)
                            onChanged()
                        }
                    )
                }
            }

            // ---- Volume boost ----
            SectionTitle("Volume boost")
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Allow volume above 100% (up to $maxBoost%)",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                Switch(checked = s.boostEnabled, onCheckedChange = { on -> change { it.copy(boostEnabled = on) } })
            }
            if (s.boostEnabled) {
                SliderRow(
                    label = "Boost",
                    valueText = "${s.boostPercent}%",
                    value = s.boostPercent.toFloat(),
                    range = BOOST_MIN_PERCENT.toFloat()..maxBoost.toFloat(),
                    onChange = { v -> change { it.copy(boostPercent = v.roundToInt()) } }
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    listOf(100, 125, 150, 175, 200).filter { it <= maxBoost }.forEach { pct ->
                        FilterChip(
                            selected = s.boostPercent == pct,
                            onClick = { change { it.copy(boostPercent = pct) } },
                            label = { Text("$pct%") }
                        )
                    }
                }
                Text(
                    if (s.boostPercent > 150) {
                        "High boost can distort sound or strain small speakers. Lower it if you hear crackling."
                    } else {
                        "Tip: while watching, drag up on the right side of the video past maximum to boost."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            // ---- Night mode & fades (Ultra) ----
            if (isUltra) {
            SectionTitle("Night mode")
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                listOf("Off", "Light", "Medium", "Strong").forEachIndexed { level, name ->
                    FilterChip(
                        selected = s.nightMode == level,
                        onClick = { change { it.copy(nightMode = level) } },
                        label = { Text(name) }
                    )
                }
            }
            Text(
                "Evens out loud and quiet parts: dialogue gets clearer and explosions quieter. " +
                    "Works on normal 16-bit audio.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 6.dp)
            )
            SwitchRow(
                title = "Smooth fades (start, resume, end, sleep timer)",
                checked = s.fade,
                onCheckedChange = { on -> change { it.copy(fade = on) } }
            )
            }

            // ---- Effects ----
            SectionTitle("Effects")
            SliderRow(
                label = "Bass boost",
                valueText = if (s.bassBoost == 0) "Off" else "${s.bassBoost / 10}%",
                value = s.bassBoost.toFloat(),
                range = 0f..1000f,
                onChange = { v -> change { it.copy(bassBoost = (v / 10f).roundToInt() * 10) } }
            )
            SliderRow(
                label = "Surround",
                valueText = if (s.surround == 0) "Off" else "${s.surround / 10}%",
                value = s.surround.toFloat(),
                range = 0f..1000f,
                onChange = { v -> change { it.copy(surround = (v / 10f).roundToInt() * 10) } }
            )

            // ---- Channels ----
            SectionTitle("Channels")
            SliderRow(
                label = "Balance",
                valueText = when {
                    abs(s.balance) < 0.02f -> "Centre"
                    s.balance < 0f -> "L ${(-s.balance * 100).roundToInt()}%"
                    else -> "R ${(s.balance * 100).roundToInt()}%"
                },
                value = s.balance,
                range = -1f..1f,
                onChange = { v ->
                    // Snap to the middle so "centred" is easy to hit.
                    change { it.copy(balance = if (abs(v) < 0.05f) 0f else v) }
                }
            )
            SwitchRow(
                title = "Mono (mix both channels)",
                checked = s.mono,
                onCheckedChange = { on -> change { it.copy(mono = on) } }
            )
            SwitchRow(
                title = "Swap left / right",
                checked = s.swapChannels,
                onCheckedChange = { on -> change { it.copy(swapChannels = on) } }
            )

            Text(
                "Bass boost and surround depend on what your device supports. Balance, mono and swap " +
                    "apply to normal stereo audio.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 12.dp)
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Spacer(Modifier.height(16.dp))
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(84.dp))
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.weight(1f)
        )
        Text(
            valueText,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.width(64.dp),
            textAlign = TextAlign.End
        )
    }
}

@Composable
private fun SwitchRow(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
