package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

class DarkToolsTest {
    private fun sine(freq: Double, seconds: Double = 0.5, amp: Float = 0.5f): FloatArray =
        FloatArray((seconds * SAMPLE_RATE).toInt()) {
            (amp * sin(2.0 * PI * freq * it / SAMPLE_RATE)).toFloat()
        }

    private fun rms(a: FloatArray): Double =
        sqrt(a.sumOf { (it * it).toDouble() } / maxOf(1, a.size))

    private fun peak(a: FloatArray) = a.maxOfOrNull { abs(it) } ?: 0f

    @Test fun libraryGrewTo109With46Hellektro() {
        assertEquals(109, InstrumentId.values().size)
        assertEquals(46, InstrumentId.values().count {
            it.category == InstrumentCategory.HELLEKTRO
        })
        assertEquals(57, VocalPreset.values().size) // 36 + 6 scream/growl + 6 genre, v3.22
    }

    @Test fun newInstrumentsRenderAudibleAndFinite() {
        val news = listOf(
            InstrumentId.CATHEDRAL_SCREAM_LEAD, InstrumentId.FACTORY_BASS,
            InstrumentId.STEAM_HISS, InstrumentId.COMB_CLANG,
            InstrumentId.RUST_DRONE, InstrumentId.TERROR_CHOIR,
            InstrumentId.CLUB_STAB, InstrumentId.SUB_PULSE,
            InstrumentId.FUNERAL_ORGAN, InstrumentId.WIDOW_STRINGS,
            InstrumentId.CRYPT_BELL, InstrumentId.MOONLIT_PIANO,
            InstrumentId.FACTORY_KICK, InstrumentId.FACTORY_SNARE,
            InstrumentId.SHEET_METAL, InstrumentId.STEAM_HAT,
            InstrumentId.BREAKDOWN_CHUG, InstrumentId.TWINKLE_LEAD
        )
        for (inst in news) {
            Voice.resetSeeds()
            val n = SAMPLE_RATE
            val mix = FloatArray(n * 2); val bus = FloatArray(n * 2)
            Voice(inst, inst.defaultMidi, 0.95f, n.toLong(),
                0.4f, 0.7f, 0.9f, 0f, 0f, 0f, 0f)
                .render(mix, bus, bus, bus, 0, n, null)
            assertTrue("$inst silent", peak(mix) > 0.02f)
            assertTrue("$inst not finite", mix.all { it.isFinite() })
            assertTrue("$inst clipping hard", peak(mix) < 4f)
        }
    }

    @Test fun macrosChangeChannelAndResetRestores() {
        val ch = Channel(InstrumentId.BASS)
        DarkTools.MACROS.first { it.name == "Monster" }.apply(ch)
        assertEquals(-12.0, ch.shape.pitchSemitones, 0.001)
        assertTrue(ch.shape.distortion > 0.8f)
        DarkTools.MACROS.first { it.name == "Reset Shaping" }.apply(ch)
        assertTrue(ch.shape.isNeutral())
        assertEquals(10, DarkTools.MACROS.size)
    }

    @Test fun ringModAddsSidebands() {
        val input = sine(440.0)
        val out = DarkTools.ringMod(input, SAMPLE_RATE, 90.0, 1f)
        assertEquals(input.size, out.size)
        assertTrue(rms(out) > 0.05)
        // Ring output differs strongly from the plain sine.
        var diff = 0.0
        for (i in input.indices) diff += abs(out[i] - input[i])
        assertTrue(diff / input.size > 0.05)
    }

    @Test fun combResonanceRingsAfterImpulse() {
        val input = FloatArray(SAMPLE_RATE / 2)
        input[0] = 1f
        val out = DarkTools.combResonance(input, SAMPLE_RATE, 220.0, 0.85f, 0.8f)
        val tail = out.copyOfRange(SAMPLE_RATE / 4, SAMPLE_RATE / 2)
        assertTrue("comb tail silent", peak(tail) > 0.001f)
    }

    @Test fun formantShapeChangesTone() {
        val input = sine(300.0)
        val dark = DarkTools.formantShape(input, SAMPLE_RATE, -6.0, 0.9f)
        assertTrue(dark.all { it.isFinite() })
        assertTrue(rms(dark) > 0.01)
    }

