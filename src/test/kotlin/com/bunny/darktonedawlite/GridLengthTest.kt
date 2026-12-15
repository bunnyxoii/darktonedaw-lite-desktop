package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.Block
import com.bunny.darktonedawlite.engine.Engine
import com.bunny.darktonedawlite.engine.GridLength
import com.bunny.darktonedawlite.engine.InstrumentId
import com.bunny.darktonedawlite.engine.MidiExport
import com.bunny.darktonedawlite.engine.NoteEvent
import com.bunny.darktonedawlite.engine.Pattern
import com.bunny.darktonedawlite.engine.PlayMode
import com.bunny.darktonedawlite.engine.PlayedKey
import com.bunny.darktonedawlite.engine.Project
import com.bunny.darktonedawlite.engine.ProjectIO
import com.bunny.darktonedawlite.engine.QuantizeStrength
import com.bunny.darktonedawlite.engine.RenderSession
import com.bunny.darktonedawlite.engine.SAMPLE_RATE
import com.bunny.darktonedawlite.engine.SectionLabel
import com.bunny.darktonedawlite.engine.SimpleRecord
import com.bunny.darktonedawlite.engine.TakeMode
import com.bunny.darktonedawlite.engine.VocalClip
import com.bunny.darktonedawlite.engine.VocalPreset
import com.bunny.darktonedawlite.engine.rmsOf
import com.bunny.darktonedawlite.ui.ProjectFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

/**
 * Grid length (v2.2.1): new grids are 32 steps (2 bars of 4/4) so
 * vocals and grid music loop evenly; 16/32/64 are the plain choices;
 * old 16-step songs load and loop exactly as saved. Play Vocals on
 * the grid starts vocals + grid together, repeats the grid under
 * longer vocals, and restarts both together.
 *
 * 120 BPM throughout: one step = 125 ms, one bar = 2 s, a 32-step
 * grid = 4 s, so every expected time is exact.
 */
class GridLengthTest {

    private fun sine(seconds: Double, hz: Double = 220.0): FloatArray {
        val n = (seconds * SAMPLE_RATE).toInt()
        return FloatArray(n) {
            (sin(2.0 * Math.PI * hz * it / SAMPLE_RATE) * 0.5).toFloat()
        }
    }

    private fun kickOnlyProject(
        lengthSteps: Int, kickSteps: List<Double>, vocalSeconds: Double? = null,
        vocalStartBar: Int = 0
    ): Pair<Project, Map<String, FloatArray>> {
        val pattern = Pattern("Grid", lengthSteps)
        for (channel in pattern.channels) channel.notes.clear()
        for (step in kickSteps) {
            pattern.channel(InstrumentId.KICK).notes.add(
                NoteEvent(step, 1.0, 36, 1.0f)
            )
        }
        val project = Project(
            bpm = 120.0, patterns = mutableListOf(pattern)
        )
        val vocals = if (vocalSeconds != null) {
            project.vocalClips.add(
                VocalClip("take.wav", vocalStartBar, VocalPreset.CLEAN)
            )
            mapOf("take.wav" to sine(vocalSeconds))
        } else {
            emptyMap()
        }
        return project to vocals
    }

    private fun renderPatternVocals(
        project: Project, vocals: Map<String, FloatArray>, seconds: Double
    ): FloatArray {
        val session = RenderSession(project, vocals)
        session.mode = PlayMode.PATTERN
        session.patternIndex = 0
        session.patternVocals = true
        session.seekStep(0.0)
        val total = (seconds * SAMPLE_RATE).toInt()
        val out = FloatArray(total * 2)
        var done = 0
        while (done < total) {
            val n = minOf(4096, total - done)
            session.renderBlock(n).copyInto(out, done * 2)
            done += n
        }
        return out
    }

    private fun windowRms(audio: FloatArray, fromSec: Double, toSec: Double): Double {
        val from = (fromSec * SAMPLE_RATE).toInt() * 2
        val to = minOf(audio.size, (toSec * SAMPLE_RATE).toInt() * 2)
        return rmsOf(audio.copyOfRange(from, to))
    }

