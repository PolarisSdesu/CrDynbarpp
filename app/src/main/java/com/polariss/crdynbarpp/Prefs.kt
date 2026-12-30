package com.polariss.crdynbarpp

import android.content.SharedPreferences

internal enum class Language(val tag: String, val displayName: String) {
    SYSTEM("", ""),
    SIMPLIFIED("zh-CN", "简体中文"),
    TRADITIONAL("zh-TW", "繁體中文"),
    ENGLISH("en", "English"),
    JAPANESE("ja", "日本語"),
    KOREAN("ko", "한국어");

    companion object {
        fun fromTag(tag: String?) = entries.firstOrNull { it.tag == tag } ?: SYSTEM
    }
}

enum class MotionPreset(
    val id: String,
    @androidx.annotation.StringRes val label: Int,
    val openResponse: Float,
    val openDamping: Float,
    val closeResponse: Float,
    val closeDamping: Float,
    val axisStagger: Float,
    val swipeStiffness: Float,
    val swipeReturnDamping: Float,
) {
    MIUI_STANDARD(
        id = "miui_standard",
        label = R.string.standard,
        openResponse = 0.40f,
        openDamping = 0.82f,
        closeResponse = 0.40f,
        closeDamping = 0.82f,
        axisStagger = 0f,
        swipeStiffness = 322.2728f, // (2π / 0.35s)²
        swipeReturnDamping = 0.95f,
    ),
    IOS_BOUNCY(
        id = "ios_bouncy",
        label = R.string.bouncy,
        openResponse = 0.36f,
        openDamping = 0.60f,
        closeResponse = 0.28f,
        closeDamping = 0.70f,
        axisStagger = 0.07f,
        swipeStiffness = 680f,
        swipeReturnDamping = 0.60f,
    ),
    IOS_SNAPPY(
        id = "ios_snappy",
        label = R.string.snappy,
        openResponse = 0.26f,
        openDamping = 0.74f,
        closeResponse = 0.21f,
        closeDamping = 0.84f,
        axisStagger = 0.04f,
        swipeStiffness = 950f,
        swipeReturnDamping = 0.78f,
    ),
    CUSTOM(
        id = "custom",
        label = R.string.custom,
        openResponse = 0.40f,
        openDamping = 0.82f,
        closeResponse = 0.40f,
        closeDamping = 0.82f,
        axisStagger = 0f,
        swipeStiffness = 780f,
        swipeReturnDamping = 0.70f,
    );

    companion object {
        fun fromId(id: String?): MotionPreset =
            if (id == "ios_fluid") CUSTOM else entries.firstOrNull { it.id == id } ?: MIUI_STANDARD
    }
}

data class DynbarConfig(
    val islandLanguage: String = "",
    val hideAllProgress: Boolean = false,
    val hideStatusBarMediaProgress: Boolean = true,
    val hideKeyguardMediaProgress: Boolean = true,
    val enableIosMotion: Boolean = true,
    val enablePressFeedback: Boolean = true,
    val enableSwipePolish: Boolean = true,
    val enableFastCollapseFade: Boolean = true,
    val preset: MotionPreset = MotionPreset.MIUI_STANDARD,
    val openResponse: Float = MotionPreset.MIUI_STANDARD.openResponse,
    val openDamping: Float = MotionPreset.MIUI_STANDARD.openDamping,
    val closeResponse: Float = MotionPreset.MIUI_STANDARD.closeResponse,
    val closeDamping: Float = MotionPreset.MIUI_STANDARD.closeDamping,
    val axisStagger: Float = MotionPreset.MIUI_STANDARD.axisStagger,
    val swipeStiffness: Float = MotionPreset.MIUI_STANDARD.swipeStiffness,
    val swipeReturnDamping: Float = MotionPreset.MIUI_STANDARD.swipeReturnDamping,
)

// Progress and swipe settings are consumed directly by their hooks.
internal fun DynbarConfig.requiresMotionUpdate(previous: DynbarConfig): Boolean {
    if (enablePressFeedback != previous.enablePressFeedback || enableIosMotion != previous.enableIosMotion) return true
    if (!enableIosMotion) return false
    return enableFastCollapseFade != previous.enableFastCollapseFade ||
        openResponse != previous.openResponse || openDamping != previous.openDamping ||
        closeResponse != previous.closeResponse || closeDamping != previous.closeDamping ||
        axisStagger != previous.axisStagger
}

object Prefs {
    const val GROUP_NAME = "crdynbar_pp"

