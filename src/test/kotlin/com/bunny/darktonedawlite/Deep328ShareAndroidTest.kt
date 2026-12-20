package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * SHARE-WITH-ALL from DarkTone Android deep test (17 repros,
 * DJ-only skipped — no DJ on PC). Each exact repro checked here.
 */
class Deep328ShareAndroidTest {

    private fun finite(name: String, a: FloatArray) {
        for (s in a) assertTrue("$name non-finite", s.isFinite())
    }

    private fun song(): Project {
        val p = Project(); p.bpm = 120.0
        VocalGridRows.ensure(p)
        val pat = p.patterns[0]; pat.lengthSteps = 64
        pat.channels.first { it.instrument == InstrumentId.KICK }
            .notes.add(NoteEvent(0.0, 1.0, 36, 1f))
        p.blocks.add(Block(0, 0))
        return p
    }

    @Test fun share5TouchSelectZerosNotInverted() {
        val r = TouchSelect.manualBySquares("0", "0", "0", "0", 20, 128)
        assertNotNull(r.selection)
        val s = r.selection!!
        assertTrue(s.rowStart >= 0 && s.rowEnd >= s.rowStart)
        assertTrue(s.stepStart >= 0 && s.stepEnd >= s.stepStart)
        val r2 = TouchSelect.manualByBars("0", "0", "0", "0", 20, 128, 16)
        assertNotNull(r2.selection)
        assertTrue(r2.selection!!.stepEnd >= r2.selection!!.stepStart)
        assertTrue(r2.selection!!.rowEnd >= r2.selection!!.rowStart)
    }

    @Test fun share6Bpm1e999AndNaNJson() {
        val p = song()
        val saved = ProjectIO.save(p)
        val poisoned = saved.replaceFirst(
            Regex("\"bpm\": [0-9.]+"), "\"bpm\": 1e999")
        val loaded = ProjectIO.load(poisoned)
        assertTrue(loaded.bpm.isFinite())
        finite("1e999 render", Engine.renderProject(loaded, emptyMap()))
        // In-memory NaN saves as valid JSON that reloads.
        p.bpm = Double.NaN
        val savedNaN = ProjectIO.save(p)
        assertFalse(savedNaN.contains("NaN"))
        assertFalse(savedNaN.contains("Infinity"))
        assertTrue(ProjectIO.load(savedNaN).bpm.isFinite())
    }

    @Test fun share7RenderPatternLoopNegativeBars() {
        finite("loop -5", Engine.renderPatternLoop(song(), 0, -5, emptyMap()))
    }

    @Test fun share8NormalizeTimeStretchNaN() {
        val poisoned = floatArrayOf(Float.NaN, 0.5f, Float.POSITIVE_INFINITY)
        finite("normalize", StudioTools.normalize(poisoned))
        finite("normalize ceiling NaN", StudioTools.normalize(poisoned, Float.NaN))
        val input = FloatArray(4800) { sin(it * 0.1).toFloat() * 0.3f }
        finite("stretch NaN", StudioTools.timeStretch(input, Double.NaN))
        finite("stretch 100", StudioTools.timeStretch(input, 100.0))
        finite("stretch poisoned", StudioTools.timeStretch(poisoned, 2.0))
    }

    @Test fun share9BakeNaNParams() {
        val input = FloatArray(48000) { sin(it * 0.05).toFloat() * 0.3f }
        val params = VocalChain.paramsFor(VocalPreset.VOICE_PITCHER_FEMININE)
        params.pitchShift = Double.NaN
        params.formantShift = Double.NaN
        params.breathiness = Float.NaN
        params.voicePitcherMix = Float.NaN
        params.grit = Float.NaN
        finite("bake NaN", bakeAdjustedVocal(input,
            VocalPreset.VOICE_PITCHER_FEMININE, params, 140.0))
        val p = song()
        val track = p.vocalTracks[0]
        track.params.pitchShift = Double.NaN
        finite("stack bake NaN", bakeVocalStack(input,
            VocalStack.effective(track), 140.0))
    }

