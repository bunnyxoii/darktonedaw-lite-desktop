package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

/**
 * DJ Decks on PC/Linux (3.31, Dec 20 2026): decks + synth in
 * the free StaticBlack DAW. Engine-level, headless: load,
 * render, scratch, cues, sync, EQ/filter, crossfader, record
 * separation, empty/corrupt/silent refusals, 8-minute cap,
 * project untouched, and combinations.
 */
class DjDecksPc331Test {

    private fun toneTrack(
        name: String = "Tone", seconds: Double = 4.0,
        freq: Double = 220.0, bpm: Double? = 120.0,
        estimated: Boolean = false
    ): DjTrack {
        val frames = (seconds * SAMPLE_RATE).toInt()
        val stereo = FloatArray(frames * 2) { i ->
            (sin(2 * Math.PI * freq * (i / 2) / SAMPLE_RATE) *
                0.4).toFloat()
        }
        return DjTrack(name, DjSourceKind.EXPORT, stereo,
            bpm = bpm, bpmEstimated = estimated)
    }

    private fun clickStereo(bpm: Double, seconds: Double = 12.0):
        FloatArray {
        val frames = (seconds * SAMPLE_RATE).toInt()
        val stereo = FloatArray(frames * 2)
        val beatFrames = (60.0 / bpm * SAMPLE_RATE).toInt()
        var at = 0
        while (at < frames) {
            for (i in 0 until 2000) {
                if (at + i < frames) {
                    val v = (0.8 * (1.0 - i / 2000.0)).toFloat()
                    stereo[(at + i) * 2] = v
                    stereo[(at + i) * 2 + 1] = v
                }
            }
            at += beatFrames
        }
        return stereo
    }

    private fun shortsOf(stereo: FloatArray): ShortArray =
        ShortArray(stereo.size) {
            (stereo[it].coerceIn(-1f, 1f) * 32767).toInt().toShort()
        }

    @Test fun controlsPinned() {
        for (c in listOf(
            "exitDj", "loadDeckA", "loadDeckB", "ejectA", "ejectB",
            "playPauseA", "playPauseB", "cueA", "cueB",
            "setCueA", "setCueB", "stopA", "stopB",
            "tempoA", "tempoB", "pitchA", "pitchB",
            "syncA", "syncB", "nudgeBackA", "nudgeForwardA",
            "nudgeBackB", "nudgeForwardB",
            "bendSlowA", "bendFastA", "bendSlowB", "bendFastB",
            "scratchPlatterA", "scratchPlatterB",
            "volumeA", "volumeB",
            "eqLowA", "eqMidA", "eqHighA",
            "eqLowB", "eqMidB", "eqHighB",
            "filterA", "filterB", "loopA", "loopB",
            "seekA", "seekB", "crossfader", "masterVolume",
            "hotCueA1", "hotCueA2", "hotCueA3", "hotCueA4",
            "hotCueB1", "hotCueB2", "hotCueB3", "hotCueB4",
            "stopBoth", "recordDjMix"
        )) assertTrue(c, c in DjMixer.CONTROLS)
        assertEquals(DjMixer.CONTROLS.size,
            DjMixer.CONTROLS.toSet().size)
    }

    @Test fun loadPlayPauseStopCueSeekNudge() {
        val mixer = DjMixer()
        assertFalse(mixer.deckA.play())
        assertFalse(mixer.deckA.cueButton())
        mixer.deckA.load(toneTrack(seconds = 8.0))
        assertTrue(mixer.deckA.play())
        val out = mixer.renderBlock(SAMPLE_RATE / 2)
        assertTrue(DjMixer.rms(out) > 0.01)
        assertTrue(mixer.deckA.positionSec > 0.3)
        mixer.deckA.pause()
        val pos = mixer.deckA.positionFrames
        mixer.renderBlock(SAMPLE_RATE / 2)
        assertEquals(pos, mixer.deckA.positionFrames, 0.001)
        mixer.deckA.setCueHere()
        mixer.deckA.play(); mixer.renderBlock(4800)
        mixer.deckA.stop()
        assertFalse(mixer.deckA.playing)
        assertEquals(pos, mixer.deckA.positionFrames, 0.001)
        assertTrue(mixer.deckA.cueButton())
        assertTrue(mixer.deckA.playing)
        mixer.renderBlock(4800)
        assertTrue(mixer.deckA.cueButton())
        assertFalse(mixer.deckA.playing)
        // Seek + ±5s nudge clamp at both ends.
        mixer.deckA.seekFraction(0.5)
        assertEquals(4.0, mixer.deckA.positionSec, 0.01)
        mixer.deckA.nudgeSeconds(5.0)
        assertEquals(8.0, mixer.deckA.positionSec, 0.01)
        mixer.deckA.nudgeSeconds(-5.0)
        assertEquals(3.0, mixer.deckA.positionSec, 0.01)
        mixer.deckA.nudgeSeconds(-99.0)
        assertEquals(0.0, mixer.deckA.positionSec, 0.001)
        mixer.deckA.seekSeconds(2.5)
        assertEquals(2.5, mixer.deckA.positionSec, 0.01)
    }

