package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** 3.39: plain recorded voice + music was choppy/distorted.
 *  Deterministic quality (no wall-clock timbre), honest vocal
 *  mix weight, lookahead master limiter, Hear Original cheap. */
class MusicVocals339Test {
    private fun voice(sec: Double = 3.0): FloatArray {
        val n = (sec * 48000).toInt()
        return FloatArray(n) { i ->
            val t = i / 48000.0
            (0.55 * sin(2 * Math.PI * 180 * t) +
                0.22 * sin(2 * Math.PI * 360 * t)).toFloat()
        }
    }
    private fun project(dense: Boolean = false): Pair<Project, Map<String, FloatArray>> {
        val p = Project(); p.bpm = 150.0
        VocalGridRows.ensure(p)
        for (ch in p.patterns[0].channels) {
            ch.delaySend = 0.5f; ch.reverbSend = 0.6f; ch.chorusSend = 0.4f
            ch.notes.clear()
            val step = if (dense) 1 else 2
            for (s in 0 until 16 step step)
                ch.notes.add(NoteEvent(s.toDouble(), 1.0, 44 + s, 0.95f))
        }
        val clip = VocalClip("v.wav", 0, VocalPreset.CLEAN)
        clip.durationSteps = 16.0
        VocalGridRows.moveBlock(p, clip, 0, 0.0)
        p.vocalClips.add(clip)
        return p to mapOf("v.wav" to voice())
    }
    private fun render(s: RenderSession, blocks: Int, frames: Int = 1024): FloatArray {
        val out = FloatArray(blocks * frames * 2)
        for (b in 0 until blocks)
            s.renderBlock(frames).copyInto(out, b * frames * 2)
        return out
    }
    private fun rms(a: FloatArray) =
        sqrt(a.sumOf { it.toDouble() * it } / maxOf(1, a.size))
    private fun sat(a: FloatArray) =
        a.count { abs(it) >= 0.989f }.toDouble() / a.size

    @Test fun plainVoicePlusMusicRepeatIdenticalLive() {
        val (p, audio) = project()
        val s = RenderSession(p, audio)
        s.mode = PlayMode.PATTERN; s.patternVocals = true
        s.livePlayback = true
        s.seekStep(0.0)
        val first = render(s, 160)
        assertTrue("audible ${rms(first)}", rms(first) > 0.03)
        assertTrue("peak", first.maxOf { abs(it) } <= 0.999f)
        assertTrue("saturation ${sat(first)}", sat(first) < 0.001)
        // Repeat in same live session: identical even though
        // wall-clock block times differ between plays.
        s.stopAllNotes(); s.stopVocalPlaybacks(); s.seekStep(0.0)
        assertTrue("repeat identical", first.contentEquals(render(s, 160)))
        // Fresh export session, same block size: identical.
        val e = RenderSession(p, audio)
        e.mode = PlayMode.PATTERN; e.patternVocals = true
        e.seekStep(0.0)
        assertTrue("live = export", first.contentEquals(render(e, 160)))
    }

    @Test fun denseMusicPlusVoiceCleanAndDeterministic() {
        val (p, audio) = project(dense = true)
        val t = p.vocalTracks[0]; VocalStack.ensure(t)
        VocalStack.addPreset(t, VocalPreset.DEMON_GROWL)
        VocalStack.addPreset(t, VocalPreset.CLASSIC_HELLEKTRO)
        val s = RenderSession(p, audio)
        s.mode = PlayMode.PATTERN; s.patternVocals = true
        s.livePlayback = true; s.externalVoiceCost = 54
        s.seekStep(0.0)
        val out = render(s, 200)
        assertTrue(out.all { it.isFinite() })
        assertTrue("peak ${out.maxOf { abs(it) }}",
            out.maxOf { abs(it) } <= 0.999f)
        assertTrue("saturation ${sat(out)}", sat(out) < 0.002)
        assertTrue("audible ${rms(out)}", rms(out) > 0.03)
        s.stopAllNotes(); s.seekStep(0.0)
        assertTrue("dense repeat identical",
            out.contentEquals(render(s, 200)))
    }

    @Test fun qualityDoesNotDependOnWallClock() {
        // Plain voice + moderate music: full quality, and it
        // stays there however slow the machine is (the old
        // measured-CPU floor thinned it to 3 under load).
        val (p, audio) = project()
        val s = RenderSession(p, audio)
        s.mode = PlayMode.PATTERN; s.patternVocals = true
        s.livePlayback = true
        s.seekStep(0.0)
        val q1 = ArrayList<Int>()
        repeat(120) { s.renderBlock(1024); q1.add(s.qualityLevel) }
        s.stopAllNotes(); s.seekStep(0.0)
        val q2 = ArrayList<Int>()
        repeat(120) { s.renderBlock(1024); q2.add(s.qualityLevel) }
        assertEquals("quality sequence deterministic", q1, q2)
    }

    @Test fun lookaheadLimiterNoHardClip() {
        val lim = Limiter(48000).apply {
            ceiling = 0.99f; lookaheadFrames = 48
        }
        val buf = FloatArray(4800 * 2)
        for (i in 0 until 4800) {
            val v = if (i in 2000..2100) 2.5f else 0.5f
            buf[i * 2] = v; buf[i * 2 + 1] = -v
        }
        lim.process(buf, 0, 4800)
        assertTrue(buf.all { it.isFinite() && abs(it) <= 0.999f })
        // Gain eased before the peak: just before the burst
        // (accounting 48-frame delay) level is already down.
        val pre = abs(buf[(2000 + 48 - 20) * 2])
        assertTrue("pre-peak eased $pre", pre < 0.45f)
        // Reset = fresh.
        lim.reset()
        val buf2 = FloatArray(4800 * 2)
        for (i in 0 until 4800) {
            val v = if (i in 2000..2100) 2.5f else 0.5f
            buf2[i * 2] = v; buf2[i * 2 + 1] = -v
        }
        lim.process(buf2, 0, 4800)
        assertTrue(buf.contentEquals(buf2))
    }

    @Test fun hearOriginalDryAndRepeatable() {
        val (p, audio) = project()
        val s = RenderSession(p, audio)
        s.mode = PlayMode.PATTERN; s.patternVocals = true
        s.livePlayback = true; s.vocalBypass = true
        s.seekStep(0.0)
        val first = render(s, 160)
        assertTrue(first.all { it.isFinite() })
        assertTrue("audible", rms(first) > 0.03)
        s.stopAllNotes(); s.seekStep(0.0)
        assertTrue(first.contentEquals(render(s, 160)))
        // Toggle back to wet mid-play: no burst/click jump.
        s.vocalBypass = false
        val wet = render(s, 40)
        assertTrue(wet.all { it.isFinite() })
        assertTrue("wet peak", wet.maxOf { abs(it) } <= 0.999f)
    }
}
