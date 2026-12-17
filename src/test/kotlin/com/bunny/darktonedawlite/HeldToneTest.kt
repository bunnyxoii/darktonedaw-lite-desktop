package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * v2.4.4 Held Tone / Long Tone (Bunny Dec 17 2026): one tone
 * sustains constantly through as many blocks as chosen, pitch
 * glides/bends up or down while it holds. Row sound or any of the
 * 260 synth sounds, bend shapes, presets, panel inventory, live
 * changes mid-tone, Section Loop boundary, drag/copy/paste,
 * save/load, WAV/stem/MIDI export, old songs unchanged.
 */
class HeldToneTest {

    private fun song(bpm: Double = 120.0, steps: Int = 64): Project {
        val p = Project(
            bpm = bpm,
            patterns = mutableListOf(Pattern("P1", steps)),
            blocks = mutableListOf(Block(0, 0))
        )
        VocalGridRows.ensure(p)
        return p
    }

    private fun heldNote(
        p: Project, row: Int, step: Double, length: Double, midi: Int,
        spec: HeldToneSpec
    ): NoteEvent {
        val n = NoteEvent(step, length, midi, 0.9f)
        n.heldTone = spec
        p.patterns[0].channels[row].notes.add(n)
        return n
    }

    private fun rms(audio: FloatArray, fromSec: Double, toSec: Double): Double {
        val from = (fromSec * SAMPLE_RATE).toInt() * 2
        val to = minOf(audio.size, (toSec * SAMPLE_RATE).toInt() * 2)
        if (to <= from) return 0.0
        var sum = 0.0
        for (i in from until to) sum += audio[i].toDouble() * audio[i]
        return sqrt(sum / (to - from))
    }

    private fun diffRms(a: FloatArray, b: FloatArray): Double {
        var sum = 0.0
        val n = minOf(a.size, b.size)
        for (i in 0 until n) { val d = a[i] - b[i]; sum += d.toDouble() * d }
        return sqrt(sum / maxOf(1, n))
    }

    /** Rough pitch by zero crossings on the left channel. */
    private fun freqEstimate(audio: FloatArray, fromSec: Double,
                             toSec: Double): Double {
        val from = (fromSec * SAMPLE_RATE).toInt()
        val to = minOf(audio.size / 2, (toSec * SAMPLE_RATE).toInt())
        var crossings = 0
        var prev = audio[from * 2]
        for (i in from + 1 until to) {
            val v = audio[i * 2]
            if ((prev < 0 && v >= 0) || (prev >= 0 && v < 0)) crossings++
            prev = v
        }
        return crossings / 2.0 / (toSec - fromSec)
    }

    private fun sessionAudio(p: Project, seconds: Double,
                             mode: PlayMode = PlayMode.PATTERN): FloatArray {
        val session = RenderSession(p)
        session.mode = mode
        session.seekStep(0.0)
        val total = (seconds * SAMPLE_RATE).toInt()
        val out = FloatArray(total * 2)
        var done = 0
        while (done < total) {
            val block = minOf(6000, total - done)
            val audio = session.renderBlock(block)
            audio.copyInto(out, done * 2)
            done += block
        }
        return out
    }

    // ---- bend shapes: exact pitch maths ----

    @Test fun straightBendIsLinear() {
        val spec = HeldToneSpec(startSemitones = 0.0, endSemitones = 12.0)
        assertEquals(0.0, HeldTone.pitchAt(spec, 0.0), 0.001)
        assertEquals(6.0, HeldTone.pitchAt(spec, 0.5), 0.001)
        assertEquals(12.0, HeldTone.pitchAt(spec, 1.0), 0.001)
        val down = HeldToneSpec(startSemitones = 5.0, endSemitones = -7.0)
        assertEquals(-1.0, HeldTone.pitchAt(down, 0.5), 0.001)
    }

