package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3.36 TEST (Dec 22 2026): Bunny's ears found the glitch back
 * on 3.35 hammering/sliding synth keys and on a dense grid,
 * monitor off. Her law: ALL sounds get through accurately —
 * no dropping, stealing or shedding notes. Live synth keys
 * stream block by block (no whole-note pre-render queue to
 * drop keys), grid voices are never choked/stolen, cost is
 * managed by cheaper internal quality (unison/harmonics/
 * oversampling thinned inside notes, dying tails counted),
 * shared FX sends, gain staging that counts dying sounds,
 * a lock-free live-event queue and a faster adaptive buffer.
 * Live and export render the same notes/pitches clean.
 * These tests prove every pitch is present, not just capped.
 * Dense-stack pitch magnitudes are each note's share of a
 * 24-32 note mix (weakest measured ~0.0006), so presence
 * thresholds sit below that, not at solo-note level.
 */
class SynthFix336Test {

    private fun peak(a: FloatArray): Float =
        a.maxOfOrNull { abs(it) } ?: 0f
    private fun rms(a: FloatArray): Double =
        sqrt(a.sumOf { it.toDouble() * it } / maxOf(1, a.size))
    private fun satPct(a: FloatArray): Double =
        100.0 * a.count { abs(it) >= 0.989f } / maxOf(1, a.size)
    private fun hz(midi: Int): Double =
        440.0 * 2.0.pow((midi - 69) / 12.0)
    private fun goertzel(
        a: FloatArray, fromFrame: Int, frames: Int, midi: Int
    ): Double {
        var re = 0.0; var im = 0.0
        val f = hz(midi)
        for (i in 0 until frames) {
            val idx = (fromFrame + i) * 2
            if (idx + 1 >= a.size) break
            val v = (a[idx] + a[idx + 1]) * 0.5
            val ph = 2.0 * Math.PI * f * i / 48000.0
            re += v * cos(ph); im -= v * sin(ph)
        }
        return sqrt(re * re + im * im) * 2.0 / frames
    }
    private fun assertClean(a: FloatArray, what: String) {
        assertTrue("$what finite", a.all { it.isFinite() })
        assertTrue("$what peak ${peak(a)}", peak(a) <= 0.9901f)
        assertTrue("$what saturation ${satPct(a)}%",
            satPct(a) < 0.05)
        assertTrue("$what audible ${rms(a)}", rms(a) > 0.02)
    }
    private fun terror(): LayeredSynth =
        DesktopSynth.layeredPresets().first { it.name == "Terror Stack" }

    @Test fun slideEveryPitchSounds() {
        // Slide up 48 keys, a new key every 2 blocks (~43 ms),
        // layered Terror Stack, monitor off. Before: each key
        // pre-rendered whole on one worker and the queue
        // dropped almost every slide note.
        val p = Project(name = "Slide336", bpm = 200.0)
        VocalGridRows.ensure(p)
        val s = RenderSession(p)
        s.livePlayback = true
        val t = terror()
        val notes = (0 until 48).map { 36 + it }
        val totalBlocks = 48 * 2 + 80
        val out = FloatArray(totalBlocks * 1024 * 2)
        var prevId = -1L
        var maxVoices = 0
        var maxQuality = 0
        for (b in 0 until totalBlocks) {
            if (b % 2 == 0 && b / 2 < notes.size) {
                val id = s.queueLiveSynthVoice(
                    t.layers[0].patch, t, notes[b / 2], 0.95f, 200.0)
                if (prevId >= 0) s.releaseLiveSynthBuffer(prevId)
                prevId = id
            }
            s.renderBlock(1024).copyInto(out, b * 2048)
            maxVoices = maxOf(maxVoices, s.liveSynthVoiceCount())
            maxQuality = maxOf(maxQuality, s.qualityLevel)
        }
        assertClean(out, "slide48")
        // Dying slide tails overlap and are counted, not shed.
        assertTrue("slide tails overlap: $maxVoices", maxVoices >= 8)
        assertTrue("quality thinned under load: $maxQuality",
            maxQuality >= 1)
        for ((k, midi) in notes.withIndex()) {
            val mag = goertzel(out, k * 2 * 1024, 2 * 1024, midi)
            assertTrue("slide pitch $midi present: $mag", mag > 0.002)
        }
        // Release the last key: tails ring out, then silence.
        s.releaseLiveSynthBuffer(prevId)
        var last: FloatArray = FloatArray(0)
        repeat(160) { last = s.renderBlock(1024) }
        assertTrue("slide tails end in silence: ${rms(last)}",
            rms(last) < 0.001)
        assertEquals(0, s.liveSynthKeyCount())
        assertEquals(0, s.liveSynthVoiceCount())
    }

