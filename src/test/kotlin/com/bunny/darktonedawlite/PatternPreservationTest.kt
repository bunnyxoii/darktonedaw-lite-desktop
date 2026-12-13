package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.AtomicSave
import com.bunny.darktonedawlite.engine.Block
import com.bunny.darktonedawlite.engine.GridLength
import com.bunny.darktonedawlite.engine.InstrumentId
import com.bunny.darktonedawlite.engine.MusicFingerprint
import com.bunny.darktonedawlite.engine.NoteEvent
import com.bunny.darktonedawlite.engine.Pattern
import com.bunny.darktonedawlite.engine.PatternGuard
import com.bunny.darktonedawlite.engine.PlayMode
import com.bunny.darktonedawlite.engine.Project
import com.bunny.darktonedawlite.engine.ProjectIO
import com.bunny.darktonedawlite.engine.RenderSession
import com.bunny.darktonedawlite.engine.SAMPLE_RATE
import com.bunny.darktonedawlite.engine.TrackMix
import com.bunny.darktonedawlite.engine.VocalChain
import com.bunny.darktonedawlite.engine.VocalClip
import com.bunny.darktonedawlite.engine.VocalPreset
import com.bunny.darktonedawlite.engine.VocalRecordMode
import com.bunny.darktonedawlite.engine.VocalRecordModes
import com.bunny.darktonedawlite.engine.rmsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.sin

/**
 * Bunny's law (Dec 12): the grid pattern ONLY changes by hand.
 * Recording vocals (alone or over music), naming/saving the take,
 * playing/stopping vocals, switching tabs, rotating, dialogs and
 * restarting must leave the pattern and song exactly as they were
 * — the only difference is the vocal take that was added.
 *
 * Root cause these tests pin down: vocal play/record flows used
 * to flip the SAVED music/vocal mute+solo flags (and Pattern/Song
 * mode) and autosave them, so back on the grid the music was
 * muted/soloed or the playlist played instead of the pattern.
 * Playback now uses session-only overrides; these tests prove the
 * saved state and the music fingerprint never move.
 */
class PatternPreservationTest {

    private fun sine(seconds: Double): FloatArray {
        val n = (seconds * SAMPLE_RATE).toInt()
        return FloatArray(n) {
            (sin(2.0 * Math.PI * 220.0 * it / SAMPLE_RATE) * 0.5).toFloat()
        }
    }

