package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.DemoProject
import com.bunny.darktonedawlite.engine.Engine
import com.bunny.darktonedawlite.engine.InstrumentId
import com.bunny.darktonedawlite.engine.Block
import com.bunny.darktonedawlite.engine.Loops
import com.bunny.darktonedawlite.engine.MidiExport
import com.bunny.darktonedawlite.engine.NoteEvent
import com.bunny.darktonedawlite.engine.Pattern
import com.bunny.darktonedawlite.engine.UserVocalPreset
import com.bunny.darktonedawlite.engine.VocalParams
import com.bunny.darktonedawlite.engine.PlayMode
import com.bunny.darktonedawlite.engine.Project
import com.bunny.darktonedawlite.engine.ProjectIO
import com.bunny.darktonedawlite.engine.RenderSession
import com.bunny.darktonedawlite.engine.SAMPLE_RATE
import com.bunny.darktonedawlite.engine.VocalChain
import com.bunny.darktonedawlite.engine.VocalClip
import com.bunny.darktonedawlite.engine.VocalPreset
import com.bunny.darktonedawlite.engine.WavIO
import com.bunny.darktonedawlite.engine.peakOf
import com.bunny.darktonedawlite.engine.rmsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class EngineTest {

    private fun whisperLike(seconds: Double = 2.0): FloatArray {
        // Filtered noise bursts shaped like syllables: a forced-whisper stand-in.
        val n = (seconds * SAMPLE_RATE).toInt()
        val out = FloatArray(n)
        var state = 0x1234567
        var lp = 0f
        var hpPrevIn = 0f
        var hpPrevOut = 0f
        for (i in 0 until n) {
            state = state xor (state shl 13)
            state = state xor (state ushr 17)
            state = state xor (state shl 5)
            val noise = (state ushr 8) / 8388608f - 1f
            lp += 0.25f * (noise - lp)
            val hp = 0.98f * (hpPrevOut + lp - hpPrevIn)
            hpPrevIn = lp; hpPrevOut = hp
            val t = i.toDouble() / SAMPLE_RATE
            val syllable = t % 0.34
            val env = when {
                syllable < 0.03 -> (syllable / 0.03).toFloat()
                syllable < 0.20 -> 1f
                syllable < 0.26 -> (1.0 - (syllable - 0.20) / 0.06).toFloat()
                else -> 0f
            }
            // A little voiced buzz under the noise, like pushing air hard.
            val buzz = sin(2.0 * Math.PI * 110.0 * t).toFloat() * 0.15f
            out[i] = (hp * 1.6f + buzz) * env * 0.7f
        }
        return out
    }

    private fun stereoWidth(audio: FloatArray): Double {
        var mid = 0.0
        var side = 0.0
        var i = 0
        while (i + 1 < audio.size) {
            val m = (audio[i] + audio[i + 1]) / 2.0
            val s = (audio[i] - audio[i + 1]) / 2.0
            mid += m * m
            side += s * s
            i += 2
        }
        return sqrt(side) / (sqrt(mid) + 1e-12)
    }

    @Test
    fun loopLibraryHasGenreLoopsAndFreshCopies() {
        val lib = Loops.library()
        assertTrue("expected at least 10 loops, got ${lib.size}", lib.size >= 10)
        val names = lib.map { it.name }
        for (expected in listOf("Hellektro Club 140", "EBM Stomp 124", "Dark Electro 128",
            "Futurepop 132", "Goth Rock 110", "Breakdown 160")) {
            assertTrue("missing loop $expected in $names", expected in names)
        }
        for (pattern in lib) {
            assertEquals(InstrumentId.CORE.size, pattern.channels.size)
            assertTrue(pattern.lengthSteps in listOf(16, 32, 64))
            val noteCount = pattern.channels.sumOf { it.notes.size }
            assertTrue("${pattern.name} has no notes", noteCount > 0)
        }
        // Mutating a loaded loop must not poison the library.
        val first = Loops.library()[0]
        val before = first.channels.sumOf { it.notes.size }
        first.channels[0].notes.clear()
        first.name = "mutated"
        val second = Loops.library()[0]
        assertEquals(before, second.channels.sumOf { it.notes.size })
        assertEquals("Hellektro Club 140", second.name)
    }

    @Test
    fun demoProjectIsEightBarsAt140() {
        val demo = DemoProject.create()
        assertEquals(140.0, demo.bpm, 0.001)
        assertEquals(8, demo.songLengthBars())
        assertTrue(demo.patterns.isNotEmpty())
        assertTrue(demo.blocks.isNotEmpty())
    }

    @Test
    fun renderProjectDurationPeakAndRms() {
        val demo = DemoProject.create()
        val audio = Engine.renderProject(demo)
        val expectedSec = 8.0 * 4 * 60.0 / 140.0 + 2.0   // 8 bars + 2 s tail
        val actualSec = audio.size / 2.0 / SAMPLE_RATE
        assertEquals(expectedSec, actualSec, 0.05)
        val peak = peakOf(audio)
        val rms = rmsOf(audio)
        assertTrue("peak $peak must be <= 0.99", peak <= 0.99f)
        assertTrue("peak $peak too quiet", peak > 0.3f)
        assertTrue("rms $rms too quiet (silent render?)", rms > 0.03)
        assertTrue("render should have stereo content", stereoWidth(audio) > 0.02)
    }

    @Test
    fun renderPatternLoopExactLength() {
        val demo = DemoProject.create()
        val audio = Engine.renderPatternLoop(demo, 0, 2)
        val expected = (2.0 * 4 * 60.0 / 140.0 * SAMPLE_RATE).toInt()
        assertTrue("length ${audio.size / 2} vs expected $expected",
            abs(audio.size / 2 - expected) <= SAMPLE_RATE / 20)
        assertTrue(rmsOf(audio) > 0.03)
        assertTrue(peakOf(audio) <= 0.99f)
    }

    @Test
    fun everyInstrumentMakesSound() {
        for (inst in InstrumentId.values()) {
            val project = Project(bpm = 140.0)
            val pattern = project.patterns[0]
            pattern.channel(inst).notes.add(
                com.bunny.darktonedawlite.engine.NoteEvent(0.0, 8.0, inst.defaultMidi, 0.95f))
            val audio = Engine.renderPatternLoop(project, 0, 1)
            assertTrue("$inst rendered silent", rmsOf(audio) > 0.002)
            assertTrue("$inst clipped", peakOf(audio) <= 0.99f)
        }
    }

    @Test
    fun vocalClassicDiffersFromCleanAndIsWide() {
        val input = whisperLike()
        val classic = VocalChain.process(input, SAMPLE_RATE, VocalPreset.CLASSIC_HELLEKTRO)
        val clean = VocalChain.process(input, SAMPLE_RATE, VocalPreset.CLEAN)
        assertTrue("classic silent", rmsOf(classic) > 0.01)
        assertTrue("clean silent", rmsOf(clean) > 0.01)
        assertTrue("classic clipped", peakOf(classic) <= 0.99f)
        assertTrue("clean clipped", peakOf(clean) <= 0.99f)
        assertTrue("output should include a tail", classic.size / 2 > input.size)

        // The cluster must audibly change the signal vs clean.
        val n = minOf(classic.size, clean.size)
        var diff = 0.0
        for (i in 0 until n) {
            val d = (classic[i] - clean[i]).toDouble()
            diff += d * d
        }
        val diffRms = sqrt(diff / n)
        assertTrue("classic vs clean diff RMS $diffRms too small", diffRms > 0.02)

        val classicWidth = stereoWidth(classic)
        val cleanWidth = stereoWidth(clean)
        assertTrue(
            "classic width $classicWidth should exceed clean width $cleanWidth",
            classicWidth > cleanWidth + 0.05
        )
    }

    @Test
    fun allVocalPresetsRender() {
        val input = whisperLike(1.0)
        for (preset in VocalPreset.values()) {
            val out = VocalChain.process(input, SAMPLE_RATE, preset)
            assertTrue("$preset silent", rmsOf(out) > 0.005)
            assertTrue("$preset clipped", peakOf(out) <= 0.99f)
            val params = VocalChain.paramsFor(preset)
            assertTrue(params.cluster in 0f..1f && params.space in 0f..1f)
        }
    }

    @Test
    fun projectIoRoundTrip() {
        val demo = DemoProject.create()
        demo.name = "Test \"quoted\" \\ song\nline2"
        demo.bpm = 132.5
        demo.masterVolume = 0.77f
        demo.vocalClips.add(VocalClip("take1.wav", 4, VocalPreset.CLASSIC_HELLEKTRO, 0.8f))
        demo.patterns[0].channel(InstrumentId.BASS).volume = 0.66f
        demo.patterns[0].channel(InstrumentId.BASS).mute = true

        val json = ProjectIO.save(demo)
        val loaded = ProjectIO.load(json)

        assertEquals(demo.name, loaded.name)
        assertEquals(132.5, loaded.bpm, 0.001)
        assertEquals(0.77f, loaded.masterVolume, 0.001f)
        assertEquals(demo.patterns.size, loaded.patterns.size)
        assertEquals(demo.blocks.size, loaded.blocks.size)
        assertEquals(demo.songLengthBars(), loaded.songLengthBars())
        for (i in demo.patterns.indices) {
            assertEquals(demo.patterns[i].name, loaded.patterns[i].name)
            assertEquals(demo.patterns[i].lengthSteps, loaded.patterns[i].lengthSteps)
            for (c in demo.patterns[i].channels.indices) {
                val a = demo.patterns[i].channels[c]
                val b = loaded.patterns[i].channels[c]
                assertEquals(a.instrument, b.instrument)
                assertEquals(a.notes.size, b.notes.size)
                for (n in a.notes.indices) {
                    assertEquals(a.notes[n].startStep, b.notes[n].startStep, 0.0001)
                    assertEquals(a.notes[n].lengthSteps, b.notes[n].lengthSteps, 0.0001)
                    assertEquals(a.notes[n].midi, b.notes[n].midi)
                    assertEquals(a.notes[n].velocity, b.notes[n].velocity, 0.0001f)
                }
            }
        }
        assertEquals(0.66f, loaded.patterns[0].channel(InstrumentId.BASS).volume, 0.001f)
        assertTrue(loaded.patterns[0].channel(InstrumentId.BASS).mute)
        assertEquals(1, loaded.vocalClips.size)
        assertEquals("take1.wav", loaded.vocalClips[0].fileName)
        assertEquals(4, loaded.vocalClips[0].startBar)
        assertEquals(VocalPreset.CLASSIC_HELLEKTRO, loaded.vocalClips[0].preset)
    }

    @Test
    fun wavRoundTrip() {
        val stereo = FloatArray(4800) { i -> sin(i * 0.05).toFloat() * 0.5f }
        val bytes = WavIO.write(stereo, SAMPLE_RATE)
        assertEquals(44 + stereo.size * 2, bytes.size)
        val back = WavIO.readStereo(bytes)
        assertEquals(stereo.size, back.size)
        var maxErr = 0f
        for (i in stereo.indices) maxErr = maxOf(maxErr, abs(stereo[i] - back[i]))
        assertTrue("16-bit round trip error $maxErr", maxErr < 0.001f)

        val mono = FloatArray(2400) { i -> sin(i * 0.03).toFloat() * 0.4f }
        val monoBack = WavIO.read(WavIO.writeMono(mono, SAMPLE_RATE))
        assertEquals(mono.size, monoBack.size)
        // Stereo file read as mono mixes down.
        val mixed = WavIO.read(bytes)
        assertEquals(stereo.size / 2, mixed.size)
    }

    @Test
    fun sessionPlayheadLiveNotesAndSeek() {
        val demo = DemoProject.create()
        val session = RenderSession(demo)
        session.mode = PlayMode.PATTERN
        session.patternIndex = 0
        session.seekStep(0.0)
        val block = session.renderBlock(4800) // 0.1 s
        assertEquals(9600, block.size)
        val expectedStep = 4800 / session.samplesPerStep()
        assertEquals(expectedStep, session.playheadStep, 0.01)
        assertTrue(rmsOf(block) > 0.001)

        // Live note sounds even with an empty pattern, callback carries step.
        val empty = Project(bpm = 140.0)
        val live = RenderSession(empty)
        live.mode = PlayMode.PATTERN
        var callbackStep = -1.0
        var callbackOn = false
        live.liveNoteCallback = { _, _, _, step, on -> callbackStep = step; callbackOn = on }
        live.seekStep(4.0)
        live.liveNoteOn(InstrumentId.LEAD, 69, 0.95f)
        assertTrue(callbackOn)
        assertEquals(4.0, callbackStep, 0.001)
        val liveBlock = live.renderBlock(24000)
        assertTrue("live note silent", rmsOf(liveBlock) > 0.005)
        live.liveNoteOff(InstrumentId.LEAD, 69)
        // Let the release ring out; level must fall.
        var lastRms = 0.0
        repeat(20) { lastRms = rmsOf(live.renderBlock(4800)) }
        assertTrue("note never released, rms $lastRms", lastRms < 0.01)

        // Song mode wraps at the song end when looping.
        val song = RenderSession(demo)
        song.mode = PlayMode.SONG
        song.seekStep(8.0 * 16 - 1.0)
        song.renderBlock(SAMPLE_RATE) // 1 s, crosses the end
        assertTrue("playhead ${song.playheadStep} should have wrapped",
            song.playheadStep < 8.0 * 16)
    }

    @Test
    fun vocalClipPlaysInSongRender() {
        val demo = DemoProject.create()
        val whisper = whisperLike(2.0)
        demo.vocalClips.add(VocalClip("vox.wav", 0, VocalPreset.CLASSIC_HELLEKTRO, 0.9f))
        val withVox = Engine.renderProject(demo, mapOf("vox.wav" to whisper))
        val without = Engine.renderProject(DemoProject.create())
        val n = minOf(withVox.size, without.size)
        var diff = 0.0
        for (i in 0 until n) {
            val d = (withVox[i] - without[i]).toDouble()
            diff += d * d
        }
        assertTrue("vocal clip made no difference", sqrt(diff / n) > 0.01)
        assertTrue(peakOf(withVox) <= 0.99f)
    }

    @Test
    fun muteAndSoloRespected() {
        val project = Project(bpm = 140.0)
        val pattern = project.patterns[0]
        pattern.channel(InstrumentId.KICK).notes.add(
            com.bunny.darktonedawlite.engine.NoteEvent(0.0, 1.0, 36, 1f))
        pattern.channel(InstrumentId.KICK).mute = true
        val muted = Engine.renderPatternLoop(project, 0, 1)
        assertTrue("muted kick still audible rms=${rmsOf(muted)}", rmsOf(muted) < 0.0005)

        pattern.channel(InstrumentId.KICK).mute = false
        pattern.channel(InstrumentId.SNARE).solo = true
        val soloed = Engine.renderPatternLoop(project, 0, 1)
        assertTrue("solo should silence kick rms=${rmsOf(soloed)}", rmsOf(soloed) < 0.0005)
    }

    @Test
    fun projectIoPreservesEverythingExactly() {
        // Non-default everything, then field-by-field identity after save/load.
        val pattern = Pattern("Weird \"Pattern\" \u00e9", 32)
        for ((i, ch) in pattern.channels.withIndex()) {
            ch.volume = 0.11f + i * 0.07f
            ch.pan = -0.9f + i * 0.19f
            ch.mute = i % 3 == 0
            ch.solo = i == 4
            ch.drive = 0.05f + i * 0.09f
            ch.cutoff = 0.95f - i * 0.08f
            ch.delaySend = i * 0.06f
            ch.reverbSend = 0.5f - i * 0.04f
            ch.chorusSend = i * 0.03f
            ch.notes.add(NoteEvent(i * 1.5, 0.75 + i * 0.25, 30 + i * 3, 0.31f + i * 0.06f))
            ch.notes.add(NoteEvent(31.5, 2.25, 90 - i, 0.99f))
        }
        // Sound-swapped channel: slot 0 plays BASS instead of KICK.
        pattern.channels[0].instrument = InstrumentId.BASS
        val project = Project(
            name = "Exact \"Round-Trip\" \\ test\nline",
            bpm = 127.375,
            patterns = mutableListOf(pattern, Loops.library()[3]),
            blocks = mutableListOf(Block(0, 0), Block(1, 2), Block(0, 6)),
            vocalClips = mutableListOf(
                VocalClip("take-a.wav", 1, VocalPreset.ROBOT, 0.63f,
                    VocalParams(0.11f, 0.22f, 0.33f, 0.44f, 0.55f, 0.66f)),
                VocalClip("take-b.wav", 5, VocalPreset.CHOIR, 1.0f,
                    VocalParams(0.99f, 0.01f, 0.5f, 0.25f, 0.75f, 0.125f))
            ),
            masterVolume = 0.4321f,
            userVocalPresets = mutableListOf(
                UserVocalPreset("My Monster", VocalPreset.CLASSIC_HELLEKTRO,
                    VocalParams(0.9f, 0.8f, 0.7f, 0.6f, 0.5f, 0.4f)),
                UserVocalPreset("Soft Robot \"x\"", VocalPreset.ROBOT,
                    VocalParams(0.1f, 0.2f, 0.3f, 0.4f, 0.5f, 0.6f))
            )
        )

        val loaded = ProjectIO.load(ProjectIO.save(project))

        assertEquals(project.name, loaded.name)
        assertEquals(project.bpm, loaded.bpm, 0.0)
        assertEquals(project.masterVolume, loaded.masterVolume, 0.0f)
        assertEquals(project.patterns.size, loaded.patterns.size)
        for (pi in project.patterns.indices) {
            val a = project.patterns[pi]
            val b = loaded.patterns[pi]
            assertEquals(a.name, b.name)
            assertEquals(a.lengthSteps, b.lengthSteps)
            assertEquals(a.channels.size, b.channels.size)
            for (ci in a.channels.indices) {
                val ca = a.channels[ci]
                val cb = b.channels[ci]
                assertEquals("ch$ci instrument", ca.instrument, cb.instrument)
                assertEquals(ca.volume, cb.volume, 0.0f)
                assertEquals(ca.pan, cb.pan, 0.0f)
                assertEquals(ca.mute, cb.mute)
                assertEquals(ca.solo, cb.solo)
                assertEquals(ca.drive, cb.drive, 0.0f)
                assertEquals(ca.cutoff, cb.cutoff, 0.0f)
                assertEquals(ca.delaySend, cb.delaySend, 0.0f)
                assertEquals(ca.reverbSend, cb.reverbSend, 0.0f)
                assertEquals(ca.chorusSend, cb.chorusSend, 0.0f)
                assertEquals(ca.notes.size, cb.notes.size)
                for (ni in ca.notes.indices) {
                    assertEquals(ca.notes[ni].startStep, cb.notes[ni].startStep, 0.0)
                    assertEquals(ca.notes[ni].lengthSteps, cb.notes[ni].lengthSteps, 0.0)
                    assertEquals(ca.notes[ni].midi, cb.notes[ni].midi)
                    assertEquals(ca.notes[ni].velocity, cb.notes[ni].velocity, 0.0f)
                }
            }
        }
        assertEquals(project.blocks.size, loaded.blocks.size)
        for (bi in project.blocks.indices) {
            assertEquals(project.blocks[bi].patternIndex, loaded.blocks[bi].patternIndex)
            assertEquals(project.blocks[bi].startBar, loaded.blocks[bi].startBar)
        }
        assertEquals(project.vocalClips.size, loaded.vocalClips.size)
        for (vi in project.vocalClips.indices) {
            val a = project.vocalClips[vi]
            val b = loaded.vocalClips[vi]
            assertEquals(a.fileName, b.fileName)
            assertEquals(a.startBar, b.startBar)
            assertEquals(a.preset, b.preset)
            assertEquals(a.volume, b.volume, 0.0f)
            assertEquals(a.params, b.params)
        }
        assertEquals(project.userVocalPresets.size, loaded.userVocalPresets.size)
        for (ui in project.userVocalPresets.indices) {
            val a = project.userVocalPresets[ui]
            val b = loaded.userVocalPresets[ui]
            assertEquals(a.name, b.name)
            assertEquals(a.basePreset, b.basePreset)
            assertEquals(a.params, b.params)
        }
        // Saving the loaded copy must reproduce the identical file.
        assertEquals(ProjectIO.save(project), ProjectIO.save(loaded))
    }

    @Test
    fun everyVocalPresetSoundsDifferent() {
        val input = whisperLike(1.5)
        val outputs = VocalPreset.values().map { preset ->
            preset to VocalChain.process(input, SAMPLE_RATE, preset)
        }
        for ((preset, out) in outputs) {
            assertTrue("$preset silent", rmsOf(out) > 0.005)
            assertTrue("$preset clipped", peakOf(out) <= 0.99f)
            val params = VocalChain.paramsFor(preset)
            for (v in listOf(params.cluster, params.grit, params.metal,
                params.space, params.monster, params.words)) {
                assertTrue("$preset macro out of range: $v", v in 0f..1f)
            }
        }
        // No hollow presets: every pair must differ audibly.
        for (i in outputs.indices) {
            for (j in i + 1 until outputs.size) {
                val a = outputs[i].second
                val b = outputs[j].second
                val n = minOf(a.size, b.size)
                var diff = 0.0
                for (k in 0 until n) {
                    val d = (a[k] - b[k]).toDouble()
                    diff += d * d
                }
                val diffRms = sqrt(diff / n)
                assertTrue(
                    "${outputs[i].first} vs ${outputs[j].first} too similar: $diffRms",
                    diffRms > 0.008
                )
            }
        }
    }

    @Test
    fun clipParamsActuallyChangeTheSound() {
        val demo = DemoProject.create()
        val whisper = whisperLike(2.0)
        val audio = mapOf("vox.wav" to whisper)
        demo.vocalClips.add(VocalClip("vox.wav", 0, VocalPreset.CLASSIC_HELLEKTRO, 0.9f,
            VocalParams(cluster = 0f, grit = 0f, metal = 0f, space = 0f, monster = 0f, words = 0f)))
        val tame = Engine.renderVocalStem(demo, audio)
        demo.vocalClips[0].params =
            VocalParams(cluster = 1f, grit = 1f, metal = 1f, space = 0.5f, monster = 1f, words = 0f)
        val wild = Engine.renderVocalStem(demo, audio)
        val n = minOf(tame.size, wild.size)
        var diff = 0.0
        for (i in 0 until n) {
            val d = (tame[i] - wild[i]).toDouble()
            diff += d * d
        }
        assertTrue("clip params made no difference", sqrt(diff / n) > 0.02)
    }

    @Test
    fun midiExportSongAndPattern() {
        val demo = DemoProject.create()
        val song = MidiExport.exportSong(demo)
        assertEquals("MThd", String(song, 0, 4, Charsets.US_ASCII))
        val info = MidiExport.readInfo(song)
        assertEquals(1, info.format)
        assertEquals(480, info.ppq)
        assertTrue("tracks ${info.trackCount}", info.trackCount >= 5)
        assertTrue("note-ons ${info.noteOnCount}", info.noteOnCount > 100)
        assertEquals(140.0, info.tempoBpm, 0.5)
        assertTrue("track names ${info.trackNames}",
            info.trackNames.any { it.endsWith("Club Kick") } && info.trackNames.any { it.endsWith("Hellektro Bass") })

        val pattern = MidiExport.exportPattern(demo, 0)
        val pInfo = MidiExport.readInfo(pattern)
        assertEquals(1, pInfo.format)
        assertTrue(pInfo.noteOnCount > 20)
        assertTrue(pInfo.noteOnCount < info.noteOnCount)
    }

    @Test
    fun stemsMatchSongLengthAndIsolateChannels() {
        val demo = DemoProject.create()
        val whisper = whisperLike(2.0)
        demo.vocalClips.add(VocalClip("vox.wav", 0, VocalPreset.CLASSIC_HELLEKTRO, 0.9f))
        val audio = mapOf("vox.wav" to whisper)
        val full = Engine.renderProject(demo, audio)

        val kick = Engine.renderStem(demo, InstrumentId.KICK, audio)
        val bass = Engine.renderStem(demo, InstrumentId.BASS, audio)
        val lead = Engine.renderStem(demo, InstrumentId.LEAD, audio)
        val vocal = Engine.renderVocalStem(demo, audio)
        for ((name, stem) in listOf("kick" to kick, "bass" to bass,
            "lead" to lead, "vocal" to vocal)) {
            assertEquals("$name stem length", full.size, stem.size)
            assertTrue("$name stem silent", rmsOf(stem) > 0.005)
            assertTrue("$name stem clipped", peakOf(stem) <= 0.99f)
        }
        // Kick stem must not contain the vocal, vocal stem must not contain kick:
        // compare against renders without the other element.
        val demoNoVox = DemoProject.create()
        val kickNoVoxProject = Engine.renderStem(demoNoVox, InstrumentId.KICK)
        var diff = 0.0
        for (i in kick.indices) {
            val d = (kick[i] - kickNoVoxProject[i]).toDouble()
            diff += d * d
        }
        assertTrue("kick stem leaked vocal", sqrt(diff / kick.size) < 0.0001)

        val emptyVocal = Engine.renderVocalStem(DemoProject.create(), audio)
        assertTrue("vocal stem without clips should be silent",
            rmsOf(emptyVocal) < 0.0001)
    }
}