    @Test fun deEssTamesSibilance() {
        val input = sine(8000.0, amp = 0.8f)
        val out = DarkTools.deEss(input, SAMPLE_RATE, 1f)
        assertTrue(rms(out) < rms(input) * 0.85)
    }

    @Test fun gateDropsQuietParts() {
        val quiet = sine(440.0, amp = 0.005f)
        val out = DarkTools.gate(quiet, SAMPLE_RATE, -30.0, 0.02f)
        val tail = out.copyOfRange(out.size / 2, out.size)
        assertTrue(rms(tail) < rms(quiet) * 0.3)
    }

    @Test fun telephoneBandLimits() {
        val low = sine(80.0, amp = 0.8f)
        val out = DarkTools.telephone(low, SAMPLE_RATE, 0.5f)
        assertTrue(rms(out) < rms(low) * 0.6)
    }

    @Test fun multibandDistortionAddsHarmonicsSafely() {
        val input = sine(220.0, amp = 0.6f)
        val out = DarkTools.multibandDistortion(input, SAMPLE_RATE, 0.9f)
        assertTrue(out.all { it.isFinite() })
        assertTrue(peak(out) < 2.5f)
        var diff = 0.0
        for (i in input.indices) diff += abs(out[i] - input[i])
        assertTrue(diff / input.size > 0.02)
    }

    @Test fun impulseResponsesAreOursAndDecaying() {
        for (room in DarkTools.Room.values()) {
            val ir = DarkTools.impulseResponse(room, SAMPLE_RATE)
            assertTrue(ir.size > SAMPLE_RATE / 4)
            val head = rms(ir.copyOfRange(0, ir.size / 4))
            val tail = rms(ir.copyOfRange(ir.size * 3 / 4, ir.size))
            assertTrue("${room.name} does not decay", tail < head)
            // Deterministic: same room, same IR every render.
            val again = DarkTools.impulseResponse(room, SAMPLE_RATE)
            assertArrayEquals(ir, again, 0f)
        }
        assertEquals(6, DarkTools.Room.values().size)
    }

    @Test fun convolutionMatchesKnownAnswer() {
        val input = floatArrayOf(1f, 0f, 0f, 0f)
        val ir = floatArrayOf(0.5f, 0.25f, 0.125f)
        val out = DarkTools.convolve(input, ir)
        assertEquals(6, out.size)
        assertEquals(0.5f, out[0], 0.001f)
        assertEquals(0.25f, out[1], 0.001f)
        assertEquals(0.125f, out[2], 0.001f)
        assertEquals(0f, out[3], 0.001f)
    }

    @Test fun convolutionReverbAddsTailEnergy() {
        val input = sine(440.0, seconds = 0.25)
        val out = DarkTools.convolutionReverb(
            input, SAMPLE_RATE, DarkTools.Room.CATHEDRAL, 0.7f)
        assertEquals(input.size, out.size)
        assertTrue(out.all { it.isFinite() })
        assertTrue(rms(out) > rms(input) * 0.5)
    }

    @Test fun newVocalPresetsProcess() {
        val input = sine(220.0, seconds = 0.4, amp = 0.6f)
        for (preset in listOf(
            VocalPreset.CATHEDRAL_SCREAM, VocalPreset.FACTORY_ROBOT,
            VocalPreset.TERROR_WHISPER, VocalPreset.MEGAPHONE_RIOT,
            VocalPreset.GRAVE_CHOIR, VocalPreset.CLUB_TERROR_SHOUT
        )) {
            val out = VocalChain.process(input, SAMPLE_RATE, preset)
            assertTrue("${preset.name} silent", peak(out) > 0.01f)
            assertTrue("${preset.name} not finite", out.all { it.isFinite() })
        }
    }

    @Test fun stutterRepeatsSlice() {
        val input = sine(440.0, seconds = 0.5)
        val out = DarkTools.stutter(input, SAMPLE_RATE, 120.0, 4, 1f)
        assertEquals(input.size, out.size)
        assertTrue(out.all { it.isFinite() })
        assertTrue(rms(out) > 0.05)
    }
}