    @Test fun curveBendIsSlowThenFast() {
        val spec = HeldToneSpec(startSemitones = 0.0, endSemitones = 12.0,
            shape = HeldBendShape.CURVE)
        assertEquals(3.0, HeldTone.pitchAt(spec, 0.5), 0.001)
        assertTrue(HeldTone.pitchAt(spec, 0.25) < 1.0)
        assertEquals(12.0, HeldTone.pitchAt(spec, 1.0), 0.001)
    }

    @Test fun dipAndRiseFallReturnToEnd() {
        val dip = HeldToneSpec(startSemitones = 0.0, endSemitones = 0.0,
            shape = HeldBendShape.DIP, amountSemitones = 7.0)
        assertEquals(-7.0, HeldTone.pitchAt(dip, 0.5), 0.001)
        assertEquals(0.0, HeldTone.pitchAt(dip, 0.0), 0.001)
        assertEquals(0.0, HeldTone.pitchAt(dip, 1.0), 0.001)
        val rise = dip.copy(shape = HeldBendShape.RISE_FALL)
        assertEquals(7.0, HeldTone.pitchAt(rise, 0.5), 0.001)
        assertEquals(0.0, HeldTone.pitchAt(rise, 1.0), 0.001)
    }

    @Test fun amountControlNeverDead() {
        val straight = HeldToneSpec(startSemitones = 2.0, endSemitones = 2.0)
        val moved = HeldTone.withAmount(straight, 5.0)
        assertEquals(7.0, moved.endSemitones, 0.001)
        assertEquals(5.0, HeldTone.amountShown(moved), 0.001)
        val dip = HeldToneSpec(shape = HeldBendShape.DIP)
        val dipped = HeldTone.withAmount(dip, 9.0)
        assertEquals(9.0, dipped.amountSemitones, 0.001)
        assertEquals(0.0, dipped.endSemitones, 0.001)
    }

    @Test fun glideSmoothsPitch() {
        assertEquals(12.0, HeldTone.smoothPitch(0.0, 12.0, 0.0), 0.001)
        val oneStep = HeldTone.smoothPitch(0.0, 12.0, 1.0)
        assertTrue("glide moves a little at a time", oneStep in 0.0..0.01)
        var v = 0.0
        repeat(SAMPLE_RATE) { v = HeldTone.smoothPitch(v, 12.0, 0.25) }
        assertTrue("glide arrives", v > 11.5)
    }

    @Test fun presetsExistWithRealSynthSounds() {
        assertEquals(5, HeldTone.PRESETS.size)
        val names = HeldTone.PRESETS.map { it.name }
        assertEquals(
            listOf("Witch House Drone", "Industrial Siren", "Deep Sub Hold",
                "Rising Dread", "Falling Doom"), names)
        val synthNames = SynthPresets.ALL.map { it.name }.toSet()
        for (preset in HeldTone.PRESETS) {
            assertTrue(preset.spec.synthSound in synthNames)
            assertTrue(preset.lengthSteps >= 16.0)
            assertTrue(preset.spec.enabled)
        }
        assertEquals(260, SynthPresets.ALL.size)
        assertTrue(HeldTone.CONTROL_IDS.size >= 17)
    }

    // ---- constant sustain, no retrigger ----

    @Test fun rowSoundHoldsConstantPastNormalDecay() {
        // Pluck normally dies away (sustain 0.05); held it must not.
        val p = song()
        val pluckRow = p.patterns[0].channels.indexOfFirst {
            it.instrument == InstrumentId.PLUCK
        }
        heldNote(p, pluckRow, 0.0, 32.0, 57, HeldToneSpec(
            attackSec = 0.01, releaseSec = 0.3, sustainLevel = 0.9f))
        val audio = sessionAudio(p, 4.5)
        val early = rms(audio, 0.3, 1.0)
        val late = rms(audio, 3.0, 3.9)
        assertTrue("held tone sounds early ($early)", early > 0.02)
        assertTrue("held tone still constant late ($late vs $early)",
            late > early * 0.6)
    }

