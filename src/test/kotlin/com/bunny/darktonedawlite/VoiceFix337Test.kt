package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 3.37 TEST: grid vocal playback was clear the first play
 * and staticky/glitchy the second (state leaking across
 * plays), and crashed once. Repeated playback must be
 * sample-identical, loops bounded, toggles click-free,
 * corrupt values harmless, dense grid + voice clean.
 */
class VoiceFix337Test {

    private fun voice(sec: Double = 1.6, hz: Double = 180.0): FloatArray {
        val n = (sec * 48000).toInt()
        return FloatArray(n) { i ->
            val t = i / 48000.0
            val env = minOf(1.0, i / 2400.0) *
                (0.75 + 0.25 * sin(2 * Math.PI * 3 * t))
            (0.45 * env * (sin(2 * Math.PI * hz * t) +
                0.4 * sin(2 * Math.PI * hz * 2 * t) +
                0.2 * sin(2 * Math.PI * hz * 3.01 * t))).toFloat()
        }
    }

    private fun project(
        layers: Int = 2, gridNotes: Boolean = true
    ): Pair<Project, Map<String, FloatArray>> {
        val p = Project(); p.bpm = 140.0
        VocalGridRows.ensure(p)
        val t = p.vocalTracks[0]
        VocalStack.ensure(t)
        if (layers > 1) VocalStack.addPreset(t, VocalPreset.DEMON_GROWL)
        if (layers > 2) VocalStack.addPreset(t, VocalPreset.CLASSIC_HELLEKTRO)
        if (gridNotes) {
            val pat = p.patterns[0]
            for ((ci, ch) in pat.channels.withIndex()) {
                ch.delaySend = 0.6f; ch.reverbSend = 0.7f
                ch.chorusSend = 0.5f
                if (ci < 6) for (s in 0 until 16 step 2) {
                    ch.notes.add(NoteEvent(s.toDouble(), 1.0, 48 + ci * 3, 0.9f))
                }
            }
        }
        val clip = VocalClip("v.wav", 0, VocalPreset.CLEAN)
        clip.durationSteps = 16.0
        VocalGridRows.moveBlock(p, clip, 0, 0.0)
        p.vocalClips.add(clip)
        return p to mapOf("v.wav" to voice())
    }

    private fun render(s: RenderSession, blocks: Int, frames: Int = 1024): FloatArray {
        val out = FloatArray(blocks * frames * 2)
        for (b in 0 until blocks) {
            System.arraycopy(s.renderBlock(frames), 0, out, b * frames * 2, frames * 2)
        }
        return out
    }

    private fun rms(a: FloatArray): Double {
        var e = 0.0; for (v in a) e += v.toDouble() * v
        return sqrt(e / maxOf(1, a.size))
    }

    private fun maxJump(a: FloatArray): Float {
        var m = 0f
        for (i in 2 until a.size) {
            val d = abs(a[i] - a[i - 2])
            if (d > m) m = d
        }
        return m
    }

    @Test fun repeatedGridVocalPlaybackIdentical() {
        val (p, audio) = project()
        val s = RenderSession(p, audio)
        s.mode = PlayMode.PATTERN; s.patternVocals = true
        s.seekStep(0.0)
        val first = render(s, 94)
        assertTrue("audible ${rms(first)}", rms(first) > 0.05)
        // Stop mid-vocal, play again — Bunny's exact report.
        s.stopAllNotes(); s.stopVocalPlaybacks(); s.seekStep(0.0)
        val second = render(s, 94)
        assertTrue("second play identical to first",
            first.contentEquals(second))
        s.stopAllNotes(); s.seekStep(0.0)
        assertTrue("third play identical", first.contentEquals(render(s, 94)))
        // And identical to a fresh session (the export).
        val fresh = RenderSession(p, audio)
        fresh.mode = PlayMode.PATTERN; fresh.patternVocals = true
        fresh.seekStep(0.0)
        assertTrue("live repeat = fresh/export",
            first.contentEquals(render(fresh, 94)))
        // Different block size, same sound (live vs export).
        val s2 = RenderSession(p, audio)
        s2.mode = PlayMode.PATTERN; s2.patternVocals = true
        s2.seekStep(0.0)
        val big = render(s2, 24, 4096).copyOf(first.size)
        var maxDiff = 0f
        for (i in first.indices) maxDiff = maxOf(maxDiff, abs(first[i] - big[i]))
        assertTrue("block-size parity maxDiff=$maxDiff", maxDiff < 0.02f)
    }

