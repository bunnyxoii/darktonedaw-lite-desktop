package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * v2.4.2 combinations: vocal grid rows + highlight/copy/paste together
 * with the Full 5-minute grid, the 260-sound synth, stems/export,
 * playing while pasting, Stop Vocals, and the pattern-only-changes-
 * by-hand law. Different orders, the way the features meet in use.
 */
class ComboVocalRowsTest {

    private fun voice(seconds: Double = 1.0, hz: Double = 220.0): FloatArray =
        FloatArray((seconds * SAMPLE_RATE).toInt()) { i ->
            (sin(2.0 * PI * hz * i / SAMPLE_RATE) * 0.5).toFloat()
        }

    private fun cleanParams(): VocalParams =
        VocalParams(cluster = 0f, grit = 0f, metal = 0f, space = 0f,
            monster = 0f, words = 1f)

    private fun song(bpm: Double = 120.0, steps: Int = 64): Project {
        val p = Project(
            bpm = bpm,
            patterns = mutableListOf(Pattern("P1", steps)),
            blocks = mutableListOf(Block(0, 0))
        )
        VocalGridRows.ensure(p)
        for (t in p.vocalTracks) { t.preset = VocalPreset.CLEAN; t.params = cleanParams() }
        return p
    }

    private fun clip(p: Project, row: Int, step: Double, dur: Double): VocalClip {
        val c = VocalClip("vox.wav", 0, VocalPreset.CLEAN, 0.9f, cleanParams())
        c.durationSteps = dur
        p.vocalClips.add(c)
        VocalGridRows.moveBlock(p, c, row, step)
        return c
    }

    private fun rms(audio: FloatArray, fromSec: Double, toSec: Double): Double {
        val from = (fromSec * SAMPLE_RATE).toInt() * 2
        val to = minOf(audio.size, (toSec * SAMPLE_RATE).toInt() * 2)
        var sum = 0.0; var n = 0
        for (i in from until to) { sum += audio[i].toDouble() * audio[i]; n++ }
        return sqrt(sum / maxOf(1, n))
    }

    @Test
    fun fullFiveMinuteGridWithVocalBlocksAtFarSteps() {
        // 120 BPM Full grid = 2400 steps (5 minutes).
        val p = song(steps = GridLength.fiveMinuteSteps(120.0))
        assertEquals(2400, p.patterns[0].lengthSteps)
        p.patterns[0].channels[0].notes.add(NoteEvent(2384.0, 1.0, 36, 0.95f))
        clip(p, 0, 0.0, 16.0)
        clip(p, 1, 1200.0, 32.0)
        clip(p, 2, 2384.0, 16.0)
        // Song length covers the far vocal block.
        assertTrue(p.songLengthBars() >= 150)
        // Save/load keeps far blocks exact.
        val loaded = ProjectIO.load(ProjectIO.save(p))
        assertEquals(listOf(0.0, 1200.0, 2384.0),
            loaded.vocalClips.map { it.startStep(loaded.stepsPerBar) }.sorted())
        assertEquals(3, loaded.vocalTracks.size)
        // Seeking near the end sounds the far block on its row.
        val session = RenderSession(loaded, mapOf("vox.wav" to voice(2.0)))
        session.mode = PlayMode.SONG; session.loopSong = false
        session.seekStep(2388.0)
        val chunk = session.renderBlock(SAMPLE_RATE / 2)
        assertTrue("far vocal block sounds", rms(chunk, 0.0, 0.45) > 0.005)
        // Highlight/copy at far steps works the same as at the start.
        val musicRows = loaded.patterns[0].channels.size
        val clipboard = GridSelection.capture(loaded, 0, musicRows,
            GridSelectionRect(musicRows + 2, musicRows + 2, 2384, 2399))
        assertEquals(1, clipboard.blockCount)
        val pasted = GridSelection.paste(loaded, 0, musicRows, clipboard,
            musicRows + 2, 64)
        assertTrue(pasted.message, pasted.success)
        assertTrue(loaded.vocalClips.any {
            it.startStep(loaded.stepsPerBar) == 64.0 })
        // 16/32/64 switching never loses the far blocks.
        for (len in listOf(16, 32, 64, 2400)) {
            loaded.patterns[0].lengthSteps = len
            assertEquals(4, loaded.vocalClips.size)
            assertTrue(loaded.vocalClips.any {
                it.startStep(loaded.stepsPerBar) == 2384.0 })
        }
    }