    @Test fun normalBlockStillDecays() {
        val p = song()
        val pluckRow = p.patterns[0].channels.indexOfFirst {
            it.instrument == InstrumentId.PLUCK
        }
        p.patterns[0].channels[pluckRow].notes.add(
            NoteEvent(0.0, 32.0, 57, 0.9f))
        val audio = sessionAudio(p, 4.5)
        assertTrue("unheld pluck decays away",
            rms(audio, 3.0, 3.9) < rms(audio, 0.1, 0.6) * 0.5)
    }

    @Test fun lengthChoosesHowLongItHolds() {
        fun render(length: Double): FloatArray {
            val p = song()
            // Bass row: no reverb send, so the end is clean to hear.
            heldNote(p, 5, 0.0, length, 45, HeldToneSpec(
                attackSec = 0.01, releaseSec = 0.1, sustainLevel = 0.9f))
            return sessionAudio(p, 3.0)
        }
        val short = render(4.0)   // 0.5 s at 120 BPM
        val long = render(32.0)   // 4 s
        assertTrue("short held tone ends (${rms(short, 1.5, 2.5)})",
            rms(short, 1.5, 2.5) < 0.005)
        assertTrue("long held tone keeps holding",
            rms(long, 1.5, 2.5) > 0.02)
        assertTrue("length really chooses",
            rms(long, 1.5, 2.5) > rms(short, 1.5, 2.5) * 8)
    }

    @Test fun pitchBendsWhileHolding() {
        // Sub bass is near-sine: zero crossings track the bend.
        val p = song()
        val subRow = Rows.addRow(p, InstrumentId.SUB_BASS)
        heldNote(p, subRow, 0.0, 32.0, 45, HeldToneSpec(
            startSemitones = 0.0, endSemitones = 12.0,
            attackSec = 0.01, releaseSec = 0.2, sustainLevel = 0.95f))
        val audio = sessionAudio(p, 4.2)
        val startHz = freqEstimate(audio, 0.2, 0.7)
        val endHz = freqEstimate(audio, 3.3, 3.9)
        assertTrue("starts near A2-ish ($startHz)", startHz in 60.0..160.0)
        assertTrue("ends about an octave up ($startHz -> $endHz)",
            endHz > startHz * 1.6)
    }

    @Test fun synthSoundHoldsAndBends() {
        val p = song()
        val note = heldNote(p, 7, 0.0, 32.0, 45, HeldToneSpec(
            synthSound = "Coffin Sub Bass",
            startSemitones = 0.0, endSemitones = 12.0,
            attackSec = 0.05, releaseSec = 0.3, sustainLevel = 0.95f))
        val audio = sessionAudio(p, 4.5)
        assertTrue("synth held tone constant late",
            rms(audio, 3.0, 3.9) > 0.01)
        val flat = song()
        heldNote(flat, 7, 0.0, 32.0, 45, note.heldTone!!.copy(
            endSemitones = 0.0))
        assertTrue("bend changes the sound",
            diffRms(audio, sessionAudio(flat, 4.5)) > 0.005)
    }

    @Test fun everySynthSoundCanHold() {
        val p = song()
        val channel = p.patterns[0].channels[7]
        var audible = 0
        for (patch in SynthPresets.ALL) {
            val note = NoteEvent(0.0, 8.0, 57, 0.9f)
            note.heldTone = HeldToneSpec(
                synthSound = patch.name, attackSec = 0.01,
                releaseSec = 0.1, sustainLevel = 0.9f)
            val audio = HeldTone.renderTone(channel, note, 0.4, 120.0)
            assertTrue("${patch.name} renders finite",
                audio.all { it.isFinite() })
            if (rms(audio, 0.15, 0.35) > 0.001) audible++
        }
        assertTrue("nearly all 260 sounds hold audibly ($audible)",
            audible >= 250)
    }