    // ---- Default + choices + plain labels ---------------------------

    @Test
    fun newGridsDefaultTo32StepsTwoBars() {
        assertEquals(32, GridLength.DEFAULT_STEPS)
        assertEquals(listOf(16, 32, 64), GridLength.CHOICES)
        assertEquals(32, Pattern().lengthSteps)
        assertEquals(32, Project().patterns[0].lengthSteps)
        assertEquals(32, ProjectFactory.emptyPattern("P").lengthSteps)
        val song = ProjectFactory.emptyProject()
        assertEquals(32, song.patterns[0].lengthSteps)
        assertEquals(2, song.patterns[0].lengthBars)
        assertEquals("16 steps (1 bar)", GridLength.label(16))
        assertEquals("32 steps (2 bars)", GridLength.label(32))
        assertEquals("64 steps (4 bars)", GridLength.label(64))
    }

    @Test
    fun oldLengthsPreservedOddLengthsRoundUpEven() {
        // Saved choices stay exactly as saved — 16 is never lengthened.
        assertEquals(16, GridLength.normalize(16))
        assertEquals(32, GridLength.normalize(32))
        assertEquals(64, GridLength.normalize(64))
        // Odd lengths round up so no inside note is cut off.
        assertEquals(16, GridLength.normalize(8))
        assertEquals(32, GridLength.normalize(24))
        assertEquals(64, GridLength.normalize(48))
        assertEquals(128, GridLength.normalize(128)) // Full preserved
    }

    @Test
    fun old16StepSongLoadsAndLoopsExactlyAsSaved() {
        val (project, _) = kickOnlyProject(16, listOf(0.0, 8.0))
        project.blocks.add(Block(0, 0))
        project.blocks.add(Block(0, 1))
        project.sections.add(SectionLabel(1, "Chorus"))
        val loaded = ProjectIO.load(ProjectIO.save(project))
        assertEquals(16, loaded.patterns[0].lengthSteps)
        assertEquals(1, loaded.patterns[0].lengthBars)
        assertEquals(2, loaded.songLengthBars())
        assertEquals(listOf(0.0, 8.0),
            loaded.patterns[0].channel(InstrumentId.KICK).notes
                .map { it.startStep }.sorted())
        assertEquals("Chorus", loaded.sections[0].name)
        assertEquals(1, loaded.sections[0].bar)
        // It still loops at 16 steps: kick at 0 and 8, again at 2 s.
        val audio = renderPatternVocals(loaded, emptyMap(), 4.5)
        assertTrue(windowRms(audio, 0.0, 0.4) > 0.03)
        assertTrue(windowRms(audio, 2.0, 2.4) > 0.03)
    }


    @Test
    fun gridFullSizeAlwaysSwitchChoosesLoopPoint() {
        // Bunny: full-size grid always; 16/32/64 only chooses
        // where it starts over; Full = whole song, no loop.
        assertEquals(64, GridLength.columnsShown(16))
        assertEquals(64, GridLength.columnsShown(32))
        assertEquals(64, GridLength.columnsShown(64))
        assertEquals(256, GridLength.columnsShown(256))
        assertEquals(16, GridLength.loopSteps(16))
        assertEquals(32, GridLength.loopSteps(32))
        assertEquals(64, GridLength.loopSteps(64))
        assertTrue(!GridLength.isFull(64))
        assertTrue(GridLength.isFull(128))
        assertEquals(112, GridLength.normalize(100))
        assertEquals(256, GridLength.normalize(256))
        // Whole-song length covers song + notes, min 128, bar-rounded.
        // Full fits a whole 5-minute song at the tempo.
        assertEquals(2400, GridLength.wholeSongSteps(32, 10, 120.0))
        assertEquals(2800, GridLength.wholeSongSteps(32, 10, 140.0))
        assertEquals(4000, GridLength.wholeSongSteps(32, 10, 200.0))
        assertEquals(6000, GridLength.wholeSongSteps(32, 10, 300.0))
        assertEquals(2800, GridLength.wholeSongSteps(512, 10, 140.0))
        assertEquals(GridLength.MAX_STEPS,
            GridLength.wholeSongSteps(99999, 0))
        assertTrue(GridLength.label(256).startsWith("Full"))
        // Full vocal loop is the whole grid once, never repeats.
        assertEquals(256, GridLength.vocalLoopSteps(256, 300.0))
    }

