package com.rainy.droittrace.data

import android.content.Context
import com.rainy.droittrace.capture.CaptureOptions

object SettingsStore {
    private const val PREFS = "droittrace_settings"
    private const val KEY_THEME = "theme_mode"
    private const val KEY_LOGCAT = "opt_logcat"
    private const val KEY_DMESG = "opt_dmesg"
    private const val KEY_DUMPSYS = "opt_dumpsys"
    private const val KEY_SYSTEM = "opt_system"
    private const val KEY_CRASH = "opt_crash"
    private const val KEY_DROPBOX = "opt_dropbox"
    private const val KEY_SCREEN = "opt_screen"
    private const val KEY_AUDIO = "opt_audio"
    private const val KEY_BITRATE = "opt_bitrate"

    fun loadOptions(context: Context): CaptureOptions {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return CaptureOptions(
            logcat = prefs.getBoolean(KEY_LOGCAT, true),
            dmesg = prefs.getBoolean(KEY_DMESG, true),
            dumpsys = prefs.getBoolean(KEY_DUMPSYS, true),
            systemSnapshot = prefs.getBoolean(KEY_SYSTEM, true),
            anrTombstones = prefs.getBoolean(KEY_CRASH, true),
            dropbox = prefs.getBoolean(KEY_DROPBOX, false),
            screenRecord = prefs.getBoolean(KEY_SCREEN, true),
            audio = prefs.getBoolean(KEY_AUDIO, false),
            bitrateMbps = prefs.getInt(KEY_BITRATE, 8),
        )
    }

    fun saveOptions(context: Context, options: CaptureOptions) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_LOGCAT, options.logcat)
            .putBoolean(KEY_DMESG, options.dmesg)
            .putBoolean(KEY_DUMPSYS, options.dumpsys)
            .putBoolean(KEY_SYSTEM, options.systemSnapshot)
            .putBoolean(KEY_CRASH, options.anrTombstones)
            .putBoolean(KEY_DROPBOX, options.dropbox)
            .putBoolean(KEY_SCREEN, options.screenRecord)
            .putBoolean(KEY_AUDIO, options.audio)
            .putInt(KEY_BITRATE, options.bitrateMbps)
            .apply()
    }

    fun loadThemeMode(context: Context): String {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_THEME, "System") ?: "System"
    }

    fun saveThemeMode(context: Context, mode: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_THEME, mode)
            .apply()
    }
}