    @Test fun hotCuesSetJumpClearLoadEject() {
        val deck = DjDeck("Deck A")
        assertTrue(deck.hotCueButton(0).contains("empty"))
        assertNull(deck.hotCue(0))
        deck.load(toneTrack(seconds = 8.0))
        deck.seekSeconds(2.0)
        assertTrue(deck.hotCueButton(0).contains("set"))
        assertEquals(2.0 * SAMPLE_RATE, deck.hotCue(0)!!, 1.0)
        deck.seekSeconds(5.0); deck.setHotCue(1)
        deck.pause()
        assertTrue(deck.hotCueButton(0).contains("jumped"))
        assertTrue(deck.playing)
        assertEquals(2.0, deck.positionSec, 0.01)
        assertTrue(deck.clearHotCue(0).contains("cleared"))
        assertNull(deck.hotCue(0)); assertNotNull(deck.hotCue(1))
        assertTrue(deck.clearHotCue(0).contains("already"))
        assertTrue(deck.hotCueButton(9).contains("4 hot cues"))
        assertTrue(deck.clearHotCue(-1).contains("4 hot cues"))
        deck.load(toneTrack()); assertNull(deck.hotCue(1))
        deck.seekSeconds(1.0); deck.setHotCue(2); deck.eject()
        assertNull(deck.hotCue(2)); assertNull(deck.track)
    }

    @Test fun scratchEmptySilentAndMovesBothWays() {
        val mixer = DjMixer()
        mixer.deckA.scratchVelocity = 2.0
        mixer.deckB.scratchVelocity = -3.0
        assertFalse(mixer.anyPlaying)
        assertTrue(mixer.renderDeckBlock(4096).all { it == 0f })
        val deck = DjDeck("Deck A")
        deck.load(toneTrack(seconds = 8.0))
        deck.seekSeconds(4.0)
        deck.scratchVelocity = -2.0
        val out = FloatArray(4800 * 2)
        deck.renderInto(out, 4800, 1f)
        assertTrue(deck.positionSec < 4.0)
        assertTrue(DjMixer.rms(out) > 0.001)
        deck.scratchVelocity = 2.0
        deck.renderInto(FloatArray(4800 * 2), 4800, 1f)
        assertTrue(deck.positionSec > 3.7)
        // Eject/stop end a held scratch and bend.
        deck.bendFactor = 1.08
        deck.stop()
        assertNull(deck.scratchVelocity)
        assertEquals(1.0, deck.bendFactor, 0.0)
        deck.scratchVelocity = 1.0; deck.eject()
        assertNull(deck.scratchVelocity)
    }

    @Test fun bendHoldChangesRate() {
        fun moved(bend: Double): Double {
            val d = DjDeck("Deck A")
            d.load(toneTrack(seconds = 8.0)); d.play()
            d.bendFactor = bend
            d.renderInto(FloatArray(48000 * 2), 48000, 1f)
            return d.positionSec
        }
        assertEquals(1.0, moved(1.0), 0.01)
        assertTrue(moved(1.08) > 1.05)
        assertTrue(moved(0.92) < 0.95)
    }

    @Test fun crossfaderMasterVolume() {
        val mixer = DjMixer()
        mixer.deckA.load(toneTrack(freq = 110.0))
        mixer.deckB.load(toneTrack(freq = 880.0))
        mixer.deckA.play(); mixer.deckB.play()
        mixer.crossfader = -1f
        val (ga, gb) = mixer.crossfadeGains()
        assertTrue(ga > 0.99f && gb < 0.01f)
        mixer.crossfader = 1f
        val (ga2, gb2) = mixer.crossfadeGains()
        assertTrue(gb2 > 0.99f && ga2 < 0.01f)
        mixer.crossfader = Float.NaN
        assertEquals(0f, mixer.crossfader)
        // Master at zero is silent; deck volume scales.
        mixer.masterVolume = 0f
        assertTrue(mixer.renderBlock(8192).all { it == 0f })
        mixer.masterVolume = 0.9f
        mixer.deckA.volume = 0f; mixer.deckB.volume = 0f
        // Gain ramp settles to silence.
        mixer.renderBlock(48000)
        assertTrue(DjMixer.rms(mixer.renderBlock(8192)) < 0.001)
    }

    @Test fun eqAndFilterChangeSound() {
        fun rmsWith(setup: (DjDeck) -> Unit): Double {
            val m = DjMixer()
            m.deckA.load(toneTrack(freq = 60.0, seconds = 2.0))
            setup(m.deckA); m.deckA.play()
            m.renderBlock(24000) // settle filters/ramp
            return DjMixer.rms(m.renderBlock(24000))
        }
        val flat = rmsWith { }
        val bassCut = rmsWith { it.eqLowDb = -24f }
        assertTrue("flat=$flat bassCut=$bassCut", bassCut < flat * 0.6)
        fun rmsHigh(setup: (DjDeck) -> Unit): Double {
            val m = DjMixer()
            m.deckA.load(toneTrack(freq = 8000.0, seconds = 2.0))
            setup(m.deckA); m.deckA.play()
            m.renderBlock(24000)
            return DjMixer.rms(m.renderBlock(24000))
        }
        val lpClosed = rmsHigh { it.filter = -1f }
        assertTrue("lp=$lpClosed", lpClosed < rmsHigh { } * 0.6)
        // Highpass closed (8 kHz) on a 500 Hz tone: gone.
        val mHp = DjMixer()
        mHp.deckA.load(toneTrack(freq = 500.0, seconds = 2.0))
        mHp.deckA.filter = 1f; mHp.deckA.play()
        mHp.renderBlock(24000)
        val hpClosed = DjMixer.rms(mHp.renderBlock(24000))
        assertTrue("hp=$hpClosed", hpClosed < 0.02)
        val trebleCut = rmsHigh { it.eqHighDb = -24f }
        assertTrue(trebleCut < rmsHigh { } * 0.8)
        // Mid cut on a 1 kHz tone.
        fun rmsMid(setup: (DjDeck) -> Unit): Double {
            val m = DjMixer()
            m.deckA.load(toneTrack(freq = 1000.0, seconds = 2.0))
            setup(m.deckA); m.deckA.play(); m.renderBlock(24000)
            return DjMixer.rms(m.renderBlock(24000))
        }
        assertTrue(rmsMid { it.eqMidDb = -24f } < rmsMid { } * 0.7)
    }

