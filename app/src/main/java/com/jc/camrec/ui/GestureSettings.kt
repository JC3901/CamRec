package com.jc.camrec.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jc.camrec.data.MAX_HOLD_SPEED
import com.jc.camrec.data.Store
import java.util.Locale
import kotlin.math.roundToInt

/** The "Gestures" menu: used in Settings and in the player's gear sheet. */
@Composable
fun GestureSettings() {
    val s by Store.settings.collectAsState()

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Toggle(
            "Hold for multi-speed",
            "Press and hold on a playing video to play it at the speed below. Let go to go back to normal speed.",
            s.holdSpeedEnabled,
        ) { on -> Store.updateSettings { it.copy(holdSpeedEnabled = on) } }

        if (s.holdSpeedEnabled) {
            HoldSpeedPicker(s.holdSpeed) { v -> Store.updateSettings { it.copy(holdSpeed = v) } }

            Toggle(
                "Swipe while holding to change speed",
                "Keep holding and slide right to speed up or left to slow down.",
                s.holdSwipeEnabled,
            ) { on -> Store.updateSettings { it.copy(holdSwipeEnabled = on) } }

            if (s.holdSwipeEnabled) {
                Choice(
                    "Speed change per swipe step",
                    s.holdSwipeStep,
                    listOf(0.05f to "0.05x", 0.1f to "0.10x", 0.25f to "0.25x", 0.5f to "0.50x", 1f to "1.00x"),
                ) { v -> Store.updateSettings { it.copy(holdSwipeStep = v) } }
            }
        }

        Toggle(
            "Swipe to seek",
            "Swipe left or right on the video to go back or forward. Swipe further for more steps.",
            s.swipeSeekEnabled,
        ) { on -> Store.updateSettings { it.copy(swipeSeekEnabled = on) } }

        if (s.swipeSeekEnabled) {
            Choice("Each swipe step moves", s.seekByFrame, listOf(false to "1 second", true to "1 frame")) { v ->
                Store.updateSettings { it.copy(seekByFrame = v) }
            }
            if (s.seekByFrame) Hint("Frame stepping pauses the video so you can see each frame.")
        }

        Toggle(
            "Swipe for brightness",
            "Swipe up or down on the left side of the video to make it brighter or darker.",
            s.swipeBrightnessEnabled,
        ) { on -> Store.updateSettings { it.copy(swipeBrightnessEnabled = on) } }

        if (s.swipeBrightnessEnabled) {
            Choice(
                "Brightness changes",
                s.brightnessVideoOnly,
                listOf(false to "Whole screen", true to "Video only"),
            ) { v -> Store.updateSettings { it.copy(brightnessVideoOnly = v) } }
            Hint(
                if (s.brightnessVideoOnly) "Darkens just the video. Never changes your phone's brightness, but 100% is your phone's current level."
                else "Changes the screen's brightness while the video is open, so it can go brighter than your phone.",
            )
            if (!s.brightnessVideoOnly) RestorePhoneBrightness()

            Toggle(
                "Remember brightness",
                "Keep the brightness you last set for the next video, even after closing the app. " +
                    "When off, each video starts at your phone's brightness.",
                s.rememberBrightness,
            ) { on -> Store.updateSettings { it.copy(rememberBrightness = on) } }

            if (s.rememberBrightness) {
                Column {
                    Hint(
                        if (s.playerBrightness >= 0f) "Saved brightness: ${(s.playerBrightness * 100).toInt()}%"
                        else "No brightness saved yet: videos use your phone's brightness.",
                    )
                    if (s.playerBrightness >= 0f) {
                        TextButton(onClick = { Store.updateSettings { it.copy(playerBrightness = -1f) } }) { Text("Use phone brightness") }
                    }
                }
            }
        }
    }
}

/**
 * Some phones (e.g. Xiaomi HyperOS) keep the player's brightness after the app closes. With
 * "Modify system settings" allowed, CamRec writes the phone's own brightness back when you leave.
 */
@Composable
private fun RestorePhoneBrightness() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(PlayerBrightness.canRestorePhone(context)) }
    DisposableEffect(Unit) {
        val lifecycle = (context.findActivity() as? androidx.activity.ComponentActivity)?.lifecycle
        val observer = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) allowed = PlayerBrightness.canRestorePhone(context)
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    Column {
        Text("Put my phone's brightness back")
        Hint(
            if (allowed) "On. When you leave a video, CamRec sets your phone's brightness back to what it was."
            else "Some phones (like Xiaomi) keep the video's brightness after you close the app. " +
                "Allow CamRec to modify system settings so it can put your brightness back.",
        )
        if (!allowed) {
            OutlinedButton(onClick = {
                try {
                    context.startActivity(
                        android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:${context.packageName}"))
                    )
                } catch (_: Exception) {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS))
                }
            }) { Text("Allow") }
        }
    }
}

@Composable
private fun HoldSpeedPicker(value: Float, onChange: (Float) -> Unit) {
    fun set(v: Float) = onChange((v.coerceIn(0f, MAX_HOLD_SPEED) * 100f).roundToInt() / 100f)

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Hold speed")
                Hint("0.00x to 6.00x. 0.00x freezes the picture while you hold.")
            }
            IconButton(onClick = { set(value - 0.01f) }, enabled = value > 0f) { Icon(Icons.Filled.Remove, "Slower") }
            Text(
                String.format(Locale.US, "%.2fx", value),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            IconButton(onClick = { set(value + 0.01f) }, enabled = value < MAX_HOLD_SPEED) { Icon(Icons.Filled.Add, "Faster") }
        }
        // Dragging snaps to 0.05x; the -/+ buttons fine-tune by 0.01x.
        Slider(
            value = value,
            onValueChange = { v -> set((v * 20f).roundToInt() / 20f) },
            valueRange = 0f..MAX_HOLD_SPEED,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GestureSettingsSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Gestures", style = MaterialTheme.typography.titleLarge)
            GestureSettings()
        }
    }
}
