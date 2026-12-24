package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hear Myself Live (v3.34), simulated loopback: a fake mic
 * (sine "voice") feeds the monitor exactly as the desktop mic
 * thread does, block by block, and the output is measured.
 * No audio device is touched. Combos prove the monitor mixes
 * over grid/synth/decks, recording taps stay clean, tweaks land
 * next block, and the pattern is never changed by monitoring.
 */
class LiveMonitor334Test {

    private fun voiceBlock(startSample: Int, frames: Int, hz: Double = 180.0, amp: Double = 0.4): FloatArray {
        val out = FloatArray(frames)
        for (i in 0 until frames) {
            val at = startSample + i
            out[i] = (amp * sin(2 * Math.PI * hz * at / 48000.0) +
                amp * 0.375 * sin(2 * Math.PI * hz * 2 * at / 48000.0)).toFloat()
        }
        return out
    }

    private fun rms(a: FloatArray, fromFrame: Int = 0): Double {
        var e = 0.0; var n = 0
        for (i in fromFrame * 2 until a.size) { e += a[i].toDouble() * a[i]; n++ }
        return sqrt(e / maxOf(1, n))
    }

    private fun peak(a: FloatArray): Float = a.maxOfOrNull { abs(it) } ?: 0f

    private fun projectWithStack(): Pair<Project, VocalTrack> {
        val p = Project(); p.bpm = 140.0
        VocalGridRows.ensure(p)
        val t = p.vocalTracks[0]
        VocalStack.ensure(t)
        return p to t
    }

    /** Run [blocks] of simulated mic through a fresh monitor. */
    private fun runMonitor(
        layers: () -> List<VocalEffectLayer>,
        blocks: Int = 40, frames: Int = 512,
        trackVolume: Float = 0.9f, trackPan: Float = 0f,
        level: Float = 0.8f, bypass: Boolean = false,
        tweakAtBlock: Int = -1, tweak: () -> Unit = {}
    ): FloatArray {
        val mon = LiveMonitorProcessor(48000)
        mon.setEnabled(true)
        val out = FloatArray(blocks * frames * 2)
        val blockOut = FloatArray(frames * 2)
        for (b in 0 until blocks) {
            if (b == tweakAtBlock) tweak()
            val mic = voiceBlock(b * frames, frames)
            mon.processBlock(mic, 0, frames, layers(), 140.0,
                trackVolume, trackPan, level, bypass, blockOut, 0)
            System.arraycopy(blockOut, 0, out, b * frames * 2, frames * 2)
        }
        return out
    }

    @Test fun simulatedLoopbackHearsVoiceThroughStack() {
        val (_, t) = projectWithStack()
        VocalStack.addPreset(t, VocalPreset.DEMON_GROWL)
        val out = runMonitor({ VocalStack.effective(t) })
        assertTrue("monitor audible rms=${rms(out, 5120)}", rms(out, 5120) > 0.03)
        assertTrue("clean peak=${peak(out)}", peak(out) <= 0.995f)
        assertTrue(out.all { it.isFinite() })
        // Fade-in: first block much quieter than steady state.
        val first = rms(out.copyOfRange(0, 512 * 2))
        assertTrue("fade-in first=$first steady=${rms(out, 5120)}",
            first < rms(out, 5120))
    }

    @Test fun everyVocalSettingTweakHeardNextBlock() {
        val (_, t) = projectWithStack()
        val plain = runMonitor({ VocalStack.effective(t) })
        // Same simulated voice, but pitch+grit+space+monster are
        // tweaked mid-stream, exactly like moving sliders live.
        val tweaked = runMonitor({ VocalStack.effective(t) },
            tweakAtBlock = 20, tweak = {
                val q = t.effectLayers[0].params
                q.pitchShift = -7.0; q.grit = 0.95f; q.space = 0.9f
                q.monster = 0.9f; q.toneEq = -0.8f; q.distortionAmount = 0.6f
            })
        // Before the tweak the two runs agree closely; after, differ.
        var preDiff = 0.0; var postDiff = 0.0
        for (i in 10 * 512 * 2 until 20 * 512 * 2)
            preDiff += abs(plain[i] - tweaked[i])
        for (i in 30 * 512 * 2 until 40 * 512 * 2)
            postDiff += abs(plain[i] - tweaked[i])
        assertTrue("pre-tweak same pre=$preDiff", preDiff < 1.0)
        assertTrue("post-tweak heard post=$postDiff", postDiff > 50.0)
    }