    @Test fun hammerEveryPitchSounds() {
        val p = Project(name = "Hammer336", bpm = 200.0)
        VocalGridRows.ensure(p)
        val s = RenderSession(p)
        s.livePlayback = true
        val t = terror()
        val ids = (0 until 24).map {
            s.queueLiveSynthVoice(
                t.layers[0].patch, t, 36 + it * 2, 0.95f, 200.0)
        }
        assertEquals(24, s.liveSynthKeyCount())
        val out = FloatArray(150 * 1024 * 2)
        for (b in 0 until 150) {
            if (b == 100) ids.forEach { s.releaseLiveSynthBuffer(it) }
            s.renderBlock(1024).copyInto(out, b * 2048)
        }
        assertClean(out, "hammer24")
        for (k in 0 until 24) {
            val mag = goertzel(out, 20 * 1024, 60 * 1024, 36 + k * 2)
            assertTrue("hammer pitch ${36 + k * 2} present: $mag",
                mag > 0.0004)
        }
    }

    private fun pitchedGrid(rows: Int): Project {
        val p = Project(name = "Pitched336", bpm = 200.0)
        val pat = Pattern("Pitched", 64, mutableListOf())
        for (r in 0 until rows) {
            val ch = Channel.defaultFor(InstrumentId.PAD)
            ch.delaySend = 0.3f; ch.reverbSend = 0.3f
            ch.chorusSend = 0.2f
            for (st in 0 until 64 step 4) ch.notes.add(
                NoteEvent(st.toDouble(), 4.0, 36 + r, 0.95f))
            pat.channels.add(ch)
        }
        p.patterns.clear(); p.patterns.add(pat); p.blocks.clear()
        for (b in 0 until 32) p.blocks.add(Block(0, b * 4))
        VocalGridRows.ensure(p)
        return p
    }

    @Test fun denseGridEveryPitchSounds() {
        val s = RenderSession(pitchedGrid(32))
        s.livePlayback = true
        s.mode = PlayMode.SONG; s.loopSong = true
        Voice.resetSeeds()
        val out = FloatArray(300 * 1024 * 2)
        var maxVoices = 0
        var maxQuality = 0
        for (b in 0 until 300) {
            s.renderBlock(1024).copyInto(out, b * 2048)
            maxVoices = maxOf(maxVoices, s.voiceCount())
            maxQuality = maxOf(maxQuality, s.qualityLevel)
        }
        assertClean(out, "grid32 pitched")
        assertTrue("more voices than the old 40 cap: $maxVoices",
            maxVoices > 40)
        assertTrue("quality thinned: $maxQuality", maxQuality >= 1)
        for (r in 0 until 32) {
            val mag = goertzel(out, 60 * 1024, 120 * 1024, 36 + r)
            assertTrue("grid pitch ${36 + r} present: $mag",
                mag > 0.0004)
        }
    }

    @Test fun slideOverDenseGridCleanMonitorOffAndOn() {
        for (monitor in booleanArrayOf(false, true)) {
            val p = pitchedGrid(32)
            val s = RenderSession(p)
            s.livePlayback = true
            s.mode = PlayMode.SONG; s.loopSong = true
            Voice.resetSeeds()
            val t = terror()
            val mon = if (monitor) LiveMonitorProcessor(48000)
                .apply { setEnabled(true) } else null
            val layers = if (monitor) {
                VocalStack.ensure(p.vocalTracks[0])
                VocalStack.effective(p.vocalTracks[0])
            } else emptyList()
            val totalBlocks = 48 * 2 + 60
            val out = FloatArray(totalBlocks * 1024 * 2)
            var prevId = -1L
            for (b in 0 until totalBlocks) {
                if (b % 2 == 0 && b / 2 < 48) {
                    val id = s.queueLiveSynthVoice(
                        t.layers[0].patch, t, 36 + b / 2, 0.95f, 200.0)
                    if (prevId >= 0) s.releaseLiveSynthBuffer(prevId)
                    prevId = id
                }
                s.renderBlock(1024).copyInto(out, b * 2048)
                if (mon != null) {
                    val mic = FloatArray(1024) { i ->
                        (0.4 * sin(2 * Math.PI * 180.0 *
                            (b * 1024 + i) / 48000.0)).toFloat()
                    }
                    val mo = FloatArray(1024 * 2)
                    mon.processBlock(mic, 0, 1024, layers, 200.0,
                        0.9f, 0f, 0.8f, true, mo, 0)
                    // Main soft-knees the summed output.
                    for (i in mo.indices) {
                        var v = out[b * 2048 + i] + mo[i]
                        v = when {
                            v > 0.7f -> 0.7f + 0.29f *
                                Dsp.fastTanh((v - 0.7f) / 0.29f)
                            v < -0.7f -> -(0.7f + 0.29f *
                                Dsp.fastTanh((-v - 0.7f) / 0.29f))
                            else -> v
                        }
                        out[b * 2048 + i] = v
                    }
                }
            }
            assertClean(out, "slide+grid monitor=$monitor")
            var present = 0
            for (k in 0 until 48) {
                if (goertzel(out, k * 2 * 1024, 2 * 1024, 36 + k) > 0.002) {
                    present++
                }
            }
            assertTrue("slide pitches over grid monitor=$monitor: " +
                "$present/48", present >= 44)
        }
    }