    @Test fun share10StepInputMidi999() {
        val p = song()
        val pat = p.patterns[0]
        val state = StepInputState()
        state.channelIndex = 0; state.step = 0
        assertTrue(state.writeKey(pat, 999, Float.NaN))
        state.fillRow(pat, 999, Float.NaN)
        state.fillColumn(pat, -50, 99f)
        for (ch in pat.channels) for (n in ch.notes) {
            assertTrue(n.midi in 0..127)
            assertTrue(n.velocity.isFinite())
        }
    }

    @Test fun share11MidiExportNaNBpm() {
        val p = song(); p.bpm = Double.NaN
        val bytes = MidiExport.exportSong(p)
        assertTrue(bytes.isNotEmpty())
        assertNotNull(MidiExport.readInfo(bytes))
    }

    @Test fun share12RenderBlockZeroNegative() {
        val session = RenderSession(song(), emptyMap())
        assertEquals(0, session.renderBlock(0).size)
        assertEquals(0, session.renderBlock(-100).size)
        finite("block after", session.renderBlock(4096))
    }

    @Test fun share13ResampleZeroNaN() {
        val poisoned = floatArrayOf(Float.NaN, 0.5f, Float.POSITIVE_INFINITY, -0.5f)
        try {
            finite("resample 0", AudioTools.resample(poisoned, 2, 44100, 0))
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.isNotBlank())
        }
        finite("resample NaN samples", AudioTools.resample(poisoned, 2, 44100, 48000))
        finite("toStereo NaN", AudioTools.toStereo48k(poisoned, 2, 44100))
        finite("toMono NaN", AudioTools.toMono48k(poisoned, 2, 44100))
    }

    @Test fun share14BeatboxNaNHit() {
        val hits = listOf(
            BeatboxHit(Double.NaN, BeatboxKind.KICK, 0.9f, Float.NaN, 0f, 0f, 0f, 0.1),
            BeatboxHit(0.0, BeatboxKind.HAT, 0.9f, 0.9f, 0f, 0f, 0f, 0.1),
            BeatboxHit(1e12, BeatboxKind.SNARE, 0.9f, 99f, 0f, 0f, 0f, 0.1))
        val notes = Beatbox.toNotes(hits, Double.NaN, 2)
        for ((_, list) in notes) for (n in list) {
            assertTrue(n.startStep.isFinite())
            assertTrue(n.velocity.isFinite())
        }
        val p = song()
        Beatbox.applyToPattern(p, p.patterns[0], hits, 2, Float.NaN, Float.NaN)
        finite("beatbox render", Engine.renderProject(p, emptyMap()))
    }

    @Test fun share15SeekStepNaN() {
        val session = RenderSession(song(), emptyMap())
        session.seekStep(Double.NaN)
        finite("after NaN seek", session.renderBlock(4096))
        session.seekStep(1e12)
        finite("after huge seek", session.renderBlock(4096))
        session.seekStep(-1e12)
        finite("after neg seek", session.renderBlock(4096))
    }

    @Test fun share16SimpleRecordNaNBpm() {
        assertTrue(SimpleRecord.stepDurationMs(Double.NaN).isFinite())
        assertTrue(SimpleRecord.msToSteps(1000, Double.NaN).isFinite())
        assertTrue(SimpleRecord.countInMs(Double.NaN) > 0)
        assertTrue(SimpleRecord.stepDurationMs(1e12).isFinite())
    }

    @Test fun share17OverdubNaN999() {
        val p = song()
        val pat = p.patterns[0]
        val layer = Overdub.beginPass(p, "share")
        val note = Overdub.recordNote(pat, 0, 999, Float.NaN,
            Double.NaN, Double.NaN, layer, QuantizeStrength.FULL)
        if (note != null) {
            assertTrue(note.midi in 0..127)
            assertTrue(note.velocity.isFinite())
            assertTrue(note.startStep.isFinite())
        }
        assertTrue(Overdub.quantize(Double.NaN, QuantizeStrength.FULL).isFinite())
        assertTrue(Overdub.quantize(1e12, QuantizeStrength.LIGHT).isFinite())
        finite("overdub render", Engine.renderProject(p, emptyMap()))
    }
}
