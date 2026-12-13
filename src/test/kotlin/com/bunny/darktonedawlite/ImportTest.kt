package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.AudioClip
import com.bunny.darktonedawlite.engine.AudioTools
import com.bunny.darktonedawlite.engine.DemoProject
import com.bunny.darktonedawlite.engine.Engine
import com.bunny.darktonedawlite.engine.ImportDetect
import com.bunny.darktonedawlite.engine.ImportKind
import com.bunny.darktonedawlite.engine.ImportLimits
import com.bunny.darktonedawlite.engine.InstrumentId
import com.bunny.darktonedawlite.engine.MidiExport
import com.bunny.darktonedawlite.engine.MidiImport
import com.bunny.darktonedawlite.engine.NoteEvent
import com.bunny.darktonedawlite.engine.Project
import com.bunny.darktonedawlite.engine.ProjectIO
import com.bunny.darktonedawlite.engine.SAMPLE_RATE
import com.bunny.darktonedawlite.engine.VocalClip
import com.bunny.darktonedawlite.engine.VocalParams
import com.bunny.darktonedawlite.engine.VocalPreset
import com.bunny.darktonedawlite.engine.WavIO
import com.bunny.darktonedawlite.engine.ZipImport
import com.bunny.darktonedawlite.engine.peakOf
import com.bunny.darktonedawlite.engine.referencedMedia
import com.bunny.darktonedawlite.engine.rmsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class ImportTest {

    private fun sineStereo(seconds: Double, freq: Double, rate: Int = SAMPLE_RATE, amp: Float = 0.6f): FloatArray {
        val frames = (seconds * rate).toInt()
        val out = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val v = (sin(2.0 * PI * freq * i / rate) * amp).toFloat()
            out[i * 2] = v
            out[i * 2 + 1] = v * 0.5f
        }
        return out
    }

    private fun expectPlainError(what: String, block: () -> Unit): String {
        try {
            block()
        } catch (e: IllegalArgumentException) {
            val msg = e.message ?: ""
            assertTrue("$what error should be plain words, was: $msg", msg.length > 20)
            return msg
        }
        fail("$what should have been refused")
        return ""
    }

    @Test
    fun detectKindsByMagicAndName() {
        assertEquals(ImportKind.MIDI, ImportDetect.detect(MidiExport.exportSong(DemoProject.create()), "x.bin"))
        assertEquals(ImportKind.AUDIO, ImportDetect.detect(WavIO.write(sineStereo(0.1, 440.0)), "x.bin"))
        assertEquals(ImportKind.AUDIO, ImportDetect.detect(byteArrayOf(0x49, 0x44, 0x33, 3, 0), "song.mp3"))
        assertEquals(ImportKind.AUDIO, ImportDetect.detect("OggS".toByteArray() + ByteArray(20), "a.ogg"))
        assertEquals(ImportKind.AUDIO, ImportDetect.detect("fLaC".toByteArray() + ByteArray(20), "a.flac"))
        assertEquals(ImportKind.MIDI, ImportDetect.detect(ByteArray(20), "beat.mid"))
        assertEquals(ImportKind.ZIP, ImportDetect.detect(byteArrayOf(0x50, 0x4B, 3, 4, 0, 0), "stems.zip"))
        assertEquals(ImportKind.UNKNOWN, ImportDetect.detect(ByteArray(0), "nothing"))
        assertEquals(ImportKind.UNKNOWN, ImportDetect.detect("hello world, not music".toByteArray(), "notes.txt"))
    }

    @Test
    fun wavImportResamplesAndKeepsPeakAndDuration() {
        // 44.1 kHz stereo WAV from "another place" -> 48 kHz stereo.
        val src = sineStereo(1.0, 440.0, rate = 44100, amp = 0.6f)
        val bytes = WavIO.writeInterleaved(src, 44100, 2)
        val decoded = AudioTools.decodeWavToStereo48k(bytes)
        val seconds = decoded.size / 2.0 / SAMPLE_RATE
        assertEquals(1.0, seconds, 0.01)
        assertEquals(0.6f, peakOf(decoded), 0.02f)
        // Left louder than right, as in the source.
        var l = 0.0; var r = 0.0
        for (i in 0 until decoded.size / 2) {
            l += decoded[i * 2] * decoded[i * 2]
            r += decoded[i * 2 + 1] * decoded[i * 2 + 1]
        }
        assertTrue("stereo balance lost", sqrt(l) > sqrt(r) * 1.5)

        // Mono 22.05 kHz -> stereo 48 kHz.
        val mono = FloatArray(22050) { (sin(2.0 * PI * 220.0 * it / 22050) * 0.5).toFloat() }
        val monoBytes = WavIO.writeInterleaved(mono, 22050, 1)
        val monoDecoded = AudioTools.decodeWavToStereo48k(monoBytes)
        assertEquals(1.0, monoDecoded.size / 2.0 / SAMPLE_RATE, 0.01)
        assertEquals(0.5f, peakOf(monoDecoded), 0.02f)
    }

    @Test
    fun corruptEmptyAndOversizedAudioRefusedPlainly() {
        expectPlainError("empty") { AudioTools.decodeWavToStereo48k(ByteArray(0)) }
        expectPlainError("garbage") {
            AudioTools.decodeWavToStereo48k("not a wav at all, just text padding......".toByteArray())
        }
        expectPlainError("truncated wav") {
            val good = WavIO.write(sineStereo(0.5, 440.0))
            AudioTools.decodeWavToStereo48k(good.copyOf(30))
        }
        // Header claims a huge data chunk that is not there: must not crash
        // or allocate wildly; reads what exists or refuses plainly.
        val lying = WavIO.write(sineStereo(0.1, 440.0))
        lying[40] = 0xFF.toByte(); lying[41] = 0xFF.toByte()
        lying[42] = 0xFF.toByte(); lying[43] = 0x7F
        try {
            val out = AudioTools.decodeWavToStereo48k(lying)
            assertTrue(out.size < SAMPLE_RATE * 4)
        } catch (e: IllegalArgumentException) {
            assertTrue((e.message ?: "").isNotEmpty())
        }
        expectPlainError("oversized file") {
            ImportLimits.checkFileSize(ImportLimits.MAX_FILE_BYTES + 1)
        }
        expectPlainError("too-long clip") {
            ImportLimits.checkClipSeconds(ImportLimits.MAX_CLIP_SECONDS + 30)
        }
        expectPlainError("too-long sample") {
            ImportLimits.checkSampleSeconds(ImportLimits.MAX_SAMPLE_SECONDS + 5)
        }
    }

    /** A foreign-style MIDI: format 0, running status, drums + bass, 120 BPM. */
    private fun foreignMidi(): ByteArray {
        val out = ByteArrayOutputStream()
        fun bytes(vararg b: Int) { for (v in b) out.write(v and 0xFF) }
        fun ascii(s: String) { out.write(s.toByteArray(Charsets.US_ASCII)) }
        fun vlq(v: Int) {
            if (v >= 128) bytes(0x80 or (v shr 7), v and 0x7F) else bytes(v)
        }
        val track = ByteArrayOutputStream()
        fun t(vararg b: Int) { for (v in b) track.write(v and 0xFF) }
        fun tvlq(v: Int) {
            if (v >= 128) t(0x80 or (v shr 7), v and 0x7F) else t(v)
        }
        // Tempo 120 BPM = 500000 micros.
        tvlq(0); t(0xFF, 0x51, 0x03, 0x07, 0xA1, 0x20)
        // Track name.
        val name = "Foreign Beat"
        tvlq(0); t(0xFF, 0x03, name.length); track.write(name.toByteArray())
        // Bass program on channel 0.
        tvlq(0); t(0xC0, 38)
        // PPQ 480: step = 120 ticks. Kick(36) on steps 0,4,8,12 (drum ch 9),
        // snare(38) steps 4,12, hat(42) every 2 steps, bass D2(38) steps 0..15.
        data class Ev(val tick: Int, val data: IntArray)
        val events = ArrayList<Ev>()
        for (step in listOf(0, 4, 8, 12)) {
            events.add(Ev(step * 120, intArrayOf(0x99, 36, 110)))
            events.add(Ev(step * 120 + 60, intArrayOf(0x89, 36, 0)))
        }
        for (step in listOf(4, 12)) {
            events.add(Ev(step * 120, intArrayOf(0x99, 38, 100)))
            events.add(Ev(step * 120 + 60, intArrayOf(0x89, 38, 0)))
        }
        for (step in 0..14 step 2) {
            events.add(Ev(step * 120, intArrayOf(0x99, 42, 80)))
            events.add(Ev(step * 120 + 40, intArrayOf(0x89, 42, 0)))
        }
        for (step in 0..15) {
            events.add(Ev(step * 120, intArrayOf(0x90, 38, 96)))
            events.add(Ev(step * 120 + 100, intArrayOf(0x80, 38, 0)))
        }
        events.sortBy { it.tick }
        var lastTick = 0
        var lastStatus = -1
        for (ev in events) {
            tvlq(ev.tick - lastTick)
            lastTick = ev.tick
            // Use running status when possible, like real exporters do.
            if (ev.data[0] == lastStatus) {
                t(ev.data[1], ev.data[2])
            } else {
                t(ev.data[0], ev.data[1], ev.data[2])
                lastStatus = ev.data[0]
            }
        }
        tvlq(0); t(0xFF, 0x2F, 0x00)

        ascii("MThd"); bytes(0, 0, 0, 6, 0, 0, 0, 1, 0x01, 0xE0) // format 0, 1 track, PPQ 480
        ascii("MTrk")
        val trackBytes = track.toByteArray()
        bytes(
            (trackBytes.size shr 24) and 0xFF, (trackBytes.size shr 16) and 0xFF,
            (trackBytes.size shr 8) and 0xFF, trackBytes.size and 0xFF
        )
        out.write(trackBytes)
        return out.toByteArray()
    }

    @Test
    fun midiImportForeignFileNotesTempoAndDrumSplit() {
        val result = MidiImport.parse(foreignMidi())
        assertEquals(0, result.format)
        assertEquals(120.0, result.bpm, 0.5)
        // 4 kicks + 2 snares + 8 hats + 16 bass = 30 notes.
        assertEquals(30, result.totalNotes)
        val drumTrack = result.tracks.first { it.isDrums }
        val bassTrack = result.tracks.first { !it.isDrums }
        assertEquals(14, drumTrack.noteCount)
        assertEquals(16, bassTrack.noteCount)
        assertEquals(InstrumentId.BASS, MidiImport.suggestInstrument(bassTrack))

        val project = Project(bpm = 140.0)
        val mapping = mapOf(
            drumTrack.index to InstrumentId.KICK,
            bassTrack.index to InstrumentId.BASS
        )
        val summary = MidiImport.applyToProject(
            project, result, mapping,
            splitDrums = setOf(drumTrack.index),
            destination = MidiImport.Destination.SONG,
            namePrefix = "Foreign Beat"
        )
        assertEquals(120.0, project.bpm, 0.5)
        val pattern = project.patterns.last()
        assertEquals(
            listOf(0.0, 4.0, 8.0, 12.0),
            pattern.channel(InstrumentId.KICK).notes.map { it.startStep }
        )
        assertEquals(
            listOf(4.0, 12.0),
            pattern.channel(InstrumentId.SNARE).notes.map { it.startStep }
        )
        assertEquals(8, pattern.channel(InstrumentId.HAT).notes.size)
        assertEquals(16, pattern.channel(InstrumentId.BASS).notes.size)
        assertTrue(pattern.channel(InstrumentId.BASS).notes.all { it.midi == 38 })
        assertTrue(summary.contains("30 notes"))
        assertTrue(project.blocks.isNotEmpty())

        // And it renders: imported notes make sound.
        val audio = Engine.renderProject(project)
        assertTrue(rmsOf(audio) > 0.01)
        assertTrue(peakOf(audio) <= 0.99f)
    }

    @Test
    fun midiRoundTripThroughOurExport() {
        val demo = DemoProject.create()
        val result = MidiImport.parse(MidiExport.exportSong(demo))
        assertEquals(140.0, result.bpm, 0.5)
        assertTrue("notes ${result.totalNotes}", result.totalNotes > 100)
        val project = Project()
        val mapping = result.tracks.associate { track ->
            track.index to if (track.isDrums) InstrumentId.KICK
                else MidiImport.suggestInstrument(track)
        }
        val split = result.tracks.filter { it.isDrums }.map { it.index }.toSet()
        MidiImport.applyToProject(project, result, mapping, split)
        assertEquals(140.0, project.bpm, 0.5)
        val audio = Engine.renderProject(project)
        assertTrue(rmsOf(audio) > 0.01)
    }

    @Test
    fun midiCorruptAndEmptyRefusedPlainly() {
        expectPlainError("empty midi") { MidiImport.parse(ByteArray(0)) }
        expectPlainError("garbage midi") { MidiImport.parse(ByteArray(200) { 0x55 }) }
        expectPlainError("truncated midi") {
            MidiImport.parse(foreignMidi().copyOf(20))
        }
        // Header only, no tracks with notes.
        val headerOnly = ByteArrayOutputStream().apply {
            write("MThd".toByteArray()); write(byteArrayOf(0, 0, 0, 6, 0, 1, 0, 1, 1, -32))
            write("MTrk".toByteArray()); write(byteArrayOf(0, 0, 0, 4, 0, -1, 0x2F, 0))
        }.toByteArray()
        expectPlainError("note-less midi") { MidiImport.parse(headerOnly) }
    }

    @Test
    fun audioClipTrimLoopPitchSpeedRender() {
        val source = sineStereo(2.0, 440.0, amp = 0.6f)
        val clip = AudioClip("loop.wav", "loop", durationSec = 2.0)

        // Trim to middle second.
        clip.trimStartSec = 0.5; clip.trimEndSec = 1.5
        var rendered = AudioTools.renderClip(clip, source, 140.0)
        assertEquals(1.0, rendered.size / 2.0 / SAMPLE_RATE, 0.01)
        assertEquals(0.6f, peakOf(rendered), 0.03f)

        // Loop x4.
        clip.loopCount = 4
        rendered = AudioTools.renderClip(clip, source, 140.0)
        assertEquals(4.0, rendered.size / 2.0 / SAMPLE_RATE, 0.02)

        // Speed x2: half as long. Speed 0.5: twice as long.
        clip.loopCount = 1; clip.speed = 2.0
        rendered = AudioTools.renderClip(clip, source, 140.0)
        assertEquals(0.5, rendered.size / 2.0 / SAMPLE_RATE, 0.02)
        clip.speed = 0.5
        rendered = AudioTools.renderClip(clip, source, 140.0)
        assertEquals(2.0, rendered.size / 2.0 / SAMPLE_RATE, 0.03)

        // Pitch +12: same length, roughly double the zero crossings.
        clip.speed = 1.0; clip.trimStartSec = 0.0; clip.trimEndSec = -1.0
        val plain = AudioTools.renderClip(clip, source, 140.0)
        clip.pitchSemitones = 12.0
        val pitched = AudioTools.renderClip(clip, source, 140.0)
        assertEquals(plain.size, pitched.size)
        fun crossings(a: FloatArray): Int {
            var count = 0
            var prev = a[0]
            var i = 2
            while (i < a.size) {
                if ((prev <= 0f && a[i] > 0f) || (prev >= 0f && a[i] < 0f)) count++
                prev = a[i]
                i += 2
            }
            return count
        }
        val ratio = crossings(pitched).toDouble() / maxOf(1, crossings(plain))
        assertTrue("pitch +12 crossing ratio $ratio should be ~2", ratio in 1.6..2.5)
        assertTrue(rmsOf(pitched) > 0.05)
    }

    @Test
    fun audioClipInSongRenderAndVocalPresetOnImport() {
        val project = DemoProject.create()
        val source = sineStereo(1.0, 330.0, amp = 0.7f)
        val clip = AudioClip(
            "imported.wav", "imported", startBar = 0, durationSec = 1.0,
            useVocalPreset = true, preset = VocalPreset.CLASSIC_HELLEKTRO,
            params = VocalParams(0.85f, 0.3f, 0.15f, 0.45f, 0.25f, 0.35f)
        )
        project.audioClips.add(clip)
        val withClip = Engine.renderProject(
            project, emptyMap(), mapOf("imported.wav" to source), emptyMap()
        )
        val without = Engine.renderProject(DemoProject.create())
        var diff = 0.0
        val n = minOf(withClip.size, without.size)
        for (i in 0 until n) {
            val d = (withClip[i] - without[i]).toDouble()
            diff += d * d
        }
        assertTrue("imported clip made no difference", sqrt(diff / n) > 0.01)
        assertTrue(peakOf(withClip) <= 0.99f)

        val stem = Engine.renderClipStem(project, emptyMap(), mapOf("imported.wav" to source))
        assertEquals(withClip.size, stem.size)
        assertTrue("clip stem silent", rmsOf(stem) > 0.01)
    }

    @Test
    fun sampleOneShotReplacesSynthAndPitches() {
        // A 0.25 s decaying 220 Hz "thump" as the loaded sample.
        val sample = FloatArray(SAMPLE_RATE / 4) { i ->
            val t = i.toDouble() / SAMPLE_RATE
            (sin(2.0 * PI * 220.0 * t) * 0.8 * kotlin.math.exp(-t * 18.0)).toFloat()
        }
        val project = Project(bpm = 120.0)
        val pattern = project.patterns[0]
        val kick = pattern.channel(InstrumentId.KICK)
        kick.sampleFileName = "thump.wav"
        kick.sampleDisplayName = "thump"
        kick.sampleRootMidi = 60
        kick.notes.add(NoteEvent(0.0, 4.0, 60, 1f))   // at root pitch
        kick.notes.add(NoteEvent(8.0, 4.0, 72, 1f))   // octave up: half length
        val samples = mapOf("thump.wav" to sample)
        val audio = Engine.renderPatternLoop(project, 0, 1, emptyMap(), emptyMap(), samples)
        assertTrue("sample silent", rmsOf(audio) > 0.01)
        assertTrue(peakOf(audio) <= 0.99f)

        // Without the sample data loaded it falls back to the synth (no crash).
        val fallback = Engine.renderPatternLoop(project, 0, 1)
        assertTrue(rmsOf(fallback) > 0.005)

        // Octave-up note decays faster: energy in its second half is lower
        // relative to the root note's second half.
        val stepSamples = (60.0 / 120.0 / 4.0 * SAMPLE_RATE).toInt()
        fun windowRms(fromStep: Int, toStep: Int): Double {
            val from = fromStep * stepSamples * 2
            val to = minOf(audio.size, toStep * stepSamples * 2)
            return rmsOf(audio.copyOfRange(from, to))
        }
        assertTrue(windowRms(0, 2) > 0.05)
        assertTrue(windowRms(8, 10) > 0.03)
    }

    @Test
    fun chopIntoStepsPlaysSlicesInOrder() {
        // Four bursts of different pitch, 0.25 s each, chopped into 16.
        val mono = FloatArray(SAMPLE_RATE) { i ->
            val seg = i / (SAMPLE_RATE / 4)
            val freq = 200.0 * (seg + 1)
            (sin(2.0 * PI * freq * i / SAMPLE_RATE) * 0.7).toFloat()
        }
        val starts = AudioTools.chopPoints(mono, 16)
        assertEquals(16, starts.size)
        assertEquals(0.0, starts[0], 0.001)
        assertEquals(0.25, starts[4], 0.01)
        assertEquals(0.75, starts[12], 0.01)

        val project = Project(bpm = 60.0) // 1 step = 0.25 s at 60 BPM
        val pattern = AudioTools.chopPattern("Chopped", InstrumentId.INDUSTRIAL, mono, 16)
        pattern.channel(InstrumentId.INDUSTRIAL).sampleFileName = "chop.wav"
        pattern.channel(InstrumentId.INDUSTRIAL).sampleRootMidi = 60
        project.patterns[0] = pattern
        val audio = Engine.renderPatternLoop(
            project, 0, 1, emptyMap(), emptyMap(), mapOf("chop.wav" to mono)
        )
        assertTrue("chop silent", rmsOf(audio) > 0.05)
        assertTrue(peakOf(audio) <= 0.99f)
        // Notes carry their slice offsets.
        val notes = pattern.channel(InstrumentId.INDUSTRIAL).notes
        assertEquals(16, notes.size)
        assertTrue(abs(notes[4].sampleOffsetSec - 0.25) < 0.01)
    }

    @Test
    fun projectSaveRestoreWithImportedMaterial() {
        val project = DemoProject.create()
        project.audioClips.add(
            AudioClip(
                "clip-1.wav", "My Loop", startBar = 2, startStepOffset = 4.0,
                trimStartSec = 0.25, trimEndSec = 1.75, loopCount = 3,
                volume = 0.7f, pan = -0.3f, pitchSemitones = -2.0, speed = 1.5,
                useVocalPreset = true, preset = VocalPreset.DARK_WHISPER,
                params = VocalParams(0.1f, 0.2f, 0.3f, 0.4f, 0.5f, 0.6f),
                delaySend = 0.2f, reverbSend = 0.3f, chorusSend = 0.1f,
                durationSec = 2.0
            )
        )
        val bass = project.patterns[0].channel(InstrumentId.BASS)
        bass.sampleFileName = "bass-hit.wav"
        bass.sampleDisplayName = "bass hit"
        bass.sampleRootMidi = 38
        bass.notes.add(NoteEvent(1.0, 1.0, 38, 0.9f, sampleOffsetSec = 0.5, layerId = 7))
        project.beatboxLayers.add(
            com.bunny.darktonedawlite.engine.BeatboxLayer(7, "Beatbox take 1", mute = true, solo = false)
        )
        project.vocalClips.add(VocalClip("vox.wav", 1, VocalPreset.CLASSIC_HELLEKTRO, 0.9f))

        val loaded = ProjectIO.load(ProjectIO.save(project))
        assertEquals(1, loaded.audioClips.size)
        val a = loaded.audioClips[0]
        assertEquals("clip-1.wav", a.fileName)
        assertEquals("My Loop", a.displayName)
        assertEquals(2, a.startBar)
        assertEquals(4.0, a.startStepOffset, 0.0)
        assertEquals(0.25, a.trimStartSec, 0.0)
        assertEquals(1.75, a.trimEndSec, 0.0)
        assertEquals(3, a.loopCount)
        assertEquals(-2.0, a.pitchSemitones, 0.0)
        assertEquals(1.5, a.speed, 0.0)
        assertTrue(a.useVocalPreset)
        assertEquals(VocalPreset.DARK_WHISPER, a.preset)
        assertEquals(2.0, a.durationSec, 0.0)
        val loadedBass = loaded.patterns[0].channel(InstrumentId.BASS)
        assertEquals("bass-hit.wav", loadedBass.sampleFileName)
        assertEquals(38, loadedBass.sampleRootMidi)
        val chopped = loadedBass.notes.first { it.sampleOffsetSec > 0 }
        assertEquals(0.5, chopped.sampleOffsetSec, 0.0)
        assertEquals(7, chopped.layerId)
        assertEquals(1, loaded.beatboxLayers.size)
        assertTrue(loaded.beatboxLayers[0].mute)
        // Byte-identical re-save.
        assertEquals(ProjectIO.save(project), ProjectIO.save(loaded))
        // Referenced media covers vocals + clips + samples.
        assertEquals(
            setOf("vox.wav", "clip-1.wav", "bass-hit.wav"),
            loaded.referencedMedia()
        )
    }

    @Test
    fun oldProjectFileStillLoads() {
        // A 0.1.0-shaped project (no audioClips/samples/layers fields).
        val old = """
            {"format": "darktonedaw-project", "version": 1, "name": "Old Song",
             "bpm": 140.0, "masterVolume": 0.9,
             "patterns": [{"name": "Pattern 1", "lengthSteps": 16, "channels": [
               {"instrument": "KICK", "volume": 1.0, "pan": 0.0, "mute": false,
                "solo": false, "drive": 0.35, "cutoff": 0.75, "delaySend": 0.0,
                "reverbSend": 0.0, "chorusSend": 0.0,
                "notes": [{"start": 0.0, "length": 1.0, "midi": 36, "velocity": 1.0}]}
             ]}],
             "blocks": [{"pattern": 0, "bar": 0}], "vocalClips": [],
             "userVocalPresets": []}
        """.trimIndent()
        val loaded = ProjectIO.load(old)
        assertEquals("Old Song", loaded.name)
        assertTrue(loaded.audioClips.isEmpty())
        assertEquals(10, loaded.patterns[0].channels.size)
        assertEquals(1, loaded.patterns[0].channel(InstrumentId.KICK).notes.size)
    }

    @Test
    fun stemsZipAndProjectBundleRoundTrip() {
        // Stems zip: two WAVs + junk entry.
        val kickWav = WavIO.write(sineStereo(0.5, 60.0, amp = 0.8f))
        val bassWav = WavIO.write(sineStereo(0.5, 110.0, amp = 0.6f))
        val stemsZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip ->
                zip.putNextEntry(ZipEntry("Club Kick.wav")); zip.write(kickWav); zip.closeEntry()
                zip.putNextEntry(ZipEntry("folder/Hellektro Bass.wav")); zip.write(bassWav); zip.closeEntry()
                zip.putNextEntry(ZipEntry("readme.txt")); zip.write("hi".toByteArray()); zip.closeEntry()
                zip.putNextEntry(ZipEntry("../../evil.wav")); zip.write(kickWav); zip.closeEntry()
            }
        }.toByteArray()
        val stems = ZipImport.read(stemsZip)
        assertEquals(null, stems.projectJson)
        assertEquals(3, stems.media.size)
        // Path traversal is flattened to a plain name.
        assertTrue(stems.media.all { !it.name.contains("/") && !it.name.contains("..") })
        assertTrue(stems.warnings.isNotEmpty())

        // Project bundle: project + media round-trips exactly.
        val project = DemoProject.create()
        project.audioClips.add(AudioClip("clip-1.wav", "loop", durationSec = 0.5))
        project.vocalClips.add(VocalClip("vox.wav", 0, VocalPreset.CLEAN, 0.9f))
        val media = mapOf(
            "clip-1.wav" to kickWav,
            "vox.wav" to WavIO.writeMono(FloatArray(4800) { 0.1f })
        )
        val bundle = ZipImport.writeProjectBundle(project, media)
        val back = ZipImport.read(bundle)
        assertTrue(back.projectJson != null)
        val loaded = ProjectIO.load(back.projectJson!!)
        assertEquals(project.name, loaded.name)
        assertEquals(1, loaded.audioClips.size)
        assertEquals(2, back.media.size)
        assertTrue(back.media.first { it.name == "clip-1.wav" }.bytes.contentEquals(kickWav))

        // Corrupt / empty zips refused plainly.
        expectPlainError("empty zip") { ZipImport.read(ByteArray(0)) }
        expectPlainError("garbage zip") { ZipImport.read(ByteArray(500) { 0x41 }) }
        val emptyZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { zip ->
                zip.putNextEntry(ZipEntry("notes.txt")); zip.write("x".toByteArray()); zip.closeEntry()
            }
        }.toByteArray()
        expectPlainError("zip with nothing loadable") { ZipImport.read(emptyZip) }
    }

    @Test
    fun exportAfterImportStillWorks() {
        // Import MIDI + audio clip + sample, then export WAV/MIDI/stems.
        val project = Project(name = "Imported Song", bpm = 140.0)
        val result = MidiImport.parse(foreignMidi())
        val mapping = result.tracks.associate { track ->
            track.index to if (track.isDrums) InstrumentId.KICK
                else MidiImport.suggestInstrument(track)
        }
        MidiImport.applyToProject(
            project, result, mapping,
            result.tracks.filter { it.isDrums }.map { it.index }.toSet()
        )
        val clipAudio = mapOf("loop.wav" to sineStereo(1.0, 440.0, amp = 0.5f))
        project.audioClips.add(AudioClip("loop.wav", "loop", durationSec = 1.0, loopCount = 2))
        val sample = FloatArray(12000) { (sin(2.0 * PI * 180.0 * it / SAMPLE_RATE) * 0.7).toFloat() }
        val sampleAudio = mapOf("hit.wav" to sample)
        project.patterns.last().channel(InstrumentId.INDUSTRIAL).apply {
            sampleFileName = "hit.wav"
            notes.add(NoteEvent(0.0, 2.0, 60, 0.9f))
        }

        val song = Engine.renderProject(project, emptyMap(), clipAudio, sampleAudio)
        assertTrue(rmsOf(song) > 0.01)
        assertTrue(peakOf(song) <= 0.99f)
        val wav = WavIO.write(song)
        assertEquals(song.size / 2, WavIO.readStereo(wav).size / 2)

        val midi = MidiExport.exportSong(project)
        val info = MidiExport.readInfo(midi)
        assertTrue(info.noteOnCount >= 30)
        assertEquals(120.0, info.tempoBpm, 0.5)

        val kickStem = Engine.renderStem(project, InstrumentId.KICK, emptyMap(), clipAudio, sampleAudio)
        assertEquals(song.size, kickStem.size)
        assertTrue(rmsOf(kickStem) > 0.005)
        val clipStem = Engine.renderClipStem(project, emptyMap(), clipAudio, sampleAudio)
        assertTrue(rmsOf(clipStem) > 0.005)
    }
}