    @Test
    fun synthAndVocalRowsTogetherInExportAndStems() {
        val p = song()
        p.musicMute = true
        // A synth song playing together + a vocal block at step 16 (2 s).
        val synthSong = SynthSong(
            "Together", SynthPresets.byName("Funeral Bell"),
            mutableListOf(SynthNote(60, 0.0, 8.0, 0.9f)), 120.0, 32, 0.85f,
            true, null, true)
        p.synthData = SynthIO.encodeSongs(listOf(synthSong))
        clip(p, 0, 16.0, 8.0)
        val audio = mapOf("vox.wav" to voice(1.0))
        val mix = Engine.renderProject(p, audio)
        assertTrue("synth sounds from the start", rms(mix, 0.05, 0.8) > 0.001)
        assertTrue("vocal joins at its step", rms(mix, 2.1, 2.9) > 0.01)
        val synthStem = Engine.renderSynthStem(p)
        assertTrue("synth stem sounds", rms(synthStem, 0.05, 0.8) > 0.001)
        val vocalStem = Engine.renderVocalStem(p, audio)
        assertTrue("vocal stem silent before block", rms(vocalStem, 0.05, 1.8) < 0.001)
        assertTrue("vocal stem sounds at block", rms(vocalStem, 2.1, 2.9) > 0.01)
        // Row stems separate: row 2 has nothing, row 1 has the block.
        assertTrue(rms(Engine.renderVocalTrackStem(
            p, p.vocalTracks[1].id, audio), 2.1, 2.9) < 0.001)
        assertTrue(rms(Engine.renderVocalTrackStem(
            p, p.vocalTracks[0].id, audio), 2.1, 2.9) > 0.01)
    }