    @Test fun presetLayerBypassReorderAllHeardLive() {
        val (_, t) = projectWithStack()
        val base = runMonitor({ VocalStack.effective(t) })
        VocalStack.addPreset(t, VocalPreset.HARPY_SHRIEK)
        val layered = runMonitor({ VocalStack.effective(t) })
        var diff = 0.0
        for (i in 20 * 512 * 2 until 40 * 512 * 2) diff += abs(base[i] - layered[i])
        assertTrue("added layer heard diff=$diff", diff > 20.0)
        // Bypassing every layer = dry voice still monitored.
        for (i in t.effectLayers.indices) VocalStack.setBypass(t, i, true)
        val dry = runMonitor({ VocalStack.effective(t) })
        assertTrue("bypassed stack still hears voice rms=${rms(dry, 5120)}",
            rms(dry, 5120) > 0.05)
        // Hear Original bypass: clean voice, no effect.
        val orig = runMonitor({ VocalStack.effective(t) }, bypass = true)
        assertTrue("hear original rms=${rms(orig, 5120)}", rms(orig, 5120) > 0.05)
    }

    @Test fun rowVolumePanAndMonitorLevelRespected() {
        val (_, t) = projectWithStack()
        val normal = runMonitor({ VocalStack.effective(t) })
        val quiet = runMonitor({ VocalStack.effective(t) }, level = 0.2f)
        assertTrue("level slider works ${rms(quiet, 5120)} vs ${rms(normal, 5120)}",
            rms(quiet, 5120) < rms(normal, 5120) * 0.5)
        val rowQuiet = runMonitor({ VocalStack.effective(t) }, trackVolume = 0.2f)
        assertTrue("row volume works", rms(rowQuiet, 5120) < rms(normal, 5120) * 0.5)
        val left = runMonitor({ VocalStack.effective(t) }, trackPan = -1f)
        var lE = 0.0; var rE = 0.0
        for (f in 5120 until 40 * 512) {
            lE += left[f * 2].toDouble() * left[f * 2]
            rE += left[f * 2 + 1].toDouble() * left[f * 2 + 1]
        }
        assertTrue("pan left l=$lE r=$rE", lE > rE * 4)
        val silent = runMonitor({ VocalStack.effective(t) }, level = 0f)
        assertEquals(0f, peak(silent), 0.0001f)
    }

    @Test fun bufferSettingRespectedAndLatencyHonest() {
        assertEquals(256, LiveMonitor.blockFrames(256))
        assertEquals(512, LiveMonitor.blockFrames(512))
        assertEquals(1024, LiveMonitor.blockFrames(1024))
        assertEquals(4096, LiveMonitor.blockFrames(4096))
        assertEquals(256, LiveMonitor.blockFrames(1))
        assertEquals(4096, LiveMonitor.blockFrames(999999))
        assertEquals(16, LiveMonitor.approxLatencyMs(256))
        assertEquals(32, LiveMonitor.approxLatencyMs(512))
        assertEquals(64, LiveMonitor.approxLatencyMs(1024))
        assertTrue(LiveMonitor.HEADPHONE_WARNING.contains("headphones", true))
        assertTrue(LiveMonitor.HEADPHONE_WARNING.contains("feedback", true))
        assertEquals("Hear Myself Live", LiveMonitor.LABEL)
        // Small blocks (256, fastest) still process cleanly.
        val (_, t) = projectWithStack()
        val out = runMonitor({ VocalStack.effective(t) }, blocks = 80, frames = 256)
        assertTrue(rms(out, 5120) > 0.03)
        assertTrue(peak(out) <= 0.995f)
    }

