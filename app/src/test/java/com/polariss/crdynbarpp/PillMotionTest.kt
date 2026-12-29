package com.polariss.crdynbarpp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PillMotionTest {
    @Test fun restoreEndsAtUnitScaleAndDampingControlsOvershoot() {
        for (damping in listOf(0.5f, 0.82f, 0.98f)) {
            assertEquals(0f, PillMotion.restoreScale(0f, damping), 0f)
            assertEquals(1f, PillMotion.restoreScale(1f, damping), 0f)
            assertTrue(PillMotion.restoreScale(0.01f, damping) < 0.003f)
        }
        val elastic = PillMotion.restoreScale(0.58f, 0.5f)
        val standard = PillMotion.restoreScale(0.58f, 0.82f)
        assertTrue(elastic > standard)
        assertTrue(standard in 0.9f..1.03f)
    }

    @Test fun blurRampsOnlyWithinVisibleShrinkRange() {
        for (x in listOf(Float.NaN, -0.1f, 0f, 0.98f, 1f, 1.08f)) {
            assertEquals(0, PillMotion.blurStep(x))
        }
        assertEquals(4, PillMotion.blurStep(0.69f))
        assertEquals(8, PillMotion.blurStep(0.42f))
        for (i in 10..99) {
            assertTrue(PillMotion.blurStep(i / 100f) >= PillMotion.blurStep((i + 1) / 100f))
        }
    }

    @Test fun heightFollowsWidthWithLessOvershoot() {
        assertEquals(0f, PillMotion.height(-0.05f), 0f)
        assertEquals(1f, PillMotion.height(1f), 0f)
        assertTrue(PillMotion.height(1.08f) in 1.06f..1.08f)
        for (i in 1..99) {
            val x = i / 100f
            assertTrue(PillMotion.height(x) > x)
            assertTrue(PillMotion.height(x) < PillMotion.height(x + 0.01f))
        }
    }

    @Test fun fadeTracksOnlyMorphOpacity() {
        assertEquals(0f, PillMotion.opacity(0f, 0f), 0f)
        assertEquals(0.5f, PillMotion.opacity(0.225f, 0.225f / 0.7f), 0.001f)
        assertEquals(1f, PillMotion.opacity(0.5f, 0.5f / 0.7f), 0f)
        assertEquals(0.2f, PillMotion.opacity(0.5f, 0.2f), 0f)
    }
}
