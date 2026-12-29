package com.polariss.crdynbarpp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraPanelTest {
    @Test fun shellIsOpaqueWheneverContentIsVisible() {
        for (step in 0..100) {
            val alpha = step / 100f
            if (CameraPanel.contentAlpha(alpha) > 0f) {
                assertEquals(1f, CameraPanel.shellAlpha(alpha), 0f)
            }
        }
        assertEquals(0f, CameraPanel.shellAlpha(0f), 0f)
        assertEquals(1f, CameraPanel.contentAlpha(1f), 0.001f)
    }

    @Test fun centersOnDeviceAndClearsCamera() {
        val (offset, inset) = requireNotNull(CameraPanel.geometry(1264, 632, 140, 3.5f))
        assertEquals(18, offset)
        assertEquals(25f, offset + 2f * 3.5f, 0.5f)
        assertEquals(150.5f, offset + (2f + inset) * 3.5f, 0.5f)
    }

    @Test fun contentSettlesWithoutOvershootingCameraInset() {
        assertEquals(28f, CameraPanel.contentOffset(0f, 3.5f), 0f)
        assertEquals(0f, CameraPanel.contentOffset(1f, 3.5f), 0f)
        for (step in 1..100) {
            val previous = CameraPanel.contentOffset((step - 1) / 100f, 3.5f)
            val next = CameraPanel.contentOffset(step / 100f, 3.5f)
            org.junit.Assert.assertTrue(next in 0f..previous)
        }
    }

    @Test fun ignoresMissingOrOffCenterCutout() {
        assertNull(CameraPanel.geometry(1264, 100, 140, 3.5f))
        assertNull(CameraPanel.geometry(1264, 632, 0, 3.5f))
        assertNull(CameraPanel.geometry(1264, 632, 400, 3.5f))
    }
}
