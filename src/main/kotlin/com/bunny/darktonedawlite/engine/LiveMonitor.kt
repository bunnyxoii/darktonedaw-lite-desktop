package com.bunny.darktonedawlite.engine

import kotlin.math.abs

/**
 * Hear Myself Live (v3.35): microphone input monitoring through
 * the chosen vocal row's whole live stack.
 *
 * The mic block runs through the very same
 * [LiveVocalStackProcessor] the recorded vocal plays through,
 * reading the layer list fresh every block, so every preset,
 * layer, bypass, reorder and knob on the row is heard while it
 * is tweaked — no restart, no re-render. Row volume and pan are
 * applied the same way vocal playback applies them, then the
 * separate Hear Myself level, a short fade-in/out so switching
 * never pops, and a feedback guard that ducks the monitor when
 * the output sits at the ceiling (the speakers-into-mic squeal
 * starting) and eases back when it calms down.
 *
 * Honest realtime limits, said plainly in the app too: a Reverse
 * layer cannot reverse a voice that has not been sung yet, so
 * live it is heard forward (the recording and bake still
 * reverse); row timing offset / speed place recorded blocks on
 * the grid and do not apply to the live voice; Mute/Solo shape
 * recorded playback and never silence the monitor she switched
 * on on purpose.
 *
 * This file is pure DSP + a ring buffer: no audio device, no
 * project mutation. The desktop shell owns the mic/output lines
 * and feeds blocks in; tests drive it with a simulated mic.
 */
object LiveMonitor {
    const val LABEL = "Hear Myself Live"

    /** Plain-words warning shown before it first switches on. */
    const val HEADPHONE_WARNING =
        "Use headphones if you can. With speakers, the microphone " +
            "hears your own voice coming back and it can squeal " +
            "(feedback) — start with the Hear Myself level low, " +
            "keep the mic away from the speakers, and tap the " +
            "button again to stop it straight away."

    /** Mic/output block the monitor uses for a chosen buffer
     *  setting. The setting is respected as chosen (smaller =
     *  she hears herself sooner, bigger = safer on a slow PC);
     *  only corrupt values are pulled back into range. */
    fun blockFrames(bufferFrames: Int): Int =
        bufferFrames.coerceIn(256, 4096)

    /** Rough hear-yourself delay: one mic block in, one ring
     *  block waiting, one output block out, at 48 kHz. The
     *  device itself adds a little more on top. */
    fun approxLatencyMs(bufferFrames: Int): Int =
        Math.round(blockFrames(bufferFrames) * 3 * 1000.0 / 48000.0).toInt()
}

/**
 * Stereo ring between the mic thread (writer) and the output
 * thread (reader). Bounded: if the reader falls behind, the
 * oldest frames are dropped (counted) instead of the delay
 * growing forever; if the writer falls behind, the reader gets
 * silence for the missing frames (counted) instead of stale
 * audio repeating. Either way the monitor stays near-live.
 */
class LiveMonitorRing(capacityFrames: Int = 16384) {
    private val capacity = capacityFrames.coerceIn(1024, 1 shl 20)
    private val buf = FloatArray(capacity * 2)
    private var readPos = 0
    private var writePos = 0
    private var filled = 0

    var droppedFrames: Long = 0
        private set
    var underrunFrames: Long = 0
        private set
    // After a drop/underrun the waveform jumps: ramp the next
    // ~2.7 ms back in instead of clicking (v3.37).
    private var rampFrames = 0

    @Synchronized
    fun available(): Int = filled

    @Synchronized
    fun clear() {
        readPos = 0; writePos = 0; filled = 0; rampFrames = 128
    }

