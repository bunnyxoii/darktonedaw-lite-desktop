package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Music track vs vocal tracks (v2.2): separate mute/solo each way,
 * multiple named vocal tracks overlaying with own volume/pan/effects,
 * comp/choose takes, and making music over a playing vocal (and the
 * other way round) without either side disturbing the other.
 */
class TrackMixTest {

    private fun voice(seconds: Double = 1.0, hz: Double = 220.0): FloatArray =
        FloatArray((seconds * SAMPLE_RATE).toInt()) { i ->
            (sin(2.0 * PI * hz * i / SAMPLE_RATE) * 0.5).toFloat()
        }

    private fun cleanParams(): VocalParams =
        VocalParams(cluster = 0f, grit = 0f, metal = 0f, space = 0f,
            monster = 0f, words = 1f)

    /** One bar: kick at step 0 (music) + vocal take at bar 0. */
    private fun song(): Project {
        val pattern = Pattern("P1", 16)
        pattern.channels[0].notes.add(NoteEvent(0.0, 1.0, 36, 0.95f))
        val project = Project(
            bpm = 120.0,
            patterns = mutableListOf(pattern),
            blocks = mutableListOf(Block(0, 0))
        )
        TrackMix.ensureTracks(project)
        project.vocalTracks[0].preset = VocalPreset.CLEAN
        project.vocalTracks[0].params = cleanParams()
        project.vocalClips.add(
            VocalClip("vox.wav", 0, VocalPreset.CLEAN, 0.9f, cleanParams(), trackId = 1)
        )
        return project
    }

    private fun render(project: Project): FloatArray =
        Engine.renderProject(project, mapOf("vox.wav" to voice(), "vox2.wav" to voice(hz = 330.0)))

    private fun rms(audio: FloatArray, channel: Int = -1): Double {
        var sum = 0.0; var n = 0
        for (i in audio.indices) {
            if (channel >= 0 && i % 2 != channel) continue
            sum += audio[i].toDouble() * audio[i]; n++
        }
        return sqrt(sum / maxOf(1, n))
    }

    @Test
    fun masterMuteSoloLogicExact() {
        val p = song()
        assertEquals(TrackMix.Audible(true, true), TrackMix.audible(p))
        p.musicMute = true
        assertEquals(TrackMix.Audible(false, true), TrackMix.audible(p))
        p.musicMute = false; p.vocalMute = true
        assertEquals(TrackMix.Audible(true, false), TrackMix.audible(p))
        p.vocalMute = false; p.musicSolo = true
        assertEquals(TrackMix.Audible(true, false), TrackMix.audible(p))
        p.musicSolo = false; p.vocalSolo = true
        assertEquals(TrackMix.Audible(false, true), TrackMix.audible(p))
        // Both soloed: both play. Mute wins over solo.
        p.musicSolo = true
        assertEquals(TrackMix.Audible(true, true), TrackMix.audible(p))
        p.musicMute = true
        assertEquals(TrackMix.Audible(false, true), TrackMix.audible(p))
    }

    @Test
    fun playJustMusicJustVocalsOrBoth() {
        val both = rms(render(song()))
        val musicOnlyProject = song().apply { vocalMute = true }
        val musicOnly = rms(render(musicOnlyProject))
        val vocalsOnlyProject = song().apply { musicMute = true }
        val vocalsOnly = rms(render(vocalsOnlyProject))
        val neitherProject = song().apply { musicMute = true; vocalMute = true }
        val neither = rms(render(neitherProject))
        assertTrue("music alone must sound", musicOnly > 0.001)
        assertTrue("vocals alone must sound", vocalsOnly > 0.001)
        assertTrue("both together must sound", both > 0.001)
        assertTrue("both muted must be silent, rms=$neither", neither < 0.0001)
        // Solo does the same job from the other side.
        val soloMusic = rms(render(song().apply { musicSolo = true }))
        val soloVocal = rms(render(song().apply { vocalSolo = true }))
        assertTrue(abs(soloMusic - musicOnly) < 0.002)
        assertTrue(abs(soloVocal - vocalsOnly) < 0.002)
    }

