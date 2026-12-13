package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.Beatbox
import com.bunny.darktonedawlite.engine.BeatboxKind
import com.bunny.darktonedawlite.engine.Engine
import com.bunny.darktonedawlite.engine.InstrumentId
import com.bunny.darktonedawlite.engine.Project
import com.bunny.darktonedawlite.engine.SAMPLE_RATE
import com.bunny.darktonedawlite.engine.peakOf
import com.bunny.darktonedawlite.engine.rmsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Beatbox fixtures: synthesized mouth-like hits at known steps/tempo.
 *  - kick  "boom": low sine thump, pitch dropping 130 -> 55 Hz
 *  - snare "ka":   mid noise burst
 *  - hat   "tss":  highpassed noise tick, very short
 *  - perc  "tk":   short mid click / tom-ish blip
 */
class BeatboxTest {

    private var noiseState = 0x2545F491
    private fun noise(): Float {
        var x = noiseState
        x = x xor (x shl 13); x = x xor (x ushr 17); x = x xor (x shl 5)
        noiseState = x
        return (x ushr 8) / 8388608f - 1f
    }

    private fun addKick(out: FloatArray, startSec: Double, amp: Float = 0.9f) {
        val start = (startSec * SAMPLE_RATE).toInt()
        var phase = 0.0
        for (i in 0 until SAMPLE_RATE / 3) {
            val idx = start + i
            if (idx >= out.size) break
            val t = i.toDouble() / SAMPLE_RATE
            val freq = 55.0 + 75.0 * exp(-t * 30.0)
            phase += 2.0 * PI * freq / SAMPLE_RATE
            out[idx] += (sin(phase) * amp * exp(-t * 14.0)).toFloat()
        }
    }

    private fun addSnare(out: FloatArray, startSec: Double, amp: Float = 0.75f) {
        val start = (startSec * SAMPLE_RATE).toInt()
        var lp = 0f
        var hpPrevIn = 0f
        var hpPrevOut = 0f
        for (i in 0 until SAMPLE_RATE / 4) {
            val idx = start + i
            if (idx >= out.size) break
            val t = i.toDouble() / SAMPLE_RATE
            val n = noise()
            lp += 0.45f * (n - lp)                       // tame the very top
            val hp = 0.92f * (hpPrevOut + lp - hpPrevIn) // remove the lows
            hpPrevIn = lp; hpPrevOut = hp
            val body = sin(2.0 * PI * 190.0 * t).toFloat() * 0.35f * exp(-t * 40.0).toFloat()
            out[idx] += (hp * 1.5f + body) * amp * exp(-t * 22.0).toFloat()
        }
    }

    private fun addHat(out: FloatArray, startSec: Double, amp: Float = 0.55f) {
        val start = (startSec * SAMPLE_RATE).toInt()
        var prev = 0f
        var prev2 = 0f
        for (i in 0 until SAMPLE_RATE / 12) {
            val idx = start + i
            if (idx >= out.size) break
            val t = i.toDouble() / SAMPLE_RATE
            val n = noise()
            val hp = n - prev           // crude high-pass, twice
            val hp2 = hp - prev2
            prev = n; prev2 = hp
            out[idx] += hp2 * 0.7f * amp * exp(-t * 90.0).toFloat()
        }
    }

    private fun addPerc(out: FloatArray, startSec: Double, amp: Float = 0.6f) {
        // Tom-ish mouth "do": mid sine blip with a click.
        val start = (startSec * SAMPLE_RATE).toInt()
        for (i in 0 until SAMPLE_RATE / 5) {
            val idx = start + i
            if (idx >= out.size) break
            val t = i.toDouble() / SAMPLE_RATE
            val tone = sin(2.0 * PI * 320.0 * t).toFloat() * exp(-t * 26.0).toFloat()
            val click = if (t < 0.004) noise() * 0.4f else 0f
            out[idx] += (tone * 0.8f + click) * amp
        }
    }

    /** 1 bar at 120 BPM: step = 0.125 s. Kick 0,8 snare 4,12 hat 2,6,10,14. */
    private fun oneBarFixture(bpm: Double = 120.0): FloatArray {
        noiseState = 0x1234567
        val out = FloatArray((2.2 * SAMPLE_RATE).toInt())
        val step = 60.0 / bpm / 4.0
        for (s in listOf(0, 8)) addKick(out, s * step)
        for (s in listOf(4, 12)) addSnare(out, s * step)
        for (s in listOf(2, 6, 10, 14)) addHat(out, s * step)
        return out
    }