    @Test fun attackReleaseSustainGlideAllChangeSound() {
        val p = song()
        val channel = p.patterns[0].channels[7]
        fun render(spec: HeldToneSpec): FloatArray {
            val note = NoteEvent(0.0, 32.0, 57, 0.9f)
            note.heldTone = spec
            return HeldTone.renderTone(channel, note, 2.0, 120.0)
        }
        val base = HeldToneSpec(synthSound = "Dark Pad",
            startSemitones = 0.0, endSemitones = 12.0,
            attackSec = 0.01, releaseSec = 0.1, sustainLevel = 0.9f)
        val slowAttack = render(base.copy(attackSec = 1.5))
        assertTrue("attack fades in slowly",
            rms(slowAttack, 0.0, 0.3) < rms(render(base), 0.0, 0.3) * 0.6)
        val quiet = render(base.copy(sustainLevel = 0.25f))
        assertTrue("sustain level sets held loudness",
            rms(quiet, 1.0, 1.8) < rms(render(base), 1.0, 1.8) * 0.6)
        val longRelease = render(base.copy(releaseSec = 2.0))
        assertTrue("release rings after the hold",
            rms(longRelease, 2.4, 3.2) > rms(render(base), 2.4, 3.2) + 0.002)
        val glided = render(base.copy(glideSec = 1.0))
        assertTrue("glide changes the bend path",
            diffRms(glided, render(base)) > 0.002)
    }

    @Test fun loadedSampleLoopsToHold() {
        val p = song()
        val channel = p.patterns[0].channels[7]
        val sample = FloatArray(SAMPLE_RATE / 4) { i ->
            (sin(2.0 * PI * 220.0 * i / SAMPLE_RATE) * 0.6).toFloat()
        }
        val note = NoteEvent(0.0, 32.0, 57, 0.9f)
        note.heldTone = HeldToneSpec(attackSec = 0.01, releaseSec = 0.1,
            sustainLevel = 0.9f)
        val audio = HeldTone.renderTone(channel, note, 2.0, 120.0,
            sampleData = sample, sampleRootMidi = 57)
        assertTrue("sample held past its own length",
            rms(audio, 1.5, 1.9) > 0.01)
    }

    // ---- live changes mid-tone ----

    @Test fun liveChangeBendsSoundingRowTone() {
        fun render(change: Boolean): FloatArray {
            val p = song()
            val note = heldNote(p, 7, 0.0, 64.0, 57, HeldToneSpec(
                attackSec = 0.01, releaseSec = 0.2, sustainLevel = 0.9f))
            val session = RenderSession(p)
            session.mode = PlayMode.PATTERN
            session.seekStep(0.0)
            val out = ArrayList<Float>()
            repeat(8) { out.addAll(session.renderBlock(6000).toList()) }
            if (change) {
                note.heldTone = note.heldTone!!.copy(endSemitones = 12.0)
            }
            repeat(16) { out.addAll(session.renderBlock(6000).toList()) }
            return out.toFloatArray()
        }
        assertTrue("panel change heard mid-tone, no restart",
            diffRms(render(true), render(false)) > 0.003)
    }

    @Test fun liveChangeReRendersSoundingSynthTone() {
        fun render(change: Boolean): FloatArray {
            val p = song()
            val note = heldNote(p, 7, 0.0, 64.0, 57, HeldToneSpec(
                synthSound = "Dark Pad", attackSec = 0.01,
                releaseSec = 0.2, sustainLevel = 0.9f))
            val session = RenderSession(p)
            session.mode = PlayMode.PATTERN
            session.seekStep(0.0)
            val out = ArrayList<Float>()
            repeat(8) { out.addAll(session.renderBlock(6000).toList()) }
            if (change) {
                note.heldTone = note.heldTone!!.copy(
                    synthSound = "Siren Lead", endSemitones = 7.0)
            }
            repeat(16) { out.addAll(session.renderBlock(6000).toList()) }
            return out.toFloatArray()
        }
        assertTrue("synth held tone change heard mid-tone",
            diffRms(render(true), render(false)) > 0.003)
    }

    @Test fun turningOffStopsHeldTone() {
        val p = song()
        val note = heldNote(p, 7, 0.0, 64.0, 57, HeldToneSpec(
            synthSound = "Dark Pad", attackSec = 0.01,
            releaseSec = 0.1, sustainLevel = 0.9f))
        val session = RenderSession(p)
        session.mode = PlayMode.PATTERN
        session.seekStep(0.0)
        repeat(8) { session.renderBlock(6000) }
        assertEquals(1, session.heldToneCount())
        note.heldTone = note.heldTone!!.copy(enabled = false)
        session.renderBlock(6000)
        assertEquals(0, session.heldToneCount())
    }

