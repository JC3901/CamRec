package com.jc.camrec.data

import android.content.Context
import com.jc.camrec.App
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Follow(
    val site: String,
    val username: String,
    val autoRecord: Boolean = true,
    val addedAt: Long = System.currentTimeMillis(),
) {
    val key get() = key(site, username)

    companion object {
        fun key(site: String, username: String) = "$site/${username.lowercase()}"
    }
}

data class Settings(
    /** Watch followed rooms in the background and record them when they go live. */
    val monitor: Boolean = true,
    val pollSeconds: Int = 30,
    /** 0 = best available. */
    val maxHeight: Int = 0,
    /** Keep waiting this long for a room that dropped out, so short breaks end up in one video. */
    val mergeGapMinutes: Int = 10,
    val wifiOnly: Boolean = false,
    /** Split long recordings into files of at most this many minutes (0 = never). */
    val splitMinutes: Int = 0,
    val notifyOnStart: Boolean = true,
    /** Heads-up notification when a followed room goes live. */
    val notifyOnLive: Boolean = true,
    val adultConfirmed: Boolean = false,

    /** Open library recordings straight in fullscreen landscape. */
    val playerStartFullscreen: Boolean = true,
    /** Continue recordings where they were left off (false = always start from the beginning). */
    val playerResume: Boolean = false,

    // Gestures (library player).
    /** Press and hold on the video to play it at [holdSpeed]. */
    val holdSpeedEnabled: Boolean = true,
    /** 0.00x to 6.00x. 0 freezes the picture while held. */
    val holdSpeed: Float = 2.0f,
    /** While holding, slide left/right to change the speed by [holdSwipeStep]. */
    val holdSwipeEnabled: Boolean = true,
    val holdSwipeStep: Float = 0.25f,
    /** Swipe left/right on the video to seek. */
    val swipeSeekEnabled: Boolean = true,
    /** Seek by single frames instead of seconds. */
    val seekByFrame: Boolean = false,
    /** Swipe up/down on the left half of the video to change the brightness. */
    val swipeBrightnessEnabled: Boolean = true,
    /** Keep the last brightness for the next video, even after the app is closed. */
    val rememberBrightness: Boolean = true,
    /** Change only the video picture (true) instead of the whole screen's brightness (false). */
    val brightnessVideoOnly: Boolean = false,
    /** Saved player brightness 0..1, or -1 to use the phone's brightness. */
    val playerBrightness: Float = -1f,
)

const val MAX_HOLD_SPEED = 6f

object Store {
    private val prefs by lazy { App.ctx.getSharedPreferences("camrec", Context.MODE_PRIVATE) }
    private val followsFile by lazy { File(App.ctx.filesDir, "follows.json") }

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val _follows = MutableStateFlow(loadFollows())
    val follows: StateFlow<List<Follow>> = _follows.asStateFlow()

    private fun loadSettings(): Settings {
        val d = Settings()
        return Settings(
            monitor = prefs.getBoolean("monitor", d.monitor),
            pollSeconds = prefs.getInt("pollSeconds", d.pollSeconds),
            maxHeight = prefs.getInt("maxHeight", d.maxHeight),
            mergeGapMinutes = prefs.getInt("mergeGapMinutes", d.mergeGapMinutes),
            wifiOnly = prefs.getBoolean("wifiOnly", d.wifiOnly),
            splitMinutes = prefs.getInt("splitMinutes", d.splitMinutes),
            notifyOnStart = prefs.getBoolean("notifyOnStart", d.notifyOnStart),
            notifyOnLive = prefs.getBoolean("notifyOnLive", d.notifyOnLive),
            adultConfirmed = prefs.getBoolean("adultConfirmed", d.adultConfirmed),
            playerStartFullscreen = prefs.getBoolean("playerStartFullscreen", d.playerStartFullscreen),
            playerResume = prefs.getBoolean("playerResume", d.playerResume),
            holdSpeedEnabled = prefs.getBoolean("holdSpeedEnabled", d.holdSpeedEnabled),
            holdSpeed = prefs.getFloat("holdSpeed", d.holdSpeed).coerceIn(0f, MAX_HOLD_SPEED),
            holdSwipeEnabled = prefs.getBoolean("holdSwipeEnabled", d.holdSwipeEnabled),
            holdSwipeStep = prefs.getFloat("holdSwipeStep", d.holdSwipeStep),
            swipeSeekEnabled = prefs.getBoolean("swipeSeekEnabled", d.swipeSeekEnabled),
            seekByFrame = prefs.getBoolean("seekByFrame", d.seekByFrame),
            swipeBrightnessEnabled = prefs.getBoolean("swipeBrightnessEnabled", d.swipeBrightnessEnabled),
            rememberBrightness = prefs.getBoolean("rememberBrightness", d.rememberBrightness),
            brightnessVideoOnly = prefs.getBoolean("brightnessVideoOnly", d.brightnessVideoOnly),
            playerBrightness = prefs.getFloat("playerBrightness", d.playerBrightness),
        )
    }