    /** Write [frames] stereo frames from [src] at frame offset. */
    @Synchronized
    fun write(src: FloatArray, srcFrameOffset: Int, frames: Int) {
        if (srcFrameOffset < 0 || frames <= 0) return
        val n = minOf(frames, (src.size / 2 - srcFrameOffset).coerceAtLeast(0))
        // Latency bound (v3.37): if the output stalled and the
        // ring backed up, shed the oldest audio back to a
        // near-live delay instead of hearing herself a third
        // of a second late for the rest of the session.
        val highWater = capacity * 3 / 4
        if (filled > highWater) {
            val shed = filled - capacity / 2
            readPos = (readPos + shed) % capacity
            filled -= shed
            droppedFrames += shed
            rampFrames = 128
        }
        for (i in 0 until n) {
            if (filled == capacity) {
                // Full: drop the oldest frame, keep the newest.
                readPos = (readPos + 1) % capacity
                filled--
                droppedFrames++
                rampFrames = 128
            }
            buf[writePos * 2] = Dsp.fin(src[(srcFrameOffset + i) * 2], 0f)
            buf[writePos * 2 + 1] = Dsp.fin(src[(srcFrameOffset + i) * 2 + 1], 0f)
            writePos = (writePos + 1) % capacity
            filled++
        }
    }

    /** Add [frames] stereo frames into [dst] (the output block
     *  being mixed) at frame offset, scaled by [gain]. Missing
     *  frames add nothing — the grid/synth/decks under it keep
     *  sounding exactly as they were. Returns frames supplied. */
    @Synchronized
    fun mixInto(dst: FloatArray, dstFrameOffset: Int, frames: Int, gain: Float = 1f): Int {
        if (dstFrameOffset < 0 || frames <= 0) return 0
        val n = minOf(frames, (dst.size / 2 - dstFrameOffset).coerceAtLeast(0))
        val g = Dsp.fin(gain, 0f).coerceIn(0f, 2f)
        val take = minOf(n, filled)
        for (i in 0 until take) {
            var gg = g
            if (rampFrames > 0) {
                gg = g * (129 - rampFrames) / 128f
                rampFrames--
            }
            dst[(dstFrameOffset + i) * 2] += buf[readPos * 2] * gg
            dst[(dstFrameOffset + i) * 2 + 1] += buf[readPos * 2 + 1] * gg
            readPos = (readPos + 1) % capacity
        }
        filled -= take
        if (take < n) { underrunFrames += (n - take); rampFrames = 128 }
        return take
    }
}

/**
 * One live monitor voice: mic mono in, stereo out, through the
 * row's current stack. Stateful like playback (reverb/delay
 * tails ring across blocks, slider moves glide), and safe on
 * corrupt input: non-finite samples and knobs never poison it.
 */
class LiveMonitorProcessor(sampleRateIn: Int = SAMPLE_RATE) {
    private val sampleRate = sampleRateIn.coerceIn(4000, 384000)
    private val stack = LiveVocalStackProcessor(sampleRate)
    private var scratchIn = FloatArray(0)
    private var scratchOut = FloatArray(0)
    private val panTmp = FloatArray(2)

    /** Fade toward on/off so switching never pops or slams. */
    private var fade = 0f
    var enabled: Boolean = false
        private set

    /** Feedback guard gain, 1 = untouched, ducks toward 0.15
     *  while the output sits at the ceiling. */
    var guardDuck: Float = 1f
        private set

    var inputPeak: Float = 0f
        private set
    var outputPeak: Float = 0f
        private set

    private var decayingRawPeak = 0f

    fun setEnabled(on: Boolean) {
        // Re-enabling after a full fade-out starts clean
        // (v3.37): the old session's reverb/delay tail must
        // not burst over the first new note. A quick toggle
        // mid-fade keeps continuity instead.
        if (on && !enabled && fade <= 0.0005f) reset()
        enabled = on
        if (on) guardDuck = 1f
    }

    /** Back to a brand-new monitor: no tail, no guard duck. */
    fun reset() {
        stack.reset()
        fade = 0f
        guardDuck = 1f
        inputPeak = 0f
        outputPeak = 0f
        decayingRawPeak = 0f
    }

    /** True once a switch-off fade has fully landed. */
    fun fadedOut(): Boolean = !enabled && fade <= 0.0005f

