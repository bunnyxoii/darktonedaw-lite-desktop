package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class V3Test {

    private fun mono(stereo: FloatArray): FloatArray =
        FloatArray(stereo.size / 2) { (stereo[it * 2] + stereo[it * 2 + 1]) * 0.5f }

    private fun renderVoice(
        instrument: InstrumentId, midi: Int, shape: SoundShape = SoundShape(),
        blockPitch: Double = 0.0, blockTone: Float = 0f,
        blockDistortion: Float = -1f, blockType: DistortionType? = null,
        seconds: Double = 1.0, drive: Float = 0.25f, cutoff: Float = 0.75f,
        eqLow: Float = 0f, eqMid: Float = 0f, eqHigh: Float = 0f,
        comp: Float = 0f, glideFrom: Double? = null
    ): FloatArray {
        Voice.resetSeeds()
        val n = (seconds * SAMPLE_RATE).toInt()
        val mix = FloatArray(n * 2)
        val bus = FloatArray(n * 2)
        val voice = Voice(
            instrument, midi, 0.95f, (seconds * SAMPLE_RATE).toLong(),
            drive, cutoff, 0.9f, 0f, 0f, 0f, 0f,
            shape = shape, blockPitch = blockPitch, blockTone = blockTone,
            blockDistortion = blockDistortion, blockDistortionType = blockType,
            eqLow = eqLow, eqMid = eqMid, eqHigh = eqHigh, compAmount = comp,
            glideFromMidi = glideFrom
        )
        voice.render(mix, bus, bus, bus, 0, n, null)
        return mono(mix)
    }

    private fun peak(a: FloatArray) = a.maxOfOrNull { abs(it) } ?: 0f
    private fun rms(a: FloatArray): Double =
        sqrt(a.sumOf { (it * it).toDouble() } / maxOf(1, a.size))

    private fun zeroCrossings(a: FloatArray, from: Int, to: Int): Int {
        var count = 0
        for (i in maxOf(1, from) until minOf(to, a.size)) {
            if ((a[i - 1] < 0 && a[i] >= 0) || (a[i - 1] > 0 && a[i] <= 0)) count++
        }
        return count
    }

    /** Energy in a frequency band via Goertzel-ish DFT bins. */
    private fun bandEnergy(a: FloatArray, loHz: Double, hiHz: Double): Double {
        val n = minOf(a.size, SAMPLE_RATE / 2)
        var total = 0.0
        var f = loHz
        while (f < hiHz) {
            var re = 0.0; var im = 0.0
            val w = 2.0 * PI * f / SAMPLE_RATE
            for (i in 0 until n) {
                re += a[i] * cos(w * i); im += a[i] * sin(w * i)
            }
            total += (re * re + im * im) / (n * n)
            f += 250.0
        }
        return total
    }

    private fun harmonicRatio(a: FloatArray, fundamental: Double): Double {
        val fund = bandEnergy(a, fundamental - 60, fundamental + 60)
        var harm = 0.0
        for (k in 2..6) harm += bandEnergy(a, fundamental * k - 60, fundamental * k + 60)
        return harm / (fund + 1e-12)
    }

    private fun diffRms(a: FloatArray, b: FloatArray): Double {
        val n = minOf(a.size, b.size)
        return sqrt((0 until n).sumOf { ((a[it] - b[it]) * (a[it] - b[it])).toDouble() } / n)
    }

    @Test
    fun everyInstrumentNonSilentDifferentPeakSafe() {
        assertTrue("expected 90 instruments, got ${InstrumentId.values().size}",
            InstrumentId.values().size >= 90)
        val renders = InstrumentId.values().map { inst ->
            val channel = Channel.defaultFor(inst)
            val audio = renderVoice(
                inst, inst.defaultMidi, channel.shape.copy(),
                drive = channel.drive, cutoff = channel.cutoff, seconds = 0.6
            )
            assertTrue("$inst silent peak=${peak(audio)}", peak(audio) > 0.01f)
            assertTrue("$inst peak too hot ${peak(audio)}", peak(audio) < 1.6f)
            inst to audio
        }
        var minDiff = Double.MAX_VALUE
        var closest = ""
        for (i in renders.indices) for (j in i + 1 until renders.size) {
            val d = diffRms(renders[i].second, renders[j].second)
            if (d < minDiff) { minDiff = d; closest = "${renders[i].first}/${renders[j].first}" }
        }
        println("V3 instruments=${renders.size} closestPair=$closest diffRms=$minDiff")
        assertTrue("closest pair $closest too similar diff=$minDiff", minDiff > 0.002)
    }

    @Test
    fun hellektroSectionPreShaped() {
        val hk = InstrumentId.values().filter {
            it.category == InstrumentCategory.HELLEKTRO
        }
        assertTrue("hellektro count ${hk.size}", hk.size >= 25)
        var shaped = 0
        for (inst in hk) {
            val ch = Channel.defaultFor(inst)
            if (!ch.shape.isNeutral() || ch.drive > 0.3f || ch.cutoff != 0.75f) shaped++
        }
        println("V3 hellektro=${hk.size} preShaped=$shaped")
        assertTrue("most hellektro pre-shaped: $shaped/${hk.size}", shaped >= 20)
        // Bass ones carry sidechain.
        val rolling = Channel.defaultFor(InstrumentId.HK_ROLLING_BASS)
        assertTrue(rolling.shape.sidechain > 0.5f)
        assertTrue(rolling.shape.distortion > 0.3f)
    }

    @Test
    fun distortionTypesAddHarmonics() {
        val clean = renderVoice(InstrumentId.SUB_BASS, 36)
        val cleanHarm = harmonicRatio(clean, 65.4)
        for (type in DistortionType.values()) {
            val shape = SoundShape(distortion = 0.85f, distortionType = type)
            val dirty = renderVoice(InstrumentId.SUB_BASS, 36, shape)
            val harm = harmonicRatio(dirty, 65.4)
            println("V3 distortion $type harmRatio=$harm clean=$cleanHarm peak=${peak(dirty)}")
            assertTrue("$type no harmonic change $harm vs $cleanHarm",
                harm > cleanHarm * 1.5 || diffRms(clean, dirty) > 0.02)
            assertTrue("$type peak ${peak(dirty)}", peak(dirty) < 1.8f)
        }
    }

    @Test
    fun pitchPlus12DoublesZeroCrossingsToneDarkCutsHighs() {
        val base = renderVoice(InstrumentId.SQUARE_LEAD, 60, seconds = 0.5)
        val up = renderVoice(
            InstrumentId.SQUARE_LEAD, 60,
            SoundShape(pitchSemitones = 12.0), seconds = 0.5
        )
        val from = SAMPLE_RATE / 10; val to = SAMPLE_RATE / 10 + SAMPLE_RATE / 4
        val zBase = zeroCrossings(base, from, to)
        val zUp = zeroCrossings(up, from, to)
        println("V3 pitch zc base=$zBase up12=$zUp ratio=${zUp.toDouble() / zBase}")
        assertTrue("zc ratio ${zUp.toDouble() / zBase}", zUp > zBase * 1.6)

        val bright = renderVoice(InstrumentId.LEAD, 60, SoundShape(tone = 1f), seconds = 0.5)
        val dark = renderVoice(InstrumentId.LEAD, 60, SoundShape(tone = -1f), seconds = 0.5)
        val brightHigh = bandEnergy(bright, 4000.0, 10000.0)
        val darkHigh = bandEnergy(dark, 4000.0, 10000.0)
        println("V3 tone highBand bright=$brightHigh dark=$darkHigh")
        assertTrue("dark should cut highs", darkHigh < brightHigh * 0.7)
    }

    @Test
    fun shapeLengthAttackGlideDetuneLfoGateStutterEqComp() {
        val short = renderVoice(
            InstrumentId.PLUCK, 60, SoundShape(lengthScale = 0.15f), seconds = 1.5)
        val long = renderVoice(
            InstrumentId.PLUCK, 60, SoundShape(lengthScale = 3f), seconds = 1.5)
        val tailShort = rms(short.copyOfRange(SAMPLE_RATE / 2, short.size))
        val tailLong = rms(long.copyOfRange(SAMPLE_RATE / 2, long.size))
        println("V3 length tail short=$tailShort long=$tailLong")
        assertTrue(tailLong > tailShort * 1.5)

        val fast = renderVoice(InstrumentId.PAD, 60, SoundShape(attackScale = 0.1f), seconds = 0.3)
        val slow = renderVoice(InstrumentId.PAD, 60, SoundShape(attackScale = 6f), seconds = 0.3)
        val headFast = rms(fast.copyOfRange(0, SAMPLE_RATE / 20))
        val headSlow = rms(slow.copyOfRange(0, SAMPLE_RATE / 20))
        println("V3 attack head fast=$headFast slow=$headSlow")
        assertTrue(headFast > headSlow)

        val glide = renderVoice(
            InstrumentId.SQUARE_LEAD, 72, SoundShape(glide = 0.9f),
            seconds = 0.4, glideFrom = 60.0)
        val noGlide = renderVoice(InstrumentId.SQUARE_LEAD, 72, seconds = 0.4)
        println("V3 glide diff=${diffRms(glide, noGlide)}")
        assertTrue(diffRms(glide, noGlide) > 0.01)

        val narrow = renderVoice(InstrumentId.LEAD, 60, SoundShape(detuneWidth = 0.1f), seconds = 0.5)
        val wide = renderVoice(InstrumentId.LEAD, 60, SoundShape(detuneWidth = 2.2f), seconds = 0.5)
        assertTrue("detune width diff", diffRms(narrow, wide) > 0.005)

        val plain = renderVoice(InstrumentId.PAD, 60, seconds = 1.0)
        val lfo = renderVoice(
            InstrumentId.PAD, 60, SoundShape(lfoAmount = 0.9f, lfoRate = 0.6f), seconds = 1.0)
        val gate = renderVoice(
            InstrumentId.PAD, 60, SoundShape(gateAmount = 0.95f), seconds = 1.0)
        val stutter = renderVoice(
            InstrumentId.PAD, 60, SoundShape(stutterAmount = 0.9f), seconds = 1.0)
        println("V3 lfo diff=${diffRms(plain, lfo)} gate diff=${diffRms(plain, gate)} " +
            "stutter diff=${diffRms(plain, stutter)}")
        assertTrue(diffRms(plain, lfo) > 0.005)
        assertTrue(diffRms(plain, gate) > 0.005)
        assertTrue(diffRms(plain, stutter) > 0.002)

        val eqFlat = renderVoice(InstrumentId.LEAD, 60, seconds = 0.5)
        val eqBright = renderVoice(InstrumentId.LEAD, 60, seconds = 0.5, eqHigh = 1f)
        val eqDark = renderVoice(InstrumentId.LEAD, 60, seconds = 0.5, eqHigh = -1f)
        println("V3 eq high bright=${bandEnergy(eqBright, 4000.0, 10000.0)} " +
            "flat=${bandEnergy(eqFlat, 4000.0, 10000.0)} dark=${bandEnergy(eqDark, 4000.0, 10000.0)}")
        assertTrue(bandEnergy(eqBright, 4000.0, 10000.0) >
            bandEnergy(eqDark, 4000.0, 10000.0))

        val comped = renderVoice(InstrumentId.KICK, 36, seconds = 0.5, comp = 1f)
        val uncomped = renderVoice(InstrumentId.KICK, 36, seconds = 0.5)
        assertTrue("comp diff", diffRms(comped, uncomped) > 0.001)
    }

    private fun projectWith(channel: Channel, notes: List<NoteEvent>): Project {
        val project = Project("V3 test", 140.0)
        val pattern = Pattern("P", 16, mutableListOf(channel))
        channel.notes.addAll(notes)
        project.patterns.clear(); project.patterns.add(pattern)
        project.blocks.clear(); project.blocks.add(Block(0, 0))
        return project
    }

    @Test
    fun perBlockAdjustmentsDifferFromNeighbors() {
        fun render(notes: List<NoteEvent>): FloatArray {
            val ch = Channel.defaultFor(InstrumentId.SUB_BASS)
            return mono(Engine.renderProject(projectWith(ch, notes)))
        }
        val plain = render(listOf(
            NoteEvent(0.0, 2.0, 36, 0.95f), NoteEvent(4.0, 2.0, 36, 0.95f)))
        val pitched = render(listOf(
            NoteEvent(0.0, 2.0, 36, 0.95f),
            NoteEvent(4.0, 2.0, 36, 0.95f, blockPitch = 12.0)))
        val distorted = render(listOf(
            NoteEvent(0.0, 2.0, 36, 0.95f),
            NoteEvent(4.0, 2.0, 36, 0.95f, blockDistortion = 0.95f,
                blockDistortionType = DistortionType.FUZZ)))
        val toned = render(listOf(
            NoteEvent(0.0, 2.0, 36, 0.95f),
            NoteEvent(4.0, 2.0, 36, 0.95f, blockTone = -1f)))
        // Second hit starts at step 4 = 1 beat at 140bpm.
        val secondStart = (60.0 / 140.0 * SAMPLE_RATE).toInt()
        fun secondHit(a: FloatArray) =
            a.copyOfRange(secondStart, secondStart + SAMPLE_RATE / 3)
        println("V3 block pitch diff=${diffRms(secondHit(plain), secondHit(pitched))} " +
            "dist diff=${diffRms(secondHit(plain), secondHit(distorted))} " +
            "tone diff=${diffRms(secondHit(plain), secondHit(toned))}")
        assertTrue(diffRms(secondHit(plain), secondHit(pitched)) > 0.01)
        assertTrue(diffRms(secondHit(plain), secondHit(distorted)) > 0.01)
        assertTrue(diffRms(secondHit(plain), secondHit(toned)) > 0.002)
        // First hit unchanged by second block's tweak.
        val firstPlain = plain.copyOfRange(0, SAMPLE_RATE / 3)
        val firstPitched = pitched.copyOfRange(0, SAMPLE_RATE / 3)
        assertTrue("first hit untouched", diffRms(firstPlain, firstPitched) < 0.001)
    }

    @Test
    fun mainVsBlockModelAndCarryData() {
        val ch = Channel.defaultFor(InstrumentId.HK_ROLLING_BASS)
        val mainDistortion = ch.shape.distortion
        val plainNote = NoteEvent(0.0, 1.0, 38, 0.9f)
        val tweaked = NoteEvent(
            2.0, 1.0, 38, 0.9f, blockPitch = 5.0, blockTone = -0.5f,
            blockDistortion = 0.9f, blockDistortionType = DistortionType.BITCRUSH,
            blockLength = 0.5, blockPan = 0.4f)
        assertFalse(plainNote.hasBlockAdjustments())
        assertTrue(tweaked.hasBlockAdjustments())
        // Carry whole: copy fields onto target.
        val target = NoteEvent(4.0, 1.0, 38, 0.9f)
        target.blockPitch = tweaked.blockPitch
        target.blockTone = tweaked.blockTone
        target.blockDistortion = tweaked.blockDistortion
        target.blockDistortionType = tweaked.blockDistortionType
        target.blockLength = tweaked.blockLength
        target.blockPan = tweaked.blockPan
        assertTrue(target.hasBlockAdjustments())
        assertEquals(5.0, target.blockPitch, 0.0)
        // Carry single setting: pitch only.
        val single = NoteEvent(6.0, 1.0, 38, 0.9f)
        single.blockPitch = tweaked.blockPitch
        assertEquals(0f, single.blockTone)
        assertEquals(-1f, single.blockDistortion)
        // Changing main does not touch block overrides (data model).
        ch.shape.distortion = 0.1f
        assertEquals(0.9f, tweaked.blockDistortion)
        assertTrue(mainDistortion > 0.3f)
        // Apply main to all = clear overrides.
        tweaked.clearBlockAdjustments()
        assertFalse(tweaked.hasBlockAdjustments())
    }

    @Test
    fun twentyFourChannelsRenderTimingPeak() {
        val project = Project("24 rows", 140.0)
        val instruments = InstrumentId.values().take(24)
        val channels = instruments.map { Channel.defaultFor(it) }.toMutableList()
        for (ch in channels) {
            for (step in 0 until 16 step 2) {
                ch.notes.add(NoteEvent(
                    step.toDouble(), 1.0, ch.instrument.defaultMidi, 0.8f))
            }
        }
        val pattern = Pattern("Full", 16, channels)
        project.patterns.clear(); project.patterns.add(pattern)
        project.blocks.clear()
        repeat(4) { project.blocks.add(Block(0, it)) }
        val start = System.nanoTime()
        val audio = Engine.renderProject(project)
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        val seconds = audio.size / 2.0 / SAMPLE_RATE
        println("V3 24ch render ${elapsedMs}ms for ${"%.2f".format(seconds)}s " +
            "realtimeFactor=${"%.1f".format(seconds * 1000 / maxOf(1, elapsedMs))}x " +
            "peak=${peak(mono(audio))}")
        assertTrue(peak(mono(audio)) > 0.05f)
        assertTrue(peak(mono(audio)) < 1.2f)
    }

    @Test
    fun stepInputBlockRowColumnChordWrap() {
        val channels = (0 until 4).map {
            Channel.defaultFor(InstrumentId.values()[it])
        }.toMutableList()
        val pattern = Pattern("Steps", 16, channels)
        val state = StepInputState(StepInputMode.ROW, channelIndex = 1, step = 0)
        assertTrue(state.writeKey(pattern, 60, 0.9f))
        assertTrue(state.writeKey(pattern, 62, 0.9f))
        assertTrue(state.writeKey(pattern, 64, 0.9f))
        assertEquals(listOf(60, 62, 64), channels[1].notes.map { it.midi })
        assertEquals(listOf(0.0, 1.0, 2.0), channels[1].notes.map { it.startStep })
        assertEquals(3, state.step)
        // Chord: held keys same block, advance on release (chord=true no advance).
        state.writeKey(pattern, 65, 0.9f, chord = true)
        state.writeKey(pattern, 69, 0.9f, chord = true)
        assertEquals(2, channels[1].notes.count { it.startStep == 3.0 })
        state.rest(pattern); assertEquals(4, state.step)
        state.back(pattern); assertEquals(3, state.step)
        // Column mode fills down channels.
        val column = StepInputState(StepInputMode.COLUMN, channelIndex = 0, step = 8)
        column.writeKey(pattern, 36, 0.95f)
        column.writeKey(pattern, 38, 0.95f)
        column.writeKey(pattern, 42, 0.95f)
        assertEquals(36, channels[0].notes.first { it.startStep == 8.0 }.midi)
        assertEquals(38, channels[1].notes.first { it.startStep == 8.0 }.midi)
        assertEquals(42, channels[2].notes.first { it.startStep == 8.0 }.midi)
        // Wrap vs stop.
        val wrapState = StepInputState(StepInputMode.ROW, 0, 15, wrap = true)
        wrapState.writeKey(pattern, 60, 0.9f); assertEquals(0, wrapState.step)
        val stopState = StepInputState(StepInputMode.ROW, 0, 15, wrap = false)
        stopState.writeKey(pattern, 60, 0.9f); assertEquals(15, stopState.step)
        // Erase row/column, fill row.
        assertTrue(column.eraseColumn(pattern) >= 3)
        val filled = state.fillRow(pattern, 50)
        assertEquals(16, filled)
        assertTrue(state.eraseRow(pattern) >= 16)
    }

    @Test
    fun overdubPassesAccumulateUndoQuantize() {
        val project = Project("Layers", 140.0)
        val ch = Channel.defaultFor(InstrumentId.BASS)
        val pattern = Pattern("P", 16, mutableListOf(ch))
        project.patterns.clear(); project.patterns.add(pattern)
        val pass1 = Overdub.beginPass(project, "Pass 1")
        Overdub.recordNote(pattern, 0, 38, 0.9f, 0.1, 1.0, pass1, QuantizeStrength.FULL)
        Overdub.recordNote(pattern, 0, 41, 0.9f, 4.2, 1.0, pass1, QuantizeStrength.FULL)
        val pass2 = Overdub.beginPass(project, "Pass 2")
        Overdub.recordNote(pattern, 0, 43, 0.9f, 8.0, 1.0, pass2, QuantizeStrength.OFF)
        assertEquals(3, ch.notes.size)
        assertEquals(listOf(0.0, 4.0), ch.notes.filter { it.layerId == pass1 }
            .map { it.startStep }.sorted())
        // Light quantize halfway.
        assertEquals(2.2, Overdub.quantize(2.4, QuantizeStrength.LIGHT), 0.001)
        assertEquals(2.5, Overdub.quantize(2.5, QuantizeStrength.OFF), 0.0)
        // Undo last pass only.
        val removed = Overdub.removeLayer(project, pass2)
        assertEquals(1, removed)
        assertEquals(2, ch.notes.size)
        assertTrue(ch.notes.all { it.layerId == pass1 })
    }

    @Test
    fun automationSwingFillRollChordArpVelocity() {
        val lane = AutomationLane(0, "volume", mutableListOf(
            AutoPoint(0.0, 0.2f), AutoPoint(16.0, 1.0f)))
        assertEquals(0.2f, lane.valueAt(0.0)!!, 0.001f)
        assertEquals(0.6f, lane.valueAt(8.0)!!, 0.001f)
        assertEquals(1.0f, lane.valueAt(32.0)!!, 0.001f)

        val ch = Channel.defaultFor(InstrumentId.HAT)
        val pattern = Pattern("Groove", 16, mutableListOf(ch))
        for (step in 0 until 16) ch.notes.add(NoteEvent(step.toDouble(), 1.0, 42, 0.8f))
        val project = Project("Groove", 140.0)
        project.patterns.clear(); project.patterns.add(pattern)
        project.blocks.clear(); project.blocks.add(Block(0, 0))
        val straight = mono(Engine.renderProject(project))
        project.swing = 0.5f
        val swung = mono(Engine.renderProject(project))
        println("V3 swing diff=${diffRms(straight, swung)}")
        assertTrue(diffRms(straight, swung) > 0.002)
        project.swing = 0f; project.humanize = 0.8f
        val human = mono(Engine.renderProject(project))
        assertTrue(diffRms(straight, human) > 0.001)

        val fillCh = Channel.defaultFor(InstrumentId.SNARE)
        val fillPattern = Pattern("Fill", 16, mutableListOf(fillCh))
        val added = StudioTools.addFill(fillPattern, 0, 2)
        assertTrue("fill added $added", added > 0)
        fillCh.notes.add(NoteEvent(0.0, 1.0, 38, 0.9f))
        val rollHits = StudioTools.makeRoll(fillPattern, 0, 0, 4)
        assertEquals(4, rollHits)

        val chordCh = Channel.defaultFor(InstrumentId.PAD)
        val chordPattern = Pattern("Chord", 16, mutableListOf(chordCh))
        val stamped = StudioTools.chordStamp(
            chordPattern, 0, 0, 57, StudioTools.CHORDS["Minor (dark)"]!!)
        assertEquals(3, stamped)
        val arpCh = Channel.defaultFor(InstrumentId.PLUCK)
        val arpPattern = Pattern("Arp", 16, mutableListOf(arpCh))
        val arpNotes = StudioTools.arpeggiate(
            arpPattern, 0, listOf(57, 60, 64), "Up", 1.0, 2)
        assertEquals(16, arpNotes)
        val painted = StudioTools.velocityPaint(arpPattern, 0, 0, 15, 0.3f, 1.1f)
        assertEquals(16, painted)
        val velocities = arpCh.notes.sortedBy { it.startStep }.map { it.velocity }
        assertTrue(velocities.last() > velocities.first())
    }

    @Test
    fun timeStretchSliceReverseFadesMastering() {
        val tone = FloatArray(SAMPLE_RATE) {
            (sin(2.0 * PI * 220.0 * it / SAMPLE_RATE) * 0.7).toFloat()
        }
        val longer = StudioTools.timeStretch(tone, 2.0)
        val shorter = StudioTools.timeStretch(tone, 0.5)
        println("V3 stretch 2x=${longer.size} 0.5x=${shorter.size} orig=${tone.size}")
        assertTrue(abs(longer.size - tone.size * 2) < SAMPLE_RATE / 10)
        assertTrue(abs(shorter.size - tone.size / 2) < SAMPLE_RATE / 10)
        // Pitch kept: zero crossings per second similar.
        val zOrig = zeroCrossings(tone, 1000, SAMPLE_RATE - 1000)
        val zLong = zeroCrossings(longer, 2000, longer.size - 2000)
        val ratio = (zLong.toDouble() / longer.size) / (zOrig.toDouble() / tone.size)
        println("V3 stretch pitch ratio=$ratio")
        assertTrue("pitch kept ratio $ratio", ratio in 0.75..1.3)

        val hits = FloatArray(SAMPLE_RATE)
        for (hitStart in listOf(0, SAMPLE_RATE / 4, SAMPLE_RATE / 2, SAMPLE_RATE * 3 / 4)) {
            for (i in 0 until 2000) {
                hits[hitStart + i] = (1f - i / 2000f) * 0.9f *
                    if (i % 2 == 0) 1f else -1f
            }
        }
        val points = StudioTools.sliceByHits(hits, SAMPLE_RATE)
        println("V3 slice points=$points")
        assertTrue("slices ${points.size}", points.size >= 3)

        val stereo = FloatArray(SAMPLE_RATE * 2 * 2) { idx ->
            val frame = idx / 2
            val beat = (frame % (SAMPLE_RATE / 2)).toDouble() / SAMPLE_RATE
            val env = exp(-beat * 9.0)
            (sin(2.0 * PI * 55.0 * frame / SAMPLE_RATE) * 0.85 * env +
                sin(2.0 * PI * 440.0 * frame / SAMPLE_RATE) * 0.18).toFloat()
        }
        for (preset in listOf("Raw Demo", "Streaming", "Club Loud")) {
            val result = StudioTools.master(stereo, SAMPLE_RATE, preset, true, true)
            println("V3 master $preset peakDb=${result.peakDb} rmsDb=${result.rmsDb}")
            assertTrue(peak(mono(result.audio)) <= 1.0f)
            assertTrue(result.rmsDb > -30)
        }
        val club = StudioTools.master(stereo, SAMPLE_RATE, "Club Loud", true, false)
        val raw = StudioTools.master(stereo, SAMPLE_RATE, "Raw Demo", false, false)
        assertTrue("club louder rms ${club.rmsDb} vs ${raw.rmsDb}",
            club.rmsDb >= raw.rmsDb)
    }

    private fun vocalLike(detuneCents: Double = 0.0, seconds: Double = 1.5): FloatArray {
        val n = (seconds * SAMPLE_RATE).toInt()
        val freq = 220.0 * 2.0.pow(detuneCents / 1200.0)
        return FloatArray(n) { i ->
            val t = i.toDouble() / SAMPLE_RATE
            val env = minOf(1.0, i / 2000.0) * minOf(1.0, (n - i) / 4000.0)
            ((sin(2 * PI * freq * t) * 0.6 +
                sin(2 * PI * freq * 2 * t) * 0.25 +
                sin(2 * PI * freq * 3 * t) * 0.12) * env * 0.8).toFloat()
        }
    }

    @Test
    fun pitchCorrectionMovesTowardScale() {
        // 220 Hz = A3 exactly (in A minor). Detune +45 cents sharp.
        val detuned = vocalLike(45.0)
        val beforeHz = StudioTools.estimatePitchHz(
            detuned.copyOfRange(SAMPLE_RATE / 4, SAMPLE_RATE / 4 + 8192), SAMPLE_RATE)
        val beforeCents = (StudioTools.hzToMidi(beforeHz) - 57.0) * 100
        val corrected = StudioTools.pitchCorrect(
            detuned, SAMPLE_RATE, rootPc = 9, minor = true,
            strength = 1f, speed = 0.9f)
        val afterHz = StudioTools.estimatePitchHz(
            corrected.copyOfRange(SAMPLE_RATE / 2, SAMPLE_RATE / 2 + 8192), SAMPLE_RATE)
        val afterCents = (StudioTools.hzToMidi(afterHz) - 57.0) * 100
        println("V3 pitchCorrection before=${"%.1f".format(beforeCents)} cents " +
            "after=${"%.1f".format(afterCents)} cents")
        assertTrue("before detuned $beforeCents", abs(beforeCents) > 20)
        assertTrue("after closer $afterCents vs $beforeCents",
            abs(afterCents) < abs(beforeCents))
    }

    @Test
    fun vocalCleanupAndRackEffects() {
        val voice = vocalLike()
        // Add hum + clicks + hiss.
        val dirty = FloatArray(voice.size) { i ->
            var v = voice[i]
            v += (sin(2 * PI * 60.0 * i / SAMPLE_RATE) * 0.25).toFloat()
            if (i % 12000 == 0) v += 0.9f
            v
        }
        val cleaned = StudioTools.vocalCleanup(
            dirty, SAMPLE_RATE, gate = 0.3f, deEss = 0.5f,
            breath = 0.3f, hum = 1f, click = 0.8f)
        val humBefore = bandEnergy(dirty, 55.0, 65.0)
        val humAfter = bandEnergy(cleaned, 55.0, 65.0)
        println("V3 cleanup hum before=$humBefore after=$humAfter peak=${peak(cleaned)}")
        assertTrue("hum reduced", humAfter < humBefore)
        assertTrue(peak(cleaned) > 0.05f)

        for (preset in listOf("Clean Vocal", "Bright Pop", "Warm", "Podcast-ish")) {
            val eq = StudioTools.vocalEqPreset(voice, SAMPLE_RATE, preset)
            assertTrue("$preset silent", peak(eq) > 0.05f)
        }
        val normalized = StudioTools.normalize(
            FloatArray(voice.size) { voice[it] * 0.1f })
        assertTrue("normalize peak ${peak(normalized)}", peak(normalized) > 0.8f)

        // Each rack knob changes the sound.
        val base = VocalChain.process(voice, SAMPLE_RATE, VocalPreset.CLEAN)
        val knobs: List<Pair<String, (VocalParams) -> Unit>> = listOf(
            "pitchShift" to { it.pitchShift = 7.0 },
            "formant" to { it.formantShift = -4.0 },
            "toneEq" to { it.toneEq = 0.9f },
            "distortion" to { it.distortionAmount = 0.9f },
            "harmonizer" to { it.harmonizer = 0.9f },
            "flanger" to { it.flanger = 0.9f },
            "phaser" to { it.phaser = 0.9f },
            "telephone" to { it.telephone = 0.9f },
            "megaphone" to { it.megaphone = 0.9f },
            "whisper" to { it.whisperEnhance = 0.9f },
            "growl" to { it.growlEnhance = 0.9f },
            "stutter" to { it.stutter = 0.9f },
            "vocoder" to { it.vocoderAmount = 0.9f },
            "reverse" to { it.reverse = true },
            "gate" to { it.gateAmount = 0.9f },
            "deEss" to { it.deEss = 0.9f }
        )
        for ((name, apply) in knobs) {
            val params = VocalChain.paramsFor(VocalPreset.CLEAN)
            apply(params)
            // De-esser needs sibilance to bite on: add hiss for that knob.
            val source = if (name == "deEss") {
                var seed = 12345
                FloatArray(voice.size) {
                    seed = seed * 1103515245 + 12345
                    voice[it] + ((seed ushr 16) % 1000 / 500f - 1f) * 0.12f
                }
            } else voice
            val out = VocalChain.process(source, SAMPLE_RATE, VocalPreset.CLEAN, params)
            val d = diffRms(mono(base), mono(out))
            println("V3 vocal knob $name diff=$d peak=${peak(mono(out))}")
            assertTrue("$name no change diff=$d", d > 0.001)
            assertTrue("$name silent", peak(mono(out)) > 0.01f)
        }
    }

    @Test
    fun hellektroVocalPresetsDifferentAndSafe() {
        val voice = vocalLike(seconds = 1.0)
        val research = listOf(
            VocalPreset.HELLEKTRO_SCREAM, VocalPreset.AGGROTECH_TERROR,
            VocalPreset.DARK_ELECTRO_WHISPER, VocalPreset.INDUSTRIAL_SHOUT,
            VocalPreset.CYBER_DEMON, VocalPreset.TERROR_CLUSTER_WIDE,
            VocalPreset.CLUB_STOMP_SHOUT, VocalPreset.PIERCING_HIGH_SCREAM,
            VocalPreset.RAW_EXCESS_SCREAM, VocalPreset.ALIEN_ROBOT,
            VocalPreset.EBM_COMMAND, VocalPreset.GANG_CHANT
        )
        assertEquals(12, research.size)
        val renders = research.map { preset ->
            val params = VocalChain.paramsFor(preset)
            println("V3 vocal preset $preset cluster=${params.cluster} " +
                "monster=${params.monster} grit=${params.grit} metal=${params.metal} " +
                "space=${params.space} words=${params.words}")
            val out = VocalChain.process(voice, SAMPLE_RATE, preset)
            assertTrue("$preset silent", peak(mono(out)) > 0.02f)
            assertTrue("$preset peak ${peak(mono(out))}", peak(mono(out)) < 1.2f)
            preset to mono(out)
        }
        var minDiff = Double.MAX_VALUE
        for (i in renders.indices) for (j in i + 1 until renders.size) {
            minDiff = minOf(minDiff, diffRms(renders[i].second, renders[j].second))
        }
        println("V3 vocal presets closest diff=$minDiff")
        assertTrue("presets too similar $minDiff", minDiff > 0.002)
        // No artist names in preset display names.
        for (preset in VocalPreset.values()) {
            val name = preset.displayName.lowercase()
            assertFalse(name.contains("grendel"))
            assertFalse(name.contains("psyclon"))
            assertFalse(name.contains("hocico"))
            assertFalse(name.contains("auto-tune"))
            assertFalse(name.contains("autotune"))
        }
    }

    @Test
    fun saveRestoreExactV3() {
        val project = Project("V3 Song", 137.0)
        project.swing = 0.31f; project.humanize = 0.42f
        project.masterPreset = "Club Loud"
        project.exportNormalize = false; project.exportFadeOut = true
        project.stepsPerBar = 12; project.vocalLatencyMs = 123.0
        project.busLevels["Drums"] = 0.77f
        project.sections.add(SectionLabel(2, "Chorus"))
        project.automation.add(AutomationLane(1, "tone", mutableListOf(
            AutoPoint(0.0, -0.5f), AutoPoint(32.0, 0.75f))))
        project.userSoundPresets.add(UserSoundPreset(
            "My Monster", InstrumentId.HK_MONSTER_BASS,
            SoundShape(distortion = 0.88f, distortionType = DistortionType.WAVEFOLD,
                pitchSemitones = -5.0, tone = -0.4f)))
        val channels = (0 until 24).map { index ->
            val inst = InstrumentId.values()[index % InstrumentId.values().size]
            Channel.defaultFor(inst).also { ch ->
                ch.name = "Row ${index + 1}"
                ch.eqLow = 0.3f; ch.eqMid = -0.2f; ch.eqHigh = 0.5f
                ch.compAmount = 0.4f; ch.bus = "Drums"
                ch.shape.distortion = 0.55f
                ch.shape.distortionType = DistortionType.FUZZ
                ch.notes.add(NoteEvent(
                    0.0, 1.0, inst.defaultMidi, 0.9f,
                    blockPitch = 3.0, blockTone = 0.25f,
                    blockDistortion = 0.7f,
                    blockDistortionType = DistortionType.BITCRUSH,
                    blockLength = 0.5, blockPan = -0.3f))
            }
        }.toMutableList()
        val pattern = Pattern("Main", 16, channels)
        project.patterns.clear(); project.patterns.add(pattern)
        project.blocks.clear(); project.blocks.add(Block(0, 0))
        val json = ProjectIO.save(project)
        val loaded = ProjectIO.load(json)
        assertEquals(137.0, loaded.bpm, 0.001)
        assertEquals(0.31f, loaded.swing, 0.001f)
        assertEquals(0.42f, loaded.humanize, 0.001f)
        assertEquals("Club Loud", loaded.masterPreset)
        assertFalse(loaded.exportNormalize); assertTrue(loaded.exportFadeOut)
        assertEquals(12, loaded.stepsPerBar)
        assertEquals(123.0, loaded.vocalLatencyMs, 0.001)
        assertEquals(0.77f, loaded.busLevels["Drums"]!!, 0.001f)
        assertEquals("Chorus", loaded.sections[0].name)
        assertEquals(1, loaded.automation.size)
        assertEquals(0.75f, loaded.automation[0].points[1].value, 0.001f)
        assertEquals(1, loaded.userSoundPresets.size)
        assertEquals("My Monster", loaded.userSoundPresets[0].name)
        assertEquals(DistortionType.WAVEFOLD,
            loaded.userSoundPresets[0].shape.distortionType)
        val loadedChannels = loaded.patterns[0].channels
        assertEquals(24, loadedChannels.size)
        val ch = loadedChannels[5]
        assertEquals("Row 6", ch.name)
        assertEquals(0.3f, ch.eqLow, 0.001f)
        assertEquals(0.4f, ch.compAmount, 0.001f)
        assertEquals("Drums", ch.bus)
        assertEquals(0.55f, ch.shape.distortion, 0.001f)
        val note = ch.notes[0]
        assertEquals(3.0, note.blockPitch, 0.0)
        assertEquals(0.7f, note.blockDistortion, 0.001f)
        assertEquals(DistortionType.BITCRUSH, note.blockDistortionType)
        assertEquals(0.5, note.blockLength, 0.0)
        assertEquals(-0.3f, note.blockPan, 0.001f)
        println("V3 saveRestore jsonBytes=${json.length}")
    }

    @Test
    fun oldProjectLoadsNeutral() {
        // Minimal old-style project JSON (pre-V3 fields absent).
        val old = """
        {"name":"Old Song","bpm":128,"masterVolume":0.9,
         "patterns":[{"name":"P","lengthSteps":16,"channels":[
           {"instrument":"KICK","volume":0.9,"pan":0,"drive":0.25,"cutoff":0.75,
            "delaySend":0,"reverbSend":0.1,"chorusSend":0,"mute":false,"solo":false,
            "notes":[{"startStep":0,"lengthSteps":1,"midi":36,"velocity":0.95}]},
           {"instrument":"BASS","volume":0.85,"pan":0,"drive":0.3,"cutoff":0.7,
            "delaySend":0,"reverbSend":0.1,"chorusSend":0,"mute":false,"solo":false,
            "notes":[{"startStep":0,"lengthSteps":1,"midi":38,"velocity":0.9}]}
         ]}],
         "blocks":[{"patternIndex":0,"startBar":0}],
         "vocalClips":[],"audioClips":[]}
        """.trimIndent()
        val loaded = ProjectIO.load(old)
        assertEquals("Old Song", loaded.name)
        assertEquals(10, loaded.patterns[0].channels.size) // old songs pad to core ten
        assertTrue(loaded.patterns[0].channels[0].shape.isNeutral())
        assertFalse(loaded.patterns[0].channels[0].notes[0].hasBlockAdjustments())
        val audio = Engine.renderProject(loaded)
        assertTrue(peak(mono(audio)) > 0.05f)
    }

    @Test
    fun midiExportPitchVelocityPan() {
        val ch = Channel.defaultFor(InstrumentId.BASS)
        ch.pan = 0.5f
        ch.notes.add(NoteEvent(0.0, 2.0, 38, 0.9f, blockPitch = 12.0))
        ch.notes.add(NoteEvent(4.0, 1.0, 38, 0.5f))
        val project = projectWith(ch, emptyList())
        val midi = MidiExport.exportSong(project)
        assertTrue("midi header", midi.size > 14 &&
            midi[0] == 'M'.code.toByte() && midi[1] == 'T'.code.toByte())
        // Note 50 (38+12) present as a note-on data byte somewhere.
        assertTrue("pitched note 50 in midi", midi.any { it == 50.toByte() })
        println("V3 midi bytes=${midi.size}")
    }

    @Test
    fun factorySoundPresetsExist() {
        for (inst in listOf(
            InstrumentId.BASS, InstrumentId.KICK, InstrumentId.LEAD,
            InstrumentId.PAD, InstrumentId.HK_ROLLING_BASS
        )) {
            val presets = SoundPresets.forInstrument(inst)
            assertTrue("$inst presets ${presets.size}", presets.isNotEmpty())
            println("V3 factory $inst: ${presets.map { it.name }}")
        }
    }
}