    @Test
    fun multipleNamedTracksOverlayWithOwnVolumePanMuteSolo() {
        val p = song()
        val harmony = TrackMix.addTrack(p, "Harmony")
        harmony.preset = VocalPreset.CLEAN
        harmony.params = cleanParams()
        p.vocalClips.add(
            VocalClip("vox2.wav", 0, VocalPreset.CLEAN, 0.9f, cleanParams(),
                trackId = harmony.id)
        )
        assertEquals(listOf("Vocal 1", "Harmony"), p.vocalTracks.map { it.name })
        // Both tracks overlay: louder than one track alone
        // (export normalize off, or both renders peak-match).
        p.exportNormalize = false
        p.masterPreset = "Raw Demo" // no limiter squashing the sum
        p.musicMute = true
        // Quiet levels, well under any master saturation.
        p.vocalClips.forEach { it.volume = 0.2f }
        p.vocalTracks.forEach { it.volume = 0.5f }
        val overlay = rms(render(p))
        val oneTrack = song()
        oneTrack.exportNormalize = false
        oneTrack.masterPreset = "Raw Demo"
        oneTrack.musicMute = true
        oneTrack.vocalClips.forEach { it.volume = 0.2f }
        oneTrack.vocalTracks.forEach { it.volume = 0.5f }
        assertTrue(
            "overlay rms=$overlay one=${rms(render(oneTrack))}",
            overlay > rms(render(oneTrack)) * 1.1
        )
        // Harmony hard left: left channel carries more than right.
        harmony.pan = -1f
        p.musicMute = true
        p.vocalTracks[0].mute = true
        p.masterPreset = "Raw Demo" // no mastering stereo widening
        val leftOnly = render(p)
        assertTrue(
            "hard-left track: L=${rms(leftOnly, 0)} R=${rms(leftOnly, 1)}",
            rms(leftOnly, 0) > rms(leftOnly, 1) * 3
        )
        // Track solo: only Harmony sounds even with Vocal 1 unmuted.
        p.vocalTracks[0].mute = false
        harmony.solo = true
        assertFalse(TrackMix.trackAudible(p, p.vocalTracks[0]))
        assertTrue(TrackMix.trackAudible(p, harmony))
        // Track volume 0 silences that track only.
        harmony.solo = false
        harmony.volume = 0f
        p.vocalTracks[0].mute = true
        assertTrue(rms(render(p)) < 0.0001)
    }

    @Test
    fun trackEffectsAreItsOwn() {
        val p = song()
        val robot = TrackMix.addTrack(p, "Robot double")
        robot.preset = VocalPreset.ROBOT
        robot.params = VocalChain.paramsFor(VocalPreset.ROBOT)
        // Editing one track's effects never touches the other's.
        robot.params.cluster = 0.11f
        assertEquals(0f, p.vocalTracks[0].params.cluster)
        assertEquals(VocalPreset.CLEAN, p.vocalTracks[0].preset)
        assertEquals(VocalPreset.ROBOT, robot.preset)
        // New tracks start from the last track's sound, then diverge.
        val third = TrackMix.addTrack(p)
        assertEquals("Vocal ${third.id}", third.name)
        assertEquals(VocalPreset.ROBOT, third.preset)
        third.params.cluster = 0.99f
        assertEquals(0.11f, robot.params.cluster)
    }

    @Test
    fun compChooseTakesUseThisOrLayerAll() {
        val p = song()
        val take2 = VocalClip("vox2.wav", 0, VocalPreset.CLEAN, 0.9f,
            cleanParams(), trackId = 1)
        p.vocalClips.add(take2)
        val take1 = p.vocalClips[0]
        // Layered by default: both takes audible.
        assertTrue(TrackMix.clipAudible(p, take1))
        assertTrue(TrackMix.clipAudible(p, take2))
        // Use this take: the other is muted but kept.
        assertEquals(1, TrackMix.useThisTake(p, take2))
        assertFalse(TrackMix.clipAudible(p, take1))
        assertTrue(TrackMix.clipAudible(p, take2))
        assertEquals(2, p.vocalClips.size)
        // Layer all again.
        assertEquals(2, TrackMix.layerAllTakes(p, 1))
        assertTrue(TrackMix.clipAudible(p, take1))
        // Take solo comps within its track only.
        val harmony = TrackMix.addTrack(p, "Harmony")
        val harmonyTake = VocalClip("vox2.wav", 0, VocalPreset.CLEAN, 0.9f,
            cleanParams(), trackId = harmony.id)
        p.vocalClips.add(harmonyTake)
        take1.solo = true
        assertTrue(TrackMix.clipAudible(p, take1))
        assertFalse(TrackMix.clipAudible(p, take2))
        assertTrue("other track unaffected", TrackMix.clipAudible(p, harmonyTake))
    }

