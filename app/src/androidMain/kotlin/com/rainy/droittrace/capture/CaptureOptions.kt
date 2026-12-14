package com.rainy.droittrace.capture

import android.content.Intent
import android.os.Bundle

data class CaptureOptions(
    val logcat: Boolean = true,
    val dmesg: Boolean = true,
    val dumpsys: Boolean = true,
    val systemSnapshot: Boolean = true,
    val anrTombstones: Boolean = true,
    val dropbox: Boolean = false,
    val screenRecord: Boolean = true,
    val audio: Boolean = false,
    val bitrateMbps: Int = 8,
) {
    fun toBundle(): Bundle = Bundle().apply {
        putBoolean(KEY_LOGCAT, logcat)
        putBoolean(KEY_DMESG, dmesg)
        putBoolean(KEY_DUMPSYS, dumpsys)
        putBoolean(KEY_SYSTEM_SNAPSHOT, systemSnapshot)
        putBoolean(KEY_ANR_TOMBSTONES, anrTombstones)
        putBoolean(KEY_DROPBOX, dropbox)
        putBoolean(KEY_SCREEN_RECORD, screenRecord)
        putBoolean(KEY_AUDIO, audio)
        putInt(KEY_BITRATE, bitrateMbps)
    }

    companion object {
        private const val KEY_LOGCAT = "logcat"
        private const val KEY_DMESG = "dmesg"
        private const val KEY_DUMPSYS = "dumpsys"
        private const val KEY_SYSTEM_SNAPSHOT = "system_snapshot"
        private const val KEY_ANR_TOMBSTONES = "anr_tombstones"
        private const val KEY_DROPBOX = "dropbox"
        private const val KEY_SCREEN_RECORD = "screen_record"
        private const val KEY_AUDIO = "audio"
        private const val KEY_BITRATE = "bitrate"

        fun fromBundle(bundle: Bundle?): CaptureOptions {
            if (bundle == null) return CaptureOptions()
            return CaptureOptions(
                logcat = bundle.getBoolean(KEY_LOGCAT, true),
                dmesg = bundle.getBoolean(KEY_DMESG, true),
                dumpsys = bundle.getBoolean(KEY_DUMPSYS, true),
                systemSnapshot = bundle.getBoolean(KEY_SYSTEM_SNAPSHOT, true),
                anrTombstones = bundle.getBoolean(KEY_ANR_TOMBSTONES, true),
                dropbox = bundle.getBoolean(KEY_DROPBOX, false),
                screenRecord = bundle.getBoolean(KEY_SCREEN_RECORD, true),
                audio = bundle.getBoolean(KEY_AUDIO, false),
                bitrateMbps = bundle.getInt(KEY_BITRATE, 8),
            )
        }

        fun fromIntent(intent: Intent): CaptureOptions {
            val bundle = intent.getBundleExtra(EXTRA_OPTIONS)
            if (bundle != null) return fromBundle(bundle)
            // Flat extras are handy for adb-driven smoke tests and automation.
            return CaptureOptions(
                logcat = intent.getBooleanExtra(KEY_LOGCAT, true),
                dmesg = intent.getBooleanExtra(KEY_DMESG, true),
                dumpsys = intent.getBooleanExtra(KEY_DUMPSYS, true),
                systemSnapshot = intent.getBooleanExtra(KEY_SYSTEM_SNAPSHOT, true),
                anrTombstones = intent.getBooleanExtra(KEY_ANR_TOMBSTONES, true),
                dropbox = intent.getBooleanExtra(KEY_DROPBOX, false),
                screenRecord = intent.getBooleanExtra(KEY_SCREEN_RECORD, true),
                audio = intent.getBooleanExtra(KEY_AUDIO, false),
                bitrateMbps = intent.getIntExtra(KEY_BITRATE, 8),
            )
        }
    }
}

const val EXTRA_OPTIONS = "com.rainy.droittrace.extra.OPTIONS"
const val EXTRA_RESULT_CODE = "com.rainy.droittrace.extra.RESULT_CODE"
const val EXTRA_RESULT_DATA = "com.rainy.droittrace.extra.RESULT_DATA"
