package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.MixCapture
import com.bunny.darktonedawlite.engine.Pattern
import com.bunny.darktonedawlite.engine.PlayMode
import com.bunny.darktonedawlite.engine.Project
import com.bunny.darktonedawlite.engine.RenderSession
import com.bunny.darktonedawlite.engine.SAMPLE_RATE
import com.bunny.darktonedawlite.engine.TrackMix
import com.bunny.darktonedawlite.engine.VocalChain
import com.bunny.darktonedawlite.engine.VocalClip
import com.bunny.darktonedawlite.engine.VocalNaming
import com.bunny.darktonedawlite.engine.VocalPreset
import com.bunny.darktonedawlite.engine.rmsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

/**
 * Under-grid Play Vocal Track 1/2/3 (one track over the cycling
 * grid), Record Whole Mix capture, and name-and-save suggestions.
 * 120 BPM: a 32-step grid = 4 s.
 */
class TrackPlayMixTest {

    private fun sine(seconds: Double): FloatArray {
        val n = (seconds * SAMPLE_RATE).toInt()
        return FloatArray(n) {
            (sin(2.0 * Math.PI * 220.0 * it / SAMPLE_RATE) * 0.5).toFloat()
        }
    }

    /** Silent 32-step grid; track 1 take 2 s, track 2 take 6 s. */
    private fun twoTrackProject(): Pair<Project, Map<String, FloatArray>> {
        val pattern = Pattern("Grid", 32)
        for (channel in pattern.channels) channel.notes.clear()
        val project = Project(bpm = 120.0, patterns = mutableListOf(pattern))
        val first = TrackMix.ensureTracks(project).first()
        first.preset = VocalPreset.CLEAN
        first.params = VocalChain.paramsFor(VocalPreset.CLEAN).apply { space = 0f }
        val second = TrackMix.addTrack(project)
        second.preset = VocalPreset.CLEAN
        second.params = VocalChain.paramsFor(VocalPreset.CLEAN).apply { space = 0f }
        project.vocalClips.add(
            VocalClip(
                "one.wav", 0, VocalPreset.CLEAN,
                params = VocalChain.paramsFor(VocalPreset.CLEAN).apply { space = 0f },
                trackId = first.id
            )
        )
        project.vocalClips.add(
            VocalClip(
                "two.wav", 0, VocalPreset.CLEAN,
                params = VocalChain.paramsFor(VocalPreset.CLEAN).apply { space = 0f },
                trackId = second.id
            )
        )
        return project to mapOf("one.wav" to sine(2.0), "two.wav" to sine(6.0))
    }

    private fun render(
        project: Project, vocals: Map<String, FloatArray>,
        trackId: Int?, seconds: Double
    ): Pair<RenderSession, FloatArray> {
        val session = RenderSession(project, vocals)
        session.mode = PlayMode.PATTERN
        session.patternIndex = 0
        session.patternVocals = true
        session.patternVocalTrackId = trackId
        session.seekStep(0.0)
        val total = (seconds * SAMPLE_RATE).toInt()
        val out = FloatArray(total * 2)
        var done = 0
        while (done < total) {
            val n = minOf(4096, total - done)
            session.renderBlock(n).copyInto(out, done * 2)
            done += n
        }
        return session to out
    }

    private fun windowRms(audio: FloatArray, fromSec: Double, toSec: Double): Double {
        val from = (fromSec * SAMPLE_RATE).toInt() * 2
        val to = minOf(audio.size, (toSec * SAMPLE_RATE).toInt() * 2)
        return rmsOf(audio.copyOfRange(from, to))
    }

    @Test
    fun playOneTrackUnderGridSoundsOnlyThatTrack() {
        val (project, vocals) = twoTrackProject()
        val track1 = project.vocalTracks[0].id
        val track2 = project.vocalTracks[1].id

        // Track 1 alone: 2 s take inside one 4 s grid, then quiet.
        val (session1, audio1) = render(project, vocals, track1, 4.0)
        assertEquals(32, session1.patternVocalLoopSteps())
        assertTrue(windowRms(audio1, 0.2, 1.8) > 0.05)
        assertTrue(
            "track 2 must not sound: ${windowRms(audio1, 2.5, 3.8)}",
            windowRms(audio1, 2.5, 3.8) < 0.01
        )

        // Track 2 alone: 6 s take, grid cycles under it, loop = 2 grids.
        val (session2, audio2) = render(project, vocals, track2, 8.0)
        assertEquals(64, session2.patternVocalLoopSteps())
        assertTrue(windowRms(audio2, 4.5, 5.8) > 0.05)
        assertTrue(windowRms(audio2, 6.5, 7.8) < 0.01)

        // All tracks together still works (the main Play Vocals).
        val (sessionAll, audioAll) = render(project, vocals, null, 8.0)
        assertEquals(64, sessionAll.patternVocalLoopSteps())
        assertTrue(windowRms(audioAll, 0.2, 1.8) > 0.05)
        assertTrue(windowRms(audioAll, 4.5, 5.8) > 0.05)
    }

    @Test
    fun mixCaptureKeepsExactlyWhatWasHeard() {
        val capture = MixCapture(sampleRate = 1000, maxFrames = 10)
        // Not capturing yet: blocks are ignored.
        assertFalse(capture.addBlock(shortArrayOf(100, -100)))
        capture.start()
        assertTrue(capture.addBlock(shortArrayOf(16384, -16384, 8192, 0)))
        assertEquals(2, capture.frames)
        val stereo = capture.stopToStereoFloat()
        assertEquals(4, stereo.size)
        assertEquals(0.5f, stereo[0], 0.001f)
        assertEquals(-0.5f, stereo[1], 0.001f)
        assertEquals(0.25f, stereo[2], 0.001f)
        assertEquals(0f, stereo[3], 0.001f)
        assertFalse(capture.capturing)
    }

    @Test
    fun mixCaptureStopsItselfAtTheCap() {
        val capture = MixCapture(sampleRate = 1000, maxFrames = 3)
        capture.start()
        // 5 frames offered, only 3 fit: capped, capturing stops.
        assertFalse(capture.addBlock(ShortArray(10) { 1000 }))
        assertTrue(capture.isFull)
        assertEquals(3, capture.frames)
        assertEquals(6, capture.stopToStereoFloat().size)
        // 5-minute default cap protects low-end phones.
        assertEquals(SAMPLE_RATE * 300, MixCapture().maxFrames)
    }

    @Test
    fun suggestedNamesArePlain() {
        assertEquals("Vocal 1 take 2", VocalNaming.suggestedTakeName("Vocal 1", 2))
        assertEquals("Vocal take 1", VocalNaming.suggestedTakeName("  ", 0))
        assertEquals("My Song mix", VocalNaming.suggestedMixName("My Song"))
        assertEquals(
            "Untitled Song mix", VocalNaming.suggestedMixName("")
        )
    }
}
