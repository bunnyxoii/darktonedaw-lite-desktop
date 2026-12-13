package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.MusicFingerprint
import com.bunny.darktonedawlite.engine.NoteEvent
import com.bunny.darktonedawlite.engine.Pattern
import com.bunny.darktonedawlite.engine.PlayMode
import com.bunny.darktonedawlite.engine.Project
import com.bunny.darktonedawlite.engine.RenderSession
import com.bunny.darktonedawlite.engine.SAMPLE_RATE
import com.bunny.darktonedawlite.engine.TrackMix
import com.bunny.darktonedawlite.engine.VocalChain
import com.bunny.darktonedawlite.engine.VocalClip
import com.bunny.darktonedawlite.engine.VocalPreset
import com.bunny.darktonedawlite.engine.VocalStop
import com.bunny.darktonedawlite.engine.rmsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

/**
 * The big obvious Stop Vocals button (v2.3.1): tapping it stops
 * all vocal playback immediately — preview loop, Play Both, Just
 * Vocals, a vocal track, Play Vocals on the grid, My Vocals
 * preview — while music playing with the vocals keeps playing,
 * and the pattern/song never changes.
 */
class StopVocalsTest {

    private fun sine(seconds: Double): FloatArray {
        val n = (seconds * SAMPLE_RATE).toInt()
        return FloatArray(n) {
            (sin(2.0 * Math.PI * 220.0 * it / SAMPLE_RATE) * 0.5).toFloat()
        }
    }

    /** Kick on every beat + a 4 s vocal take, 120 BPM, 32-step grid. */
    private fun projectWithVocals(): Pair<Project, Map<String, FloatArray>> {
        val pattern = Pattern("Grid", 32)
        pattern.channels[0].volume = 0.3f
        for (step in listOf(0, 4, 8, 12, 16, 20, 24, 28)) {
            pattern.channels[0].notes.add(
                NoteEvent(step.toDouble(), 1.0, 36, 0.6f)
            )
        }
        val project = Project(
            bpm = 120.0, patterns = mutableListOf(pattern),
            blocks = mutableListOf(
                com.bunny.darktonedawlite.engine.Block(0, 0),
                com.bunny.darktonedawlite.engine.Block(0, 2)
            )
        )
        val track = TrackMix.ensureTracks(project).first()
        track.preset = VocalPreset.CLEAN
        track.params = VocalChain.paramsFor(VocalPreset.CLEAN).apply { space = 0f }
        project.vocalClips.add(
            VocalClip(
                "take.wav", 0, VocalPreset.CLEAN,
                params = VocalChain.paramsFor(VocalPreset.CLEAN).apply { space = 0f },
                trackId = track.id
            )
        )
        return project to mapOf("take.wav" to sine(4.0))
    }

    private fun render(session: RenderSession, seconds: Double): FloatArray {
        val total = (seconds * SAMPLE_RATE).toInt()
        val out = FloatArray(total * 2)
        var done = 0
        while (done < total) {
            val n = minOf(4096, total - done)
            session.renderBlock(n).copyInto(out, done * 2)
            done += n
        }
        return out
    }

    @Test
    fun stopDecisionCoversEveryPlaybackKind() {
        // Nothing playing.
        assertEquals(
            VocalStop.Action.NOTHING,
            VocalStop.decide(false, false, true, true, false)
        )
        // Preview loop only (Play Vocal With Effect / My Vocals).
        assertEquals(
            VocalStop.Action.STOP_PREVIEW,
            VocalStop.decide(true, false, true, true, false)
        )
        // Play Both / Play Vocals on grid: vocals stop, music stays.
        assertEquals(
            VocalStop.Action.SUPPRESS_VOCALS_KEEP_MUSIC,
            VocalStop.decide(false, true, true, true, false)
        )
        assertEquals(
            VocalStop.Action.SUPPRESS_VOCALS_KEEP_MUSIC,
            VocalStop.decide(true, true, true, true, false)
        )
        // Just Vocals / one track audition: stopping stops playback.
        assertEquals(
            VocalStop.Action.STOP_TRANSPORT,
            VocalStop.decide(false, true, false, true, false)
        )
        // Just Music + preview loop: stop the preview, music stays.
        assertEquals(
            VocalStop.Action.STOP_PREVIEW,
            VocalStop.decide(true, true, true, false, false)
        )
        // Whole Mix bounce: finish it, never ruin it silently.
        assertEquals(
            VocalStop.Action.FINISH_BOUNCE,
            VocalStop.decide(false, true, true, true, true)
        )
    }

    @Test
    fun stopVocalsSilencesVocalsAndMusicKeepsPlaying() {
        val (project, vocals) = projectWithVocals()
        val before = MusicFingerprint.of(project)
        val session = RenderSession(project, vocals)
        session.mode = PlayMode.SONG
        session.musicOverride = true
        session.vocalsOverride = true
        session.seekStep(0.0)
        val withVocals = render(session, 1.0)
        assertTrue(rmsOf(withVocals) > 0.05)
        // ■ Stop Vocals: suppress + clear sounding takes, exactly
        // what AudioPlayer.stopVocalsKeepMusic does.
        session.vocalsOverride = false
        session.auditionTrackId = null
        session.patternVocals = false
        session.patternVocalTrackId = null
        session.stopVocalPlaybacks()
        val musicOnly = render(session, 1.0)
        // Kicks keep playing (music untouched)...
        assertTrue("music should keep playing", rmsOf(musicOnly) > 0.005)
        // ...and it is clearly quieter than music + loud vocal.
        assertTrue(
            "vocals must be gone: musicOnly=${rmsOf(musicOnly)} " +
                "withVocals=${rmsOf(withVocals)}",
            rmsOf(musicOnly) < rmsOf(withVocals) * 0.85
        )
        assertEquals(before, MusicFingerprint.of(project))
    }

    @Test
    fun stopVocalsOnGridKeepsGridMusicCycling() {
        val (project, vocals) = projectWithVocals()
        val before = MusicFingerprint.of(project)
        val session = RenderSession(project, vocals)
        session.mode = PlayMode.PATTERN
        session.patternIndex = 0
        session.patternVocals = true
        session.musicOverride = true
        session.vocalsOverride = true
        session.seekStep(0.0)
        val withVocals = render(session, 1.0)
        session.vocalsOverride = false
        session.patternVocals = false
        session.stopVocalPlaybacks()
        val gridOnly = render(session, 2.0)
        assertTrue(rmsOf(gridOnly) > 0.005)
        assertTrue(
            "vocals must be gone: gridOnly=${rmsOf(gridOnly)} " +
                "withVocals=${rmsOf(withVocals)}",
            rmsOf(gridOnly) < rmsOf(withVocals) * 0.85
        )
        assertEquals(before, MusicFingerprint.of(project))
    }

    @Test
    fun vocalsCanPlayAgainAfterStopVocals() {
        val (project, vocals) = projectWithVocals()
        val session = RenderSession(project, vocals)
        session.mode = PlayMode.SONG
        session.musicOverride = true
        session.vocalsOverride = true
        session.seekStep(0.0)
        render(session, 0.5)
        session.vocalsOverride = false
        session.stopVocalPlaybacks()
        render(session, 0.5)
        // Play Both again from the start: vocals are back.
        session.vocalsOverride = true
        session.seekStep(0.0)
        val again = render(session, 1.0)
        assertTrue(rmsOf(again) > 0.05)
    }
}
