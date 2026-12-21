package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * Playback glitch / distortion audit (Bunny, Dec 20): grid,
 * decks, vocals, exports — clipping, buffer timing, sample
 * rate, voices, effects. Measured, not guessed.
 */
class AudioAudit331Test {
    private fun peak(a: FloatArray): Double =
        a.maxOfOrNull { abs(it).toDouble() } ?: 0.0
    private fun rms(a: FloatArray): Double {
        if (a.isEmpty()) return 0.0
        var s = 0.0; for (v in a) s += v * v
        return sqrt(s / a.size)
    }
    private fun clipped(a: FloatArray): Int =
        a.count { abs(it) >= 0.999f }
    private fun tone(freq: Double, amp: Double, sec: Double):
        FloatArray {
        val n = (sec * SAMPLE_RATE).toInt()
        return FloatArray(n * 2) {
            (amp * sin(2 * PI * freq * (it / 2) / SAMPLE_RATE))
                .toFloat()
        }
    }

    @Test fun decksLoudEverythingNoHardClip() {
        val m = DjMixer()
        m.deckA.load(DjTrack("loud A", DjSourceKind.EXPORT,
            tone(110.0, 0.95, 4.0), bpm = 120.0))
        m.deckB.load(DjTrack("loud B", DjSourceKind.EXPORT,
            tone(165.0, 0.95, 4.0), bpm = 120.0))
        for (d in listOf(m.deckA, m.deckB)) {
            d.volume = 1f; d.trimDb = 12f
            d.eqLowDb = 12f; d.eqMidDb = 12f; d.eqHighDb = 12f
            d.fxEcho = 1f; d.fxFlanger = 1f; d.preview = true
            d.play()
        }
        m.masterVolume = 1f; m.crossfader = 0f
        m.crossfadeCurve = 1f // sharp: both near full centre
        m.captureSampler(m.deckA, 0, 2.0)
        m.triggerSampler(0)
        var worst = 0.0; var energy = 0.0
        repeat(20) {
            val b = m.renderDeckBlock(4096)
            assertTrue(b.all { it.isFinite() })
            worst = max(worst, peak(b)); energy += rms(b)
        }
        println("audit decks loud peak=$worst")
        assertTrue("deck peak $worst", worst <= 0.991)
        assertTrue(energy > 0.1)
    }

    @Test fun gridDemoAndSeventyRowsClean() {
        val demo = Engine.renderProject(DemoProject.create())
        println("audit demo peak=${peak(demo)} rms=${rms(demo)}" +
            " clipped=${clipped(demo)}")
        assertTrue(demo.all { it.isFinite() })
        assertTrue(peak(demo) <= 0.991)
        assertEquals(0, clipped(demo))

        val p = Project(); p.name = "Many"; p.bpm = 140.0
        val pat = Pattern("Many", 16, mutableListOf())
        for (i in 0 until 70) {
            val c = Channel.defaultFor(
                InstrumentId.values()[i % InstrumentId.values().size])
            c.volume = 1f
            c.notes.add(NoteEvent(0.0, 1.0, c.instrument.defaultMidi,
                1f, -1.0, 0, 0.0, 0f, -1f, 1.0, 0f, null))
            c.notes.add(NoteEvent(4.0, 1.0, c.instrument.defaultMidi,
                1f, -1.0, 0, 0.0, 0f, -1f, 1.0, 0f, null))
            pat.channels.add(c)
        }
        p.patterns.clear(); p.patterns.add(pat)
        p.blocks.add(Block(0, 0))
        p.masterVolume = 1.5f
        p.delayLevel = 1.5f; p.reverbLevel = 1.5f
        p.chorusLevel = 1.5f; p.delayFeedback = 0.95f
        val many = Engine.renderProject(p)
        println("audit 70rows peak=${peak(many)}" +
            " rms=${rms(many)} clipped=${clipped(many)}")
        assertTrue(many.all { it.isFinite() })
        assertTrue(peak(many) <= 0.991)
        assertEquals(0, clipped(many))
        // Export mastering of the same hot render stays clean.
        for (preset in listOf("Streaming", "Club Loud",
                "Raw Demo")) {
            val mastered = StudioTools.master(
                many, SAMPLE_RATE, preset, true, false)
            println("audit master $preset" +
                " peakDb=${mastered.peakDb} rmsDb=${mastered.rmsDb}")
            assertTrue(peak(mastered.audio) <= 0.991)
            assertEquals(0, clipped(mastered.audio))
        }
        // Stem (master bypassed) still cannot hard-clip a file.
        val stem = Engine.renderStemByIndex(p, 0)
        println("audit stem peak=${peak(stem)}")
        assertTrue(peak(stem) <= 0.991)
    }