    @Test
    fun pasteWhilePlayingSoundsAsPlayheadArrives() {
        val p = song()
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.95f))
        val musicRows = p.patterns[0].channels.size
        val clipboard = GridSelection.capture(p, 0, musicRows,
            GridSelectionRect(0, 0, 0, 3))
        val session = RenderSession(p, emptyMap())
        session.mode = PlayMode.PATTERN
        session.seekStep(0.0)
        // Play two steps, paste a copy at step 8 mid-play, keep playing:
        // playback never stops and the pasted block sounds in time.
        var heard = 0.0
        val stepsSamples = (session.samplesPerStep() * 2).toInt()
        heard += rms(session.renderBlock(stepsSamples), 0.0, 0.2)
        val result = GridSelection.paste(p, 0, musicRows, clipboard, 0, 8)
        assertTrue(result.message, result.success)
        val before = session.playheadStep
        var pastedHeard = 0.0
        repeat(8) {
            val block = session.renderBlock(stepsSamples)
            if (session.playheadStep > 8) pastedHeard += rms(block, 0.0, 0.2)
        }
        assertTrue("playhead kept moving", session.playheadStep > before)
        assertTrue("original block heard", heard > 0.001)
        assertTrue("pasted block heard while playing", pastedHeard > 0.001)
        // Vocal paste while playing, same way.
        val p2 = song()
        p2.musicMute = true
        clip(p2, 0, 0.0, 8.0)
        val mr2 = p2.patterns[0].channels.size
        val vocalClip = GridSelection.capture(p2, 0, mr2,
            GridSelectionRect(mr2, mr2, 0, 7))
        val s2 = RenderSession(p2, mapOf("vox.wav" to voice(1.0)))
        s2.mode = PlayMode.SONG; s2.loopSong = false
        s2.seekStep(0.0)
        s2.renderBlock((s2.samplesPerStep() * 4).toInt())
        val r2 = GridSelection.paste(p2, 0, mr2, vocalClip, mr2 + 1, 16)
        assertTrue(r2.message, r2.success)
        var vocalHeard = 0.0
        repeat(10) {
            val block = s2.renderBlock((s2.samplesPerStep() * 2).toInt())
            if (s2.playheadStep > 16) vocalHeard += rms(block, 0.0, 0.2)
        }
        assertTrue("pasted vocal heard while playing", vocalHeard > 0.001)
    }

    @Test
    fun stopVocalsStillStopsOnlyVocalsWithGridRows() {
        val p = song(steps = 32)
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.95f))
        p.patterns[0].channels[0].notes.add(NoteEvent(16.0, 1.0, 36, 0.95f))
        clip(p, 0, 0.0, 32.0)
        clip(p, 1, 0.0, 32.0)
        val before = ProjectIO.save(p)
        val session = RenderSession(p, mapOf("vox.wav" to voice(4.0)))
        session.mode = PlayMode.PATTERN
        session.patternVocals = true
        session.seekStep(0.0)
        val withVocals = session.renderBlock(SAMPLE_RATE / 2)
        assertTrue(rms(withVocals, 0.05, 0.45) > 0.01)
        session.stopVocalPlaybacks()
        // Music keeps playing; the song itself did not change.
        var musicHeard = 0.0
        repeat(16) {
            musicHeard += rms(
                session.renderBlock((session.samplesPerStep() * 2).toInt()),
                0.0, 0.2)
        }
        assertTrue("grid music kept playing", musicHeard > 0.001)
        assertEquals(before, ProjectIO.save(p))
    }

    @Test
    fun vocalEditsNeverChangeMusicPattern() {
        val p = song()
        for (row in 0..4) for (step in listOf(0, 4, 8, 12)) {
            p.patterns[0].channels[row].notes.add(
                NoteEvent(step.toDouble(), 1.0, 36 + row, 0.9f))
        }
        val musicBefore = p.patterns[0].channels.map { ch ->
            ch.notes.map { Triple(it.startStep, it.midi, it.velocity) }
        }
        // Every vocal-row operation, in a mixed order.
        val c = clip(p, 0, 0.0, 16.0)
        VocalGridRows.splitBlock(p, c, 8.0)
        VocalGridRows.copyBlock(p, c, 1, 32.0)
        VocalGridRows.moveBlock(p, c, 2, 48.0)
        VocalGridRows.trimBlock(p, c, 52.0, 4.0)
        VocalGridRows.addRow(p, "Extra")
        VocalGridRows.duplicateRow(p, 1)
        VocalGridRows.removeRow(p, 4)
        val musicRows = p.patterns[0].channels.size
        val clipboard = GridSelection.capture(p, 0, musicRows,
            GridSelectionRect(musicRows, musicRows + 2, 0, 63))
        GridSelection.paste(p, 0, musicRows, clipboard, musicRows, 64)
        GridSelection.deleteSelection(p, 0, musicRows,
            GridSelectionRect(musicRows, musicRows + 2, 64, 127))
        val musicAfter = p.patterns[0].channels.map { ch ->
            ch.notes.map { Triple(it.startStep, it.midi, it.velocity) }
        }
        assertEquals(musicBefore, musicAfter)
    }

    @Test
    fun manyMusicRowsPlusVocalRowsSelection() {
        val p = song()
        // Grow past the old 24-row cap, then highlight across the seam
        // between the last music rows and the vocal rows.
        repeat(30) { Rows.addRow(p, InstrumentId.KICK) }
        assertEquals(40, p.patterns[0].channels.size)
        p.patterns[0].channels[39].notes.add(NoteEvent(0.0, 1.0, 36, 0.9f))
        p.patterns[0].channels[38].notes.add(NoteEvent(4.0, 1.0, 38, 0.9f))
        clip(p, 0, 0.0, 16.0)
        val musicRows = 40
        val clipboard = GridSelection.capture(p, 0, musicRows,
            GridSelectionRect(38, musicRows, 0, 15))
        assertEquals(3, clipboard.blockCount)
        val result = GridSelection.paste(p, 0, musicRows, clipboard, 38, 32)
        assertTrue(result.message, result.success)
        assertTrue(p.patterns[0].channels[39].notes.any { it.startStep == 32.0 })
        assertTrue(p.vocalClips.any { it.startStep(p.stepsPerBar) == 32.0 })
        // Round-trip with many rows + vocal rows intact.
        val loaded = ProjectIO.load(ProjectIO.save(p))
        assertEquals(40, loaded.patterns[0].channels.size)
        assertEquals(3, loaded.vocalTracks.size)
        assertEquals(2, loaded.vocalClips.size)
    }

    @Test
    fun exportBeforeAndAfterSaveLoadIdentical() {
        val p = song()
        p.patterns[0].channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.95f))
        clip(p, 0, 8.0, 8.0)
        clip(p, 2, 24.0, 8.0)
        val audio = mapOf("vox.wav" to voice(1.0))
        val first = Engine.renderProject(p, audio)
        val loaded = ProjectIO.load(ProjectIO.save(p))
        val second = Engine.renderProject(loaded, audio)
        assertEquals(first.size, second.size)
        assertTrue("exports match sample for sample",
            first.indices.all { first[it] == second[it] })
        val midi1 = MidiExport.exportSong(p)
        val midi2 = MidiExport.exportSong(loaded)
        assertTrue(midi1.contentEquals(midi2))
    }

    @Test
    fun duplicateRowThenAdjustAndExportStemsSeparately() {
        val p = song()
        p.musicMute = true
        clip(p, 0, 0.0, 8.0)
        val dup = VocalGridRows.duplicateRow(p, 0)
        // The double gets the monster treatment; the lead stays clean.
        p.vocalTracks[dup].preset = VocalPreset.CLASSIC_HELLEKTRO
        p.vocalTracks[dup].params =
            VocalChain.paramsFor(VocalPreset.CLASSIC_HELLEKTRO)
        p.vocalTracks[dup].volume = 0.5f
        val audio = mapOf("vox.wav" to voice(1.0))
        val lead = Engine.renderVocalTrackStem(p, p.vocalTracks[0].id, audio)
        val dbl = Engine.renderVocalTrackStem(p, p.vocalTracks[dup].id, audio)
        assertTrue(rms(lead, 0.1, 0.9) > 0.01)
        assertTrue(rms(dbl, 0.1, 0.9) > 0.001)
        assertFalse("stems sound different",
            lead.indices.all { lead[it] == dbl[it] })
        assertEquals(VocalPreset.CLEAN, p.vocalTracks[0].preset)
        // Removing the double leaves the lead and its block alone.
        assertTrue(VocalGridRows.removeRow(p, dup))
        assertEquals(1, p.vocalClips.size)
        assertTrue(rms(Engine.renderVocalStem(p, audio), 0.1, 0.9) > 0.01)
    }
}
