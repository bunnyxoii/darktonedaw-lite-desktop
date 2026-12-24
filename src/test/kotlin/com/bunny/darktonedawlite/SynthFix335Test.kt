package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3.35 TEST (Dec 22 2026): back to the 3.32 engine exactly,
 * plus only Hear Myself Live. The 3.33 unlimited-export path
 * is dropped. Updated for 3.36: no voice caps drop notes —
 * every sound gets through, internal quality thins and gain
 * staging keeps dense synth, dense grids and dense exports
 * clean instead of distorting. The monitor still switches
 * on/off cleanly on top.
 */
class SynthFix335Test {

    private fun peak(a: FloatArray): Float =
        a.maxOfOrNull { abs(it) } ?: 0f
    private fun rms(a: FloatArray): Double =
        sqrt(a.sumOf { it.toDouble() * it } / maxOf(1, a.size))
    private fun ceilPct(a: FloatArray): Double =
        100.0 * a.count { abs(it) >= 0.989f } / maxOf(1, a.size)

    private fun assertClean(a: FloatArray, what: String) {
        assertTrue("$what finite", a.all { it.isFinite() })
        assertTrue("$what peak ${peak(a)}", peak(a) <= 0.9901f)
        assertTrue("$what ceiling ${ceilPct(a)}%",
            ceilPct(a) < 0.05)
        assertTrue("$what audible ${rms(a)}", rms(a) > 0.02)
    }

    @Test fun noDroppingCaps() {
        // v3.36 ceilings are reference points, not caps that
        // drop notes.
        assertTrue(RenderSession.MAX_VOICES >= 512)
        assertTrue(RenderSession.MAX_SYNTH_PLAYBACKS >= 64)
        assertTrue(RenderSession.MAX_LIVE_SYNTH_KEYS >= 64)
        assertTrue(RenderSession.MAX_VOCAL_PLAYBACKS >= 256)
        assertTrue(RenderSession.MAX_CLIP_PLAYBACKS >= 128)
    }

    @Test fun denseSynthKeysAllSoundAndClean() {
        val s = RenderSession(Project(name = "Keys335", bpm = 200.0))
        s.livePlayback = true
        val terror = DesktopSynth.layeredPresets()
            .first { it.name == "Terror Stack" }
        val ids = ArrayList<Long>()
        // Mash 30 layered keys at once: sounding keys capped.
        for (i in 0 until 30) {
            val audio = DesktopSynth.renderLiveNote(
                terror.layers[0].patch, terror, 48 + i % 24,
                0.95f, 200.0, 1.8)
            ids.add(s.queueLiveSynthBuffer(audio, 48 + i % 24))
            assertEquals(i + 1, s.liveSynthKeyCount())
        }
        val out = FloatArray(1024 * 2 * 100)
        for (b in 0 until 100) {
            s.renderBlock(1024).copyInto(out, b * 2048)
        }
        assertClean(out, "dense synth keys")
        // Release everything: fades to silence, no pile-up left.
        for (id in ids) s.releaseLiveSynthBuffer(id)
        var last: FloatArray = FloatArray(0)
        repeat(60) { last = s.renderBlock(1024) }
        assertTrue("released keys silent: ${rms(last)}",
            rms(last) < 0.001)
        assertEquals(0, s.liveSynthKeyCount())
    }

    private fun denseGridProject(rows: Int): Project {
        val p = Project(name = "Dense335", bpm = 200.0)
        val pat = Pattern("Dense", 64, mutableListOf())
        val ids = InstrumentId.values()
        for (r in 0 until rows) {
            val ch = Channel.defaultFor(ids[r % ids.size])
            ch.delaySend = 0.3f; ch.reverbSend = 0.3f
            ch.chorusSend = 0.2f
            for (st in 0 until 64) ch.notes.add(
                NoteEvent(st.toDouble(), 4.0,
                    ch.instrument.defaultMidi + (st / 4) % 5,
                    0.95f))
            pat.channels.add(ch)
        }
        p.patterns.clear(); p.patterns.add(pat); p.blocks.clear()
        for (b in 0 until 32) p.blocks.add(Block(0, b * 4))
        VocalGridRows.ensure(p)
        return p
    }

    @Test fun denseGridAllSoundAndClean() {
        val s = RenderSession(denseGridProject(32))
        s.livePlayback = true
        s.mode = PlayMode.SONG; s.loopSong = true
        Voice.resetSeeds()
        val out = FloatArray(1024 * 2 * 250)
        var maxVoices = 0
        for (b in 0 until 250) {
            s.renderBlock(1024).copyInto(out, b * 2048)
            if (s.voiceCount() > maxVoices) {
                maxVoices = s.voiceCount()
            }
        }
        assertTrue("grid voices all sound: $maxVoices", maxVoices > 40)
        assertTrue("grid voices bounded: $maxVoices",
            maxVoices <= RenderSession.MAX_VOICES)
        assertClean(out, "dense grid")
    }