    @Test
    fun deleteTrackMovesTakesAndLastTrackStays() {
        val p = song()
        val harmony = TrackMix.addTrack(p, "Harmony")
        p.vocalClips.add(VocalClip("vox2.wav", 0, VocalPreset.CLEAN, 0.9f,
            cleanParams(), trackId = harmony.id))
        assertTrue(TrackMix.deleteTrack(p, harmony.id))
        assertEquals(1, p.vocalTracks.size)
        assertEquals(2, p.vocalClips.size)
        assertTrue(p.vocalClips.all { it.trackId == 1 })
        assertFalse(TrackMix.deleteTrack(p, 1))
    }

    @Test
    fun tracksAndMixSurviveSaveLoadAndOldProjectsLoad() {
        val p = song()
        val harmony = TrackMix.addTrack(p, "Harmony left")
        harmony.pan = -0.6f; harmony.volume = 0.7f; harmony.solo = true
        harmony.preset = VocalPreset.ROBOT
        p.musicMute = true
        p.vocalClips[0].mute = true
        p.vocalClips.add(VocalClip("vox2.wav", 2, VocalPreset.CLEAN, 0.8f,
            cleanParams(), trackId = harmony.id, solo = true))
        val loaded = ProjectIO.load(ProjectIO.save(p))
        assertTrue(loaded.musicMute)
        assertEquals(listOf("Vocal 1", "Harmony left"),
            loaded.vocalTracks.map { it.name })
        assertEquals(-0.6f, loaded.vocalTracks[1].pan)
        assertEquals(0.7f, loaded.vocalTracks[1].volume)
        assertTrue(loaded.vocalTracks[1].solo)
        assertEquals(VocalPreset.ROBOT, loaded.vocalTracks[1].preset)
        assertTrue(loaded.vocalClips[0].mute)
        assertEquals(harmony.id, loaded.vocalClips[1].trackId)
        assertTrue(loaded.vocalClips[1].solo)
        assertEquals(ProjectIO.save(p), ProjectIO.save(loaded))

        // Old project JSON without track fields: one track appears,
        // inheriting the take's preset, and the take belongs to it.
        val oldJson = ProjectIO.save(song())
            .replace(Regex(", \"musicMute\": (true|false)"), "")
            .replace(Regex(", \"musicSolo\": (true|false)"), "")
            .replace(Regex(", \"vocalMute\": (true|false)"), "")
            .replace(Regex(", \"vocalSolo\": (true|false)"), "")
        val stripped = oldJson.replace(
            Regex("\"vocalTracks\": \\[.*?\\],\\n  \"vocalClips\""),
            "\"vocalClips\""
        ).replace(Regex(", \"track\": \\d+"), "")
            .replace(Regex(", \"mute\": (true|false), \"solo\": (true|false)"), "")
        val old = ProjectIO.load(stripped)
        assertEquals(1, old.vocalTracks.size)
        assertEquals("Vocal 1", old.vocalTracks[0].name)
        assertEquals(VocalPreset.CLEAN, old.vocalTracks[0].preset)
        assertEquals(old.vocalTracks[0].id, old.vocalClips[0].trackId)
        assertFalse(old.musicMute)
    }