    @Test fun tempoVinylAndPitchSeparate() {
        val deck = DjDeck("Deck A")
        deck.load(toneTrack(seconds = 8.0, bpm = 120.0))
        deck.tempoPercent = 10.0
        assertEquals(132.0, deck.effectiveBpm!!, 0.01)
        deck.play()
        deck.renderInto(FloatArray(48000 * 2), 48000, 1f)
        assertEquals(1.1, deck.positionSec, 0.01)
        deck.tempoPercent = 999.0
        assertEquals(50.0, deck.tempoPercent, 0.0)
        deck.tempoPercent = Double.NaN
        assertEquals(0.0, deck.tempoPercent, 0.0)
        // Pitch alone: position rate unchanged, sound finite.
        val m = DjMixer()
        m.deckA.load(toneTrack(seconds = 4.0))
        m.deckA.pitchSemitones = 12.0; m.deckA.play()
        val out = m.renderBlock(48000)
        assertTrue(out.all { it.isFinite() })
        assertEquals(1.0, m.deckA.positionSec, 0.01)
        m.deckA.pitchSemitones = -99.0
        assertEquals(-12.0, m.deckA.pitchSemitones, 0.0)
    }

    @Test fun loopWrapsAndLoadClearsLoop() {
        val deck = DjDeck("Deck B")
        deck.load(toneTrack(seconds = 1.0))
        deck.loop = true; deck.play()
        deck.renderInto(FloatArray(SAMPLE_RATE * 3 * 2),
            SAMPLE_RATE * 3, 1f)
        assertTrue(deck.playing)
        deck.load(toneTrack(seconds = 1.0))
        assertFalse(deck.loop)
        deck.play()
        deck.renderInto(FloatArray(SAMPLE_RATE * 3 * 2),
            SAMPLE_RATE * 3, 1f)
        assertFalse(deck.playing)
    }

    @Test fun syncAndBpmHonesty() {
        val exact = toneTrack(bpm = 140.0)
        assertTrue(exact.describe().contains("140 BPM"))
        assertFalse(exact.describe().contains("estimated"))
        val est = toneTrack(bpm = 128.0, estimated = true)
        assertTrue(est.describe().contains("about 128 BPM"))
        assertTrue(est.describe().contains("estimated"))
        assertTrue(toneTrack(bpm = null).describe()
            .contains("BPM unknown"))
        val a = DjDeck("Deck A"); val b = DjDeck("Deck B")
        a.load(toneTrack(bpm = 120.0, estimated = true))
        b.load(toneTrack(bpm = 126.0))
        val words = a.syncTo(b)
        assertTrue(words, words.contains("estimated"))
        assertEquals(5.0, a.tempoPercent, 0.01)
        a.load(toneTrack(bpm = 120.0)); b.load(toneTrack(bpm = 126.0))
        assertFalse(a.syncTo(b).contains("estimated"))
        a.load(toneTrack(bpm = null))
        val before = a.tempoPercent
        assertTrue(a.syncTo(b).contains("needs a BPM"))
        assertEquals(before, a.tempoPercent, 0.0)
        a.load(toneTrack(bpm = 60.0)); b.load(toneTrack(bpm = 180.0))
        assertTrue(a.syncTo(b).contains("as far as it goes"))
        assertEquals(50.0, a.tempoPercent, 0.0)
    }

    @Test fun bpmEstimateFromClicksNotSilence() {
        for (bpm in listOf(90.0, 120.0, 140.0)) {
            val est = DjTracks.estimateBpm(clickStereo(bpm))
            assertNotNull("bpm $bpm", est)
            assertTrue("bpm $bpm est ${est!!.first}",
                abs(est.first - bpm) < 6.0)
        }
        assertNull(DjTracks.estimateBpm(FloatArray(48000 * 2 * 4)))
        assertNull(DjTracks.estimateBpm(FloatArray(100)))
        val track = DjTracks.fromStereo("clicks.wav",
            clickStereo(128.0), DjSourceKind.EXPORT)
        assertTrue(track.bpmEstimated)
        assertTrue(track.describe().contains("estimated"))
    }

