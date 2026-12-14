package com.rainy.droittrace.capture

data class CaptureState(
    val running: Boolean = false,
    val phase: String = "空闲",
    val detail: String = "",
    val startedAt: Long = 0L,
    val lastZipPath: String? = null,
    val lastZipSize: Long = 0L,
    val error: String? = null,
)
