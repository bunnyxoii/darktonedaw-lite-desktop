package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.desktop.Main
import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/**
 * Dec 20 2026: key note-name labels + Record Keys to Grid —
 * editable blocks on a dedicated row carrying the exact patch.
 */
class SynthGridRowTest {

    private fun peak(a: FloatArray): Float {
        var p = 0f
        for (v in a) {
            assertTrue("finite", v.isFinite())
            p = maxOf(p, abs(v))
        }
        return p
    }

    private fun tweakedPatch(): SynthPatch =
        SynthPresets.byName("Cathedral Scream Lead").copy().apply {
            cutoff = 0.31f; resonance = 0.77f; attack = 0.123f
            release = 1.7f; oscMix = 0.66f; volume = 0.9f
            name = "My Tweaked Scream"
        }

    private fun project32(): Project {
        val p = Project()
        p.bpm = 120.0
        p.patterns.clear()
        p.patterns.add(Pattern("P1", 32, Channel.defaultChannels()))
        p.blocks.clear(); p.blocks.add(Block(0, 0))
        return p
    }

    @Test fun midiToNoteNameLabels() {
        assertEquals("C4", Main.noteName(60))
        assertEquals("C#4", Main.noteName(61))
        assertEquals("D4", Main.noteName(62))
        assertEquals("A4", Main.noteName(69))
        assertEquals("B4", Main.noteName(71))
        assertEquals("C5", Main.noteName(72))
        assertEquals("C3", Main.noteName(48))
        // White keys: letter only, octave number on C.
        assertEquals("C4", Main.whiteKeyLabel(60))
        assertEquals("D", Main.whiteKeyLabel(62))
        assertEquals("E", Main.whiteKeyLabel(64))
        assertEquals("F", Main.whiteKeyLabel(65))
        assertEquals("G", Main.whiteKeyLabel(67))
        assertEquals("A", Main.whiteKeyLabel(69))
        assertEquals("B", Main.whiteKeyLabel(71))
        assertEquals("C5", Main.whiteKeyLabel(72))
        // Black keys: small sharps, no octave.
        for ((midi, label) in listOf(
            61 to "C#", 63 to "D#", 66 to "F#", 68 to "G#", 70 to "A#"
        )) assertEquals(label, Main.blackKeyLabel(midi))
    }

    @Test fun emptyTakeChangesNothing() {
        val p = project32()
        val before = ProjectIO.save(p)
        val rowsBefore = p.patterns[0].channels.size
        val r = SynthGridRow.applyGridTake(
            p, 0, emptyList(), 120.0, QuantizeStrength.LIGHT, 0.0,
            tweakedPatch()
        )
        assertEquals(0, r.notesWritten)
        assertEquals(-1, r.rowIndex)
        assertFalse(r.createdRow)
        assertEquals(rowsBefore, p.patterns[0].channels.size)
        assertEquals(before, ProjectIO.save(p))
    }

    @Test fun takeWritesBlocksOnDedicatedRowWithExactPatch() {
        val p = project32()
        val patch = tweakedPatch()
        // 120 BPM: one step = 125 ms. Notes at step 0 and 4.
        val played = listOf(
            PlayedKey(60, 0.9f, 0, 0, 250),
            PlayedKey(64, 0.8f, 0, 500, 750),
            PlayedKey(67, 0.85f, 0, 500, 1000)
        )
        val r = SynthGridRow.applyGridTake(
            p, 0, played, 120.0, QuantizeStrength.FULL, 0.0, patch
        )
        assertEquals(3, r.notesWritten)
        assertTrue(r.createdRow)
        val row = p.patterns[0].channels[r.rowIndex]
        assertEquals("Synth: My Tweaked Scream", row.displayName())
        // Exact patch, tweaks included, encoded on the row.
        assertEquals(SynthIO.encodePatch(patch.copy().clampAll()),
            row.synthPatchData)
        val decoded = SynthIO.decodePatch(row.synthPatchData)
        assertEquals(0.31f, decoded.cutoff, 0.0001f)
        assertEquals(0.77f, decoded.resonance, 0.0001f)
        assertEquals(0.123f, decoded.attack, 0.0001f)
        assertEquals("My Tweaked Scream", decoded.name)
        // Editable blocks at the played steps/pitches.
        val notes = row.notes.sortedBy { it.startStep }
        assertEquals(listOf(60, 64, 67), notes.map { it.midi })
        assertEquals(0.0, notes[0].startStep, 0.001)
        assertEquals(4.0, notes[1].startStep, 0.001)
        assertTrue(notes[0].lengthSteps >= 1.0)
        // Other rows untouched.
        assertTrue(p.patterns[0].channels
            .filterIndexed { i, _ -> i != r.rowIndex }
            .all { it.synthPatchData.isEmpty() })
    }

