package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.sin

/**
 * Dense/complex playback choppy-family check (Dec 20 2026):
 * a generated-style dense song must not chop. Deterministic
 * parts only (no wall-clock budget asserts, which would flake
 * on a weak machine): voice/playback caps hold, no silent
 * dropout blocks, no hard clips or non-finite samples, UI
 * queue/stop/live-note races never crash the render thread,
 * and prewarm changes nothing about the sound.
 */
class DensePlayback331Test {

    private fun denseProject(rows: Int = 24): Project {
        val p = Project(name = "Dense", bpm = 180.0)
        val pat = Pattern("Dense", 64, mutableListOf())
        val ids = InstrumentId.values()
        for (r in 0 until rows) {
            val ch = Channel.defaultFor(ids[r % ids.size])
            ch.delaySend = 0.3f; ch.reverbSend = 0.3f; ch.chorusSend = 0.2f
            for (s in 0 until 64) {
                ch.notes.add(
                    NoteEvent(
                        s.toDouble(), 4.0,
                        ch.instrument.defaultMidi + (s / 4) % 5, 0.85f
                    )
                )
            }
            pat.channels.add(ch)
        }
        p.patterns.clear(); p.patterns.add(pat)
        p.blocks.clear()
        for (b in 0 until 32) p.blocks.add(Block(0, b * 4))
        VocalGridRows.ensure(p)
        return p
    }

    private fun tone(seconds: Int, hz: Double, stereo: Boolean): FloatArray {
        val n = 48000 * seconds * if (stereo) 2 else 1
        return FloatArray(n) { i ->
            (sin(2 * Math.PI * hz * i / (48000.0 * if (stereo) 2 else 1)) * 0.35).toFloat()
        }
    }

    @Test fun densePlaybackCapsNoDropoutsNoClips() {
        val p = denseProject()
        val vocals = mapOf("v.wav" to tone(4, 220.0, false))
        val clips = mapOf("c.wav" to tone(4, 330.0, true))
        for (i in 0 until 12) {
            val vc = VocalClip("v.wav", 0, VocalPreset.CLASSIC_HELLEKTRO)
            vc.durationSteps = 64.0
            p.vocalClips.add(vc)
            VocalGridRows.moveBlock(p, vc, i % 3, (i % 4) * 16.0)
        }
        for (i in 0 until 8) {
            p.audioClips.add(
                AudioClip(
                    fileName = "c.wav", displayName = "clip$i",
                    startStepOffset = (i % 4) * 16.0, loopCount = 4,
                    volume = 0.7f, delaySend = 0.3f, reverbSend = 0.3f,
                    chorusSend = 0.2f, durationSec = 4.0
                )
            )
        }
        val session = RenderSession(p, vocals, clips, emptyMap())
        session.mode = PlayMode.SONG
        session.loopSong = true
        session.livePlayback = true
        val synthBuf = DesktopSynth.renderLiveNote(
            SynthPresets.byName("Cathedral Scream Lead"), null, 60, 0.9f, 180.0, 2.0
        )
        repeat(40) { session.queueSynthBuffer(synthBuf, true) }
        assertTrue(
            "synth playbacks capped: ${session.synthPlaybackCount()}",
            session.synthPlaybackCount() <= 16
        )
        repeat(120) {
            session.liveNoteOn(
                InstrumentId.values()[it % 40], 36 + it % 48, 0.9f, -1
            )
        }
        assertTrue("voices capped: ${session.voiceCount()}", session.voiceCount() <= 48)

        var peak = 0f
        var silent = 0
        var maxVoices = 0
        repeat(600) {
            val out = session.renderBlock(1024)
            var rms = 0.0
            for (v in out) {
                assertTrue("finite sample", v.isFinite())
                assertTrue("no hard clip: $v", abs(v) < 0.999f)
                peak = maxOf(peak, abs(v))
                rms += v.toDouble() * v
            }
            if (kotlin.math.sqrt(rms / out.size) < 1e-5) silent++
            maxVoices = maxOf(maxVoices, session.voiceCount())
        }
        assertTrue("dense mix audible: $peak", peak > 0.05f)
        assertEquals("no dropout blocks", 0, silent)
        assertTrue("voices bounded: $maxVoices", maxVoices <= 48)
        assertTrue(
            "synth playbacks still capped",
            session.synthPlaybackCount() <= 16
        )
    }