    @Test
    fun fullGridPlaysWholeSongOnceNoLoop() {
        // Note near the end of a Full grid sounds; nothing repeats
        // back at the start after the end.
        val (project, _) = kickOnlyProject(128, listOf(0.0, 112.0))
        val session = com.bunny.darktonedawlite.engine.RenderSession(project)
        session.mode = com.bunny.darktonedawlite.engine.PlayMode.PATTERN
        session.seekStep(0.0)
        val sps = session.samplesPerStep()
        val total = ((128 + 40) * sps).toInt()
        val out = FloatArray(total * 2)
        var done = 0
        while (done < total) {
            val block = session.renderBlock(minOf(4096, total - done))
            System.arraycopy(block, 0, out, done * 2, block.size)
            done += block.size / 2
        }
        fun rmsAt(step: Double): Double {
            val from = (step * sps).toInt() * 2
            return rmsOf(out.copyOfRange(from, minOf(out.size, from + 9600)))
        }
        assertTrue(rmsAt(0.0) > 0.01)
        assertTrue(rmsAt(112.0) > 0.01)
        assertTrue(session.patternFinished)
        assertTrue(session.playheadStep >= 128.0)
    }

    // ---- Even vocal loop maths --------------------------------------

    @Test
    fun vocalLoopIsWholeGridsNeverMidPhrase() {
        assertEquals(32, GridLength.vocalLoopSteps(32, 0.0))
        assertEquals(32, GridLength.vocalLoopSteps(32, 20.0))
        assertEquals(32, GridLength.vocalLoopSteps(32, 32.0))
        assertEquals(64, GridLength.vocalLoopSteps(32, 33.0))
        assertEquals(64, GridLength.vocalLoopSteps(32, 48.0))
        assertEquals(48, GridLength.vocalLoopSteps(16, 40.0))
        assertEquals(128, GridLength.vocalLoopSteps(64, 65.0))
    }

    @Test
    fun playVocalsStartsTogetherAndRestartsTogether() {
        // 1 s vocal placed at bar 6 in the song, kick on step 1 only.
        // Play Vocals aligns the earliest vocal with the grid start:
        // both sound at 0 s, the 32-step grid (4 s) repeats, and
        // vocals + grid restart together at 4 s.
        val (project, vocals) = kickOnlyProject(
            32, listOf(0.0), vocalSeconds = 1.0, vocalStartBar = 5
        )
        val audio = renderPatternVocals(project, vocals, 5.0)
        assertTrue("vocals+grid at start", windowRms(audio, 0.0, 0.5) > 0.05)
        assertTrue("quiet before repeat", windowRms(audio, 3.0, 3.9) < 0.02)
        assertTrue("both restart at 4 s", windowRms(audio, 4.0, 4.5) > 0.05)
    }

    @Test
    fun gridRepeatsUnderLongerVocalLoopRoundsUp() {
        // 6 s vocal = 48 steps over a 32-step grid: loop is 64 steps
        // (8 s), grid kicks at 0 s and again at 4 s under the vocal.
        val (project, vocals) = kickOnlyProject(
            32, listOf(0.0), vocalSeconds = 6.0, vocalStartBar = 2
        )
        val session = RenderSession(project, vocals)
        session.mode = PlayMode.PATTERN
        session.patternVocals = true
        assertEquals(64, session.patternVocalLoopSteps())
        val audio = renderPatternVocals(project, vocals, 9.0)
        assertTrue(windowRms(audio, 0.0, 0.5) > 0.05)
        assertTrue("vocal still going at 5 s", windowRms(audio, 5.0, 5.5) > 0.03)
        assertTrue("both restart at 8 s", windowRms(audio, 8.0, 8.5) > 0.05)
    }