    fun updateSettings(change: (Settings) -> Settings) {
        val s = change(_settings.value)
        prefs.edit()
            .putBoolean("monitor", s.monitor)
            .putInt("pollSeconds", s.pollSeconds)
            .putInt("maxHeight", s.maxHeight)
            .putInt("mergeGapMinutes", s.mergeGapMinutes)
            .putBoolean("wifiOnly", s.wifiOnly)
            .putInt("splitMinutes", s.splitMinutes)
            .putBoolean("notifyOnStart", s.notifyOnStart)
            .putBoolean("notifyOnLive", s.notifyOnLive)
            .putBoolean("adultConfirmed", s.adultConfirmed)
            .putBoolean("playerStartFullscreen", s.playerStartFullscreen)
            .putBoolean("playerResume", s.playerResume)
            .putBoolean("holdSpeedEnabled", s.holdSpeedEnabled)
            .putFloat("holdSpeed", s.holdSpeed)
            .putBoolean("holdSwipeEnabled", s.holdSwipeEnabled)
            .putFloat("holdSwipeStep", s.holdSwipeStep)
            .putBoolean("swipeSeekEnabled", s.swipeSeekEnabled)
            .putBoolean("seekByFrame", s.seekByFrame)
            .putBoolean("swipeBrightnessEnabled", s.swipeBrightnessEnabled)
            .putBoolean("rememberBrightness", s.rememberBrightness)
            .putBoolean("brightnessVideoOnly", s.brightnessVideoOnly)
            .putFloat("playerBrightness", s.playerBrightness)
            .apply()
        _settings.value = s
    }

    private fun loadFollows(): List<Follow> = try {
        val arr = JSONArray(followsFile.readText())
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Follow(o.getString("site"), o.getString("username"), o.optBoolean("autoRecord", true), o.optLong("addedAt"))
        }.filter { com.jc.camrec.sites.Site.find(it.site) != null } // drop rooms on sites no longer supported (Stripchat)
    } catch (_: Exception) { emptyList() }

    @Synchronized
    private fun saveFollows(list: List<Follow>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("site", it.site).put("username", it.username)
                .put("autoRecord", it.autoRecord).put("addedAt", it.addedAt))
        }
        val tmp = File(followsFile.path + ".tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(followsFile)
        _follows.value = list
    }

    fun follow(site: String, username: String) {
        val list = _follows.value
        if (list.any { it.key == Follow.key(site, username) }) return
        saveFollows(list + Follow(site, username))
        if (settings.value.monitor) com.jc.camrec.rec.RecorderService.ensureRunning(App.ctx)
    }

    fun unfollow(key: String) = saveFollows(_follows.value.filterNot { it.key == key })

    fun setAutoRecord(key: String, enabled: Boolean) =
        saveFollows(_follows.value.map { if (it.key == key) it.copy(autoRecord = enabled) else it })

    fun findFollow(site: String, username: String): Follow? = _follows.value.firstOrNull { it.key == Follow.key(site, username) }

    // Playback positions for the library player.
    fun position(path: String): Long = prefs.getLong("pos:$path", 0)
    fun savePosition(path: String, ms: Long) = prefs.edit().putLong("pos:$path", ms).apply()
    fun clearPosition(path: String) = prefs.edit().remove("pos:$path").apply()
}
