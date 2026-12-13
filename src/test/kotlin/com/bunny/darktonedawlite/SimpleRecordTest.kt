package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test

/**
 * Record My Keys (v2.2): exact notes -> blocks.
 * 120 BPM is used throughout unless stated: one step (16th) = 125 ms,
 * one bar (16 steps) = 2000 ms, so every expected block is exact.
 */
class SimpleRecordTest {

    private fun project(lengthSteps: Int = 16): Project =
        Project(bpm = 120.0, patterns = mutableListOf(Pattern("P1", lengthSteps)))

    private fun session(
        tappedAt: Long = 10_000L, countInMs: Long = 0L, bpm: Double = 120.0
    ) = SimpleRecordSession(bpm, patternIndex = 0, startChannelIndex = 5,
        tappedAtMs = tappedAt, countInMs = countInMs)

    private fun notesIn(project: Project, row: Int): List<NoteEvent> =
        project.patterns[0].channels[row].notes.sortedBy { it.startStep }

    // ---- Timing maths -------------------------------------------------

    @Test
    fun stepTimingExactAtProjectBpm() {
        assertEquals(125.0, SimpleRecord.stepDurationMs(120.0), 0.0)
        assertEquals(250.0, SimpleRecord.stepDurationMs(60.0), 0.0)
        assertEquals(1.0, SimpleRecord.msToSteps(125, 120.0), 0.0)
        assertEquals(16.0, SimpleRecord.msToSteps(2000, 120.0), 0.0)
        assertEquals(4.0, SimpleRecord.msToSteps(1000, 60.0), 0.0)
        // 140 BPM: a step is 15000/140 ms; 1071 ms is just over 9 steps.
        assertEquals(1071 * 140.0 / 15000.0, SimpleRecord.msToSteps(1071, 140.0), 1e-9)
        assertEquals(2000L, SimpleRecord.countInMs(120.0)) // one bar
        assertEquals(4000L, SimpleRecord.countInMs(60.0))
        assertEquals(QuantizeStrength.LIGHT, SimpleRecord.DEFAULT_QUANTIZE)
    }

    // ---- Session capture ----------------------------------------------

    @Test
    fun sessionCapturesExactTimesRowsAndHeldLengths() {
        val s = session()
        assertTrue(s.noteOn(38, 0.9f, channelIndex = 5, nowMs = 10_000)) // step 0
        assertTrue(s.noteOn(41, 0.8f, channelIndex = 5, nowMs = 10_500)) // step 4
        s.noteOff(38, nowMs = 10_250)  // held 250 ms = 2 steps
        // Switch row mid-take: this note belongs to row 6.
        assertTrue(s.noteOn(62, 0.7f, channelIndex = 6, nowMs = 11_000)) // step 8
        val played = s.finish(nowMs = 11_500) // closes 41 and 62 still held
        assertEquals(3, played.size)
        assertEquals(PlayedKey(38, 0.9f, 5, 0, 250), played[0])
        assertEquals(PlayedKey(41, 0.8f, 5, 500, 1500), played[1])
        assertEquals(PlayedKey(62, 0.7f, 6, 1000, 1500), played[2])
        assertEquals(setOf(5, 6), s.channelIndices())
    }

    @Test
    fun countInKeysAreHeardNotRecordedAndTimingStartsAfterIt() {
        val s = session(countInMs = SimpleRecord.countInMs(120.0)) // 2000 ms
        assertFalse(s.hasStarted(11_999))
        assertEquals(1L, s.countInLeftMs(11_999))
        assertFalse(s.noteOn(38, 0.9f, 5, nowMs = 10_500)) // during count-in
        assertNull(s.noteOff(38, nowMs = 10_750))
        assertTrue(s.hasStarted(12_000))
        assertTrue(s.noteOn(38, 0.9f, 5, nowMs = 12_000)) // first block
        assertTrue(s.noteOn(41, 0.9f, 5, nowMs = 12_500)) // step 4
        val played = s.finish(nowMs = 12_625)
        assertEquals(listOf(0L, 500L), played.map { it.startMs })
        // Done during the count-in: nothing recorded at all.
        val cancelled = session(countInMs = 2000)
        assertTrue(cancelled.finish(nowMs = 11_000).isEmpty())
    }

    @Test
    fun repressingHeldKeyClosesEarlierPress() {
        val s = session()
        s.noteOn(38, 0.9f, 5, nowMs = 10_000)
        s.noteOn(38, 0.6f, 5, nowMs = 10_500) // retrigger, e.g. a pad
        val played = s.finish(nowMs = 10_750)
        assertEquals(
            listOf(PlayedKey(38, 0.9f, 5, 0, 500), PlayedKey(38, 0.6f, 5, 500, 750)),
            played
        )
    }

