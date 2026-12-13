package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.KeyboardLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v2.1: the piano keys must always show. These pin the guaranteed
 * heights so the Keys tab keyboard can never collapse to 0 again and
 * the pop-up panel always leaves real room for its keys.
 */
class KeyboardLayoutTest {

    @Test
    fun keysTabKeyboardHasFixedGuaranteedHeightBothRotations() {
        assertEquals(300, KeyboardLayout.keysTabKeyboardHeightDp(landscape = false))
        assertEquals(190, KeyboardLayout.keysTabKeyboardHeightDp(landscape = true))
    }

    @Test
    fun panelHeaderAndMinimumBothRotations() {
        assertEquals(124, KeyboardLayout.panelHeaderHeightDp(landscape = false))
        assertEquals(62, KeyboardLayout.panelHeaderHeightDp(landscape = true))
        // Minimum is header + 180dp of key space.
        assertEquals(124 + 180, KeyboardLayout.panelMinHeightDp(landscape = false))
        assertEquals(62 + 180, KeyboardLayout.panelMinHeightDp(landscape = true))
    }

    @Test
    fun panelSizesOnTallPortraitScreen() {
        // 800dp tall portrait: 1/3 would be 267, below the 304 minimum.
        assertEquals(304, KeyboardLayout.panelTargetHeightDp(800, 1.0 / 3.0, landscape = false))
        assertEquals(400, KeyboardLayout.panelTargetHeightDp(800, 0.5, landscape = false))
        // Full leaves 124dp above for transport + tab bar.
        assertEquals(676, KeyboardLayout.panelTargetHeightDp(800, 1.0, landscape = false))
    }

    @Test
    fun panelSizesOnShortLandscapeScreenStillShowKeys() {
        // 360dp tall landscape: 1/3 and 1/2 both clamp to the minimum.
        assertEquals(242, KeyboardLayout.panelTargetHeightDp(360, 1.0 / 3.0, landscape = true))
        assertEquals(242, KeyboardLayout.panelTargetHeightDp(360, 0.5, landscape = true))
        assertEquals(242, KeyboardLayout.panelTargetHeightDp(360, 1.0, landscape = true))
        // Taller landscape: sizes spread out again.
        assertEquals(300, KeyboardLayout.panelTargetHeightDp(600, 0.5, landscape = true))
        assertEquals(476, KeyboardLayout.panelTargetHeightDp(600, 1.0, landscape = true))
    }

    @Test
    fun panelKeyboardNeverBelowMinimumAtAnySizeOrRotation() {
        for (landscape in listOf(false, true)) {
            for (root in listOf(200, 320, 360, 480, 640, 800, 1000)) {
                for (fraction in listOf(1.0 / 3.0, 0.5, 1.0)) {
                    val panel = KeyboardLayout.panelTargetHeightDp(root, fraction, landscape)
                    val keys = KeyboardLayout.panelKeyboardHeightDp(panel, landscape)
                    assertTrue(
                        "root=$root fraction=$fraction landscape=$landscape keys=$keys",
                        keys >= KeyboardLayout.PANEL_KEYBOARD_MIN_DP
                    )
                    assertTrue(panel >= KeyboardLayout.panelMinHeightDp(landscape))
                }
            }
        }
    }

    @Test
    fun panelTargetNeverExceedsRootWhenRootIsUsable() {
        for (landscape in listOf(false, true)) {
            for (root in listOf(400, 640, 800, 1200)) {
                for (fraction in listOf(1.0 / 3.0, 0.5, 1.0)) {
                    assertTrue(
                        KeyboardLayout.panelTargetHeightDp(root, fraction, landscape) <= root
                    )
                }
            }
        }
    }
}
