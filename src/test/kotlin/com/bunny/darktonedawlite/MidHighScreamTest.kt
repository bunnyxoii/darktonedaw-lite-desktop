package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.LiveVocalProcessor
import com.bunny.darktonedawlite.engine.SAMPLE_RATE
import com.bunny.darktonedawlite.engine.VocalChain
import com.bunny.darktonedawlite.engine.VocalParams
import com.bunny.darktonedawlite.engine.VocalPreset
import com.bunny.darktonedawlite.engine.peakOf
import com.bunny.darktonedawlite.engine.rmsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Mid + high distorted scream presets (v2.2.1, from
 * MID-HIGH-SCREAM-RESEARCH.md) and the Pitch/Tone sliders at the
 * top of the vocal adjustments: pitch/tone are plain params the
 * live processor reads every block, so moving them while the
 * vocal plays is heard right away, smoothly, no restart.
 */
class MidHighScreamTest {

    private val mid = listOf(
        VocalPreset.MID_RIOT_SCREAM,
        VocalPreset.MID_CLUSTER_SHOUT,
        VocalPreset.FACTORY_MID_GROWL
    )
    private val high = listOf(
        VocalPreset.HIGH_TERROR_SCREAM,
        VocalPreset.HIGH_CLUSTER_BANSHEE,
        VocalPreset.GLASS_SHRIEK,
        VocalPreset.SIREN_RIOT
    )

    private fun vocalLike(seconds: Double = 1.5, hz: Double = 196.0): FloatArray {
        val n = (seconds * SAMPLE_RATE).toInt()
        return FloatArray(n) { i ->
            val t = i.toDouble() / SAMPLE_RATE
            val env = 0.75 + 0.25 * sin(2 * PI * 4.0 * t)
            ((sin(2 * PI * hz * t) * 0.55 +
                sin(2 * PI * hz * 2 * t) * 0.25 +
                sin(2 * PI * hz * 3.01 * t) * 0.12) * env * 0.6).toFloat()
        }
    }

    @Test
    fun presetNamesAreTheResearchNames() {
        assertEquals(
            listOf(
                "Mid Riot Scream", "Mid Cluster Shout", "Factory Mid Growl",
                "High Terror Scream", "High Cluster Banshee",
                "Glass Shriek", "Siren Riot"
            ),
            (mid + high).map { it.displayName }
        )
        assertEquals(57, VocalPreset.values().size)
    }

    @Test
    fun midPresetsPitchNearVoiceHighPresetsPitchUp() {
        for (preset in mid) {
            val p = VocalChain.paramsFor(preset)
            assertTrue("$preset mid pitch ${p.pitchShift}",
                p.pitchShift in -2.0..2.0)
            assertTrue("$preset formant down a little", p.formantShift < 0)
            assertTrue("$preset strong cluster", p.cluster >= 0.8f)
            assertTrue("$preset distorted",
                p.grit >= 0.65f && p.distortionAmount >= 0.55f)
            assertTrue("$preset de-essed", p.deEss >= 0.5f)
        }
        for (preset in high) {
            val p = VocalChain.paramsFor(preset)
            assertTrue("$preset high pitch ${p.pitchShift}",
                p.pitchShift in 4.0..12.0)
            assertTrue("$preset formant up", p.formantShift > 0)
            assertTrue("$preset strong cluster", p.cluster >= 0.85f)
            assertTrue("$preset distorted",
                p.grit >= 0.6f && p.distortionAmount >= 0.55f)
            assertTrue("$preset bright tone", p.toneEq > 0.3f)
            assertTrue("$preset strong de-ess", p.deEss >= 0.7f)
        }
    }

    @Test
    fun midHighPresetsRenderLoudAndSafe() {
        val input = vocalLike()
        for (preset in mid + high) {
            val out = VocalChain.process(input, SAMPLE_RATE, preset)
            assertTrue("$preset silent", rmsOf(out) > 0.01)
            assertTrue("$preset clipped", peakOf(out) <= 0.99f)
        }
    }

    private fun stream(
        input: FloatArray, preset: VocalPreset, params: VocalParams,
        atBlock: (Int) -> Unit = {}
    ): FloatArray {
        val processor = LiveVocalProcessor(preset)
        processor.rawPeak = input.maxOfOrNull { abs(it) } ?: 0f
        val block = 1024
        val out = FloatArray(input.size * 2)
        val inBuf = FloatArray(block)
        val outBuf = FloatArray(block * 2)
        var pos = 0
        var blockIndex = 0
        while (pos < input.size) {
            atBlock(blockIndex)
            val n = minOf(block, input.size - pos)
            inBuf.fill(0f)
            input.copyInto(inBuf, 0, pos, pos + n)
            processor.processBlock(inBuf, 0, block, params, 140.0, outBuf, 0)
            outBuf.copyInto(out, pos * 2, 0, n * 2)
            pos += n
            blockIndex++
        }
        return out
    }

    private fun diffRms(a: FloatArray, b: FloatArray, from: Int, to: Int): Double {
        var sum = 0.0
        var count = 0
        for (i in from until minOf(to, minOf(a.size, b.size))) {
            val d = (a[i] - b[i]).toDouble()
            sum += d * d; count++
        }
        return sqrt(sum / maxOf(1, count))
    }

    @Test
    fun pitchAndToneSlidersHeardLiveMidPlayback() {
        val input = vocalLike(2.0)
        val preset = VocalPreset.HIGH_TERROR_SCREAM
        val control = stream(input, preset, VocalChain.paramsFor(preset))
        // Same start; halfway through, drag Pitch up and Tone bright
        // exactly like the top sliders do (params mutate in place).
        val liveParams = VocalChain.paramsFor(preset)
        val live = stream(input, preset, liveParams) { block ->
            if (block == 40) {
                liveParams.pitchShift = 11.0
                liveParams.toneEq = 1.0f
            }
        }
        val changeFrame = 40 * 1024
        val before = diffRms(control, live, SAMPLE_RATE / 2, changeFrame * 2 - 2048)
        val after = diffRms(control, live, (changeFrame + 8192) * 2, live.size)
        assertTrue("same before the move: $before", before < 0.01)
        assertTrue("pitch+tone move heard right away: $after", after > 0.03)
        assertTrue("peak safe",
            (live.maxOfOrNull { abs(it) } ?: 0f) <= 0.98f)
    }
}