    // ---- Notes -> blocks, exact ---------------------------------------

    @Test
    fun playedNotesBecomeExactBlocksInChosenRowOnly() {
        val project = project()
        val played = listOf(
            PlayedKey(38, 0.9f, 5, startMs = 0, endMs = 250),     // step 0, 2 long
            PlayedKey(41, 0.8f, 5, startMs = 500, endMs = 625),   // step 4, 1 long
            PlayedKey(43, 0.7f, 5, startMs = 1000, endMs = 2000)  // step 8, 8 long
        )
        val result = SimpleRecord.applyTake(
            project, 0, played, bpm = 120.0, TakeMode.LAYER,
            QuantizeStrength.LIGHT, startOffsetSteps = 0.0, takeName = "Take 1"
        )!!
        assertEquals(3, result.notesWritten)
        assertEquals(setOf(5), result.channelIndices)
        val notes = notesIn(project, 5)
        assertEquals(listOf(0.0, 4.0, 8.0), notes.map { it.startStep })
        assertEquals(listOf(0, 4, 8), notes.map { SimpleRecord.blockForStep(it.startStep) })
        assertEquals(listOf(2.0, 1.0, 8.0), notes.map { it.lengthSteps })
        assertEquals(listOf(38, 41, 43), notes.map { it.midi })
        assertEquals(listOf(0.9f, 0.8f, 0.7f), notes.map { it.velocity })
        assertTrue(notes.all { it.layerId == result.layerId })
        // No other row was touched.
        for ((row, channel) in project.patterns[0].channels.withIndex()) {
            if (row != 5) assertTrue("row $row must stay empty", channel.notes.isEmpty())
        }
        assertEquals(listOf("Take 1"), project.beatboxLayers.map { it.name })
    }

    @Test
    fun quantizeLightOffFullExact() {
        // Played at step 2.4 (300 ms) and step 5.9 (737.5 -> 738 ms = 5.904).
        val played = listOf(
            PlayedKey(38, 0.9f, 5, startMs = 300, endMs = 425),
            PlayedKey(41, 0.9f, 5, startMs = 738, endMs = 863)
        )
        fun starts(strength: QuantizeStrength): List<Double> {
            val project = project()
            SimpleRecord.applyTake(project, 0, played, 120.0, TakeMode.LAYER,
                strength, 0.0, "Take")
            return notesIn(project, 5).map { it.startStep }
        }
        // LIGHT (default): halfway to the grid, feel kept.
        assertEquals(listOf(2.2, 5.952), starts(QuantizeStrength.LIGHT).map {
            Math.round(it * 1000) / 1000.0
        })
        // OFF: exactly as played.
        val off = starts(QuantizeStrength.OFF)
        assertEquals(2.4, off[0], 1e-9)
        assertEquals(738 * 120.0 / 15000.0, off[1], 1e-9)
        // FULL: snapped to blocks.
        assertEquals(listOf(2.0, 6.0), starts(QuantizeStrength.FULL))
        // Blocks shown on the chart follow floor(startStep) in every mode.
        assertEquals(2, SimpleRecord.blockForStep(2.2))
        assertEquals(5, SimpleRecord.blockForStep(5.952))
        assertEquals(6, SimpleRecord.blockForStep(6.0))
    }

    @Test
    fun chordStacksAndSamePitchSameBlockReplacesWithinTake() {
        val project = project()
        val played = listOf(
            PlayedKey(57, 0.9f, 7, startMs = 0, endMs = 500),
            PlayedKey(60, 0.9f, 7, startMs = 0, endMs = 500),
            PlayedKey(64, 0.9f, 7, startMs = 0, endMs = 500),
            // Same pitch, same block, played again later in the take:
            // the later hit (velocity 0.5) replaces the earlier one.
            PlayedKey(57, 0.5f, 7, startMs = 62, endMs = 187)
        )
        val result = SimpleRecord.applyTake(project, 0, played, 120.0,
            TakeMode.LAYER, QuantizeStrength.FULL, 0.0, "Take")!!
        assertEquals(3, result.notesWritten)
        val notes = notesIn(project, 7)
        assertEquals(setOf(57, 60, 64), notes.map { it.midi }.toSet())
        assertTrue(notes.all { it.startStep == 0.0 })
        assertEquals(0.5f, notes.first { it.midi == 57 }.velocity)
    }