    // ---- Section Loop + pattern loop boundaries ----

    @Test fun sectionLoopCutsToneAtBoundaryAndRestarts() {
        val p = song(steps = 64)
        heldNote(p, 7, 8.0, 32.0, 57, HeldToneSpec(
            synthSound = "Dark Pad", attackSec = 0.01,
            releaseSec = 0.2, sustainLevel = 0.9f))
        LoopRegion.setFromUiNumbers(p, 9, 16)
        val session = RenderSession(p)
        session.mode = PlayMode.PATTERN
        session.seekStep(0.0)
        // Region is 8 steps = 1 s at 120 BPM; render 3 loops.
        val blocks = ArrayList<FloatArray>()
        repeat(24) { blocks.add(session.renderBlock(6000)) }
        for ((i, block) in blocks.withIndex()) {
            assertTrue("loop ${i / 8} block ${i % 8} sounds",
                rms(block, 0.0, 0.125) > 0.003)
        }
        assertTrue("never stacks copies", session.heldToneCount() <= 1)
        assertTrue(session.playheadStep >= 8.0 && session.playheadStep < 16.0)
    }

    @Test fun heldToneOutsideSectionLoopStaysSilent() {
        val p = song(steps = 64)
        heldNote(p, 7, 0.0, 64.0, 57, HeldToneSpec(
            attackSec = 0.01, releaseSec = 0.1, sustainLevel = 0.9f))
        LoopRegion.setFromUiNumbers(p, 9, 16)
        val audio = sessionAudio(p, 2.0)
        assertTrue("tone starting before the region does not ring in",
            rms(audio, 0.5, 2.0) < 0.003)
    }

    @Test fun toneLongerThanPatternDoesNotStack() {
        val p = song(steps = 16)
        heldNote(p, 7, 0.0, 64.0, 57, HeldToneSpec(
            attackSec = 0.01, releaseSec = 0.2, sustainLevel = 0.9f))
        val session = RenderSession(p)
        session.mode = PlayMode.PATTERN
        session.seekStep(0.0)
        repeat(48) { session.renderBlock(6000) } // 6 s = 3 pattern loops
        assertTrue("one held voice per row", session.heldToneCount() <= 1)
    }

    // ---- drag / copy / paste / duplicate ----

    @Test fun dragCopyAndPasteKeepHeldTone() {
        val p = song()
        val spec = HeldToneSpec(synthSound = "Dark Pad",
            startSemitones = 1.0, endSemitones = -5.0,
            shape = HeldBendShape.DIP, amountSemitones = 3.0,
            attackSec = 0.7, releaseSec = 1.1, sustainLevel = 0.8f,
            glideSec = 0.2)
        val note = heldNote(p, 7, 0.0, 16.0, 57, spec)
        assertTrue(GridDrag.copyMusicBlock(p, 0, 7, note, 8, 32).success)
        val copied = p.patterns[0].channels[8].notes.first()
        assertEquals(spec, copied.heldTone)
        assertEquals(16.0, copied.lengthSteps, 0.001)
        // Editing the copy does not edit the original.
        copied.heldTone = spec.copy(endSemitones = 12.0)
        assertEquals(-5.0, note.heldTone!!.endSemitones, 0.001)
        assertTrue(GridDrag.moveMusicBlock(p, 0, 7, note, 7, 48).success)
        assertEquals(spec, note.heldTone)
        // Highlight copy/paste carries it too.
        val clip = GridSelection.capture(p, 0, p.patterns[0].channels.size,
            GridSelectionRect(7, 7, 48, 63))
        val paste = GridSelection.paste(p, 0, p.patterns[0].channels.size,
            clip, 7, 0, 1)
        assertTrue(paste.success)
        val pasted = p.patterns[0].channels[7].notes
            .first { it.startStep == 0.0 }
        assertEquals(spec, pasted.heldTone)
    }

