package com.polariss.crdynbarpp

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal object PillMotion {
    // Sample the underdamped CHANGE_EASE response into the ROM's keyframe spec.
    // The final value is normalized so the pill comes to rest at its exact size.
    fun restoreScale(progress: Float, damping: Float): Float {
        val t = progress.coerceIn(0f, 1f)
        val ratio = damping.coerceIn(0.5f, 0.98f).toDouble()
        val frequency = sqrt(1.0 - ratio * ratio)
        fun response(time: Float): Double {
            val phase = 2.0 * Math.PI * time
            val angle = frequency * phase
            return 1.0 - exp(-ratio * phase) * (cos(angle) + ratio / frequency * sin(angle))
        }
        return (response(t) / response(1f)).toFloat()
    }

    // Folme SHOW_EASE and HIDDEN_EASE, normalized at the Compose tween boundary.
    fun panelFade(fraction: Float, opening: Boolean): Float {
        if (opening) return restoreScale(fraction, 0.95f).coerceIn(0f, 1f)
        fun critical(t: Double) = 1.0 - (1.0 + t) * exp(-t)
        val end = 2.0 * Math.PI
        return (critical(end * fraction.coerceIn(0f, 1f)) / critical(end)).toFloat()
    }

    // Eight quarter-dp steps. Leave press feedback and the last invisible frames alone.
    fun blurStep(x: Float): Int {
        if (!x.isFinite() || x <= 0.06f || x >= 0.96f) return 0
        return (8f * smooth((0.96f - x) / 0.54f)).roundToInt()
    }

    // Follow the existing spring even on a mid-flight reversal. The long axis leads,
    // while the short axis follows with a smaller overshoot on the return.
    fun height(scaleX: Float): Float {
        val x = scaleX.coerceIn(0f, 1.15f)
        return x * (1f + 0.18f * (1f - x))
    }

    fun opacity(scaleX: Float, original: Float): Float {
        // Only replace the ROM's scale-derived fade. Preserve independent visibility changes.
        if (scaleX >= 0.7f || abs(original - (scaleX / 0.7f).coerceIn(0f, 1f)) > 0.001f) return original
        return smooth(scaleX / 0.45f)
    }

    private fun smooth(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }
}
