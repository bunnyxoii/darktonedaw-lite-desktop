package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test

/**
 * SHARE from DarkFamiliar deep test: assistant-only items
 * (negations, genre parsing, bend-direction words) are not
 * present on PC — DarkToneDAW Lite has no AI assistant
 * (verified: no Familiar/chat code in tree). The engine-level
 * equivalents checked here: row-0 / index -1 refusals,
 * held-tone bend direction in the engine, NaN JSON.
 */
class Deep328ShareFamiliarTest {

    @Test fun rowZeroIndexMinusOneRefused() {
        val p = Project(); VocalGridRows.ensure(p)
        val track = p.vocalTracks[0]
        VocalStack.addPreset(track, VocalPreset.ROBOT)
        assertFalse(VocalStack.remove(track, -1))
        assertFalse(VocalStack.setBypass(track, -1, true))
        assertFalse(Rows.removeRow(p, -1))
        assertEquals(-1, Rows.duplicateRow(p, -1))
        assertFalse(VocalGridRows.removeRow(p, -1))
        assertFalse(VocalGridRows.renameRow(p, -1, "x"))
        assertTrue(VocalGridRows.blocksOn(p, -1).isEmpty())
        // Typed row 0 in touch-select pulls up to row 1, never -1.
        val r = TouchSelect.manualBySquares("1", "16", "0", "0", 20, 128)
        assertNotNull(r.selection)
        assertEquals(0, r.selection!!.rowStart)
        assertTrue(r.selection!!.rowEnd >= 0)
        // Loop numbers from 0 refuse plainly, change nothing.
        val before = ProjectIO.save(p)
        val msg = LoopRegion.setFromUiNumbers(p, 0, 16)
        assertTrue(msg.isNotBlank())
        assertFalse(LoopRegion.active(p))
        assertEquals(before, ProjectIO.save(p))
    }

    @Test fun heldToneBendDirectionEngine() {
        val up = HeldToneSpec(enabled = true, startSemitones = 0.0,
            endSemitones = 12.0, shape = HeldBendShape.STRAIGHT)
        assertTrue(HeldTone.pitchAt(up.clamped(), 0.0) <
            HeldTone.pitchAt(up.clamped(), 1.0))
        val down = HeldToneSpec(enabled = true, startSemitones = 0.0,
            endSemitones = -12.0, shape = HeldBendShape.STRAIGHT)
        assertTrue(HeldTone.pitchAt(down.clamped(), 0.0) >
            HeldTone.pitchAt(down.clamped(), 1.0))
    }

    @Test fun nanJsonSaveLoad() {
        val p = Project(); VocalGridRows.ensure(p)
        p.bpm = Double.NaN
        p.masterVolume = Float.POSITIVE_INFINITY
        val saved = ProjectIO.save(p)
        assertFalse(saved.contains("NaN"))
        assertFalse(saved.contains("Infinity"))
        val loaded = ProjectIO.load(saved)
        assertTrue(loaded.bpm.isFinite())
        assertEquals(saved, ProjectIO.save(loaded))
        val poisoned = saved.replaceFirst(
            Regex("\"bpm\": [0-9.]+"), "\"bpm\": 1e999")
        assertTrue(ProjectIO.load(poisoned).bpm.isFinite())
    }
}