    @Test fun duplicateRowAndPatternKeepHeldTone() {
        val p = song()
        val spec = HeldToneSpec(synthSound = "Siren Lead",
            shape = HeldBendShape.RISE_FALL, amountSemitones = 7.0)
        heldNote(p, 7, 0.0, 16.0, 57, spec)
        val newRow = Rows.duplicateRow(p, 7)
        assertEquals(spec,
            p.patterns[0].channels[newRow].notes.first().heldTone)
        val patternCopy = p.patterns[0].copy("Copy")
        assertEquals(spec, patternCopy.channels[7].notes.first().heldTone)
    }

    // ---- save / load / old songs ----

    @Test fun saveLoadRoundTripsHeldTone() {
        val p = song()
        val spec = HeldToneSpec(enabled = true, synthSound = "Dark Pad",
            startSemitones = -3.0, endSemitones = 9.0,
            shape = HeldBendShape.CURVE, amountSemitones = 12.0,
            attackSec = 1.25, releaseSec = 2.5, sustainLevel = 0.75f,
            glideSec = 0.45)
        heldNote(p, 7, 4.0, 32.0, 50, spec)
        val loaded = ProjectIO.load(ProjectIO.save(p))
        val note = loaded.patterns[0].channels[7].notes.first()
        assertEquals(spec, note.heldTone)
        assertEquals(32.0, note.lengthSteps, 0.001)
        assertEquals(ProjectIO.save(p), ProjectIO.save(loaded))
    }

    @Test fun oldSongsUnchanged() {
        val p = song()
        p.patterns[0].channels[7].notes.add(NoteEvent(0.0, 4.0, 57, 0.9f))
        val json = ProjectIO.save(p)
        assertFalse("no held tone written for old-style songs",
            json.contains("heldTone"))
        val loaded = ProjectIO.load(json)
        assertNull(loaded.patterns[0].channels[7].notes.first().heldTone)
        // Disabled held tone renders exactly like no held tone.
        Voice.resetSeeds()
        val plain = sessionAudio(p, 1.5)
        val p2 = song()
        val n = NoteEvent(0.0, 4.0, 57, 0.9f)
        n.heldTone = HeldToneSpec(enabled = false, synthSound = "Dark Pad")
        p2.patterns[0].channels[7].notes.add(n)
        Voice.resetSeeds()
        val disabled = sessionAudio(p2, 1.5)
        assertEquals(0.0, diffRms(plain, disabled), 0.000001)
    }

    // ---- export: WAV / stems / MIDI ----

    @Test fun exportAndStemsContainHeldTone() {
        val p = song(steps = 64)
        heldNote(p, 7, 0.0, 32.0, 57, HeldToneSpec(
            synthSound = "Dark Pad", startSemitones = 0.0,
            endSemitones = -12.0, attackSec = 0.05,
            releaseSec = 0.5, sustainLevel = 0.9f))
        val mix = Engine.renderProject(p)
        assertTrue("WAV export holds late", rms(mix, 3.0, 3.9) > 0.005)
        val stem = Engine.renderStemByIndex(p, 7)
        assertTrue("row stem holds late", rms(stem, 3.0, 3.9) > 0.005)
        val otherStem = Engine.renderStemByIndex(p, 0)
        assertTrue("other stem has no held tone",
            rms(otherStem, 3.0, 3.9) < 0.001)
        val musicStem = Engine.renderMusicStem(p)
        assertTrue("music stem holds", rms(musicStem, 3.0, 3.9) > 0.005)
        val vocalStem = Engine.renderVocalStem(p)
        assertTrue("vocal stem has no held tone",
            rms(vocalStem, 0.0, 3.9) < 0.001)
    }