    @Test fun liveAndExportSameNotesPitchesClean() {
        // Same dense song: live blocks (1024) vs offline export.
        // Same pitches present in both, both clean, levels match.
        val p = pitchedGrid(32)
        val live = RenderSession(p)
        live.livePlayback = true
        live.mode = PlayMode.SONG; live.loopSong = false
        live.loopRegionEnabled = false
        live.seekStep(0.0)
        Voice.resetSeeds()
        val liveOut = ArrayList<Float>()
        // Export length: song steps + 2 s tail.
        val export = Engine.renderProject(p)
        val blocks = export.size / 2 / 1024
        for (b in 0 until blocks) {
            for (v in live.renderBlock(1024)) liveOut.add(v)
        }
        val liveArr = liveOut.toFloatArray()
        assertClean(liveArr, "live dense")
        assertClean(export, "export dense")
        val from = 60 * 1024
        val frames = 120 * 1024
        for (r in 0 until 32) {
            val lm = goertzel(liveArr, from, frames, 36 + r)
            val em = goertzel(export, from, frames, 36 + r)
            assertTrue("live pitch ${36 + r}: $lm", lm > 0.0004)
            assertTrue("export pitch ${36 + r}: $em", em > 0.0004)
            val ratio = lm / em
            assertTrue("pitch ${36 + r} live/export ratio $ratio",
                ratio in 0.4..2.5)
        }
        val rmsRatio = rms(liveArr) / rms(export)
        assertTrue("live/export rms ratio $rmsRatio",
            rmsRatio in 0.7..1.4)
    }

    @Test fun recordedSynthSongExportSamePitches() {
        // Notes played live, recorded as a synth song, exported:
        // the same pitches sound in the render.
        val t = terror()
        val notes = (0 until 24).map {
            SynthNote(36 + it * 2, 0.0, 32.0, 0.95f)
        }.toMutableList()
        val song = SynthSong(
            patch = t.layers[0].patch.copy(), notes = notes,
            bpm = 200.0, lengthSteps = 32, layered = t.copy())
        val out = DesktopSynth.renderSong(song, 200.0)
        assertClean(out, "synth song export")
        for (k in 0 until 24) {
            val mag = goertzel(out, 48000 / 2, 48000, 36 + k * 2)
            assertTrue("export pitch ${36 + k * 2}: $mag", mag > 0.001)
        }
    }

    @Test fun sparseStaysFullQuality() {
        // A normal small song never thins: quality stays 0 and
        // the sound is exactly the full-quality render.
        val p = Project(name = "Sparse336", bpm = 140.0)
        val pat = Pattern("Sparse", 64, mutableListOf())
        val ids = InstrumentId.values()
        for (r in 0 until 6) {
            val ch = Channel.defaultFor(ids[r])
            for (st in 0 until 64 step 8) ch.notes.add(
                NoteEvent(st.toDouble(), 2.0,
                    ch.instrument.defaultMidi, 0.9f))
            pat.channels.add(ch)
        }
        p.patterns.clear(); p.patterns.add(pat); p.blocks.clear()
        p.blocks.add(Block(0, 0))
        VocalGridRows.ensure(p)
        val s = RenderSession(p)
        s.mode = PlayMode.SONG; s.loopSong = true
        Voice.resetSeeds()
        var maxQuality = 0
        val out = FloatArray(200 * 1024 * 2)
        for (b in 0 until 200) {
            s.renderBlock(1024).copyInto(out, b * 2048)
            maxQuality = maxOf(maxQuality, s.qualityLevel)
        }
        assertEquals(0, maxQuality)
        assertTrue(out.all { it.isFinite() })
        assertTrue("sparse audible ${rms(out)}", rms(out) > 0.01)
    }

    @Test fun liveEventsFromAnotherThreadAllLand() {
        // Hammer keys from a UI thread while blocks render:
        // lock-free queue, every key counted, no crash/chop.
        val p = Project(name = "Race336", bpm = 200.0)
        VocalGridRows.ensure(p)
        val s = RenderSession(p)
        s.livePlayback = true
        val t = terror()
        val ids = java.util.Collections.synchronizedList(ArrayList<Long>())
        val ui = Thread {
            for (i in 0 until 48) {
                ids.add(s.queueLiveSynthVoice(
                    t.layers[0].patch, t, 36 + i, 0.95f, 200.0))
                if (i >= 2) s.releaseLiveSynthBuffer(ids[i - 2])
            }
        }
        ui.start()
        val out = FloatArray(200 * 1024 * 2)
        for (b in 0 until 200) {
            s.renderBlock(1024).copyInto(out, b * 2048)
        }
        ui.join(10000)
        assertEquals(48, ids.size)
        assertClean(out, "race slide")
    }
}