    @Test fun samePatchReusesRowDifferentPatchGetsOwnRow() {
        val p = project32()
        val patch = tweakedPatch()
        val one = listOf(PlayedKey(60, 0.9f, 0, 0, 250))
        val r1 = SynthGridRow.applyGridTake(
            p, 0, one, 120.0, QuantizeStrength.FULL, 0.0, patch)
        val rowsAfterFirst = p.patterns[0].channels.size
        // Same exact patch again: same row, blocks add on top.
        val r2 = SynthGridRow.applyGridTake(
            p, 0, listOf(PlayedKey(62, 0.9f, 0, 1000, 1250)),
            120.0, QuantizeStrength.FULL, 0.0, patch.copy())
        assertEquals(r1.rowIndex, r2.rowIndex)
        assertFalse(r2.createdRow)
        assertEquals(rowsAfterFirst, p.patterns[0].channels.size)
        assertEquals(2, p.patterns[0].channels[r1.rowIndex].notes.size)
        // Tweaked copy, same name: NEW row, old blocks keep
        // their exact sound (plain conflict rule).
        val other = patch.copy().apply { cutoff = 0.9f }
        val r3 = SynthGridRow.applyGridTake(
            p, 0, one, 120.0, QuantizeStrength.FULL, 0.0, other)
        assertTrue(r3.createdRow)
        assertNotEquals(r1.rowIndex, r3.rowIndex)
        assertEquals(SynthIO.encodePatch(patch.copy().clampAll()),
            p.patterns[0].channels[r1.rowIndex].synthPatchData)
        assertEquals(2, p.patterns[0].channels[r1.rowIndex].notes.size)
        assertTrue(r3.rowName.contains("My Tweaked Scream"))
    }

    @Test fun playheadOffsetBpmAndQuantize() {
        val p = project32()
        // Playhead at step 8 when Record was pressed, 120 BPM
        // (125 ms/step): a note 260 ms in is step 8 + 2.08.
        val played = listOf(PlayedKey(60, 0.9f, 0, 260, 510))
        val full = SynthGridRow.applyGridTake(
            p, 0, played, 120.0, QuantizeStrength.FULL, 8.0,
            tweakedPatch())
        val note = p.patterns[0].channels[full.rowIndex].notes.single()
        assertEquals(10.0, note.startStep, 0.001)
        // OFF keeps it exactly as played (8 + 260/125 = 10.08).
        val p2 = project32()
        val off = SynthGridRow.applyGridTake(
            p2, 0, played, 120.0, QuantizeStrength.OFF, 8.0,
            tweakedPatch())
        val note2 = p2.patterns[0].channels[off.rowIndex].notes.single()
        assertEquals(10.08, note2.startStep, 0.01)
        // BPM matters: at 60 BPM the same 260 ms is 1.04 steps.
        val p3 = project32()
        val slow = SynthGridRow.applyGridTake(
            p3, 0, played, 60.0, QuantizeStrength.OFF, 8.0,
            tweakedPatch())
        val note3 = p3.patterns[0].channels[slow.rowIndex].notes.single()
        assertEquals(9.04, note3.startStep, 0.01)
    }

    @Test fun projectRoundTripKeepsPatchAndBlocks() {
        val p = project32()
        val patch = tweakedPatch()
        val r = SynthGridRow.applyGridTake(
            p, 0,
            listOf(PlayedKey(60, 0.9f, 0, 0, 500),
                   PlayedKey(65, 0.9f, 0, 500, 1000)),
            120.0, QuantizeStrength.FULL, 0.0, patch)
        val saved = ProjectIO.save(p)
        assertTrue(saved.contains("\"synthPatch\""))
        val loaded = ProjectIO.load(saved)
        val row = loaded.patterns[0].channels[r.rowIndex]
        assertEquals(p.patterns[0].channels[r.rowIndex].synthPatchData,
            row.synthPatchData)
        assertEquals(2, row.notes.size)
        assertEquals("Synth: My Tweaked Scream", row.displayName())
        // Save -> load -> save is stable.
        assertEquals(saved, ProjectIO.save(loaded))
        // And it still renders the patch after loading.
        assertTrue(peak(Engine.renderProject(loaded)) > 0.01f)
    }

    @Test fun oldProjectWithoutSynthPatchUnchanged() {
        val p = project32()
        p.patterns[0].channels[6].notes.add(NoteEvent(0.0, 2.0, 60, 0.9f))
        val saved = ProjectIO.save(p)
        assertFalse("no new field in ordinary songs",
            saved.contains("synthPatch"))
        val loaded = ProjectIO.load(saved)
        assertTrue(loaded.patterns[0].channels
            .all { it.synthPatchData.isEmpty() })
        assertEquals(saved, ProjectIO.save(loaded))
        assertTrue(peak(Engine.renderProject(loaded)) > 0.01f)
    }