    @Test
    fun makingMusicOverVocalLeavesVocalUntouched() {
        // Keys take recorded while vocals+music play: blocks fill the
        // row, vocal clips/tracks are exactly as they were.
        val p = song()
        val result = SimpleRecord.applyTake(
            p, 0,
            listOf(PlayedKey(38, 0.9f, 5, startMs = 0, endMs = 250)),
            bpm = 120.0, TakeMode.LAYER, QuantizeStrength.FULL,
            startOffsetSteps = 0.0, takeName = "Take over vocal"
        )!!
        assertEquals(1, result.notesWritten)
        assertEquals(1, p.vocalClips.size)
        assertEquals("vox.wav", p.vocalClips[0].fileName)
        assertFalse(p.vocalClips[0].mute)
        // And the render now has music + vocal + new keys together.
        assertTrue(rms(render(p)) > 0.001)
        // Beatbox blocks over a vocal: same guarantee.
        val hits = listOf(
            BeatboxHit(0.0, BeatboxKind.KICK, 0.95f, 0.95f, 0.8f, 0.1f, 0.1f, 0.2),
            BeatboxHit(0.5, BeatboxKind.SNARE, 0.9f, 0.9f, 0.1f, 0.5f, 0.4f, 0.15)
        )
        Beatbox.applyToPattern(p, p.patterns[0], hits, bars = 1,
            strength = 1f, swing = 0f)
        assertEquals(1, p.vocalClips.size)
        assertTrue(rms(render(p)) > 0.001)
    }

    @Test
    fun stemsIgnoreTrackMuteSolo() {
        val p = song()
        p.musicMute = true
        p.vocalMute = true
        // Full render respects the mutes (silent); stems still carry
        // their part so separate tracks can be mixed elsewhere.
        assertTrue(rms(render(p)) < 0.0001)
        val vocalStem = Engine.renderVocalStem(p, mapOf("vox.wav" to voice()))
        assertTrue(rms(vocalStem) > 0.001)
        val kickStem = Engine.renderStem(p, InstrumentId.KICK)
        assertTrue(rms(kickStem) > 0.001)
    }

    @Test
    fun timingNudgeOffsetAndSyncAlignExact() {
        assertEquals(4.0, TrackMix.offsetSteps(500.0, 120.0), 0.0) // 1 beat
        assertEquals(500.0, TrackMix.beatMs(120.0), 0.0)
        assertEquals(-2.0, TrackMix.offsetSteps(-250.0, 120.0), 0.0)
        // Vocal nudged one beat late: silent in the first beat,
        // sounding after it (music muted so only the vocal counts).
        val p = song()
        p.musicMute = true
        p.vocalTracks[0].offsetMs = 500.0
        val audio = render(p)
        val firstBeat = audio.copyOfRange(0, SAMPLE_RATE / 2 * 2)
        val secondBeat = audio.copyOfRange(SAMPLE_RATE / 2 * 2, SAMPLE_RATE * 2)
        assertTrue("first beat silent, rms=${rms(firstBeat)}", rms(firstBeat) < 0.001)
        assertTrue("vocal lands a beat late", rms(secondBeat) > 0.01)
        // Sync/align puts music + every track back on the bar.
        p.musicOffsetMs = 123.0
        val harmony = TrackMix.addTrack(p, "Harmony")
        harmony.offsetMs = -250.0
        assertEquals(2, TrackMix.alignAll(p))
        assertEquals(0.0, p.musicOffsetMs, 0.0)
        assertTrue(p.vocalTracks.all { it.offsetMs == 0.0 })
        // Offset/speed survive save/load.
        p.vocalTracks[0].offsetMs = 125.0
        p.vocalTracks[0].speed = 1.1
        p.musicOffsetMs = -50.0
        val loaded = ProjectIO.load(ProjectIO.save(p))
        assertEquals(125.0, loaded.vocalTracks[0].offsetMs, 0.0)
        assertEquals(1.1, loaded.vocalTracks[0].speed, 0.0)
        assertEquals(-50.0, loaded.musicOffsetMs, 0.0)
    }

    @Test
    fun latencyCalibrationAndMusicOffsetActuallyShiftAudio() {
        // Positive latency calibration = the mic was late, so the
        // vocal is pulled earlier: 500 ms at 120 BPM is one beat, so
        // the 1 s vocal ends by 0.5 s instead of 1.0 s.
        val late = song()
        late.musicMute = true
        late.vocalLatencyMs = 500.0
        val lateAudio = render(late)
        val lateWindow = lateAudio.copyOfRange(
            (SAMPLE_RATE * 0.75).toInt() * 2, SAMPLE_RATE * 2
        )
        assertTrue("latency pulls vocal earlier, rms=${rms(lateWindow)}",
            rms(lateWindow) < 0.01)
        val normal = song()
        normal.musicMute = true
        val normalWindow = render(normal).copyOfRange(
            (SAMPLE_RATE * 0.75).toInt() * 2, SAMPLE_RATE * 2
        )
        assertTrue("without calibration vocal still sounds there",
            rms(normalWindow) > 0.01)
        // Music offset +500 ms: the kick lands one beat late.
        val shifted = song()
        shifted.vocalMute = true
        shifted.musicOffsetMs = 500.0
        val shiftedAudio = render(shifted)
        val firstBeat = shiftedAudio.copyOfRange(0, SAMPLE_RATE / 2 * 2)
        val secondBeat = shiftedAudio.copyOfRange(
            SAMPLE_RATE / 2 * 2, SAMPLE_RATE * 2
        )
        assertTrue("music silent in first beat, rms=${rms(firstBeat)}",
            rms(firstBeat) < 0.001)
        assertTrue("kick lands a beat late", rms(secondBeat) > 0.001)
    }

