package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3.32 stress fix (Dec 21 2026): playing lots of synth keys
 * fast/at once, synth over a playing song, and dense grids
 * went distorted/choppy/glitchy. Measured before: a layered
 * key rendered on the UI thread took seconds, note-off never
 * stopped a key (full-volume buffers stacked), and dense sums
 * were crushed by the master chain. These tests pin the fix:
 * live keys cap/fade/release, polyphony gain keeps dense
 * mixes clean, the lookahead limiter stays clean on hot
 * sums, live buffers are short and cached, and normal songs
 * are untouched.
 */
class Stress332Test {

    private fun denseProject(rows: Int): Project {
        val p = Project(name = "Dense", bpm = 200.0)
        val pat = Pattern("Dense", 64, mutableListOf())
        val ids = InstrumentId.values()
        for (r in 0 until rows) {
            val ch = Channel.defaultFor(ids[r % ids.size])
            ch.delaySend = 0.3f; ch.reverbSend = 0.3f; ch.chorusSend = 0.2f
            for (s in 0 until 64) ch.notes.add(
                NoteEvent(s.toDouble(), 4.0,
                    ch.instrument.defaultMidi + (s / 4) % 5, 0.95f))
            pat.channels.add(ch)
        }
        p.patterns.clear(); p.patterns.add(pat); p.blocks.clear()
        for (b in 0 until 32) p.blocks.add(Block(0, b * 4))
        VocalGridRows.ensure(p)
        return p
    }

    private fun peak(a: FloatArray): Float = a.maxOfOrNull { abs(it) } ?: 0f
    private fun rms(a: FloatArray): Double =
        sqrt(a.sumOf { it.toDouble() * it } / maxOf(1, a.size))
    private fun ceilPct(a: FloatArray): Double =
        100.0 * a.count { abs(it) >= 0.989f } / maxOf(1, a.size)

    @Test fun liveKeysCapFadeAndRelease() {
        val s = RenderSession(Project(name = "Keys", bpm = 200.0))
        s.livePlayback = true
        val terror = DesktopSynth.layeredPresets()
            .first { it.name == "Terror Stack" }
        val ids = ArrayList<Long>()
        // Mash 30 keys at once: sounding live keys stay capped.
        for (i in 0 until 30) {
            val audio = DesktopSynth.renderLiveNote(
                terror.layers[0].patch, terror, 48 + i % 24, 0.95f, 200.0, 1.8)
            ids.add(s.queueLiveSynthBuffer(audio, 48 + i % 24))
        }
        assertTrue("live keys capped: ${s.liveSynthKeyCount()}",
            s.liveSynthKeyCount() <= RenderSession.MAX_LIVE_SYNTH_KEYS)
        // Release everything: after the fade, silence.
        for (id in ids) s.releaseLiveSynthBuffer(id)
        var last: FloatArray = FloatArray(0)
        repeat(40) { last = s.renderBlock(1024) }
        assertTrue("released keys fade to silence: ${rms(last)}",
            rms(last) < 0.001)
        assertEquals(0, s.liveSynthKeyCount())
    }

    @Test fun retriggerSameKeyChokesPrevious() {
        val s = RenderSession(Project(name = "Keys", bpm = 200.0))
        val patch = SynthPresets.byName("Cathedral Scream Lead")
        repeat(10) {
            val audio = DesktopSynth.renderLiveNote(patch, null, 60, 0.95f, 200.0, 1.8)
            s.queueLiveSynthBuffer(audio, 60)
        }
        assertEquals("one sounding hit per key", 1, s.liveSynthKeyCount())
    }

    @Test fun synthOverPlayingSongStaysClean() {
        val p = denseProject(24)
        val tone = FloatArray(48000 * 4) { i ->
            (sin(2.0 * Math.PI * 220 * i / 48000.0) * 0.35).toFloat()
        }
        for (i in 0 until 6) {
            val vc = VocalClip("v.wav", 0, VocalPreset.CLASSIC_HELLEKTRO)
            vc.durationSteps = 64.0
            p.vocalClips.add(vc)
            VocalGridRows.moveBlock(p, vc, i % 3, (i % 4) * 16.0)
        }
        val s = RenderSession(p, mapOf("v.wav" to tone), emptyMap(), emptyMap())
        s.livePlayback = true; s.mode = PlayMode.SONG; s.loopSong = true
        val terror = DesktopSynth.layeredPresets()
            .first { it.name == "Terror Stack" }
        val out = ArrayList<Float>()
        val pendingOff = ArrayList<Pair<Int, Long>>()
        val notes = intArrayOf(48, 52, 55, 59, 60, 64, 67, 71)
        var ki = 0
        for (block in 0 until 375) {
            if (block % 8 == 0) {
                val count = if (block % 64 == 0) 4 else 1
                for (c in 0 until count) {
                    val midi = notes[(ki + c * 3) % notes.size]
                    val audio = DesktopSynth.renderLiveNote(
                        terror.layers[0].patch, terror, midi, 0.95f, 200.0, 1.8)
                    pendingOff.add(block + 10 to s.queueLiveSynthBuffer(audio, midi))
                }
                ki++
            }
            val it = pendingOff.iterator()
            while (it.hasNext()) {
                val (at, id) = it.next()
                if (block >= at) { s.releaseLiveSynthBuffer(id); it.remove() }
            }
            for (v in s.renderBlock(1024)) out.add(v)
        }
        val a = out.toFloatArray()
        assertTrue("finite", a.all { it.isFinite() })
        assertTrue("peak ${peak(a)}", peak(a) <= 0.9901f)
        assertTrue("ceiling samples ${ceilPct(a)}%", ceilPct(a) < 0.05)
        assertTrue("audible ${rms(a)}", rms(a) > 0.03)
    }