    @Test fun uiQueueStopLiveNoteRaceNeverCrashesRender() {
        val p = denseProject(8)
        val session = RenderSession(p, emptyMap(), emptyMap(), emptyMap())
        session.mode = PlayMode.SONG
        session.loopSong = true
        session.livePlayback = true
        val synthBuf = DesktopSynth.renderLiveNote(
            SynthPresets.byName("Funeral Bell"), null, 60, 0.9f, 180.0, 0.25
        )
        val error = AtomicReference<Throwable?>(null)
        val stop = AtomicBoolean(false)
        val audio = Thread {
            try {
                while (!stop.get()) session.renderBlock(1024)
            } catch (t: Throwable) {
                error.set(t)
            }
        }
        audio.isDaemon = true
        audio.start()
        // Run a fixed number of UI ops however long the machine
        // takes (a wall-clock count flakes under load); the
        // deadline only guards against a true deadlock.
        val end = System.currentTimeMillis() + 60000
        var ops = 0
        while (ops < 60 && System.currentTimeMillis() < end) {
            session.queueSynthBuffer(synthBuf, false)
            val inst = InstrumentId.values()[ops % 40]
            session.liveNoteOn(inst, 48 + ops % 24, 0.8f, -1)
            session.liveNoteOff(inst, 48 + ops % 24)
            if (ops % 17 == 0) session.stopSynthPlaybacks()
            if (ops % 23 == 0) session.queueVocalPreview(synthBuf, false)
            if (ops % 29 == 0) session.stopVocalPreviews()
            if (ops % 31 == 0) session.stopVocalPlaybacks()
            // Editing the song while it plays must not chop either.
            if (ops % 37 == 0) {
                val ch = p.patterns[0].channels[ops % 12]
                ch.notes.add(NoteEvent(0.0, 1.0, 60, 0.5f))
                if (ch.notes.size > 80) ch.notes.removeAt(ch.notes.size - 1)
            }
            ops++
            if (ops % 50 == 0) Thread.sleep(1)
        }
        stop.set(true)
        audio.join(10000)
        assertFalse("render thread deadlocked", audio.isAlive)
        assertNull("render crashed under UI race: ${error.get()}", error.get())
        assertTrue("race actually ran: $ops ops", ops >= 60)
    }

    @Test fun prewarmDoesNotChangeTheSound() {
        fun render(prewarm: Boolean): FloatArray {
            val p = denseProject(8)
            val vocals = mapOf("v.wav" to tone(2, 220.0, false))
            val clips = mapOf("c.wav" to tone(2, 330.0, true))
            val vc = VocalClip("v.wav", 0, VocalPreset.CLASSIC_HELLEKTRO)
            vc.durationSteps = 32.0
            p.vocalClips.add(vc)
            VocalGridRows.moveBlock(p, vc, 0, 0.0)
            p.audioClips.add(
                AudioClip(
                    fileName = "c.wav", displayName = "clip",
                    loopCount = 2, volume = 0.7f,
                    delaySend = 0.3f, reverbSend = 0.3f,
                    chorusSend = 0.2f, durationSec = 2.0
                )
            )
            val session = RenderSession(p, vocals, clips, emptyMap())
            session.mode = PlayMode.SONG
            if (prewarm) session.prewarm()
            // Voice noise is seeded per voice from a global
            // counter; reset it so both renders are comparable
            // (offline renders do the same).
            Voice.resetSeeds()
            val out = FloatArray(1024 * 2 * 120)
            for (b in 0 until 120) {
                session.renderBlock(1024).copyInto(out, b * 2048)
            }
            return out
        }
        val cold = render(false)
        val warm = render(true)
        assertEquals(cold.size, warm.size)
        for (i in cold.indices) {
            assertEquals("sample $i", cold[i].toDouble(), warm[i].toDouble(), 1e-6)
        }
    }
}
