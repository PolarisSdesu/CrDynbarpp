package com.polariss.dynbarpp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandSwipeTest {
    @Test fun compactWidthFollowsSpringInBothDirections() {
        for ((from, to) in listOf(280f to 340f, 340f to 280f)) {
            assertEquals(from, to * CompactSwipe.widthScale(to, from, 1f), 0.001f)
            assertEquals(310f, to * CompactSwipe.widthScale(to, from, 0.5f), 0.001f)
            assertEquals(to, to * CompactSwipe.widthScale(to, from, 0f), 0.001f)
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

    @Test fun horizontalDragNeverFades() {
        for (offset in listOf(-600f, -175f, 0f, 175f, 600f)) {
            val progress = IslandSwipe.progress(offset, 600f)
            assertEquals(1f, IslandSwipe.dragAlpha(progress, false), 0f)
            assertEquals(IslandSwipe.opacity(progress), IslandSwipe.dragAlpha(progress, true), 0f)
        }
    }

    @Test fun blurOnlyDuringHorizontalMotionOrPanelTransition() {
        assertEquals(0f, IslandSwipe.blurAmount(1f, 0f, false), 0f)
        assertEquals(0f, IslandSwipe.blurAmount(0f, 0f, false), 0f)
        assertEquals(0f, IslandSwipe.blurAmount(1f, 0.5f, true), 0f)
        assertEquals(0.4f, IslandSwipe.blurAmount(1f, 0.5f, false), 0f)
        assertEquals(1f, IslandSwipe.blurAmount(0.5f, 0f, false), 0f)
    }

    @Test fun expandedHorizontalReleaseBelongsToRom() {
        assertTrue(!IslandSwipe.handlesRelease(0))
        assertTrue(!IslandSwipe.handlesRelease(1))
        assertTrue(IslandSwipe.handlesRelease(2))
        assertTrue(!IslandSwipe.shouldCollapseUp(-175f, 3.5f))
        assertTrue(IslandSwipe.shouldCollapseUp(-176f, 3.5f))
        assertTrue(!IslandSwipe.shouldCollapseUp(176f, 3.5f))
    }

    @Test fun dragUsesExpandedCardDimensionsAndClampedOpacity() {
        assertEquals(0f, IslandSwipe.progress(0f, 600f), 0f)
        assertEquals(0.5f, IslandSwipe.progress(-300f, 600f), 0f)
        assertEquals(1f, IslandSwipe.progress(900f, 600f), 0f)
        assertEquals(0f, IslandSwipe.progress(100f, 0f), 0f)
        assertEquals(0.93f, IslandSwipe.scale(0.5f), 0.0001f)
        assertEquals(0.6f, IslandSwipe.opacity(0.5f), 0.0001f)
        assertEquals(0.2f, IslandSwipe.opacity(1f), 0.0001f)
    }
}