    @Test fun repeatedSongPlaybackIdentical() {
        val (p, audio) = project()
        p.blocks.add(Block(0, 0))
        val s = RenderSession(p, audio)
        s.mode = PlayMode.SONG
        s.seekStep(0.0)
        val first = render(s, 94)
        s.stopAllNotes(); s.seekStep(0.0)
        assertTrue(first.contentEquals(render(s, 94)))
    }

    @Test fun loopCyclesBoundedNotStacking() {
        val (p, audio) = project(layers = 3)
        val s = RenderSession(p, audio)
        s.mode = PlayMode.PATTERN; s.patternVocals = true
        s.seekStep(0.0)
        val cyc = (16 * 48000.0 * 60 / 140 / 4).toInt()
        val total = render(s, 430)
        assertTrue(total.all { it.isFinite() })
        assertTrue("peak ${total.maxOf { abs(it) }}",
            total.maxOf { abs(it) } <= 0.9901f)
        val rmses = (0 until 5).map {
            rms(total.copyOfRange(it * cyc * 2, (it + 1) * cyc * 2))
        }
        // Steady state: later cycles neither grow (stacking
        // tails) nor collapse (quality/poly leak).
        for (r in rmses.drop(1)) {
            assertTrue("cycle rms $rmses", r > rmses[0] * 0.55 && r < rmses[0] * 1.45)
        }
    }

    @Test fun nanAndCorruptVocalHarmlessAndRepeatable() {
        val (p, audio) = project()
        val bad = audio["v.wav"]!!.copyOf()
        bad[10000] = Float.NaN; bad[20000] = Float.POSITIVE_INFINITY
        bad[30000] = 1e30f
        p.vocalClips[0].volume = Float.NaN
        p.vocalTracks[0].volume = Float.NaN
        p.vocalTracks[0].speed = Double.NaN
        p.vocalClips[0].trimStartSec = Double.NaN
        val s = RenderSession(p, mapOf("v.wav" to bad))
        s.mode = PlayMode.PATTERN; s.patternVocals = true
        s.seekStep(0.0)
        val first = render(s, 94)
        assertTrue(first.all { it.isFinite() })
        assertTrue("still audible ${rms(first)}", rms(first) > 0.02)
        s.stopAllNotes(); s.seekStep(0.0)
        assertTrue(first.contentEquals(render(s, 94)))
    }

    @Test fun muteUnmuteAndBypassTogglesNoBurst() {
        val (p, audio) = project()
        val s = RenderSession(p, audio)
        s.mode = PlayMode.PATTERN; s.patternVocals = true
        s.seekStep(0.0)
        val out = ArrayList<Float>()
        fun take(blocks: Int) { render(s, blocks).forEach { out.add(it) } }
        take(20)
        p.vocalClips[0].mute = true; take(20)
        p.vocalClips[0].mute = false; take(20)
        s.vocalBypass = true; take(20)
        s.vocalBypass = false; take(20)
        // Layer bypass toggle mid-play.
        VocalStack.setBypass(p.vocalTracks[0], 1, true); take(20)
        VocalStack.setBypass(p.vocalTracks[0], 1, false); take(30)
        val a = out.toFloatArray()
        assertTrue(a.all { it.isFinite() })
        assertTrue("peak ${a.maxOf { abs(it) }}", a.maxOf { abs(it) } <= 0.9901f)
        assertTrue("no click jump ${maxJump(a)}", maxJump(a) < 0.65f)
        assertTrue("audible ${rms(a)}", rms(a) > 0.03)
    }

    @Test fun stopVocalsFadesAndReplayIdentical() {
        val (p, audio) = project(gridNotes = false)
        val s = RenderSession(p, audio)
        s.mode = PlayMode.PATTERN; s.patternVocals = true
        s.seekStep(0.0)
        val first = render(s, 40)
        s.stopVocalPlaybacks()
        val tail = render(s, 10)
        // Faded to silence quickly, no hard-cut click.
        assertTrue("tail end silent",
            rms(tail.copyOfRange(tail.size - 2048, tail.size)) < 0.005)
        s.seekStep(0.0)
        assertTrue(first.contentEquals(render(s, 40)))
    }