    @Test fun vocalPresetsAndStackClean() {
        val mono = FloatArray(SAMPLE_RATE * 2) {
            (0.9 * sin(2 * PI * 220 * it / SAMPLE_RATE) +
                0.05 * sin(2 * PI * 440 * it / SAMPLE_RATE))
                .toFloat()
        }
        var worst = 0.0; var worstName = ""
        for (preset in VocalPreset.values()) {
            val out = VocalChain.process(
                mono, SAMPLE_RATE, preset,
                VocalChain.paramsFor(preset), 120.0)
            assertTrue("$preset finite",
                out.all { it.isFinite() })
            if (peak(out) > worst) {
                worst = peak(out); worstName = preset.name
            }
        }
        println("audit vocal presets worst=$worstName $worst")
        assertTrue("vocal preset peak $worst", worst <= 0.991)
    }

    @Test fun blockTimingAndBoundaries() {
        // Realtime budget: a 1024-frame block is 21.3 ms of
        // sound; rendering it must take well under that, and
        // block joins must not click (max sample jump bounded
        // by the waveform's own slope, no step to zero/full).
        val p = DemoProject.create()
        val session = RenderSession(p)
        session.mode = PlayMode.PATTERN
        session.livePlayback = true
        repeat(200) { session.renderBlock(1024) } // warm
        val times = mutableListOf<Double>()
        var prevLast = 0f; var maxJoinJump = 0.0
        repeat(200) {
            val mx = java.lang.management.ManagementFactory.getThreadMXBean()
            val t0 = mx.currentThreadCpuTime
            val b = session.renderBlock(1024)
            times.add((mx.currentThreadCpuTime - t0) / 1e6)
            if (b.isNotEmpty()) {
                maxJoinJump = max(maxJoinJump,
                    abs(b[0] - prevLast).toDouble())
                prevLast = b[b.size - 2]
            }
        }
        times.sort()
        val median = times[times.size / 2]
        val p95 = times[(times.size * 95) / 100]
        println("audit block times=" + times.takeLast(10))
        println("audit block1024 medianMs=$median p95Ms=$p95" +
            " maxJoinJump=$maxJoinJump voiceCap=${session.voiceCap}")
        assertTrue("median $median ms", median < 10.0)
        assertTrue("p95 $p95 ms", p95 < 21.3)
        assertTrue("join jump $maxJoinJump", maxJoinJump < 0.5)
    }

    @Test fun sampleRateConversionsExact() {
        // 44.1k file in -> 48k, duration preserved, no clip;
        // 22.05k and 96k too.
        for (rate in listOf(22050, 44100, 96000)) {
            val src = FloatArray(rate * 2) {
                (0.8 * sin(2 * PI * 440 * (it / 2) / rate))
                    .toFloat()
            }
            val wav = WavIO.writeInterleaved(src, rate, 2)
            val track = DjTracks.fromWavBytes(
                "tone$rate.wav", wav, DjSourceKind.EXPORT)
            println("audit rate $rate frames=${track.frames}" +
                " peak=${peak(track.stereo)}")
            assertTrue(abs(track.frames - SAMPLE_RATE) < 480)
            assertTrue(peak(track.stereo) <= 0.85)
        }
        // Import path resample keeps pitch/duration.
        val mono44 = FloatArray(44100) {
            (0.7 * sin(2 * PI * 440 * it / 44100.0)).toFloat()
        }
        val up = AudioTools.toMono48k(
            FloatArray(44100 * 2) { mono44[it / 2] }, 2, 44100)
        assertTrue(abs(up.size - SAMPLE_RATE) < 480)
        assertTrue(peak(up) <= 0.75)
    }

    @Test fun effectsFeedbackStableLong() {
        // Delay feedback max + reverb + chorus on a hot grid
        // for a long render: tail must decay, not build up.
        val p = DemoProject.create()
        p.delayFeedback = 0.95f; p.delayLevel = 1.5f
        p.reverbLevel = 1.5f; p.chorusLevel = 1.5f
        val out = Engine.renderProject(p)
        val tailStart = out.size - SAMPLE_RATE * 2
        val tail = out.copyOfRange(
            max(0, tailStart), out.size)
        println("audit fx tail peak=${peak(tail)}" +
            " rms=${rms(tail)}")
        assertTrue(out.all { it.isFinite() })
        assertTrue(peak(out) <= 0.991)
        assertTrue(rms(tail) < rms(out))
    }
}