    @Test
    fun classifiesAndPlacesOneBarExactly() {
        val result = Beatbox.analyse(oneBarFixture())
        println(
            "beatbox 1-bar: hits=${result.hits.size} " +
                result.hits.joinToString { "${it.kind}@${"%.3f".format(it.timeSec)}s conf=${"%.2f".format(it.confidence)} low=${"%.2f".format(it.lowRatio)} mid=${"%.2f".format(it.midRatio)} high=${"%.2f".format(it.highRatio)} decay=${"%.3f".format(it.decaySec)}" }
        )
        assertEquals("hits: ${result.hits.map { it.kind to it.timeSec }}", 8, result.hits.size)
        assertEquals(2, result.countOf(BeatboxKind.KICK))
        assertEquals(2, result.countOf(BeatboxKind.SNARE))
        assertEquals(4, result.countOf(BeatboxKind.HAT))

        val notes = Beatbox.toNotes(result.hits, bpm = 120.0, bars = 1, strength = 1f)
        assertEquals(
            listOf(0.0, 8.0),
            notes[InstrumentId.KICK]!!.map { it.startStep }
        )
        assertEquals(
            listOf(4.0, 12.0),
            notes[InstrumentId.SNARE]!!.map { it.startStep }
        )
        assertEquals(
            listOf(2.0, 6.0, 10.0, 14.0),
            notes[InstrumentId.HAT]!!.map { it.startStep }
        )
        assertTrue("avg confidence ${result.averageConfidence}",
            result.averageConfidence > 0.5f)
    }

    @Test
    fun twoBarsWithPercAndLayeringAndUndo() {
        noiseState = 0x7654321
        val bpm = 140.0
        val stepSec = 60.0 / bpm / 4.0
        val out = FloatArray((2 * 16 * stepSec * SAMPLE_RATE + SAMPLE_RATE / 2).toInt())
        // Bar 1: kick 0,10 snare 4,12 hat every odd 8th, perc 7,15
        // Bar 2: kick 16,24,27 snare 20,28 hat 18,22,26,30
        for (s in listOf(0, 10, 16, 24, 27)) addKick(out, s * stepSec)
        for (s in listOf(4, 12, 20, 28)) addSnare(out, s * stepSec)
        for (s in listOf(2, 6, 14, 18, 22, 26, 30)) addHat(out, s * stepSec)
        for (s in listOf(7, 15)) addPerc(out, s * stepSec)

        val result = Beatbox.analyse(out)
        println(
            "beatbox 2-bar: hits=${result.hits.size} kick=${result.countOf(BeatboxKind.KICK)} " +
                "snare=${result.countOf(BeatboxKind.SNARE)} hat=${result.countOf(BeatboxKind.HAT)} " +
                "perc=${result.countOf(BeatboxKind.PERC)} avgConf=${result.averageConfidence}"
        )
        // Honest bar: at least 16 of 18 hits found, most kinds right.
        assertTrue("hits ${result.hits.size}", result.hits.size >= 16)
        assertTrue("kicks ${result.countOf(BeatboxKind.KICK)}",
            result.countOf(BeatboxKind.KICK) >= 4)
        assertTrue("snares ${result.countOf(BeatboxKind.SNARE)}",
            result.countOf(BeatboxKind.SNARE) >= 3)
        assertTrue("hats ${result.countOf(BeatboxKind.HAT)}",
            result.countOf(BeatboxKind.HAT) >= 5)

        val project = Project(bpm = bpm)
        val pattern = project.patterns[0]
        // Something already in the pattern must survive layering.
        pattern.channel(InstrumentId.BASS).notes.add(
            com.bunny.darktonedawlite.engine.NoteEvent(0.0, 16.0, 38, 0.9f)
        )
        val layer1 = Beatbox.applyToPattern(project, pattern, result.hits, bars = 2)
        assertEquals(32, pattern.lengthSteps)
        assertEquals(1, pattern.channel(InstrumentId.BASS).notes.size)
        val layerNotes = pattern.channels.sumOf { ch ->
            ch.notes.count { it.layerId == layer1.id }
        }
        assertTrue("layer notes $layerNotes", layerNotes >= 16)

        // Second take layers over the first without erasing it.
        val layer2 = Beatbox.applyToPattern(
            project, pattern, Beatbox.analyse(oneBarFixture(bpm)).hits, bars = 1
        )
        assertEquals(2, project.beatboxLayers.size)
        assertTrue(pattern.channels.sumOf { ch -> ch.notes.count { it.layerId == layer1.id } } >= 16)
        assertEquals(8, pattern.channels.sumOf { ch -> ch.notes.count { it.layerId == layer2.id } })

        // Muted layer is silent in the render; solo isolates it.
        project.blocks.add(com.bunny.darktonedawlite.engine.Block(0, 0))
        val full = Engine.renderProject(project)
        layer1.mute = true
        layer2.mute = true
        val muted = Engine.renderProject(project)
        assertTrue("muting layers should change the sound",
            rmsOf(full) > rmsOf(muted) + 0.005)
        layer1.mute = false; layer2.mute = false
        layer2.solo = true
        val soloed = Engine.renderProject(project)
        assertTrue(rmsOf(soloed) > 0.005)
        assertTrue(peakOf(soloed) <= 0.99f)
        layer2.solo = false

        // One-tap undo removes exactly that take.
        Beatbox.removeLayer(project, layer2.id)
        assertEquals(1, project.beatboxLayers.size)
        assertEquals(0, pattern.channels.sumOf { ch -> ch.notes.count { it.layerId == layer2.id } })
        assertTrue(pattern.channels.sumOf { ch -> ch.notes.count { it.layerId == layer1.id } } >= 16)
    }

