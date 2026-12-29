package com.polariss.crdynbarpp

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionConfigTest {
    private val current = DynbarConfig()

    @Test fun independentHooksDoNotRebuildSprings() {
        assertFalse(current.requiresMotionUpdate(current))
        assertFalse(current.copy(hideStatusBarMediaProgress = false, hideKeyguardMediaProgress = false)
            .requiresMotionUpdate(current))
        assertFalse(current.copy(enableSwipePolish = false, swipeReturnDamping = 0.8f, swipeStiffness = 600f)
            .requiresMotionUpdate(current))
    }

    @Test fun changedMotionSettingsRefreshSprings() {
        listOf(
            current.copy(enableIosMotion = false), current.copy(enableFastCollapseFade = false),
            current.copy(enablePressFeedback = false), current.copy(axisStagger = 0.02f),
            current.copy(openResponse = 0.41f), current.copy(closeResponse = 0.3f),
            current.copy(openDamping = 0.8f), current.copy(closeDamping = 0.9f),
        ).forEach { assertTrue(it.requiresMotionUpdate(current)) }
    }

    @Test fun disabledMotionStillAllowsIndependentPressFeedback() {
        val off = current.copy(enableIosMotion = false)
        assertFalse(off.copy(closeResponse = 0.3f).requiresMotionUpdate(off))
        assertTrue(off.copy(enablePressFeedback = false).requiresMotionUpdate(off))
        assertTrue(current.requiresMotionUpdate(off))
    }

    @Test fun invalidValuesFallBackToSelectedPresetOrClamp() {
        val values = mapOf(
            Prefs.KEY_PRESET to MotionPreset.IOS_BOUNCY.id,
            Prefs.KEY_CLOSE_RESPONSE to Float.NaN,
            Prefs.KEY_OPEN_RESPONSE to Float.POSITIVE_INFINITY,
            Prefs.KEY_AXIS_STAGGER to -2f,
        )
        val prefs = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) {
            _, _, args -> values[args[0]] ?: args[1]
        } as SharedPreferences
        val loaded = Prefs.load(prefs)
        assertEquals(MotionPreset.IOS_BOUNCY.closeResponse, loaded.closeResponse, 0f)
        assertEquals(MotionPreset.IOS_BOUNCY.openResponse, loaded.openResponse, 0f)
        assertEquals(0f, loaded.axisStagger, 0f)
    }
}