    @Test
    fun longTakeWrapsIntoPatternAndLengthsAreClamped() {
        val project = project(lengthSteps = 16)
        val played = listOf(
            // Step 18 of a 16-step pattern wraps to block 2.
            PlayedKey(38, 0.9f, 5, startMs = 2250, endMs = 2375),
            // A 10 ms tap still gets a quarter-step block.
            PlayedKey(41, 0.9f, 5, startMs = 500, endMs = 510),
            // Held for 40 steps: length capped at the pattern length.
            PlayedKey(43, 0.9f, 5, startMs = 1000, endMs = 6000)
        )
        SimpleRecord.applyTake(project, 0, played, 120.0, TakeMode.LAYER,
            QuantizeStrength.FULL, 0.0, "Take")
        val byMidi = notesIn(project, 5).associateBy { it.midi }
        assertEquals(2.0, byMidi[38]!!.startStep, 0.0)
        assertEquals(1.0, byMidi[38]!!.lengthSteps, 0.0)
        assertEquals(4.0, byMidi[41]!!.startStep, 0.0)
        assertEquals(0.25, byMidi[41]!!.lengthSteps, 0.0)
        assertEquals(8.0, byMidi[43]!!.startStep, 0.0)
        assertEquals(16.0, byMidi[43]!!.lengthSteps, 0.0)
    }

    @Test
    fun startOffsetLandsNotesWherePlayedInLoop() {
        // Loop was playing and the playhead was at step 12 when
        // recording started: a note 500 ms in (4 steps) lands at 16,
        // which wraps to block 0; a note at once lands at block 12.
        val project = project()
        val played = listOf(
            PlayedKey(38, 0.9f, 5, startMs = 0, endMs = 125),
            PlayedKey(41, 0.9f, 5, startMs = 500, endMs = 625)
        )
        SimpleRecord.applyTake(project, 0, played, 120.0, TakeMode.LAYER,
            QuantizeStrength.FULL, startOffsetSteps = 12.0, takeName = "Take")
        val byMidi = notesIn(project, 5).associateBy { it.midi }
        assertEquals(12.0, byMidi[38]!!.startStep, 0.0)
        assertEquals(0.0, byMidi[41]!!.startStep, 0.0)
    }

    @Test
    fun multiRowTakeFillsEachRowPlayedInto() {
        val project = project()
        val played = listOf(
            PlayedKey(36, 0.95f, 0, startMs = 0, endMs = 125),
            PlayedKey(38, 0.9f, 5, startMs = 250, endMs = 500),
            PlayedKey(36, 0.95f, 0, startMs = 500, endMs = 625)
        )
        val result = SimpleRecord.applyTake(project, 0, played, 120.0,
            TakeMode.LAYER, QuantizeStrength.FULL, 0.0, "Take")!!
        assertEquals(setOf(0, 5), result.channelIndices)
        assertEquals(listOf(0.0, 4.0), notesIn(project, 0).map { it.startStep })
        assertEquals(listOf(2.0), notesIn(project, 5).map { it.startStep })
    }

    // ---- Layer vs replace, undo ---------------------------------------

    @Test
    fun layerModeKeepsExistingNotesAndChannelSettings() {
        val project = project()
        val row = project.patterns[0].channels[5]
        row.volume = 0.42f; row.pan = -0.3f; row.shape.distortion = 0.7f
        row.notes.add(NoteEvent(0.0, 1.0, 33, 0.9f)) // hand-placed, layer 0
        val result = SimpleRecord.applyTake(project, 0,
            listOf(PlayedKey(38, 0.9f, 5, 0, 250)), 120.0,
            TakeMode.LAYER, QuantizeStrength.FULL, 0.0, "Take")!!
        assertEquals(0, result.removedNotes.size)
        assertEquals(2, row.notes.size) // old block + take block, same step
        assertEquals(0.42f, row.volume); assertEquals(-0.3f, row.pan)
        assertEquals(0.7f, row.shape.distortion)
    }

    @Test
    fun replaceModeClearsOnlyPlayedRowsInThatPattern() {
        val project = project()
        project.patterns.add(Pattern("P2", 16))
        val row5 = project.patterns[0].channels[5]
        val row6 = project.patterns[0].channels[6]
        row5.notes.add(NoteEvent(0.0, 1.0, 33, 0.9f))
        row5.notes.add(NoteEvent(4.0, 2.0, 36, 0.8f))
        row6.notes.add(NoteEvent(0.0, 1.0, 62, 0.9f)) // other row: stays
        project.patterns[1].channels[5].notes.add(NoteEvent(0.0, 1.0, 33, 0.9f))
        row5.volume = 0.42f
        val result = SimpleRecord.applyTake(project, 0,
            listOf(PlayedKey(41, 0.9f, 5, 1000, 1250)), 120.0,
            TakeMode.REPLACE, QuantizeStrength.FULL, 0.0, "Take")!!
        assertEquals(2, result.removedNotes.size)
        assertEquals(listOf(41), row5.notes.map { it.midi })
        assertEquals(listOf(8.0), row5.notes.map { it.startStep })
        assertEquals(1, row6.notes.size)
        assertEquals(1, project.patterns[1].channels[5].notes.size)
        assertEquals(0.42f, row5.volume) // sound settings never cleared
    }