    @Test fun midiExportWritesPitchBend() {
        val p = song()
        heldNote(p, 7, 0.0, 32.0, 57, HeldToneSpec(
            startSemitones = 0.0, endSemitones = 12.0,
            shape = HeldBendShape.STRAIGHT))
        val bytes = MidiExport.exportSong(p)
        val info = MidiExport.readInfo(bytes)
        assertEquals(1, info.noteOnCount)
        var bendEvents = 0
        var maxBend = 0
        var sawRangeRpn = false
        var sawCentre = false
        for (i in 0 until bytes.size - 2) {
            val status = bytes[i].toInt() and 0xF0
            if (status == 0xE0) {
                bendEvents++
                val value = (bytes[i + 1].toInt() and 0x7F) or
                    ((bytes[i + 2].toInt() and 0x7F) shl 7)
                maxBend = maxOf(maxBend, value)
                if (value == 8192) sawCentre = true
            }
            if (status == 0xB0 && (bytes[i + 1].toInt() and 0x7F) == 101) {
                sawRangeRpn = true
            }
        }
        assertTrue("many bend events ($bendEvents)", bendEvents >= 16)
        assertTrue("bend reaches +12 of +/-24 range ($maxBend)",
            maxBend in 12000..12500)
        assertTrue("bend range RPN written", sawRangeRpn)
        assertTrue("bend centred after", sawCentre)
    }

    // ---- combination: held + loop + vocals + live tweak ----

    @Test fun heldWithSectionLoopVocalsAndLiveTweak() {
        val p = song(steps = 64)
        for (t in p.vocalTracks) {
            t.preset = VocalPreset.CLEAN
            t.params = VocalParams(cluster = 0f, grit = 0f, metal = 0f,
                space = 0f, monster = 0f, words = 1f)
        }
        val note = heldNote(p, 7, 8.0, 16.0, 50, HeldToneSpec(
            synthSound = "Factory Drone", startSemitones = 0.0,
            endSemitones = -12.0, attackSec = 0.1,
            releaseSec = 0.4, sustainLevel = 0.9f))
        val clip = VocalClip("vox.wav", 0, VocalPreset.CLEAN)
        clip.durationSteps = 8.0
        p.vocalClips.add(clip)
        VocalGridRows.moveBlock(p, clip, 0, 8.0)
        val voice = FloatArray(SAMPLE_RATE) { i ->
            (sin(2.0 * PI * 220.0 * i / SAMPLE_RATE) * 0.5).toFloat()
        }
        LoopRegion.setFromUiNumbers(p, 9, 24)
        val session = RenderSession(p, mapOf("vox.wav" to voice))
        session.mode = PlayMode.PATTERN
        session.patternVocals = true
        session.seekStep(0.0)
        var peak = 0f
        repeat(16) {
            val block = session.renderBlock(6000)
            for (f in block) peak = maxOf(peak, abs(f))
        }
        // Live tweak inside the loop: bend the other way.
        note.heldTone = note.heldTone!!.copy(endSemitones = 12.0)
        repeat(16) {
            val block = session.renderBlock(6000)
            for (f in block) peak = maxOf(peak, abs(f))
        }
        assertTrue("held + vocals loop together audibly", peak > 0.05f)
        assertTrue("no stacking", session.heldToneCount() <= 1)
        assertTrue(session.playheadStep >= 8.0 &&
            session.playheadStep < 24.0)
        // Pattern only changed by hand: the block is where she put it.
        assertEquals(8.0, note.startStep, 0.001)
        assertEquals(16.0, note.lengthSteps, 0.001)
    }

    @Test fun previewRenderMatchesLengthAndRelease() {
        val p = song()
        val channel = p.patterns[0].channels[7]
        val note = NoteEvent(0.0, 16.0, 57, 0.9f)
        note.heldTone = HeldToneSpec(synthSound = "Dark Pad",
            releaseSec = 0.5)
        val audio = HeldTone.renderTone(channel, note, 2.0, 120.0)
        val seconds = audio.size / 2.0 / SAMPLE_RATE
        assertTrue("preview is gate + release ($seconds)",
            seconds in 2.5..2.7)
        assertTrue(HeldTone.describe(note).contains("16 blocks"))
    }
}