    @Test
    fun plainPatternPlayStillGridAlone() {
        // Without Play Vocals, Pattern Play does not add vocals.
        val (project, vocals) = kickOnlyProject(
            32, emptyList(), vocalSeconds = 1.0, vocalStartBar = 0
        )
        val session = RenderSession(project, vocals)
        session.mode = PlayMode.PATTERN
        session.patternVocals = false
        session.seekStep(0.0)
        val audio = session.renderBlock(SAMPLE_RATE)
        assertTrue(rmsOf(audio) < 0.001)
    }

    // ---- Shortening, sections, export, record-keys ------------------

    @Test
    fun notesPastShortenedGridKeptButSilent() {
        val (short, _) = kickOnlyProject(16, listOf(20.0))
        val silent = Engine.renderPatternLoop(short, 0, 2)
        assertTrue("past-end note must not spill into the loop",
            rmsOf(silent) < 0.001)
        // Lengthen it back and the kept note plays in bar 2.
        short.patterns[0].lengthSteps = 32
        val audio = Engine.renderPatternLoop(short, 0, 2)
        assertTrue(windowRms(audio, 0.0, 1.9) < 0.02)
        assertTrue(windowRms(audio, 2.5, 2.9) > 0.03)
    }

    @Test
    fun sectionsAndExportFollow32StepGrid() {
        val (project, _) = kickOnlyProject(32, listOf(0.0, 31.0, 40.0))
        project.blocks.add(Block(0, 0))
        project.sections.add(SectionLabel(2, "Chorus"))
        // A 32-step block covers bars 1-2, so the song is 2 bars and
        // the section at bar 3 is right after it.
        assertEquals(2, project.songLengthBars())
        val rendered = Engine.renderProject(project)
        val expected = (2 * 2.0 + 2.0) * SAMPLE_RATE // 2 bars + 2 s tail
        assertEquals(expected.toInt(), rendered.size / 2)
        // MIDI: step 31 exports, the kept past-end step 40 does not.
        val info = MidiExport.readInfo(MidiExport.exportPattern(project, 0))
        assertEquals(2, info.noteOnCount)
        val songInfo = MidiExport.readInfo(MidiExport.exportSong(project))
        assertEquals(2, songInfo.noteOnCount)
    }

    @Test
    fun recordKeysQuantizeAdaptsTo32StepGrid() {
        val project = Project(
            bpm = 120.0, patterns = mutableListOf(Pattern("P1", 32))
        )
        // Played at step 20 (2500 ms) — inside bar 2 of the grid.
        val played = listOf(PlayedKey(38, 0.9f, 5, startMs = 2500, endMs = 2625))
        val result = SimpleRecord.applyTake(
            project, 0, played, bpm = 120.0, mode = TakeMode.LAYER,
            strength = QuantizeStrength.FULL, startOffsetSteps = 0.0,
            takeName = "Take 1"
        )!!
        assertEquals(1, result.notesWritten)
        assertEquals(20.0,
            project.patterns[0].channels[5].notes[0].startStep, 0.0)
        // Playhead past one grid (Play Vocals loop) wraps into the grid.
        val played2 = listOf(PlayedKey(41, 0.9f, 5, startMs = 0, endMs = 125))
        SimpleRecord.applyTake(
            project, 0, played2, bpm = 120.0, mode = TakeMode.LAYER,
            strength = QuantizeStrength.FULL, startOffsetSteps = 40.0,
            takeName = "Take 2"
        )
        val starts = project.patterns[0].channels[5].notes
            .map { it.startStep }.sorted()
        assertEquals(listOf(8.0, 20.0), starts)
    }
}