    /**
     * A song Bunny might have made by hand: two patterns (32-step
     * grid + old 16-step), notes with block adjustments, a playlist
     * arrangement, two vocal tracks, one take, and her own
     * mute/solo choices set the way she left them.
     */
    private fun handmadeSong(): Project {
        val grid = Pattern("My Grid", 32)
        grid.channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.95f))
        grid.channels[0].notes.add(NoteEvent(16.0, 1.0, 36, 0.9f))
        grid.channels[5].notes.add(
            NoteEvent(4.0, 2.0, 38, 0.85f).apply {
                blockPitch = 3.0; blockTone = 0.4f
            }
        )
        grid.channels[5].volume = 0.77f
        grid.channels[6].notes.add(NoteEvent(31.0, 1.0, 62, 0.8f))
        val old = Pattern("Old Loop", 16)
        old.channels[2].notes.add(NoteEvent(2.0, 1.0, 42, 0.7f))
        val project = Project(
            name = "Bunny Song", bpm = 132.0,
            patterns = mutableListOf(grid, old),
            blocks = mutableListOf(Block(0, 0), Block(0, 2), Block(1, 4))
        )
        val first = TrackMix.ensureTracks(project).first()
        first.preset = VocalPreset.CLEAN
        first.params = VocalChain.paramsFor(VocalPreset.CLEAN).apply { space = 0f }
        val second = TrackMix.addTrack(project)
        second.preset = VocalPreset.CLEAN
        second.params = VocalChain.paramsFor(VocalPreset.CLEAN).apply { space = 0f }
        project.vocalClips.add(
            VocalClip(
                "take1.wav", 0, VocalPreset.CLEAN,
                params = VocalChain.paramsFor(VocalPreset.CLEAN).apply { space = 0f },
                trackId = first.id
            )
        )
        // Her own choices, exactly as she left them.
        project.musicMute = false
        project.vocalMute = true
        project.musicSolo = false
        project.vocalSolo = false
        second.mute = true
        return project
    }

    private fun assertHerChoicesKept(project: Project) {
        assertFalse("music mute changed", project.musicMute)
        assertTrue("vocal mute changed", project.vocalMute)
        assertFalse("music solo changed", project.musicSolo)
        assertFalse("vocal solo changed", project.vocalSolo)
        assertTrue("track 2 mute changed", project.vocalTracks[1].mute)
        assertFalse("track 1 solo changed", project.vocalTracks[0].solo)
        assertFalse("track 2 solo changed", project.vocalTracks[1].solo)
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
    fun recordVocalsAloneFlowKeepsPatternAndSongExact() {
        val project = handmadeSong()
        val before = MusicFingerprint.of(project)
        // The alone plan: stop music first, silent by default.
        val plan = VocalRecordModes.plan(VocalRecordMode.ALONE)
        assertTrue(plan.stopMusicFirst)
        assertFalse(plan.playMusic)
        // Take lands on the chosen track (what stopRecording does).
        val track = project.vocalTracks[0]
        project.vocalClips.add(
            VocalClip(
                "vocal-new.wav", 0, track.preset, 0.9f,
                track.params.copy(), trackId = track.id
            )
        )
        // Name-and-save renames the take; the music must not move.
        project.vocalClips.last().fileName = "My Chorus.wav"
        assertEquals(before, MusicFingerprint.of(project))
        assertHerChoicesKept(project)
        assertEquals(2, project.vocalClips.size)
    }

    @Test
    fun recordOverMusicPlaybackKeepsPatternSongAndSavedMutes() {
        val project = handmadeSong()
        val before = MusicFingerprint.of(project)
        val vocals = mapOf("take1.wav" to sine(2.0))
        // Record Over Music / Play Both: session overrides only.
        val session = RenderSession(project, vocals)
        session.mode = PlayMode.SONG
        session.musicOverride = true
        session.vocalsOverride = true
        session.seekStep(0.0)
        val audio = render(session, 2.0)
        assertTrue("music+vocals should sound", rmsOf(audio) > 0.01)
        assertEquals(before, MusicFingerprint.of(project))
        assertHerChoicesKept(project)
        // Take added after the take; still identical music.
        project.vocalClips.add(
            VocalClip("over.wav", 1, VocalPreset.CLEAN, trackId = 1)
        )
        assertEquals(before, MusicFingerprint.of(project))
        assertHerChoicesKept(project)
    }

    @Test
    fun justVocalsAndTrackAuditionNeverTouchSavedState() {
        val project = handmadeSong()
        val before = MusicFingerprint.of(project)
        val vocals = mapOf("take1.wav" to sine(2.0))
        // Just Vocals.
        val justVocals = RenderSession(project, vocals)
        justVocals.mode = PlayMode.SONG
        justVocals.musicOverride = false
        justVocals.vocalsOverride = true
        justVocals.seekStep(0.0)
        assertTrue(rmsOf(render(justVocals, 1.5)) > 0.01)
        // Audition track 1 alone (its Play button).
        val audition = RenderSession(project, vocals)
        audition.mode = PlayMode.SONG
        audition.musicOverride = false
        audition.vocalsOverride = true
        audition.auditionTrackId = project.vocalTracks[0].id
        audition.seekStep(0.0)
        assertTrue(rmsOf(render(audition, 1.5)) > 0.01)
        // Play Vocals on the grid, one track and all tracks.
        for (trackId in listOf<Int?>(null, project.vocalTracks[0].id)) {
            val grid = RenderSession(project, vocals)
            grid.mode = PlayMode.PATTERN
            grid.patternIndex = 0
            grid.patternVocals = true
            grid.patternVocalTrackId = trackId
            grid.musicOverride = true
            grid.vocalsOverride = true
            grid.auditionTrackId = trackId
            grid.seekStep(0.0)
            render(grid, 2.0)
        }
        assertEquals(before, MusicFingerprint.of(project))
        assertHerChoicesKept(project)
    }

    @Test
    fun savedVocalMuteStillRespectedByNormalPlay() {
        // Overrides are session-only: a plain Play (no overrides)
        // respects the vocal mute she chose herself.
        val project = handmadeSong()
        val vocals = mapOf("take1.wav" to sine(2.0))
        val session = RenderSession(project, vocals)
        session.mode = PlayMode.SONG
        session.seekStep(0.0)
        val audio = render(session, 1.5)
        // Music (kick at step 0) sounds; the muted vocal does not
        // dominate. Compare against vocals forced on.
        val forced = RenderSession(project, vocals)
        forced.mode = PlayMode.SONG
        forced.vocalsOverride = true
        forced.seekStep(0.0)
        val forcedAudio = render(forced, 1.5)
        assertTrue(rmsOf(forcedAudio) > rmsOf(audio) + 0.02)
        assertHerChoicesKept(project)
    }

    @Test
    fun autosaveRoundTripRestoresExactPatternAndSong() {
        // Restart / rotation-restore path: save -> load -> save is
        // byte-identical, grid lengths and notes exact.
        val project = handmadeSong()
        val before = MusicFingerprint.of(project)
        val saved = ProjectIO.save(project)
        val loaded = ProjectIO.load(saved)
        assertEquals(before, MusicFingerprint.of(loaded))
        assertEquals(saved, ProjectIO.save(loaded))
        assertEquals(32, loaded.patterns[0].lengthSteps)
        assertEquals(16, loaded.patterns[1].lengthSteps)
        assertEquals(3, loaded.blocks.size)
        assertHerChoicesKept(loaded)
    }

    @Test
    fun gridLengthChoicesPreservedAndNotesPastEndKept() {
        assertEquals(16, GridLength.normalize(16))
        assertEquals(32, GridLength.normalize(32))
        assertEquals(64, GridLength.normalize(64))
        // Manual shortening keeps notes past the end in the song.
        val project = handmadeSong()
        project.patterns[0].lengthSteps = 16
        val loaded = ProjectIO.load(ProjectIO.save(project))
        assertEquals(16, loaded.patterns[0].lengthSteps)
        assertTrue(
            loaded.patterns[0].channels[6].notes.any { it.startStep == 31.0 }
        )
    }

    @Test
    fun patternGuardRestoresMusicButKeepsTheTake() {
        val project = handmadeSong()
        val snapshot = PatternGuard.snapshot(project)
        val before = MusicFingerprint.of(project)
        // Simulate the old bug class: something mutates the music
        // during a vocal flow, and a take is added.
        project.patterns[0].channels[0].notes.clear()
        project.patterns[0].lengthSteps = 16
        project.blocks.clear()
        project.bpm = 90.0
        project.vocalClips.add(
            VocalClip("kept.wav", 0, VocalPreset.CLEAN, trackId = 1)
        )
        assertNotEquals(before, MusicFingerprint.of(project))
        assertTrue(PatternGuard.restoreMusicIfChanged(project, snapshot))
        assertEquals(before, MusicFingerprint.of(project))
        assertEquals(
            "the recorded take stays",
            2, project.vocalClips.size
        )
        assertTrue(project.vocalClips.any { it.fileName == "kept.wav" })
        // No change -> no restore.
        assertFalse(PatternGuard.restoreMusicIfChanged(project, snapshot))
    }

    @Test
    fun navigationAndDialogHelpersDoNotMutateMusic() {
        // Tab switches, dialogs, track selection and ensureTracks
        // are pure reads of the music (the UI rebuilds views only).
        val project = handmadeSong()
        val before = MusicFingerprint.of(project)
        TrackMix.ensureTracks(project)
        TrackMix.takesOn(project, project.vocalTracks[0].id)
        TrackMix.audible(project)
        MusicFingerprint.of(project)
        PatternGuard.snapshot(project)
        assertEquals(before, MusicFingerprint.of(project))
        assertHerChoicesKept(project)
    }

    @Test
    fun atomicAutosaveSurvivesCorruptionWithBackup() {
        val dir = createTempDir("darktone-autosave")
        try {
            val file = File(dir, "autosave.json")
            val project = handmadeSong()
            val first = ProjectIO.save(project)
            AtomicSave.write(file, first)
            assertEquals(first, file.readText())
            // Second save: previous good copy becomes the backup.
            project.patterns[0].channels[0].notes.add(
                NoteEvent(8.0, 1.0, 36, 0.9f)
            )
            val second = ProjectIO.save(project)
            AtomicSave.write(file, second)
            assertEquals(second, file.readText())
            assertEquals(first, AtomicSave.backupOf(file).readText())
            // Kill mid-write / corruption: backup still loads her song.
            file.writeText("{\"format\": \"darktonedaw-proj")
            val loaded = AtomicSave.readFirstGood(
                listOf(file, AtomicSave.backupOf(file))
            ) { text ->
                try {
                    ProjectIO.load(text)
                } catch (e: Exception) {
                    null
                }
            }
            assertTrue(loaded != null)
            assertEquals("Bunny Song", loaded!!.name)
            assertEquals(32, loaded.patterns[0].lengthSteps)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun fingerprintCatchesRealMusicChanges() {
        // The guard is only worth having if it sees real edits.
        val project = handmadeSong()
        val before = MusicFingerprint.of(project)
        project.patterns[0].channels[1].notes.add(NoteEvent(3.0, 1.0, 38))
        assertNotEquals(before, MusicFingerprint.of(project))
        val afterNote = MusicFingerprint.of(project)
        project.blocks.add(Block(1, 8))
        assertNotEquals(afterNote, MusicFingerprint.of(project))
        // A vocal take alone does NOT change the music fingerprint.
        val afterBlock = MusicFingerprint.of(project)
        project.vocalClips.add(
            VocalClip("x.wav", 0, VocalPreset.CLEAN, trackId = 1)
        )
        assertEquals(afterBlock, MusicFingerprint.of(project))
        // Instrument identity is part of the music.
        project.patterns[0].channels[0].instrument = InstrumentId.HK_KICK
        assertNotEquals(afterBlock, MusicFingerprint.of(project))
    }
}