    /**
     * Process [count] mono mic samples from [input] at
     * [inputOffset] into interleaved stereo [out] at frame
     * [outOffset]. [layers] is read fresh — pass the row's
     * current effective stack every block and every tweak is
     * heard on the next block. Returns frames written.
     */
    fun processBlock(
        input: FloatArray, inputOffset: Int, countIn: Int,
        layers: List<VocalEffectLayer>, bpm: Double,
        trackVolume: Float, trackPan: Float, monitorLevel: Float,
        bypassAll: Boolean,
        out: FloatArray, outOffset: Int = 0
    ): Int {
        if (inputOffset < 0 || outOffset < 0) return 0
        val count = minOf(
            countIn,
            (input.size - inputOffset).coerceAtLeast(0),
            (out.size / 2 - outOffset).coerceAtLeast(0),
            sampleRate * 2
        )
        if (count <= 0) return 0
        if (scratchIn.size < count) {
            scratchIn = FloatArray(count)
            scratchOut = FloatArray(count * 2)
        }
        var inPeak = 0f
        for (i in 0 until count) {
            val x = Dsp.fin(input[inputOffset + i], 0f).coerceIn(-1.5f, 1.5f)
            scratchIn[i] = x
            if (abs(x) > inPeak) inPeak = abs(x)
        }
        inputPeak = inPeak
        // Normalize has no whole recording to measure live, so it
        // follows a slowly-decaying recent peak instead.
        decayingRawPeak = maxOf(inPeak, decayingRawPeak * 0.995f)
        stack.rawPeak = decayingRawPeak

        stack.processBlock(
            scratchIn, 0, count, layers, bpm, scratchOut, 0, bypassAll
        )

        val volume = Dsp.fin(trackVolume, 0.9f).coerceIn(0f, 1.5f) *
            Dsp.fin(monitorLevel, 0.8f).coerceIn(0f, 1.5f)
        Dsp.panGains(Dsp.fin(trackPan, 0f), panTmp)
        val gainL = volume * panTmp[0] * 1.4142f
        val gainR = volume * panTmp[1] * 1.4142f

        // ~30 ms fade in/out, per sample so block size (the
        // buffer setting) never changes how the switch feels.
        val fadeStep = 1f / (0.030f * sampleRate)
        val target = if (enabled) 1f else 0f
        var outPeak = 0f
        for (i in 0 until count) {
            fade = when {
                fade < target -> minOf(target, fade + fadeStep)
                fade > target -> maxOf(target, fade - fadeStep)
                else -> fade
            }
            val g = fade * guardDuck
            var l = Dsp.fin(scratchOut[i * 2], 0f) * gainL * g
            var r = Dsp.fin(scratchOut[i * 2 + 1], 0f) * gainR * g
            // Soft ceiling: a feedback build-up rounds off
            // instead of hard-clipping into a harsher squeal.
            if (l > 0.7f) l = 0.7f + 0.29f * Dsp.fastTanh((l - 0.7f) / 0.29f)
            if (l < -0.7f) l = -(0.7f + 0.29f * Dsp.fastTanh((-l - 0.7f) / 0.29f))
            if (r > 0.7f) r = 0.7f + 0.29f * Dsp.fastTanh((r - 0.7f) / 0.29f)
            if (r < -0.7f) r = -(0.7f + 0.29f * Dsp.fastTanh((-r - 0.7f) / 0.29f))
            out[(outOffset + i) * 2] = l
            out[(outOffset + i) * 2 + 1] = r
            if (abs(l) > outPeak) outPeak = abs(l)
            if (abs(r) > outPeak) outPeak = abs(r)
        }
        outputPeak = outPeak

        // Feedback guard: sustained ceiling-level output is the
        // squeal starting — duck fast, recover slow. Ordinary
        // loud singing under the ceiling is left alone.
        if (enabled && outPeak > 0.90f) {
            guardDuck = maxOf(0.15f, guardDuck * 0.65f)
        } else if (outPeak < 0.70f && guardDuck < 1f) {
            guardDuck = minOf(1f, guardDuck * 1.03f + 0.002f)
        }
        return count
    }
}
