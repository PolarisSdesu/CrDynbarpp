package com.polariss.crdynbarpp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PillIconTest {
    @Test fun blackNotificationMaskNeedsTintEvenWithTransparentEdges() {
        assertTrue(PillIcon.needsLightTint(intArrayOf(0, 0xff000000.toInt(), 0x33000000)))
        assertTrue(PillIcon.needsLightTint(intArrayOf(0xff0d0d0d.toInt(), 0x10ffffff)))
    }

    @Test fun visibleArtworkAndEmptyIconsKeepTheirOwnHandling() {
        assertFalse(PillIcon.needsLightTint(intArrayOf(0, 0x00ffffff)))
        assertFalse(PillIcon.needsLightTint(intArrayOf(0xff000000.toInt(), 0xffffffff.toInt())))
        assertFalse(PillIcon.needsLightTint(intArrayOf(0xff0088ee.toInt())))
    }
}
