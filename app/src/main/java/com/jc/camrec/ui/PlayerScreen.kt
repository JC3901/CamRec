package com.jc.camrec.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jc.camrec.data.Store
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun PlayerScreen(path: String, nav: Nav) {
    val context = LocalContext.current
    val player = remember(path) {
        Players.file(context, path, if (Store.settings.value.playerResume) Store.position(path) else 0L)
    }
    val startFullscreen = remember { Store.settings.value.playerStartFullscreen }
    var fullscreen by remember { mutableStateOf(startFullscreen) }
    var showGestures by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }

    fun savePosition() {
        val pos = player.currentPosition
        val dur = player.duration
        if (dur > 0 && pos > dur - 5_000) Store.clearPosition(path) else Store.savePosition(path, pos)
    }

    LaunchedEffect(player) { while (true) { delay(5_000); savePosition() } }
    DisposableEffect(player) {
        onDispose {
            savePosition()
            player.release()
            setFullscreen(context.findActivity(), false)
            PlayerBrightness.reset(context, endSession = true)
        }
    }

    val onFull: (Boolean) -> Unit = { full -> fullscreen = full; setFullscreen(context.findActivity(), full) }
    // Give the phone its own brightness back as soon as the app leaves the screen
    // (Home, app switcher, screen off), and put the player's level back on return.
    DisposableEffect(Unit) {
        val lifecycle = (context.findActivity() as? androidx.activity.ComponentActivity)?.lifecycle
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> PlayerBrightness.reset(context, endSession = false)
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    PlayerBrightness.capturePhone(context)
                    if (PlayerBrightness.session >= 0f) PlayerBrightness.apply(context, PlayerBrightness.session)
                }
                else -> Unit
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        if (startFullscreen) setFullscreen(context.findActivity(), true)
        val s = Store.settings.value
        PlayerBrightness.capturePhone(context)
        if (s.rememberBrightness && s.playerBrightness >= 0f) PlayerBrightness.apply(context, s.playerBrightness)
    }

    if (showGestures) GestureSettingsSheet(onDismiss = { showGestures = false })

    if (fullscreen) {
        // Opened in fullscreen: Back closes the player. Otherwise Back first leaves fullscreen.
        BackHandler { if (startFullscreen) nav.pop() else onFull(false) }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            VideoSurface(player, Modifier.fillMaxSize(), gestures = true, isFullscreen = true, onControlsVisible = { controlsVisible = it }, onFullscreen = onFull)
            if (controlsVisible) {
                IconButton(onClick = { showGestures = true }, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                    Icon(Icons.Filled.Settings, "Gestures", tint = Color.White)
                }
            }
        }
        return
    }

    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { nav.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
            Text(File(path).nameWithoutExtension, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            IconButton(onClick = { showGestures = true }) { Icon(Icons.Filled.Settings, "Gestures", tint = Color.White) }
        }
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            VideoSurface(player, Modifier.fillMaxSize(), gestures = true, onFullscreen = onFull)
        }
    }
}