    @Test
    fun emptyTakeChangesNothingEvenInReplaceMode() {
        val project = project()
        project.patterns[0].channels[5].notes.add(NoteEvent(0.0, 1.0, 33, 0.9f))
        assertNull(SimpleRecord.applyTake(project, 0, emptyList(), 120.0,
            TakeMode.REPLACE, QuantizeStrength.LIGHT, 0.0, "Take"))
        assertEquals(1, project.patterns[0].channels[5].notes.size)
        assertTrue(project.beatboxLayers.isEmpty())
        // A take into a pattern that no longer exists also changes nothing.
        assertNull(SimpleRecord.applyTake(project, 9,
            listOf(PlayedKey(38, 0.9f, 5, 0, 125)), 120.0,
            TakeMode.REPLACE, QuantizeStrength.LIGHT, 0.0, "Take"))
        assertEquals(1, project.patterns[0].channels[5].notes.size)
    }

    @Test
    fun undoLayerTakeRemovesOnlyThatTake() {
        val project = project()
        project.patterns[0].channels[5].notes.add(NoteEvent(0.0, 1.0, 33, 0.9f))
        val result = SimpleRecord.applyTake(project, 0,
            listOf(PlayedKey(38, 0.9f, 5, 500, 750),
                   PlayedKey(41, 0.9f, 5, 1000, 1250)), 120.0,
            TakeMode.LAYER, QuantizeStrength.FULL, 0.0, "Take")!!
        // A note added by hand after the take must survive the undo.
        project.patterns[0].channels[5].notes.add(NoteEvent(12.0, 1.0, 45, 0.9f))
        assertEquals(2, SimpleRecord.undoTake(project, result))
        assertEquals(listOf(33, 45),
            notesIn(project, 5).map { it.midi })
        assertTrue(project.beatboxLayers.isEmpty())
    }

    @Test
    fun undoReplaceTakeRestoresClearedRowExactly() {
        val project = project()
        val row = project.patterns[0].channels[5]
        val oldLayer = Overdub.beginPass(project, "Pass 1")
        val adjusted = NoteEvent(4.0, 2.0, 36, 0.66f, layerId = oldLayer)
        adjusted.blockPitch = 3.0; adjusted.blockTone = 0.4f
        row.notes.add(NoteEvent(0.0, 1.0, 33, 0.9f))
        row.notes.add(adjusted)
        val result = SimpleRecord.applyTake(project, 0,
            listOf(PlayedKey(41, 0.9f, 5, 1000, 1250)), 120.0,
            TakeMode.REPLACE, QuantizeStrength.FULL, 0.0, "Take")!!
        // The emptied old pass layer was pruned; only the take remains.
        assertEquals(listOf("Take"), project.beatboxLayers.map { it.name })
        assertEquals(1, SimpleRecord.undoTake(project, result))
        val restored = notesIn(project, 5)
        assertEquals(2, restored.size)
        assertEquals(33, restored[0].midi); assertEquals(0.0, restored[0].startStep, 0.0)
        assertEquals(36, restored[1].midi); assertEquals(4.0, restored[1].startStep, 0.0)
        assertEquals(2.0, restored[1].lengthSteps, 0.0)
        assertEquals(0.66f, restored[1].velocity)
        assertEquals(oldLayer, restored[1].layerId)
        assertEquals(3.0, restored[1].blockPitch, 0.0)
        assertEquals(0.4f, restored[1].blockTone)
        assertEquals(listOf("Pass 1"), project.beatboxLayers.map { it.name })
    }

    @Test
    fun takeSurvivesProjectSaveLoadRoundTrip() {
        val project = project()
        SimpleRecord.applyTake(project, 0,
            listOf(PlayedKey(38, 0.9f, 5, 300, 550)), 120.0,
            TakeMode.LAYER, QuantizeStrength.LIGHT, 0.0, "Take 1 — row 6")
        val loaded = ProjectIO.load(ProjectIO.save(project))
        val notes = loaded.patterns[0].channels[5].notes
        assertEquals(1, notes.size)
        assertEquals(38, notes[0].midi)
        assertEquals(2.2, notes[0].startStep, 1e-9)
        assertEquals(listOf("Take 1 — row 6"), loaded.beatboxLayers.map { it.name })
        assertEquals(notes[0].layerId, loaded.beatboxLayers[0].id)
    }
}
