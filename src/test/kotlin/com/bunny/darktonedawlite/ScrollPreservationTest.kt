package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.ScrollMemory
import com.bunny.darktonedawlite.engine.ScrollPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v2.1: adjusting the grid or opening/closing a menu must never
 * auto-scroll back to the top. The memory behind that is pinned here.
 */
class ScrollPreservationTest {

    @Test
    fun savedPositionIsRestoredExactly() {
        val memory = ScrollMemory()
        memory.save("tab:PATTERN", 0, 1240)
        memory.save("pattern:grid", 896, 0)
        assertEquals(ScrollPosition(0, 1240), memory.restore("tab:PATTERN"))
        assertEquals(ScrollPosition(896, 0), memory.restore("pattern:grid"))
    }

    @Test
    fun unknownKeyStartsAtTopAndKeysDoNotBleedIntoEachOther() {
        val memory = ScrollMemory()
        memory.save("tab:PATTERN", 0, 900)
        assertEquals(ScrollPosition.TOP, memory.restore("tab:MIXER"))
        assertEquals(ScrollPosition(0, 900), memory.restore("tab:PATTERN"))
        assertFalse(memory.has("tab:MIXER"))
        assertTrue(memory.has("tab:PATTERN"))
    }

    @Test
    fun latestManualScrollWins() {
        val memory = ScrollMemory()
        memory.save("keys:rest", 0, 300)
        memory.save("keys:rest", 0, 640)
        assertEquals(ScrollPosition(0, 640), memory.restore("keys:rest"))
        // Scrolling back to the top by hand is also remembered.
        memory.save("keys:rest", 0, 0)
        assertEquals(ScrollPosition.TOP, memory.restore("keys:rest"))
    }

    @Test
    fun negativePositionsClampToTopLeft() {
        val memory = ScrollMemory()
        memory.save("song:grid", -50, -10)
        assertEquals(ScrollPosition.TOP, memory.restore("song:grid"))
    }

    @Test
    fun restoreClampsToRebuiltContentSize() {
        // Content got shorter after an edit: land at the new bottom,
        // not past it, and never jump to the top.
        val saved = ScrollPosition(1200, 3000)
        assertEquals(ScrollPosition(800, 2000), saved.clamped(maxX = 800, maxY = 2000))
        assertEquals(ScrollPosition(1200, 3000), saved.clamped(maxX = 5000, maxY = 5000))
        assertEquals(ScrollPosition.TOP, saved.clamped(maxX = -1, maxY = -1))
    }

    @Test
    fun snapshotRoundTripsForRecreation() {
        val memory = ScrollMemory()
        memory.save("tab:PATTERN", 0, 1240)
        memory.save("pattern:grid", 896, 0)
        memory.save("panel:controls", 340, 0)
        val restored = ScrollMemory()
        restored.restoreSnapshot(memory.snapshot())
        assertEquals(ScrollPosition(0, 1240), restored.restore("tab:PATTERN"))
        assertEquals(ScrollPosition(896, 0), restored.restore("pattern:grid"))
        assertEquals(ScrollPosition(340, 0), restored.restore("panel:controls"))
    }

    @Test
    fun forgetOnlyForExplicitJumps() {
        val memory = ScrollMemory()
        memory.save("tab:SONG", 0, 500)
        memory.forget("tab:SONG")
        assertEquals(ScrollPosition.TOP, memory.restore("tab:SONG"))
    }
}