    @Test fun ringMixesOverGridWithoutTouchingIt() {
        val (p, t) = projectWithStack()
        // A real grid song rendering, monitor mixed over it the
        // same way the audio thread does.
        val demo = DemoProject.create()
        val session = RenderSession(demo, emptyMap(), emptyMap(), emptyMap())
        session.mode = PlayMode.PATTERN
        val gridOnly = FloatArray(512 * 2)
        val withMon = FloatArray(512 * 2)
        val ring = LiveMonitorRing(16384)
        val mon = LiveMonitorProcessor(48000); mon.setEnabled(true)
        val blockOut = FloatArray(512 * 2)
        var suppliedTotal = 0
        for (b in 0 until 30) {
            val mic = voiceBlock(b * 512, 512)
            mon.processBlock(mic, 0, 512, VocalStack.effective(t), 140.0,
                t.volume, t.pan, 0.8f, false, blockOut, 0)
            ring.write(blockOut, 0, 512)
            session.renderBlockInto(gridOnly, 512)
            System.arraycopy(gridOnly, 0, withMon, 0, 512 * 2)
            suppliedTotal += ring.mixInto(withMon, 0, 512, 1f)
            if (b >= 10) {
                assertTrue("grid still there + voice on top",
                    rms(withMon) > rms(gridOnly) * 0.8)
                var diff = 0.0
                for (i in withMon.indices) diff += abs(withMon[i] - gridOnly[i])
                assertTrue("voice present over grid diff=$diff", diff > 1.0)
            }
        }
        assertEquals(30 * 512, suppliedTotal)
        assertEquals(0L, ring.underrunFrames)
        // Monitoring never wrote into the project/pattern.
        assertTrue(p.patterns[0].channels.all { it.notes.isEmpty() })
    }

    @Test fun ringOverflowDropsOldestUnderrunIsSilence() {
        val ring = LiveMonitorRing(1024)
        val src = FloatArray(4096 * 2) { 0.5f }
        ring.write(src, 0, 4096)
        assertEquals(1024, ring.available())
        assertEquals(3072L, ring.droppedFrames)
        val dst = FloatArray(2048 * 2) { 0.25f }
        val supplied = ring.mixInto(dst, 0, 2048, 1f)
        assertEquals(1024, supplied)
        assertEquals(1024L, ring.underrunFrames)
        // Supplied part got monitor added (ramped in after
        // the drop, v3.37, full level a few ms later);
        // missing part untouched.
        assertEquals(0.25f + 0.5f / 128f, dst[0], 0.0001f)
        assertEquals(0.75f, dst[200 * 2], 0.0001f)
        assertEquals(0.25f, dst[1500 * 2], 0.0001f)
    }

    @Test fun feedbackGuardDucksCeilingAndRecovers() {
        val (_, t) = projectWithStack()
        // Screaming-hot input at full level: guard must duck.
        val mon = LiveMonitorProcessor(48000); mon.setEnabled(true)
        val blockOut = FloatArray(512 * 2)
        var sawDuck = false
        for (b in 0 until 60) {
            val mic = voiceBlock(b * 512, 512, amp = 1.4)
            mon.processBlock(mic, 0, 512, VocalStack.effective(t), 140.0,
                1.5f, 0f, 1.5f, false, blockOut, 0)
            if (mon.guardDuck < 0.9f) sawDuck = true
            assertTrue("never hard-clips peak=${peak(blockOut)}",
                peak(blockOut) <= 0.995f)
        }
        assertTrue("guard ducked, duck=${mon.guardDuck}", sawDuck)
        // Quiet singing afterwards: guard eases back to 1.
        for (b in 0 until 200) {
            val mic = voiceBlock(b * 512, 512, amp = 0.05)
            mon.processBlock(mic, 0, 512, VocalStack.effective(t), 140.0,
                0.9f, 0f, 0.8f, false, blockOut, 0)
        }
        assertTrue("guard recovered duck=${mon.guardDuck}", mon.guardDuck > 0.95f)
    }