    @Test fun capEmptySilentCorruptRefusals() {
        val tooLong = FloatArray(
            (DjTracks.MAX_FRAMES + SAMPLE_RATE) * 2) { 0.1f }
        try {
            DjTracks.fromStereo("long.wav", tooLong,
                DjSourceKind.EXPORT, estimateBpm = false)
            fail("too long accepted")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("8 minutes"))
            assertTrue(e.message!!.contains("Nothing changed"))
        }
        val atCap = DjTracks.fromStereo("cap.wav",
            FloatArray(DjTracks.MAX_FRAMES * 2) { 0.01f },
            DjSourceKind.EXPORT, estimateBpm = false)
        assertEquals(480.0, atCap.durationSec, 0.1)
        for ((name, audio) in listOf(
            "empty.wav" to FloatArray(0),
            "silent.wav" to FloatArray(96000)
        )) {
            try {
                DjTracks.fromStereo(name, audio, DjSourceKind.EXPORT)
                fail("$name accepted")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!,
                    e.message!!.contains("no sound") ||
                        e.message!!.contains("silent"))
                assertTrue(e.message!!.contains("Nothing changed"))
            }
        }
        try {
            DjTracks.fromVocal("silent take", FloatArray(48000))
            fail("silent vocal accepted")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("silent"))
        }
        // Corrupt WAV bytes: plain refusal, no crash.
        try {
            DjTracks.fromWavBytes("broken.wav",
                byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8),
                DjSourceKind.EXPORT)
            fail("corrupt wav accepted")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.isNotBlank())
        }
        // A real WAV round-trips onto a deck.
        val tone = toneTrack(seconds = 1.0)
        val wav = WavIO.writeInterleaved(tone.stereo, 48000, 2)
        val back = DjTracks.fromWavBytes("tone.wav", wav,
            DjSourceKind.EXPORT)
        assertEquals(1.0, back.durationSec, 0.05)
    }

    @Test fun libraryOrderingKindsAndLabels() {
        val items = listOf(
            DjLibraryItem("z.wav", DjSourceKind.RECENT, modifiedMs = 9),
            DjLibraryItem("a.wav", DjSourceKind.VOCAL, modifiedMs = 1),
            DjLibraryItem("new.wav", DjSourceKind.VOCAL, modifiedMs = 5),
            DjLibraryItem("song", DjSourceKind.CURRENT_SONG),
            DjLibraryItem("exp.wav", DjSourceKind.EXPORT),
            DjLibraryItem("saved", DjSourceKind.SAVED_SONG),
            DjLibraryItem("s.wav", DjSourceKind.SAMPLE),
            DjLibraryItem("c.wav", DjSourceKind.CLIP)
        )
        assertEquals(
            listOf("song", "saved", "new.wav", "a.wav",
                "exp.wav", "s.wav", "c.wav", "z.wav"),
            DjLibrary.ordered(items).map { it.name })
        assertEquals(DjSourceKind.SAVED_SONG,
            DjLibrary.kindForFolder("songs", "x.json"))
        assertEquals(DjSourceKind.SAVED_SONG,
            DjLibrary.kindForFolder("projects", "x.json"))
        assertEquals(DjSourceKind.VOCAL,
            DjLibrary.kindForFolder("vocals", "x.wav"))
        assertEquals(DjSourceKind.EXPORT,
            DjLibrary.kindForFolder("exports", "x.wav"))
        assertEquals(DjSourceKind.SAMPLE,
            DjLibrary.kindForFolder("samples", "x.wav"))
        assertEquals(DjSourceKind.CLIP,
            DjLibrary.kindForFolder("clips", "x.wav"))
        assertEquals(DjSourceKind.RECENT,
            DjLibrary.kindForFolder("Downloads", "x.wav"))
        assertTrue(DjLibrary.isDeckAudio("a.WAV"))
        assertFalse(DjLibrary.isDeckAudio("a.json"))
        assertTrue(items[3].pickerLabel.contains("This song"))
    }

    @Test fun recordSeparationDecksOnlyVsWholeMix() {
        // Same ordering as the PC audio thread: whole-mix
        // capture takes the song lane BEFORE decks are added;
        // DJ capture takes the deck block only. Neither leaks.
        val mixer = DjMixer()
        mixer.deckA.load(toneTrack(freq = 220.0))
        mixer.deckA.play()
        val whole = MixCapture(); whole.start()
        val djCap = MixCapture(); djCap.start()
        repeat(4) {
            val song = FloatArray(4096 * 2) { 0.9f }
            whole.addBlock(shortsOf(song))
            val deckBlock = mixer.renderDeckBlock(4096)
            djCap.addBlock(shortsOf(deckBlock))
            // Heard output is song + decks (not captured whole).
            val heard = FloatArray(4096 * 2) { song[it] + deckBlock[it] }
            assertTrue(heard.any { abs(it - 0.9f) > 0.01f })
        }
        val wholeSaved = whole.stopToStereoFloat()
        val djSaved = djCap.stopToStereoFloat()
        assertEquals(4096 * 2 * 4, wholeSaved.size)
        assertEquals(4096 * 2 * 4, djSaved.size)
        // Whole mix is the constant song lane: no deck tone.
        assertTrue(wholeSaved.all { abs(it - 0.9f) < 0.01f })
        // DJ mix is the deck tone: no 0.9 song offset.
        assertTrue(DjMixer.rms(djSaved) > 0.01)
        var mean = 0.0; for (v in djSaved) mean += v
        assertTrue(abs(mean / djSaved.size) < 0.05)
        // Paused decks record silence gaps (timing kept).
        mixer.stopBoth()
        val cap2 = MixCapture(); cap2.start()
        cap2.addBlock(shortsOf(mixer.renderDeckBlock(1024)))
        val silence = cap2.stopToStereoFloat()
        assertEquals(2048, silence.size)
        assertTrue(silence.all { it == 0f })
    }

    @Test fun fromSongAndVocalProjectUntouched() {
        val p = DemoProject.create()
        val before = ProjectIO.save(p)
        val track = DjTracks.fromSong(p)
        assertTrue(track.frames > 0)
        assertEquals(p.bpm, track.bpm!!, 0.01)
        assertFalse(track.bpmEstimated)
        val mixer = DjMixer()
        mixer.deckA.load(track); mixer.deckA.play()
        assertTrue(DjMixer.rms(mixer.renderBlock(24000)) > 0.001)
        mixer.deckA.scratchVelocity = -1.0
        mixer.renderDeckBlock(8192)
        mixer.stopBoth(); mixer.deckA.eject()
        assertEquals(before, ProjectIO.save(p))
        // Empty song refused plainly.
        try {
            DjTracks.fromSong(Project())
            fail("empty song accepted")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("no sound"))
            assertTrue(e.message!!.contains("Nothing changed"))
        }
        // Vocal mono becomes stereo on the deck.
        val mono = FloatArray(48000) {
            (sin(2 * Math.PI * 330 * it / 48000.0) * 0.4).toFloat()
        }
        val vocal = DjTracks.fromVocal("take", mono)
        assertEquals(48000, vocal.frames)
        assertEquals(vocal.stereo[0], vocal.stereo[1], 0.0f)
        assertEquals(before, ProjectIO.save(p))
    }

    @Test fun corruptValuesStayFinite() {
        val mixer = DjMixer()
        val dirty = FloatArray(48000 * 2) { i ->
            when (i % 997) {
                0 -> Float.NaN
                1 -> Float.POSITIVE_INFINITY
                2 -> 1e30f
                else -> 0.3f
            }
        }
        mixer.deckA.load(DjTracks.fromStereo("dirty.wav", dirty,
            DjSourceKind.EXPORT, estimateBpm = false))
        mixer.deckA.volume = Float.NaN
        mixer.deckA.eqLowDb = Float.POSITIVE_INFINITY
        mixer.deckA.filter = Float.NaN
        mixer.masterVolume = Float.NaN
        mixer.deckA.play()
        assertTrue(mixer.renderDeckBlock(8192).all { it.isFinite() })
        mixer.deckA.seekFraction(Double.NaN)
        mixer.deckA.seekSeconds(Double.POSITIVE_INFINITY)
        mixer.deckA.nudgeSeconds(Double.NaN)
        mixer.deckA.bendFactor = Double.NaN
        mixer.deckA.scratchVelocity = Double.NaN
        assertTrue(mixer.deckA.positionFrames.isFinite())
        assertTrue(mixer.renderBlock(-5).isEmpty())
        assertTrue(mixer.renderDeckBlock(Int.MAX_VALUE).size <=
            SAMPLE_RATE * 60 * 2)
    }

    @Test fun comboEverythingTogether() {
        // Both decks, every shaping control at once, scratch +
        // hot cue + sync + loop + crossfader sweep + capture,
        // while a song render happens beside it: project and
        // pattern bytes unchanged, output finite and audible.
        val p = DemoProject.create()
        val before = ProjectIO.save(p)
        val mixer = DjMixer()
        mixer.deckA.load(DjTracks.fromSong(p))
        mixer.deckB.load(DjTracks.fromStereo("clicks.wav",
            clickStereo(140.0, 8.0), DjSourceKind.EXPORT))
        mixer.deckA.seekSeconds(1.0); mixer.deckA.setCueHere()
        mixer.deckA.setHotCue(0)
        mixer.deckB.seekSeconds(2.0); mixer.deckB.setHotCue(3)
        val syncWords = mixer.deckB.syncTo(mixer.deckA)
        assertTrue(syncWords.isNotBlank())
        for (d in listOf(mixer.deckA, mixer.deckB)) {
            d.volume = 1.0f; d.pitchSemitones = 3.0
            d.eqLowDb = 6f; d.eqMidDb = -6f; d.eqHighDb = 6f
            d.filter = -0.4f; d.loop = true; d.play()
        }
        val cap = MixCapture(); cap.start()
        var heard = 0.0
        for (step in 0 until 20) {
            mixer.crossfader = -1f + step * 0.1f
            if (step == 5) mixer.deckA.scratchVelocity = -2.0
            if (step == 8) mixer.deckA.scratchVelocity = null
            if (step == 10) mixer.deckB.bendFactor = 1.08
            if (step == 12) mixer.deckB.bendFactor = 1.0
            if (step == 14) mixer.deckA.hotCueButton(0)
            val block = mixer.renderDeckBlock(4096)
            assertTrue(block.all { it.isFinite() })
            cap.addBlock(shortsOf(block))
            heard += DjMixer.rms(block)
        }
        val saved = cap.stopToStereoFloat()
        assertEquals(20 * 4096 * 2, saved.size)
        assertTrue(heard > 0.1)
        assertTrue(DjMixer.rms(saved) > 0.001)
        // Song still renders the same beside the decks.
        val songAudio = Engine.renderProject(p)
        assertTrue(songAudio.any { abs(it) > 0.01f })
        mixer.stopBoth()
        assertFalse(mixer.anyPlaying)
        assertEquals(before, ProjectIO.save(p))
    }

    @Test fun comboLoadReplaceWhilePlaying() {
        val mixer = DjMixer()
        mixer.deckA.load(toneTrack(freq = 110.0, seconds = 2.0))
        mixer.deckA.play(); mixer.renderBlock(8192)
        // Loading a new track mid-play: paused at top, no crash,
        // old loop/hot cues gone.
        mixer.deckA.loop = true; mixer.deckA.setHotCue(0)
        mixer.deckA.load(toneTrack(freq = 440.0, seconds = 2.0))
        assertFalse(mixer.deckA.playing)
        assertFalse(mixer.deckA.loop)
        assertNull(mixer.deckA.hotCue(0))
        assertEquals(0.0, mixer.deckA.positionSec, 0.001)
        mixer.deckA.play()
        assertTrue(DjMixer.rms(mixer.renderBlock(8192)) > 0.01)
        // Eject the playing deck while the other keeps going.
        mixer.deckB.load(toneTrack(freq = 330.0, seconds = 2.0))
        mixer.deckB.play(); mixer.deckA.eject()
        assertTrue(mixer.anyPlaying)
        assertTrue(DjMixer.rms(mixer.renderBlock(8192)) > 0.01)
    }

    @Test fun waveformPeaksAndPosition() {
        val track = toneTrack(seconds = 4.0)
        val peaks = track.peaks(100)
        assertEquals(100, peaks.size)
        assertTrue(peaks.all { it in 0f..1f })
        assertTrue(peaks.max() > 0.3f)
        assertEquals(1, track.peaks(0).size)
        assertTrue(track.peaks(99999).size <= 4096)
        // Quiet second half shows smaller peaks.
        val stereo = FloatArray(48000 * 2 * 2) { i ->
            if (i < 48000 * 2) 0.8f else 0.05f
        }
        val p2 = DjTrack("x", DjSourceKind.EXPORT, stereo).peaks(10)
        assertTrue(p2[0] > p2[9] * 4)
    }

    @Test fun loopInOutBeatLoopBeatJump() {
        val deck = DjDeck("Deck A")
        assertTrue(deck.setLoopInHere().contains("empty"))
        assertTrue(deck.setBeatLoop(4.0).contains("empty"))
        assertTrue(deck.jumpBeats(4.0).contains("empty"))
        deck.load(toneTrack(seconds = 16.0, bpm = 120.0))
        deck.seekSeconds(2.0)
        assertTrue(deck.setLoopInHere().contains("loop in"))
        // Out before in refused plainly.
        assertTrue(deck.setLoopOutHere().contains("after loop in"))
        deck.seekSeconds(4.0)
        assertTrue(deck.setLoopOutHere().contains("looping"))
        assertTrue(deck.loop)
        deck.play()
        deck.renderInto(FloatArray(48000 * 5 * 2), 48000 * 5, 1f)
        // Wrapped inside 2..4 s, still playing.
        assertTrue(deck.playing)
        assertTrue(deck.positionSec in 2.0..4.05)
        assertTrue(deck.clearLoopPoints().contains("cleared"))
        assertFalse(deck.loop)
        // Beat loop 4 beats at 120 BPM = 2 s.
        deck.seekSeconds(1.0)
        assertTrue(deck.setBeatLoop(4.0).contains("4-beat"))
        assertEquals(2.0,
            (deck.loopOutFrames - deck.loopInFrames) / SAMPLE_RATE,
            0.01)
        // Beat jump ±4 beats = ±2 s at 120 BPM.
        deck.clearLoopPoints(); deck.seekSeconds(8.0)
        assertTrue(deck.jumpBeats(4.0).contains("+4"))
        assertEquals(10.0, deck.positionSec, 0.01)
        deck.jumpBeats(-8.0)
        assertEquals(6.0, deck.positionSec, 0.01)
        // Unknown BPM: plain refusals, position unchanged.
        deck.load(toneTrack(seconds = 8.0, bpm = null))
        deck.seekSeconds(3.0)
        assertTrue(deck.setBeatLoop(4.0).contains("need a BPM"))
        assertTrue(deck.jumpBeats(1.0).contains("needs a BPM"))
        assertEquals(3.0, deck.positionSec, 0.01)
        // Estimated BPM labelled in beat words.
        deck.load(toneTrack(seconds = 16.0, bpm = 120.0,
            estimated = true))
        deck.seekSeconds(1.0)
        assertTrue(deck.setBeatLoop(2.0).contains("estimated"))
        assertTrue(deck.jumpBeats(1.0).contains("estimated"))
        // Not enough track left.
        deck.seekSeconds(15.5)
        assertTrue(deck.setBeatLoop(8.0)
            .contains("Not enough track"))
    }

    @Test fun trimGainAndFxAudible() {
        fun rmsWith(setup: (DjDeck) -> Unit): Double {
            val m = DjMixer()
            m.deckA.load(toneTrack(freq = 440.0, seconds = 3.0))
            setup(m.deckA); m.deckA.play()
            m.renderBlock(24000)
            return DjMixer.rms(m.renderBlock(24000))
        }
        val flat = rmsWith { }
        assertTrue(rmsWith { it.trimDb = -24f } < flat * 0.2)
        assertTrue(rmsWith { it.trimDb = 12f } > flat * 1.5)
        // Echo keeps sounding after the deck pauses? No: echo
        // tail is inside the deck render; while playing it
        // thickens (rms changes) and stays finite.
        val echo = rmsWith { it.fxEcho = 1f }
        assertTrue(echo.isFinite() && abs(echo - flat) > 0.005)
        val flanger = rmsWith { it.fxFlanger = 1f }
        assertTrue(flanger.isFinite() && flanger > 0.01)
        val crush = rmsWith { it.fxCrush = 1f }
        assertTrue(crush.isFinite() && crush > 0.01)
        // Crush quantises: few distinct levels.
        val m = DjMixer()
        m.deckA.load(toneTrack(freq = 440.0, seconds = 2.0))
        m.deckA.fxCrush = 1f; m.deckA.play()
        m.renderBlock(24000)
        val out = m.renderBlock(8192)
        val rounded = out.map { Math.round(it * 200) }.toSet()
        assertTrue("levels=${rounded.size}", rounded.size < 60)
        // Nonsense FX values clamp.
        m.deckA.fxEcho = Float.NaN
        assertEquals(0f, m.deckA.fxEcho)
        m.deckA.trimDb = Float.POSITIVE_INFINITY
        assertEquals(0f, m.deckA.trimDb)
    }

    @Test fun crossfaderCurveAndPreviewCue() {
        val mixer = DjMixer()
        mixer.deckA.load(toneTrack(freq = 220.0))
        mixer.deckB.load(toneTrack(freq = 330.0))
        mixer.crossfader = 0f; mixer.crossfadeCurve = 0f
        val (sa, sb) = mixer.crossfadeGains()
        assertEquals(0.707f, sa, 0.01f); assertEquals(0.707f, sb, 0.01f)
        mixer.crossfadeCurve = 1f
        val (ha, hb) = mixer.crossfadeGains()
        assertTrue(ha > 0.95f && hb > 0.95f)
        mixer.crossfader = 0.5f
        val (ca, cb) = mixer.crossfadeGains()
        assertTrue(ca < 0.1f && cb > 0.9f)
        mixer.crossfadeCurve = Float.NaN
        assertEquals(0f, mixer.crossfadeCurve)
        // Preview: crossfader hard to B, master low, A preview
        // still audible; without preview A is gone.
        fun rmsA(preview: Boolean): Double {
            val m = DjMixer()
            m.deckA.load(toneTrack(freq = 220.0, seconds = 3.0))
            m.crossfader = 1f; m.masterVolume = 0.1f
            m.deckA.preview = preview; m.deckA.play()
            m.renderBlock(24000)
            return DjMixer.rms(m.renderBlock(24000))
        }
        assertTrue(rmsA(false) < 0.001)
        assertTrue(rmsA(true) > 0.05)
    }

    @Test fun samplerCaptureTriggerClear() {
        val mixer = DjMixer()
        assertTrue(mixer.triggerSampler(0).contains("empty"))
        assertTrue(mixer.captureSampler(mixer.deckA, 0)
            .contains("empty"))
        assertTrue(mixer.captureSampler(mixer.deckA, 9)
            .contains("4 sampler pads"))
        mixer.deckA.load(toneTrack(freq = 220.0, seconds = 8.0))
        mixer.deckA.play()
        mixer.renderBlock(48000 * 2)
        val words = mixer.captureSampler(mixer.deckA, 0, 2.0)
        assertTrue(words, words.contains("captured"))
        assertTrue(mixer.samplerPads[0].loaded)
        mixer.stopBoth()
        assertTrue(mixer.triggerSampler(0).contains("playing"))
        assertTrue(mixer.anyPlaying)
        assertTrue(DjMixer.rms(mixer.renderDeckBlock(8192)) > 0.01)
        // Pad ends by itself; stop/clear plain.
        mixer.renderDeckBlock(48000)
        mixer.renderDeckBlock(48000)
        assertFalse(mixer.samplerPads[0].playing)
        mixer.triggerSampler(0)
        assertTrue(mixer.stopSampler(0).contains("stopped"))
        assertTrue(mixer.clearSampler(0).contains("cleared"))
        assertFalse(mixer.samplerPads[0].loaded)
        // Loop-region capture.
        mixer.deckB.load(toneTrack(freq = 330.0, seconds = 8.0,
            bpm = 120.0))
        mixer.deckB.seekSeconds(1.0)
        mixer.deckB.setBeatLoop(4.0)
        assertTrue(mixer.captureSampler(mixer.deckB, 1)
            .contains("captured"))
        val padFrames = mixer.samplerPads[1].stereo!!.size / 2
        assertEquals(2.0, padFrames.toDouble() / SAMPLE_RATE, 0.05)
        // Sampler is in the deck block (DJ recording), and
        // stopBoth stops pads.
        mixer.triggerSampler(1)
        assertTrue(DjMixer.rms(mixer.renderDeckBlock(4096)) > 0.01)
        mixer.stopBoth()
        assertFalse(mixer.anyPlaying)
    }

    @Test fun individualGridVocalPatternStems() {
        val p = DemoProject.create()
        VocalGridRows.ensure(p)
        // A vocal take on vocal row 1 only.
        val mono = FloatArray(48000 * 2) {
            (sin(2 * Math.PI * 330 * it / 48000.0) * 0.4).toFloat()
        }
        val audio = mapOf("vox.wav" to mono)
        val clip = VocalClip("vox.wav", 0, VocalPreset.CLEAN)
        clip.durationSteps = 16.0
        p.vocalClips.add(clip)
        VocalGridRows.moveBlock(p, clip, 0, 0.0)
        val before = ProjectIO.save(p)

        // Grid track stem: a row with notes loads by name.
        val rowIdx = p.patterns[0].channels.indexOfFirst {
            it.notes.isNotEmpty()
        }
        assertTrue(rowIdx >= 0)
        val grid = DjTracks.fromGridTrack(p, rowIdx, audio)
        assertEquals(DjSourceKind.GRID_TRACK, grid.kind)
        assertEquals(p.patterns[0].channels[rowIdx].displayName(),
            grid.name)
        assertEquals(p.bpm, grid.bpm!!, 0.01)
        assertTrue(grid.describe().contains("Grid track"))

        // Vocal track stem: row 1 has the take, row 2 silent.
        val vocal = DjTracks.fromVocalTrack(
            p, p.vocalTracks[0].id, audio)
        assertEquals(DjSourceKind.VOCAL_TRACK, vocal.kind)
        assertEquals(p.vocalTracks[0].name, vocal.name)
        try {
            DjTracks.fromVocalTrack(p, p.vocalTracks[1].id, audio)
            fail("silent vocal track accepted")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("silent") ||
                e.message!!.contains("no sound"))
        }

        // Pattern part loops on its own.
        val part = DjTracks.fromPatternPart(p, 0, audio)
        assertEquals(DjSourceKind.PATTERN_PART, part.kind)
        assertTrue(part.frames > 0)

        // Bad row / track / pattern: plain refusals.
        for (bad in listOf<() -> DjTrack>(
            { DjTracks.fromGridTrack(p, 9999, audio) },
            { DjTracks.fromVocalTrack(p, 9999, audio) },
            { DjTracks.fromPatternPart(p, 9999, audio) }
        )) {
            try { bad(); fail("bad stem accepted") }
            catch (e: IllegalArgumentException) {
                assertTrue(e.message!!.contains("Nothing changed"))
            }
        }
        // Silent grid row refused.
        val empty = Project()
        VocalGridRows.ensure(empty)
        try {
            DjTracks.fromGridTrack(empty, 0)
            fail("silent grid row accepted")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("silent") ||
                e.message!!.contains("no sound"))
        }

        // Left/right: stem on A, vocal stem on B, replace A
        // with the whole song, eject B — project untouched.
        val mixer = DjMixer()
        mixer.deckA.load(grid); mixer.deckB.load(vocal)
        mixer.deckA.play(); mixer.deckB.play()
        assertTrue(DjMixer.rms(mixer.renderBlock(8192)) > 0.001)
        mixer.deckA.load(DjTracks.fromSong(p, audio))
        assertFalse(mixer.deckA.playing)
        assertEquals(DjSourceKind.CURRENT_SONG,
            mixer.deckA.track!!.kind)
        mixer.deckB.eject()
        assertNull(mixer.deckB.track)
        assertEquals(before, ProjectIO.save(p))

        // Browse order: whole song, saved, grid, vocal track,
        // pattern part, then files.
        val items = listOf(
            DjLibraryItem("exp", DjSourceKind.EXPORT),
            DjLibraryItem("part", DjSourceKind.PATTERN_PART),
            DjLibraryItem("voxrow", DjSourceKind.VOCAL_TRACK),
            DjLibraryItem("row", DjSourceKind.GRID_TRACK),
            DjLibraryItem("saved", DjSourceKind.SAVED_SONG),
            DjLibraryItem("song", DjSourceKind.CURRENT_SONG)
        )
        assertEquals(
            listOf("song", "saved", "row", "voxrow", "part", "exp"),
            DjLibrary.ordered(items).map { it.name })
        assertTrue(items[3].pickerLabel.contains("Grid track"))
    }

    @Test fun saveDeckMixToGridEditSaveLoadExport() {
        // Save: deck mix captured, written as WAV where chosen
        // (bytes here), decoded back — the file the grid row
        // and a deck both load from.
        val mixer = DjMixer()
        mixer.deckA.load(toneTrack(freq = 220.0, seconds = 4.0))
        mixer.deckA.play()
        val cap = MixCapture(); cap.start()
        repeat(8) {
            cap.addBlock(shortsOf(mixer.renderDeckBlock(4096)))
        }
        val mixStereo = cap.stopToStereoFloat()
        assertTrue(DjMixer.rms(mixStereo) > 0.01)
        val wavBytes = WavIO.writeInterleaved(mixStereo, 48000, 2)
        val backOnDeck = DjTracks.fromWavBytes(
            "DJ mix.wav", wavBytes, DjSourceKind.EXPORT)
        assertTrue(backOnDeck.frames > 0)

        // Into the grid as a whole-song sample row.
        val p = DemoProject.create()
        VocalGridRows.ensure(p)
        val undoSnapshot = ProjectIO.save(p)
        val patternNotesBefore = p.patterns.map { pat ->
            pat.channels.map { it.notes.size }
        }
        val mono = FloatArray(mixStereo.size / 2) {
            (mixStereo[it * 2] + mixStereo[it * 2 + 1]) / 2f
        }
        val audio = mapOf("DJ mix.wav" to mono)
        val result = DjGridSample.putIntoGrid(
            p, "DJ mix.wav", "DJ mix", mono.size)
        assertTrue(result.track.name.contains("Sample: DJ mix"))
        assertEquals(0.0, result.clip.startStep(p.stepsPerBar), 0.01)
        assertTrue(result.clip.durationSteps > 0)
        // Pattern manual: no pattern block changed.
        assertEquals(patternNotesBefore, p.patterns.map { pat ->
            pat.channels.map { it.notes.size }
        })
        // Plays in the song/export render.
        val exported = Engine.renderProject(p, audio)
        assertTrue(exported.any { abs(it) > 0.01f })
        val rowStem = Engine.renderVocalTrackStem(
            p, result.track.id, audio)
        assertTrue(DjMixer.rms(rowStem) > 0.001)

        // Edit: move the block, trim it, row volume, effect.
        val rowIndex = p.vocalTracks.indexOf(result.track)
        assertTrue(VocalGridRows.moveBlock(
            p, result.clip, rowIndex, 16.0))
        assertEquals(16.0,
            result.clip.startStep(p.stepsPerBar), 0.01)
        result.clip.trimStartSec = 0.1
        result.track.volume = 0.3f
        val quieter = Engine.renderVocalTrackStem(
            p, result.track.id, audio)
        result.track.volume = 1.2f
        val louder = Engine.renderVocalTrackStem(
            p, result.track.id, audio)
        assertTrue(DjMixer.rms(louder) > DjMixer.rms(quieter))
        result.track.preset = VocalPreset.ROBOT
        result.track.params =
            VocalChain.paramsFor(VocalPreset.ROBOT)
        val effected = Engine.renderVocalTrackStem(
            p, result.track.id, audio)
        assertTrue(effected.all { it.isFinite() })
        assertTrue(abs(DjMixer.rms(effected) -
            DjMixer.rms(louder)) > 0.0001)

        // Save/load: row + block survive, export still sounds.
        val saved = ProjectIO.save(p)
        val loaded = ProjectIO.load(saved)
        val loadedTrack = loaded.vocalTracks.firstOrNull {
            it.name == result.track.name
        }
        assertNotNull(loadedTrack)
        assertTrue(loaded.vocalClips.any {
            it.fileName == "DJ mix.wav" &&
                it.trackId == loadedTrack!!.id
        })
        val exported2 = Engine.renderProject(loaded, audio)
        assertTrue(exported2.any { abs(it) > 0.01f })

        // Undo: restoring the snapshot removes the row.
        val undone = ProjectIO.load(undoSnapshot)
        assertTrue(undone.vocalTracks.none {
            it.name == result.track.name
        })
        // Old songs unchanged: loading the pre-grid song has
        // no sample row and identical pattern notes.
        assertEquals(patternNotesBefore, undone.patterns.map { pat ->
            pat.channels.map { it.notes.size }
        })
        // Empty refused plainly.
        try {
            DjGridSample.putIntoGrid(p, "x.wav", "x", 0)
            fail("empty grid sample accepted")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("Nothing changed"))
        }
        // Second sample row gets its own name/id.
        val second = DjGridSample.putIntoGrid(
            p, "DJ mix 2.wav", "DJ mix", mono.size)
        assertTrue(second.track.id != result.track.id)
        assertTrue(second.track.name != result.track.name)
    }
}
