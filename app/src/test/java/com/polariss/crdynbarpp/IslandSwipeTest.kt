package com.polariss.crdynbarpp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandSwipeTest {
    @Test fun coverTurnsEdgeOnBeforeShowingTheNewFace() {
        assertEquals(0f, coverAngle(0f), 0f)
        assertEquals(45f, coverAngle(0.25f), 0f)
        assertEquals(-90f, coverAngle(0.5f), 0f)
        assertEquals(-45f, coverAngle(0.75f), 0f)
        assertEquals(0f, coverAngle(1f), 0f)
    }

    @Test fun centeredWidthShrinksEquallyAndInterpolatesEasedProgress() {
        val start = CompactSwipe.dragWidth(400f, 0.5f)
        assertEquals(372f, start, 0.001f)
        assertEquals(start, CompactSwipe.dragWidth(400f, -0.5f), 0f)
        for (target in listOf(300f, 450f)) {
            for (step in 0..4) {
                val fraction = step / 4f
                assertEquals(start + (target - start) * fraction,
                    CompactSwipe.settleWidth(start, target, fraction), 0.001f)
            }
        }
    }

    @Test fun standardPanelFadesAreContinuousAndReachBothEndpoints() {
        for (opening in listOf(false, true)) {
            val samples = (0..100).map { PillMotion.panelFade(it / 100f, opening) }
            assertEquals(0f, samples.first(), 0f)
            assertEquals(1f, samples.last(), 0f)
            assertTrue(samples.zipWithNext().all { (a, b) -> b >= a && b - a < 0.04f })
        }
    }

    @Test fun interruptedPressReturnsFromCurrentScale() {
        val middle = IslandSwipe.pressScale(1f, true, 0.25f)
        assertTrue(middle in 0.95f..1f)
        assertEquals(middle, IslandSwipe.pressScale(middle, false, 0f), 0f)
        assertEquals(1f, IslandSwipe.pressScale(middle, false, 1f), 0f)
        assertEquals(0.95f, IslandSwipe.pressScale(1f, true, 1f), 0f)
    }

    @Test fun expandedHorizontalReleaseBelongsToRom() {
        assertTrue(IslandSwipe.shouldCollapseCard(20f, -176f, 3.5f))
        assertTrue(!IslandSwipe.shouldCollapseCard(200f, -176f, 3.5f))
        assertTrue(!IslandSwipe.shouldCollapseCard(0f, 176f, 3.5f))
        assertTrue(!IslandSwipe.handlesRelease(0))
        assertTrue(!IslandSwipe.handlesRelease(1))
        assertTrue(IslandSwipe.handlesRelease(2))
        assertTrue(!IslandSwipe.shouldCollapseUp(-175f, 3.5f))
        assertTrue(IslandSwipe.shouldCollapseUp(-176f, 3.5f))
        assertTrue(!IslandSwipe.shouldCollapseUp(176f, 3.5f))
    }

    @Test fun onlyConfirmedHorizontalDismissalsUseShortExit() {
        assertTrue(IslandSwipe.fastDismiss(1, true))
        assertTrue(!IslandSwipe.fastDismiss(1, false))
        assertTrue(!IslandSwipe.fastDismiss(2, true))
        assertTrue(!IslandSwipe.fastDismiss(0, true))
    }

    @Test fun upwardPreparationIsSubtleAndClamped() {
        assertEquals(1f, IslandSwipe.preparationScale(0f, 0f, 3.5f), 0f)
        assertEquals(1f, IslandSwipe.preparationScale(0f, -20f, 3.5f, 20f), 0f)
        val samples = (0..4).map { IslandSwipe.preparationScale(0f, -87.5f * it, 3.5f) }
        assertTrue(samples.zipWithNext().all { (a, b) -> b < a && b >= 0.96f })
        assertTrue(samples[0] - samples[1] > samples[2] - samples[3])
        assertEquals(0.968f, samples[2], 0.001f)
        assertEquals(1f, IslandSwipe.preparationScale(200f, -175f, 3.5f), 0f)
        assertEquals(1f, IslandSwipe.preparationScale(0f, 175f, 3.5f), 0f)
    }

    @Test fun preparationReturnsSmoothlyWithoutOvershoot() {
        val samples = (0..100).map { IslandSwipe.restorePreparation(0.96f, it / 100f) }
        assertEquals(0.96f, samples.first(), 0f)
        assertEquals(1f, samples.last(), 0f)
        assertTrue(samples.zipWithNext().all { (a, b) -> b >= a && b <= 1f })
        assertTrue(samples[1] - samples[0] < samples[20] - samples[19])
        assertTrue(samples[100] - samples[99] < samples[20] - samples[19])
    }

    @Test fun dragProgressAndScaleAreClamped() {
        assertEquals(0f, IslandSwipe.progress(0f, 600f), 0f)
        assertEquals(0.5f, IslandSwipe.progress(-300f, 600f), 0f)
        assertEquals(1f, IslandSwipe.progress(900f, 600f), 0f)
        assertEquals(0f, IslandSwipe.progress(100f, 0f), 0f)
        assertEquals(0.93f, IslandSwipe.scale(0.5f), 0.0001f)
    }
}