    @Test fun synthRowRendersThroughPatchInMixAndStem() {
        fun renderWith(patch: SynthPatch): Pair<FloatArray, Int> {
            val p = project32()
            // Silence the default rows: only the synth row sounds.
            for (c in p.patterns[0].channels) c.mute = true
            val r = SynthGridRow.applyGridTake(
                p, 0, listOf(PlayedKey(60, 0.95f, 0, 0, 1000)),
                120.0, QuantizeStrength.FULL, 0.0, patch)
            return Engine.renderProject(p) to r.rowIndex
        }
        val (bright, rowIdx) = renderWith(
            SynthPresets.byName("Cathedral Scream Lead"))
        val (dark, _) = renderWith(
            SynthPresets.byName("Coffin Sub Bass"))
        assertTrue("synth row audible in mix", peak(bright) > 0.01f)
        assertTrue("different patch, different audio",
            bright.indices.any { abs(bright[it] - dark[it]) > 0.001f })
        // Stem by row index carries the synth row alone.
        val p = project32()
        val r = SynthGridRow.applyGridTake(
            p, 0, listOf(PlayedKey(60, 0.95f, 0, 0, 1000)),
            120.0, QuantizeStrength.FULL, 0.0,
            SynthPresets.byName("Cathedral Scream Lead"))
        assertEquals(rowIdx, r.rowIndex)
        val stem = Engine.renderStemByIndex(p, r.rowIndex)
        assertTrue("synth row audible in its stem", peak(stem) > 0.01f)
        // Muting the row silences it in the mix.
        for (c in p.patterns[0].channels) c.mute = true
        assertTrue("muted synth row silent",
            peak(Engine.renderProject(p)) < 0.001f)
        // MIDI export carries the blocks as notes.
        p.patterns[0].channels[r.rowIndex].mute = false
        val midi = MidiExport.exportPattern(p, 0)
        assertTrue(midi.size > 50)
        assertEquals('M'.code.toByte(), midi[0])
    }

    @Test fun synthRowBlocksStayEditable() {
        val p = project32()
        val r = SynthGridRow.applyGridTake(
            p, 0, listOf(PlayedKey(60, 0.9f, 0, 0, 500)),
            120.0, QuantizeStrength.FULL, 0.0, tweakedPatch())
        val row = p.patterns[0].channels[r.rowIndex]
        // Move/repitch the block like any grid block; the row
        // still renders through the exact patch.
        row.notes[0].startStep = 8.0
        row.notes[0].midi = 72
        for (c in p.patterns[0].channels) if (c !== row) c.mute = true
        val audio = Engine.renderProject(p)
        assertTrue(peak(audio) > 0.01f)
        // Nothing before step 8 (8 steps at 120 BPM = 1 s).
        val firstSecond = audio.copyOfRange(0, 48000 * 2)
        assertTrue("block moved, silence before it",
            peak(firstSecond) < 0.001f)
    }

    @Test fun synthRecordingNumberingNeverOverwrites() {
        assertEquals("Synth Recording 1",
            SynthGridRow.nextRecordingName(emptyList()))
        assertEquals("Synth Recording 2",
            SynthGridRow.nextRecordingName(listOf("Synth Recording 1")))
        assertEquals("Synth Recording 3",
            SynthGridRow.nextRecordingName(
                listOf("Synth Recording 1", "Synth Recording 2")))
        // A gap is never reused: 1 and 3 taken -> next is 4,
        // so no old take is ever overwritten or confused.
        assertEquals("Synth Recording 4",
            SynthGridRow.nextRecordingName(
                listOf("Synth Recording 1", "Synth Recording 3")))
        // Renamed/other takes do not disturb the numbering.
        assertEquals("Synth Recording 2",
            SynthGridRow.nextRecordingName(
                listOf("Synth Recording 1", "My Song", "Keys take")))
        // Grid takes carry their auto-name as the take/layer
        // name, sharing the same numbering as synth songs.
        val p = project32()
        val r = SynthGridRow.applyGridTake(
            p, 0, listOf(PlayedKey(60, 0.9f, 0, 0, 250)),
            120.0, QuantizeStrength.FULL, 0.0, tweakedPatch(),
            SynthGridRow.nextRecordingName(listOf("Synth Recording 1")))
        assertEquals("Synth Recording 2", r.take!!.layerName)
        assertTrue(p.beatboxLayers.any { it.name == "Synth Recording 2" })
    }
}