    const val KEY_ISLAND_LANGUAGE = "island_language"
    const val KEY_HIDE_ALL = "hide_all_progress"
    const val KEY_HIDE_STATUS_PROGRESS = "hide_status_media_progress"
    const val KEY_HIDE_KEYGUARD_PROGRESS = "hide_keyguard_media_progress"
    const val KEY_ENABLE_IOS_MOTION = "enable_ios_motion"
    const val KEY_ENABLE_PRESS_FEEDBACK = "enable_press_feedback"
    const val KEY_ENABLE_SWIPE_POLISH = "enable_swipe_polish"
    const val KEY_ENABLE_FAST_COLLAPSE_FADE = "enable_fast_collapse_fade"
    const val KEY_PRESET = "motion_preset"
    const val KEY_OPEN_RESPONSE = "open_response"
    const val KEY_OPEN_DAMPING = "open_damping"
    const val KEY_CLOSE_RESPONSE = "close_response"
    const val KEY_CLOSE_DAMPING = "close_damping"
    const val KEY_AXIS_STAGGER = "axis_stagger"
    const val KEY_SWIPE_STIFFNESS = "swipe_stiffness"
    const val KEY_SWIPE_RETURN_DAMPING = "swipe_return_damping"

    private fun SharedPreferences.finiteFloat(key: String, fallback: Float): Float =
        getFloat(key, fallback).takeIf { it.isFinite() } ?: fallback

    fun load(prefs: SharedPreferences?): DynbarConfig {
        if (prefs == null) return DynbarConfig()
        val preset = MotionPreset.fromId(prefs.getString(KEY_PRESET, MotionPreset.MIUI_STANDARD.id))
        fun parameter(key: String, fallback: Float) =
            if (preset == MotionPreset.MIUI_STANDARD) fallback else prefs.finiteFloat(key, fallback)
        return DynbarConfig(
            islandLanguage = Language.fromTag(prefs.getString(KEY_ISLAND_LANGUAGE, null)).tag,
            hideAllProgress = prefs.getBoolean(KEY_HIDE_ALL, false),
            hideStatusBarMediaProgress = prefs.getBoolean(KEY_HIDE_STATUS_PROGRESS, true),
            hideKeyguardMediaProgress = prefs.getBoolean(KEY_HIDE_KEYGUARD_PROGRESS, true),
            enableIosMotion = prefs.getBoolean(KEY_ENABLE_IOS_MOTION, true),
            enablePressFeedback = prefs.getBoolean(KEY_ENABLE_PRESS_FEEDBACK, true),
            enableSwipePolish = prefs.getBoolean(KEY_ENABLE_SWIPE_POLISH, true),
            enableFastCollapseFade = prefs.getBoolean(KEY_ENABLE_FAST_COLLAPSE_FADE, true),
            preset = preset,
            openResponse = parameter(KEY_OPEN_RESPONSE, preset.openResponse).coerceIn(0.18f, 0.65f),
            openDamping = parameter(KEY_OPEN_DAMPING, preset.openDamping).coerceIn(0.45f, 0.98f),
            closeResponse = parameter(KEY_CLOSE_RESPONSE, preset.closeResponse).coerceIn(0.16f, 0.55f),
            closeDamping = parameter(KEY_CLOSE_DAMPING, preset.closeDamping).coerceIn(0.50f, 0.98f),
            axisStagger = parameter(KEY_AXIS_STAGGER, preset.axisStagger).coerceIn(0.0f, 0.12f),
            swipeStiffness = parameter(KEY_SWIPE_STIFFNESS, preset.swipeStiffness).coerceIn(300f, 1200f),
            swipeReturnDamping = parameter(KEY_SWIPE_RETURN_DAMPING, preset.swipeReturnDamping).coerceIn(0.48f, 0.95f),
        )
    }

    fun save(prefs: SharedPreferences, config: DynbarConfig) {
        prefs.edit()
            .putString(KEY_ISLAND_LANGUAGE, config.islandLanguage)
            .putBoolean(KEY_HIDE_ALL, config.hideAllProgress)
            .putBoolean(KEY_HIDE_STATUS_PROGRESS, config.hideStatusBarMediaProgress)
            .putBoolean(KEY_HIDE_KEYGUARD_PROGRESS, config.hideKeyguardMediaProgress)
            .putBoolean(KEY_ENABLE_IOS_MOTION, config.enableIosMotion)
            .putBoolean(KEY_ENABLE_PRESS_FEEDBACK, config.enablePressFeedback)
            .putBoolean(KEY_ENABLE_SWIPE_POLISH, config.enableSwipePolish)
            .putBoolean(KEY_ENABLE_FAST_COLLAPSE_FADE, config.enableFastCollapseFade)
            .putString(KEY_PRESET, config.preset.id)
            .putFloat(KEY_OPEN_RESPONSE, config.openResponse)
            .putFloat(KEY_OPEN_DAMPING, config.openDamping)
            .putFloat(KEY_CLOSE_RESPONSE, config.closeResponse)
            .putFloat(KEY_CLOSE_DAMPING, config.closeDamping)
            .putFloat(KEY_AXIS_STAGGER, config.axisStagger)
            .putFloat(KEY_SWIPE_STIFFNESS, config.swipeStiffness)
            .putFloat(KEY_SWIPE_RETURN_DAMPING, config.swipeReturnDamping)
            .apply()
    }
}