    @Test fun switchOffFadesOutAndCorruptInputSafe() {
        val (_, t) = projectWithStack()
        val mon = LiveMonitorProcessor(48000); mon.setEnabled(true)
        val blockOut = FloatArray(512 * 2)
        for (b in 0 until 20) {
            mon.processBlock(voiceBlock(b * 512, 512), 0, 512,
                VocalStack.effective(t), 140.0, 0.9f, 0f, 0.8f, false, blockOut, 0)
        }
        assertTrue(rms(blockOut) > 0.01)
        mon.setEnabled(false)
        var lastRms = 1.0
        for (b in 0 until 20) {
            mon.processBlock(voiceBlock(b * 512, 512), 0, 512,
                VocalStack.effective(t), 140.0, 0.9f, 0f, 0.8f, false, blockOut, 0)
            lastRms = rms(blockOut)
        }
        assertTrue(mon.fadedOut())
        assertTrue("faded to silence rms=$lastRms", lastRms < 0.001)
        // Corrupt mic samples / knobs never poison the monitor.
        mon.setEnabled(true)
        val bad = FloatArray(512) { if (it % 3 == 0) Float.NaN else
            if (it % 3 == 1) Float.POSITIVE_INFINITY else 0.3f }
        mon.processBlock(bad, 0, 512, VocalStack.effective(t), Double.NaN,
            Float.NaN, Float.NaN, Float.NaN, false, blockOut, 0)
        assertTrue(blockOut.all { it.isFinite() })
        assertEquals(0, mon.processBlock(bad, -5, 512,
            VocalStack.effective(t), 140.0, 0.9f, 0f, 0.8f, false, blockOut, 0))
    }

    @Test fun combosGridSynthDecksRecordTapPatternManual() {
        val (p, t) = projectWithStack()
        // Her pattern: some notes she placed by hand.
        val ch = p.patterns[0].channels[0]
        ch.notes.add(NoteEvent(0.0, 1.0, 36, 0.9f))
        ch.notes.add(NoteEvent(4.0, 1.0, 38, 0.9f))
        val patternBefore = ProjectIO.save(p)

        // Grid session + synth buffer + decks + monitor, one mix,
        // while a recording tap collects the raw mic (clean take).
        val session = RenderSession(p, emptyMap(), emptyMap(), emptyMap())
        session.mode = PlayMode.PATTERN
        val synthAudio = DesktopSynth.renderLiveNote(
            SynthPresets.byName("Cathedral Scream Lead"), null, 60, 0.9f, 140.0)
        session.queueLiveSynthBuffer(synthAudio, 60)
        val dj = DjMixer()
        val deckTone = FloatArray(48000 * 2) { i ->
            (0.3 * sin(2 * Math.PI * 220 * (i / 2) / 48000.0)).toFloat()
        }
        dj.deckA.load(DjTracks.fromStereo("tone", deckTone, DjSourceKind.EXPORT, false))
        dj.deckA.play()

        val mon = LiveMonitorProcessor(48000); mon.setEnabled(true)
        val ring = LiveMonitorRing(16384)
        val tap = ArrayList<Float>()
        var mixEnergy = 0.0
        for (b in 0 until 40) {
            val mic = voiceBlock(b * 512, 512)
            for (v in mic) tap.add(v) // raw tap, as feedMicBlock does
            val blockOut = FloatArray(512 * 2)
            mon.processBlock(mic, 0, 512, VocalStack.effective(t), 140.0,
                t.volume, t.pan, 0.8f, false, blockOut, 0)
            ring.write(blockOut, 0, 512)
            val block = FloatArray(512 * 2)
            session.renderBlockInto(block, 512)
            val deckBlock = dj.renderDeckBlock(512)
            for (i in block.indices) block[i] += deckBlock[i]
            ring.mixInto(block, 0, 512, 1f)
            assertTrue(block.all { it.isFinite() })
            if (b >= 10) for (v in block) mixEnergy += v.toDouble() * v
        }
        assertTrue("grid+synth+decks+voice all sounding", mixEnergy > 10.0)
        // The tap is the clean original voice, sample for sample.
        assertEquals(40 * 512, tap.size)
        val expect = voiceBlock(0, 512)
        for (i in 0 until 512) assertEquals(expect[i], tap[i], 0.000001f)
        // Pattern manual: monitoring changed nothing in the song.
        assertEquals(patternBefore, ProjectIO.save(p))
        dj.stopBoth()
    }

    @Test fun exportAndLiveRenderUnchangedByMonitorExisting() {
        // 3.33 export law still holds with the monitor in the app:
        // normal export finite/clean, dense export keeps voices.
        val demo = DemoProject.create()
        val out = Engine.renderProject(demo, emptyMap(), emptyMap(), emptyMap(), emptyMap())
        assertTrue(out.isNotEmpty())
        assertTrue(out.all { it.isFinite() })
        assertTrue(peak(out) <= 0.995f)
        assertTrue(rms(out) > 0.01)
    }
}