    /** [rows] sample rows, distinct sines, all held together. */
    private fun denseSampleProject(rows: Int):
        Pair<Project, Map<String, FloatArray>> {
        val p = Project(name = "DenseExport335", bpm = 240.0)
        val pat = Pattern("Dense", 64, mutableListOf())
        val samples = HashMap<String, FloatArray>()
        for (r in 0 until rows) {
            val hz = 173.0 + r * 43.7 +
                kotlin.math.sin(r * 12.9898) * 11.0
            val name = "s$r.wav"
            samples[name] = FloatArray(SAMPLE_RATE * 5) { i ->
                (sin(2.0 * Math.PI * hz * i / SAMPLE_RATE) * 0.8)
                    .toFloat()
            }
            val ch = Channel.defaultFor(InstrumentId.PAD)
            ch.sampleFileName = name
            ch.sampleRootMidi = 60
            ch.delaySend = 0f; ch.reverbSend = 0f
            ch.chorusSend = 0f
            ch.notes.add(NoteEvent(0.0, 64.0, 60, 0.95f))
            pat.channels.add(ch)
        }
        p.patterns.clear(); p.patterns.add(pat); p.blocks.clear()
        p.blocks.add(Block(0, 0))
        VocalGridRows.ensure(p)
        return p to samples
    }

    @Test fun exportKeepsEveryVoiceAndClean() {
        // 160 voices at once: every one sounds in the export
        // (v3.36), gain staging keeps it clean.
        val (p, samples) = denseSampleProject(160)
        val s = RenderSession(p, emptyMap(), emptyMap(), samples)
        s.mode = PlayMode.SONG; s.loopSong = false
        s.loopRegionEnabled = false
        Voice.resetSeeds()
        var maxVoices = 0
        repeat(24) {
            s.renderBlock(4096)
            if (s.voiceCount() > maxVoices) {
                maxVoices = s.voiceCount()
            }
        }
        assertTrue("export keeps every voice: $maxVoices",
            maxVoices >= 150)
        // File-level export of the same dense song: clean.
        val out = Engine.renderProject(
            p, emptyMap(), emptyMap(), samples, emptyMap())
        assertClean(out, "dense export")
        val stem = Engine.renderMusicStem(
            p, emptyMap(), emptyMap(), samples, emptyMap())
        assertTrue("stem finite", stem.all { it.isFinite() })
        assertTrue("stem peak ${peak(stem)}",
            peak(stem) <= 0.9901f)
        assertTrue("stem audible ${rms(stem)}", rms(stem) > 0.01)
    }

    @Test fun denseSynthSongRenderBudgetClean() {
        // Layered stack + big chord through the synth-song
        // render (export/freeze path): the oscillator budget
        // thins unison/FX inside notes so it stays clean.
        val terror = DesktopSynth.layeredPresets()
            .first { it.name == "Terror Stack" }
        val notes = (0 until 24).map {
            SynthNote(36 + it * 2, 0.0, 32.0, 0.95f)
        }.toMutableList()
        val song = SynthSong(
            patch = terror.layers[0].patch.copy(),
            notes = notes, bpm = 140.0, lengthSteps = 32,
            layered = terror.copy())
        val out = DesktopSynth.renderSong(song, 140.0)
        assertClean(out, "dense synth song")
    }

    @Test fun monitorOnOffClean() {
        val p = Project(); p.bpm = 140.0
        VocalGridRows.ensure(p)
        val t = p.vocalTracks[0]
        VocalStack.ensure(t)
        val layers = VocalStack.effective(t)
        val mon = LiveMonitorProcessor(48000)
        val frames = 512
        fun runBlocks(n: Int, startBlock: Int): FloatArray {
            val out = FloatArray(n * frames * 2)
            val blockOut = FloatArray(frames * 2)
            for (b in 0 until n) {
                val mic = FloatArray(frames) { i ->
                    val at = (startBlock + b) * frames + i
                    (0.4 * sin(2 * Math.PI * 180.0 * at / 48000.0))
                        .toFloat()
                }
                mon.processBlock(mic, 0, frames, layers, 140.0,
                    0.9f, 0f, 0.8f, true, blockOut, 0)
                System.arraycopy(blockOut, 0, out,
                    b * frames * 2, frames * 2)
            }
            return out
        }
        // Off first: silence, fully faded out.
        val off = runBlocks(10, 0)
        assertEquals(0f, peak(off), 0.0001f)
        assertTrue("starts faded out", mon.fadedOut())
        // On: audible, clean, no slam on the first block.
        mon.setEnabled(true)
        val on = runBlocks(40, 10)
        val steady = rms(on.copyOfRange(20 * frames * 2, on.size))
        assertTrue("monitor on audible $steady", steady > 0.03)
        assertTrue("monitor clean peak ${peak(on)}",
            peak(on) <= 0.995f)
        assertTrue(on.all { it.isFinite() })
        val first = rms(on.copyOfRange(0, frames * 2))
        assertTrue("fade-in first=$first steady=$steady",
            first < steady)
        // Off again: fades back to silence.
        mon.setEnabled(false)
        val offAgain = runBlocks(40, 50)
        val tail = rms(offAgain.copyOfRange(
            30 * frames * 2, offAgain.size))
        assertTrue("monitor off silent tail=$tail", tail < 0.001)
        assertTrue("faded out after off", mon.fadedOut())
        assertEquals("Hear Myself Live", LiveMonitor.LABEL)
    }
}