    @Test fun denseGridCleanAndNormalSongUntouched() {
        fun render(rows: Int): FloatArray {
            val s = RenderSession(denseProject(rows))
            s.livePlayback = true; s.mode = PlayMode.SONG; s.loopSong = true
            Voice.resetSeeds()
            val out = FloatArray(1024 * 2 * 400)
            for (b in 0 until 400) {
                s.renderBlock(1024).copyInto(out, b * 2048)
            }
            return out
        }
        val dense = render(32)
        assertTrue("dense peak ${peak(dense)}", peak(dense) <= 0.9901f)
        assertTrue("dense ceiling ${ceilPct(dense)}%", ceilPct(dense) < 0.05)
        assertTrue("dense audible ${rms(dense)}", rms(dense) > 0.03)
        val normal = render(6)
        assertTrue("normal peak ${peak(normal)}", peak(normal) <= 0.9901f)
        assertTrue("normal still loud ${rms(normal)}", rms(normal) > 0.05)
    }

    @Test fun liveNoteBufferShortAndCached() {
        val terror = DesktopSynth.layeredPresets()
            .first { it.name == "Terror Stack" }
        val a = DesktopSynth.renderLiveNote(
            terror.layers[0].patch, terror, 61, 0.9f, 140.0, 1.8)
        // Was a fixed ~6.8 s buffer (64 steps + 2 s) per key.
        assertTrue("live buffer seconds ${a.size / 2 / 48000.0}",
            a.size / 2 < 48000 * 4)
        val b = DesktopSynth.renderLiveNote(
            terror.layers[0].patch, terror, 61, 0.9f, 140.0, 1.8)
        assertSame("same key+sound comes from cache", a, b)
        assertTrue("audible", peak(a) > 0.05f)
    }

    @Test fun limiterHotSumsStayClean() {
        for (amp in floatArrayOf(1.5f, 4f, 10f)) {
            val n = 48000
            val hot = FloatArray(n * 2) { i ->
                (sin(2.0 * Math.PI * 1000.0 * (i / 2) / SAMPLE_RATE) * amp).toFloat()
            }
            Limiter(SAMPLE_RATE).apply { ceiling = 0.99f }
                .process(hot, 0, n)
            assertTrue("amp $amp peak ${peak(hot)}", peak(hot) <= 0.9901f)
            fun mag(hz: Double): Double {
                var re = 0.0; var im = 0.0
                for (i in 0 until n) {
                    val ph = 2.0 * Math.PI * hz * i / SAMPLE_RATE
                    re += hot[i * 2] * cos(ph); im += hot[i * 2] * sin(ph)
                }
                return sqrt(re * re + im * im) * 2.0 / n
            }
            val fund = mag(1000.0)
            var harm = 0.0
            for (h in 2..7) { val m = mag(1000.0 * h); harm += m * m }
            val thd = 100.0 * sqrt(harm) / fund
            assertTrue("amp $amp limiter THD $thd%", thd < 1.0)
        }
    }

    @Test fun renderBlockIntoMatchesRenderBlock() {
        fun blocked(into: Boolean): FloatArray {
            val s = RenderSession(denseProject(8))
            s.mode = PlayMode.SONG; s.loopSong = true
            Voice.resetSeeds()
            val out = FloatArray(1024 * 2 * 100)
            val buf = FloatArray(1024 * 2)
            for (b in 0 until 100) {
                if (into) {
                    assertEquals(1024, s.renderBlockInto(buf, 1024))
                    buf.copyInto(out, b * 2048)
                } else {
                    s.renderBlock(1024).copyInto(out, b * 2048)
                }
            }
            return out
        }
        val a = blocked(false); val b = blocked(true)
        for (i in a.indices) assertEquals("sample $i",
            a[i].toDouble(), b[i].toDouble(), 1e-6)
    }
}