    @Test
    fun quantizeStrengthAndSwingAndRowSwap() {
        // Hits played slightly late (30 ms) at 120 BPM.
        noiseState = 0x2222222
        val out = FloatArray((2.2 * SAMPLE_RATE).toInt())
        addKick(out, 0.030)
        addSnare(out, 0.5 + 0.030)
        addHat(out, 1.0 + 0.030) // step 8 (even)
        addHat(out, 1.125 + 0.030) // step 9 (odd)
        val result = Beatbox.analyse(out)
        assertEquals(4, result.hits.size)

        // Strength 0 keeps the late timing; strength 1 snaps to the grid.
        val loose = Beatbox.toNotes(result.hits, 120.0, 1, strength = 0f)
        val kickLoose = loose[InstrumentId.KICK]!!.first().startStep
        assertTrue("loose kick at $kickLoose should be late of 0", kickLoose > 0.1)
        val tight = Beatbox.toNotes(result.hits, 120.0, 1, strength = 1f)
        assertEquals(0.0, tight[InstrumentId.KICK]!!.first().startStep, 0.001)
        assertEquals(4.0, tight[InstrumentId.SNARE]!!.first().startStep, 0.001)

        // Swing delays the odd 16th only.
        val swung = Beatbox.toNotes(result.hits, 120.0, 1, strength = 1f, swing = 0.3f)
        val hatSteps = swung[InstrumentId.HAT]!!.map { it.startStep }.sorted()
        assertEquals(8.0, hatSteps[0], 0.001)
        assertEquals(9.3, hatSteps[1], 0.001)

        // Row swap: kicks land on the bass channel instead.
        val swapped = Beatbox.toNotes(
            result.hits, 120.0, 1, strength = 1f,
            rowInstruments = mapOf(BeatboxKind.KICK to InstrumentId.BASS)
        )
        assertTrue(swapped[InstrumentId.BASS]!!.isNotEmpty())
        assertTrue(swapped[InstrumentId.KICK].isNullOrEmpty())
    }

    @Test
    fun quietNoisyAndEmptyInputGetPlainGuidance() {
        val quiet = Beatbox.analyse(FloatArray(SAMPLE_RATE) { 0.001f })
        assertTrue(quiet.hits.isEmpty())
        assertTrue(quiet.guidance!!.contains("too quiet"))

        val empty = Beatbox.analyse(FloatArray(100))
        assertTrue(empty.hits.isEmpty())
        assertTrue(empty.guidance!!.contains("too short"))

        // Loud steady hiss: no clear hits or a noise warning, never a crash.
        noiseState = 0x3333333
        val hiss = FloatArray(SAMPLE_RATE * 2) { noise() * 0.3f }
        val hissResult = Beatbox.analyse(hiss)
        println("hiss: hits=${hissResult.hits.size} guidance=${hissResult.guidance}")
        assertTrue(
            hissResult.hits.isEmpty() || hissResult.guidance != null ||
                hissResult.averageConfidence < 0.8f
        )

        // Silence.
        val silence = Beatbox.analyse(FloatArray(SAMPLE_RATE * 2))
        assertTrue(silence.hits.isEmpty())
        assertTrue(silence.guidance != null)
    }
}