    @Test fun monitorReenableStartsCleanIdentical() {
        val (p, _) = project()
        val t = p.vocalTracks[0]
        fun runOnce(mon: LiveMonitorProcessor): FloatArray {
            mon.setEnabled(true)
            val out = FloatArray(40 * 512 * 2)
            val block = FloatArray(512 * 2)
            for (b in 0 until 40) {
                val mic = voice(512.0 / 48000, 180.0)
                for (i in mic.indices) {
                    mic[i] = (0.4 * sin(2 * Math.PI * 180 * (b * 512 + i) / 48000.0)).toFloat()
                }
                mon.processBlock(mic, 0, 512, VocalStack.effective(t),
                    140.0, 0.9f, 0f, 0.8f, false, block, 0)
                System.arraycopy(block, 0, out, b * 1024, 1024)
            }
            return out
        }
        val mon = LiveMonitorProcessor(48000)
        val first = runOnce(mon)
        // Switch off, let the fade land, switch back on.
        mon.setEnabled(false)
        val silence = FloatArray(512); val block = FloatArray(1024)
        repeat(10) {
            mon.processBlock(silence, 0, 512, VocalStack.effective(t),
                140.0, 0.9f, 0f, 0.8f, false, block, 0)
        }
        assertTrue(mon.fadedOut())
        val second = runOnce(mon)
        assertTrue("monitor re-enable identical", first.contentEquals(second))
        assertTrue(rms(first) > 0.02)
    }

    @Test fun ringUnderrunAndDropRampNoClick() {
        val ring = LiveMonitorRing(16384)
        val src = FloatArray(512 * 2) { 0.8f }
        val dst = FloatArray(512 * 2)
        ring.write(src, 0, 512)
        ring.mixInto(dst, 0, 512, 1f)
        // Underrun block, then audio returns: ramped, no jump.
        dst.fill(0f); ring.mixInto(dst, 0, 512, 1f)
        ring.write(src, 0, 512)
        dst.fill(0f); ring.mixInto(dst, 0, 512, 1f)
        assertTrue("ramp start ${dst[0]}", abs(dst[0]) < 0.05f)
        assertTrue("ramp end ${dst[511 * 2]}", dst[511 * 2] > 0.5f)
        // Latency bound: fill far past high water.
        repeat(40) { ring.write(src, 0, 512) }
        assertTrue("bounded ${ring.available()}", ring.available() <= 16384)
        assertTrue(ring.droppedFrames > 0)
    }

    @Test fun duplicateLayerIdsDoNotShareProcessor() {
        val raw = voice(0.5)
        val layer = VocalEffectLayer.fromPreset(VocalPreset.DEMON_GROWL)
        val dup = layer.copy(keepId = true)
        val a = bakeVocalStack(raw, listOf(layer, dup), 140.0, 48000)
        val layer2 = VocalEffectLayer.fromPreset(VocalPreset.DEMON_GROWL)
        val layer3 = VocalEffectLayer.fromPreset(VocalPreset.DEMON_GROWL)
        val b = bakeVocalStack(raw, listOf(layer2, layer3), 140.0, 48000)
        assertTrue(a.all { it.isFinite() })
        assertTrue("dup id = distinct layers", a.contentEquals(b))
        // Bake twice identical (fresh processor each time).
        assertTrue(a.contentEquals(
            bakeVocalStack(raw, listOf(layer, dup), 140.0, 48000)))
    }

    @Test fun denseGridPlusVoiceClean() {
        val (p, audio) = project(layers = 3)
        // Dense grid: every row, every step.
        for (ch in p.patterns[0].channels) {
            ch.notes.clear()
            for (s in 0 until 16) {
                ch.notes.add(NoteEvent(s.toDouble(), 1.0, 40 + s, 0.9f))
            }
        }
        val s = RenderSession(p, audio)
        s.mode = PlayMode.PATTERN; s.patternVocals = true
        s.externalVoiceCost = 54 // Hear Myself Live on top
        s.seekStep(0.0)
        val out = render(s, 160)
        assertTrue(out.all { it.isFinite() })
        assertTrue("peak ${out.maxOf { abs(it) }}",
            out.maxOf { abs(it) } <= 0.9901f)
        assertTrue("audible ${rms(out)}", rms(out) > 0.03)
        val sat = out.count { abs(it) > 0.98f }.toDouble() / out.size
        assertTrue("saturation $sat", sat < 0.01)
    }

    @Test fun rapidSeekStopStressNoCrash() {
        val (p, audio) = project()
        val s = RenderSession(p, audio)
        s.mode = PlayMode.PATTERN; s.patternVocals = true
        var last: FloatArray? = null
        repeat(12) { iter ->
            s.vocalBypass = false
            s.seekStep(0.0)
            val out = render(s, 30)
            assertTrue(out.all { it.isFinite() })
            if (iter % 3 == 0) {
                if (last == null) last = out
                else assertTrue("repeat $iter identical",
                    last!!.contentEquals(out))
            }
            s.stopAllNotes(); s.stopVocalPlaybacks()
            render(s, 2) // fade tail renders
            s.vocalBypass = iter % 2 == 0
        }
        s.vocalBypass = false
    }
}