    @Test
    fun trackSpeedKeepsPitchAndChangesLength() {
        // 150% speed: the 1 s vocal is done by ~0.67 s, so the last
        // third of the bar is quiet; pitch-keeping stretch, not tape.
        val fast = song()
        fast.musicMute = true
        fast.vocalTracks[0].speed = 1.5
        val fastAudio = render(fast)
        val tail = fastAudio.copyOfRange(
            (SAMPLE_RATE * 0.85).toInt() * 2, SAMPLE_RATE * 2
        )
        val head = fastAudio.copyOfRange(0, SAMPLE_RATE / 2 * 2)
        assertTrue(rms(head) > 0.01)
        assertTrue("fast vocal ends early, tail rms=${rms(tail)}", rms(tail) < 0.01)
        // 50% speed: still sounding at the end of the bar.
        val slow = song()
        slow.musicMute = true
        slow.vocalTracks[0].speed = 0.5
        val slowAudio = render(slow)
        val slowTail = slowAudio.copyOfRange(
            (SAMPLE_RATE * 0.85).toInt() * 2, SAMPLE_RATE * 2
        )
        assertTrue(rms(slowTail) > 0.01)
        // Stretch itself: length scales, dominant pitch stays ~220 Hz
        // (zero-crossing rate roughly unchanged, unlike resampling).
        val stretched = StudioTools.timeStretch(voice(), 1.0 / 1.5)
        assertTrue(abs(stretched.size - SAMPLE_RATE * 2 / 3) < SAMPLE_RATE / 10)
        fun crossings(a: FloatArray): Int =
            (1 until a.size).count { (a[it - 1] < 0) != (a[it] < 0) }
        val rateOriginal = crossings(voice()).toDouble() / SAMPLE_RATE
        val rateStretched = crossings(stretched).toDouble() / stretched.size
        assertTrue(
            "pitch kept: $rateOriginal vs $rateStretched crossings/s",
            abs(rateOriginal - rateStretched) / rateOriginal < 0.25
        )
    }

    @Test
    fun musicAndEachVocalTrackStemsSeparate() {
        val p = song()
        val harmony = TrackMix.addTrack(p, "Harmony")
        harmony.preset = VocalPreset.CLEAN
        harmony.params = cleanParams()
        p.vocalClips.add(VocalClip("vox2.wav", 0, VocalPreset.CLEAN, 0.9f,
            cleanParams(), trackId = harmony.id))
        val audio = mapOf("vox.wav" to voice(), "vox2.wav" to voice(hz = 330.0))
        val musicStem = Engine.renderMusicStem(p, audio)
        val leadStem = Engine.renderVocalTrackStem(p, 1, audio)
        val harmonyStem = Engine.renderVocalTrackStem(p, harmony.id, audio)
        assertTrue(rms(musicStem) > 0.001)
        assertTrue(rms(leadStem) > 0.001)
        assertTrue(rms(harmonyStem) > 0.001)
        // Muting a take comps it out of its own track stem too.
        p.vocalClips[0].mute = true
        assertTrue(rms(Engine.renderVocalTrackStem(p, 1, audio)) < 0.0001)
        assertTrue(rms(Engine.renderVocalTrackStem(p, harmony.id, audio)) > 0.001)
        // All loaded together play at the same time in the mix.
        p.vocalClips[0].mute = false
        assertTrue(rms(Engine.renderProject(p, audio)) > 0.001)
    }
}
