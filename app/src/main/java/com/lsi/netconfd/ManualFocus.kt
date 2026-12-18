package com.lsi.netconfd

import kotlin.math.abs
import kotlin.math.roundToInt

internal fun focusPosition(distance: Float?, nearest: Float?): Int? {
    if (distance == null || !distance.isFinite() || distance < 0f ||
        nearest == null || !nearest.isFinite() || nearest <= 0f) return null
    return ((distance / nearest).coerceIn(0f, 1f) * 1000).roundToInt()
}

internal class ManualFocus(private val target: Int) {
    private var firstFrame: Long? = null
    private var previous: Int? = null
    private var stableFrames = 0

    fun ready(timeMs: Long, moving: Boolean, position: Int?): Boolean {
        val start = firstFrame ?: timeMs.also { firstFrame = it }
        stableFrames = when {
            moving -> 0
            position == previous -> stableFrames + 1
            else -> 1
        }
        previous = position
        if (moving || stableFrames < 2) return false
        // A camera may quantize the target or omit distance metadata. Give it
        // time to move before accepting a stable alternative.
        return (position != null && abs(position - target) <= 1) || timeMs - start >= 300
    }
}

// Android reports reciprocal metres only on approximate or calibrated lenses.
internal fun minimumFocusMm(nearest: Float?): Int {
    if (nearest == null || !nearest.isFinite() || nearest <= 0f) return 0
    return kotlin.math.ceil(1000.0 / nearest).toInt()
}

internal fun focusDiopters(mm: Int): Float = if (mm == 0) 0f else 1000f / mm

internal fun observedFocusMm(diopters: Float?): Int {
    if (diopters == null || !diopters.isFinite() || diopters < 0f) return -1
    return if (diopters == 0f) 0 else (1000.0 / diopters).roundToInt()
}
