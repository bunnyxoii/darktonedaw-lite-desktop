package com.bunny.darktonedawlite.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Live (streaming) vocal processor: the same chain as [VocalChain.process]
 * but stateful and block-by-block, reading [VocalParams] fresh every block.
 *
 * Bunny's rule (Dec 12): adjust the voice WHILE listening and hear the
 * change right that second — no stop, no re-render wait. So playback and
 * preview run the raw recording through this processor in real time;
 * moving any slider changes the very next block (~21 ms at 1024 frames).
 * The original recording is never touched: params are just settings.
 *
 * Export uses the same processor through RenderSession, so what she hears
 * while tweaking is what lands in the exported song.
 *
 * Honest approximations vs the offline chain: cleanup stages are causal
 * streaming versions of the same recipes; pitch correction estimates from
 * the last ~21 ms and shifts the live stream; formant is the same
 * shelf-pair tone shaping as offline. Reverse is handled by the caller
 * reading the raw clip backwards. Normalize uses the raw clip peak the
 * caller supplies.
 */
class LiveVocalProcessor(
    preset: VocalPreset,
    sampleRateIn: Int = SAMPLE_RATE
) {
    private val sampleRate = sampleRateIn.coerceIn(4000, 384000)
    var preset: VocalPreset = preset
        private set

    private var cfg = VocalChain.configFor(preset)
    private val paramsReuse = VocalParams()

    /** Peak of the raw clip, for the normalize knob. Caller sets it. */
    var rawPeak: Float = 0f

    // ---- cleanup state ----
    private val humNotches = doubleArrayOf(50.0, 60.0, 100.0, 120.0).map {
        Biquad(sampleRate).apply { setNotch(it, 22.0) }
    }
    private val cleanupHp = Biquad(sampleRate).apply { setHighpass(75.0) }
    private var clickLocal = 0f
    private var cleanupEnv = 0f
    private val deEssBand = Biquad(sampleRate).apply { setBandpass(6500.0, 1.1) }
    private var deEssEnv = 0f

    // ---- pitch correction state ----
    private val pitchFrame = FloatArray(1024)
    private var pitchFramePos = 0
    private var sinceEstimate = 0
    private var correctionShift = 0.0
    private val correctionShifter = PitchShifter(0.0, sampleRate)

    // ---- pitch / formant state ----
    private val pitchShifter = PitchShifter(0.0, sampleRate)
    private var lastPitchShift = Double.NaN
    private val formantShelf1 = Biquad(sampleRate)
    private val formantShelf2 = Biquad(sampleRate)
    private var lastFormantShift = Double.NaN

    // ---- base chain state ----
    private val hp = Biquad(sampleRate)
    private val mudCut = Biquad(sampleRate).apply { setBandpass(300.0, 0.8) }
    private val comp1 = Compressor(sampleRate)
    private val comp2 = Compressor(sampleRate).apply {
        ratio = 4.0; thresholdDb = -14.0; attackMs = 3.0; releaseMs = 140.0; makeupDb = 2.0
    }
    private val lpL = Biquad(sampleRate)
    private val lpR = Biquad(sampleRate)
    private var gateEnv = 0.0

    // Voice slots: 0 dry/base, 1..4 cluster or harmony copies,
    // 5 monster octave, 6 preset extra layer.
    private val voiceShifters = Array(7) { PitchShifter(0.0, sampleRate) }
    private val voicePredelays = Array(7) { DelayLine(sampleRate / 10) }
    private val voiceSemis = DoubleArray(7) { Double.NaN }

    private val ring = RingMod(sampleRate)
    private val crush = Bitcrush()
    private val gritLpL = OnePole(sampleRate).apply { setCutoff(6500.0) }
    private val gritLpR = OnePole(sampleRate).apply { setCutoff(6500.0) }

    private val chorus = Chorus(sampleRate).apply { rateHz = 0.7; depthMs = 7.0 }
    private val tempoDelay = TempoDelay(sampleRate)
    private val reverb = SchroederReverb(sampleRate).apply { damping = 0.55f }
    private val limiter = Limiter(sampleRate).apply { ceiling = 0.97f }

    // ---- rack state ----
    private val harmonizerShifters = arrayOf(
        PitchShifter(4.0, sampleRate), PitchShifter(7.0, sampleRate),
        PitchShifter(12.0, sampleRate), PitchShifter(-12.0, sampleRate)
    )
    private val harmonizerPans = floatArrayOf(-0.5f, 0.5f, 0f, 0f)

    private class VocoderBand(sampleRate: Int, freq: Double) {
        val analysis = Biquad(sampleRate).apply { setBandpass(freq, 2.2) }
        val synthesis = Biquad(sampleRate).apply { setBandpass(freq, 2.2) }
        var env = 0f
    }
    private val vocoderBands: List<VocoderBand> = run {
        val list = ArrayList<VocoderBand>()
        for (band in 0 until 16) {
            val freq = 180.0 * Math.pow(1.32, band.toDouble())
            if (freq > 9000) break
            list.add(VocoderBand(sampleRate, freq))
        }
        list
    }
    private val vocoderHp = Biquad(sampleRate).apply { setHighpass(6500.0) }
    private var vocoderPhase = 0.0
    private var vocoderNoise = 987654321

    private val flangerLine = DelayLine(sampleRate / 10)
    private var flangerTime = 0.0
    private val phaserStages = Array(4) { Biquad(sampleRate) }
    private var phaserTime = 0.0
    private val telephoneHp = Biquad(sampleRate).apply { setHighpass(500.0) }
    private val telephoneLp = Biquad(sampleRate).apply { setLowpass(3200.0) }
    private val whisperHp = Biquad(sampleRate).apply { setHighpass(4500.0) }
    private val growlLp = Biquad(sampleRate).apply { setLowpass(500.0) }
    private val toneShelfL = Biquad(sampleRate)
    private val toneShelfR = Biquad(sampleRate)
    private var lastToneEq = Float.NaN

    // Stutter: ping-pong slice buffers (stereo interleaved).
    private var stutterPrev = FloatArray(0)
    private var stutterCurr = FloatArray(0)
    private var stutterPos = 0
    private var stutterSlice = 0
    private var stutterOdd = false

    // Smoothed macro values so slider moves glide instead of zippering.
    private var sCluster = -1f
    private var sGrit = 0f
    private var sMetal = 0f
    private var sSpace = 0f
    private var sMonster = 0f
    private var sWords = 0f
    private var sDistortion = 0f
    private var sHarmonizer = 0f
    private var sVocoder = 0f
    private var sNormalizeGain = 1f
    // Rack amounts ramp smoothly too (Bunny: slider ramps, no clicks).
    private var sFlanger = 0f
    private var sPhaser = 0f
    private var sTelephone = 0f
    private var sMegaphone = 0f
    private var sWhisper = 0f
    private var sGrowl = 0f
    private var sStutter = 0f
    private var sGate = 0f
    private var sDeEss = 0f
    // Own controls (v3.22), smoothed like the macros.
    private var sChorusAmt = 1f
    private var sDelayAmt = 1f
    private var sReverbAmt = 1f
    private var sRingAmt = 1f
    private var sCrushAmt = 1f
    // Voice Pitcher (v3.24) state: breath air + shaped noise,
    // extra compression, scream drive — all smoothed live.
    private val breathAir = Biquad(sampleRate).apply { setHighpass(4500.0) }
    private var breathEnv = 0.0
    private var breathSeed = 0x2545F491
    private var breathNoiseLp = 0.0
    private val pitcherComp = Compressor(sampleRate).apply {
        attackMs = 3.0; releaseMs = 110.0
    }
    private val screamHp = Biquad(sampleRate).apply { setHighpass(700.0) }
    private var sBreathiness = 0f
    private var sPitcherMix = 1f
    private var sScream = 0f
    private var sCompression = 0f
    private var sPitchShift = Double.NaN
    private var sFormantShift = Double.NaN
    private var sToneEq = Float.NaN

    // Reused send buffers, grown as needed.
    private var chorusBus = FloatArray(0)
    private var delayBus = FloatArray(0)
    private var reverbBus = FloatArray(0)
    private var monoDry = FloatArray(0)
    // Reused per-block arrays (v3.37): allocating these every
    // block in every layer fed the GC exactly while singing.
    private val semisArr = DoubleArray(7)
    private val gainsArr = FloatArray(7)
    private val pansArr = floatArrayOf(0f, -0.4f, 0.4f, -0.7f, 0.7f, 0f, 0f)
    private val gainsLArr = FloatArray(7)
    private val gainsRArr = FloatArray(7)
    private val panTmpArr = FloatArray(2)
    private val rackPanTmp = FloatArray(2)
    private val pitchFrameSmall = FloatArray(256)
    // Activation tracking (v3.37): an effect that was off has
    // stale audio in its buffers; reset it as it switches on
    // instead of bursting the old voice back in.
    private val slotWasActive = BooleanArray(7)
    private var wasPitchShift = false
    private var wasCorrection = false
    private var wasFormant = false
    private var wasTone = false
    private var wasGrit = false
    private var wasMetal = false
    private var wasHum = false
    private var wasDeEss = false
    private var wasScream = false
    private var wasHarmonizer = false
    private var wasVocoder = false
    private var wasFlanger = false
    private var wasPhaser = false
    private var wasTelephone = false
    private var wasWhisperGrowl = false
    private var wasStutter = false
    private var chorusStale = false
    private var delayStale = false
    private var reverbStale = false

    init {
        applyConfig()
    }

    private fun applyConfig() {
        hp.setHighpass(cfg.hpHz)
        lpL.setLowpass(cfg.lpHz)
        lpR.setLowpass(cfg.lpHz)
        comp1.ratio = cfg.compRatio
        comp1.thresholdDb = cfg.compThresholdDb
        comp1.attackMs = 4.0; comp1.releaseMs = 110.0; comp1.makeupDb = 5.0
        ring.carrierHz = cfg.ringHz
        crush.bits = cfg.crushBits
        crush.holdSamples = cfg.crushHold
        tempoDelay.beats = cfg.delayBeats
        tempoDelay.feedback = cfg.delayFeedback
        reverb.roomSize = cfg.reverbRoom
        // Predelays per slot; harmony copies use their own spacing.
        val predelayMs = if (cfg.harmony) doubleArrayOf(0.0, 5.0, 11.0, 17.0, 9.0, 4.0, 9.0)
            else doubleArrayOf(0.0, 7.0, 13.0, 19.0, 0.0, 4.0, 9.0)
        for (i in 0 until 7) {
            voicePredelays[i].delaySamples =
                (predelayMs[i] * sampleRate / 1000.0).toInt()
            voiceSemis[i] = Double.NaN
        }
    }

    /** Change preset mid-playback: chain shape swaps, stream keeps going. */
    fun setPreset(newPreset: VocalPreset) {
        if (newPreset == preset) return
        preset = newPreset
        cfg = VocalChain.configFor(newPreset)
        applyConfig()
    }

    /**
     * Back to a brand-new processor (v3.37): every filter,
     * delay line, pitch buffer, envelope and smoothed knob
     * cleared, so a repeated playback / re-enabled monitor
     * sounds exactly like the first time — no stale tail,
     * no staticky leftovers from the last take.
     */
    fun reset() {
        for (n in humNotches) n.reset()
        cleanupHp.reset(); clickLocal = 0f; cleanupEnv = 0f
        deEssBand.reset(); deEssEnv = 0f
        pitchFrame.fill(0f); pitchFramePos = 0; sinceEstimate = 0
        correctionShift = 0.0; correctionShifter.reset()
        pitchShifter.reset(); lastPitchShift = Double.NaN
        formantShelf1.reset(); formantShelf2.reset()
        lastFormantShift = Double.NaN
        hp.reset(); mudCut.reset(); comp1.reset(); comp2.reset()
        lpL.reset(); lpR.reset(); gateEnv = 0.0
        for (i in 0 until 7) {
            voiceShifters[i].reset(); voicePredelays[i].reset()
            voiceSemis[i] = Double.NaN; slotWasActive[i] = false
        }
        ring.reset(); crush.reset(); gritLpL.reset(); gritLpR.reset()
        chorus.reset(); tempoDelay.reset(); reverb.reset(); limiter.reset()
        for (s in harmonizerShifters) s.reset()
        for (b in vocoderBands) {
            b.analysis.reset(); b.synthesis.reset(); b.env = 0f
        }
        vocoderHp.reset(); vocoderPhase = 0.0
        flangerLine.reset(); flangerTime = 0.0
        for (s in phaserStages) s.reset()
        phaserTime = 0.0
        telephoneHp.reset(); telephoneLp.reset()
        whisperHp.reset(); growlLp.reset()
        toneShelfL.reset(); toneShelfR.reset(); lastToneEq = Float.NaN
        stutterPrev.fill(0f); stutterCurr.fill(0f)
        stutterPos = 0; stutterOdd = false
        breathAir.reset(); breathEnv = 0.0; breathNoiseLp = 0.0
        pitcherComp.reset(); screamHp.reset()
        sCluster = -1f; sGrit = 0f; sMetal = 0f; sSpace = 0f
        sMonster = 0f; sWords = 0f; sDistortion = 0f
        sHarmonizer = 0f; sVocoder = 0f; sNormalizeGain = 1f
        sFlanger = 0f; sPhaser = 0f; sTelephone = 0f
        sMegaphone = 0f; sWhisper = 0f; sGrowl = 0f
        sStutter = 0f; sGate = 0f; sDeEss = 0f
        sChorusAmt = 1f; sDelayAmt = 1f; sReverbAmt = 1f
        sRingAmt = 1f; sCrushAmt = 1f
        sBreathiness = 0f; sPitcherMix = 1f; sScream = 0f
        sCompression = 0f
        sPitchShift = Double.NaN; sFormantShift = Double.NaN
        sToneEq = Float.NaN
        wasPitchShift = false; wasCorrection = false
        wasFormant = false; wasTone = false; wasGrit = false
        wasMetal = false; wasHum = false; wasDeEss = false
        wasScream = false; wasHarmonizer = false
        wasVocoder = false; wasFlanger = false; wasPhaser = false
        wasTelephone = false; wasWhisperGrowl = false
        wasStutter = false
        chorusStale = false; delayStale = false; reverbStale = false
        applyConfig()
    }

    /** Samples of effect tail after the raw clip ends, at current Space. */
    fun tailSamples(params: VocalParams): Int =
        (sampleRate * (0.6 + 1.8 *
            Dsp.fin(params.space, 0.5f).coerceIn(0f, 1f))).toInt()

    // ~30 ms glide, time-based so live (1024) and export (4096) blocks
    // land on the same sound.
    private var smoothAlpha = 0.35f
    private fun smooth(current: Float, target: Float): Float =
        current + (target - current) * smoothAlpha

    /**
     * Process [count] mono input samples (from [input] at [inputOffset];
     * feed zeros past the clip end for the tail) into interleaved stereo
     * [out] starting at frame [outOffset]. [params] is read fresh, so a
     * slider move lands on this very block. [bypass] = hear the original.
     */
    fun processBlock(
        input: FloatArray, inputOffset: Int, countIn: Int,
        paramsIn: VocalParams, bpmIn: Double,
        out: FloatArray, outOffset: Int = 0,
        bypass: Boolean = false
    ) {
        // Corrupt knobs/audio never poison the live chain (deep 3.28).
        val params = VocalChain.sanitizeInto(paramsIn, paramsReuse)
        val bpm = Dsp.fin(bpmIn, 140.0).coerceIn(30.0, 300.0)
        if (inputOffset < 0 || outOffset < 0) return
        val count = minOf(countIn,
            (input.size - inputOffset).coerceAtLeast(0),
            (out.size / 2 - outOffset).coerceAtLeast(0),
            sampleRate * 10)
        if (count <= 0) return
        smoothAlpha = (1.0 - exp(-count / (0.030 * sampleRate))).toFloat()
        if (chorusBus.size < count * 2) {
            chorusBus = FloatArray(count * 2)
            delayBus = FloatArray(count * 2)
            reverbBus = FloatArray(count * 2)
            monoDry = FloatArray(count)
        }
        if (bypass) {
            for (i in 0 until count) {
                val x = Dsp.fin(input[inputOffset + i], 0f)
                    .coerceIn(-1.5f, 1.5f)
                out[(outOffset + i) * 2] = x
                out[(outOffset + i) * 2 + 1] = x
            }
            return
        }

        // Smooth macros toward the live slider values.
        if (sCluster < 0f) {
            sCluster = params.cluster; sGrit = params.grit; sMetal = params.metal
            sSpace = params.space; sMonster = params.monster; sWords = params.words
            sDistortion = params.distortionAmount; sHarmonizer = params.harmonizer
            sVocoder = params.vocoderAmount
            sFlanger = params.flanger; sPhaser = params.phaser
            sTelephone = params.telephone; sMegaphone = params.megaphone
            sWhisper = params.whisperEnhance; sGrowl = params.growlEnhance
            sStutter = params.stutter; sGate = params.gateAmount
            sDeEss = params.deEss
            sChorusAmt = params.chorusAmount; sDelayAmt = params.delayAmount
            sReverbAmt = params.reverbAmount; sRingAmt = params.ringModAmount
            sCrushAmt = params.bitcrushAmount
            sBreathiness = params.breathiness; sPitcherMix = params.voicePitcherMix
            sScream = params.screamAmount; sCompression = params.compressionAmount
        } else {
            sCluster = smooth(sCluster, params.cluster.coerceIn(0f, 1f))
            sGrit = smooth(sGrit, params.grit.coerceIn(0f, 1f))
            sMetal = smooth(sMetal, params.metal.coerceIn(0f, 1f))
            sSpace = smooth(sSpace, params.space.coerceIn(0f, 1f))
            sMonster = smooth(sMonster, params.monster.coerceIn(0f, 1f))
            sWords = smooth(sWords, params.words.coerceIn(0f, 1f))
            sDistortion = smooth(sDistortion, params.distortionAmount.coerceIn(0f, 1f))
            sHarmonizer = smooth(sHarmonizer, params.harmonizer.coerceIn(0f, 1f))
            sVocoder = smooth(sVocoder, params.vocoderAmount.coerceIn(0f, 1f))
            sFlanger = smooth(sFlanger, params.flanger.coerceIn(0f, 1f))
            sPhaser = smooth(sPhaser, params.phaser.coerceIn(0f, 1f))
            sTelephone = smooth(sTelephone, params.telephone.coerceIn(0f, 1f))
            sMegaphone = smooth(sMegaphone, params.megaphone.coerceIn(0f, 1f))
            sWhisper = smooth(sWhisper, params.whisperEnhance.coerceIn(0f, 1f))
            sGrowl = smooth(sGrowl, params.growlEnhance.coerceIn(0f, 1f))
            sStutter = smooth(sStutter, params.stutter.coerceIn(0f, 1f))
            sGate = smooth(sGate, params.gateAmount.coerceIn(0f, 1f))
            sDeEss = smooth(sDeEss, params.deEss.coerceIn(0f, 1f))
            sChorusAmt = smooth(sChorusAmt, params.chorusAmount.coerceIn(0f, 2f))
            sDelayAmt = smooth(sDelayAmt, params.delayAmount.coerceIn(0f, 2f))
            sReverbAmt = smooth(sReverbAmt, params.reverbAmount.coerceIn(0f, 2f))
            sRingAmt = smooth(sRingAmt, params.ringModAmount.coerceIn(0f, 2f))
            sCrushAmt = smooth(sCrushAmt, params.bitcrushAmount.coerceIn(0f, 2f))
            sBreathiness = smooth(sBreathiness, params.breathiness.coerceIn(0f, 1f))
            sPitcherMix = smooth(sPitcherMix, params.voicePitcherMix.coerceIn(0f, 1f))
            sScream = smooth(sScream, params.screamAmount.coerceIn(0f, 1f))
            sCompression = smooth(sCompression, params.compressionAmount.coerceIn(0f, 1f))
        }
        // Pitch/formant/tone glide toward the slider value each block.
        sPitchShift = if (sPitchShift.isNaN()) params.pitchShift
            else sPitchShift + (params.pitchShift - sPitchShift) * smoothAlpha
        sFormantShift = if (sFormantShift.isNaN()) params.formantShift
            else sFormantShift + (params.formantShift - sFormantShift) * smoothAlpha
        sToneEq = if (sToneEq.isNaN()) params.toneEq
            else smooth(sToneEq, params.toneEq.coerceIn(-1f, 1f))
        val cluster = sCluster; val grit = sGrit; val metal = sMetal
        val space = sSpace; val monster = sMonster; val words = sWords

        // Voice slot semitones + gains for this block.
        val lowBoost = 1f + monster * 0.5f
        val semis = semisArr
        val gains = gainsArr
        val pans = pansArr
        pans[0] = 0f; pans[1] = -0.4f; pans[2] = 0.4f
        pans[3] = -0.7f; pans[4] = 0.7f; pans[5] = 0f; pans[6] = 0f
        semis[0] = cfg.baseShiftSt; gains[0] = 1.0f
        if (cfg.harmony) {
            semis[1] = cfg.baseShiftSt + 4.0; gains[1] = 0.38f * cluster
            semis[2] = cfg.baseShiftSt + 7.0; gains[2] = 0.38f * cluster
            semis[3] = cfg.baseShiftSt + 12.0; gains[3] = 0.26f * cluster
            semis[4] = cfg.baseShiftSt - 12.0; gains[4] = 0.18f * cluster
            pans[1] = -0.5f; pans[2] = 0.5f; pans[3] = 0f; pans[4] = 0f
        } else {
            semis[1] = cfg.baseShiftSt - 1.0 * cfg.clusterScale
            gains[1] = 0.60f * cluster * lowBoost
            semis[2] = cfg.baseShiftSt + 1.0 * cfg.clusterScale
            gains[2] = 0.60f * cluster
            semis[3] = cfg.baseShiftSt - 2.0 * cfg.clusterScale
            gains[3] = 0.50f * cluster * lowBoost
            semis[4] = cfg.baseShiftSt + 2.0 * cfg.clusterScale
            gains[4] = 0.50f * cluster
        }
        semis[5] = cfg.baseShiftSt - 12.0; gains[5] = 0.45f * monster
        semis[6] = cfg.baseShiftSt + cfg.extraLayerSt; gains[6] = cfg.extraLayerGain
        val panTmp = panTmpArr
        val gainsL = gainsLArr; val gainsR = gainsRArr
        for (v in 0 until 7) {
            if (voiceSemis[v] != semis[v]) {
                voiceShifters[v].semitones = semis[v]
                voiceSemis[v] = semis[v]
            }
            // A slot that was silent holds stale audio in its
            // pitch buffer/predelay: clear it as it joins.
            val active = gains[v] > 0.0005f
            if (active && !slotWasActive[v]) {
                voiceShifters[v].reset(); voicePredelays[v].reset()
            }
            slotWasActive[v] = active
            Dsp.panGains(pans[v], panTmp)
            gainsL[v] = gains[v] * panTmp[0] * 1.4142f
            gainsR[v] = gains[v] * panTmp[1] * 1.4142f
        }
        val clusterNorm = 1f / (1f + cluster * 0.9f + monster * 0.3f)

        if (abs(sPitchShift - lastPitchShift) > 0.001 || lastPitchShift.isNaN()) {
            pitchShifter.semitones = sPitchShift
            lastPitchShift = sPitchShift
        }
        // Formant keep counters the body shift from pitch +
        // correction, live, so the voice keeps its size.
        val effectiveFormant = sFormantShift -
            if (params.formantKeep) (sPitchShift + correctionShift) * 0.7 else 0.0
        if (abs(effectiveFormant - lastFormantShift) > 0.01 || lastFormantShift.isNaN()) {
            formantShelf1.setPeaking(900.0, 0.7, effectiveFormant * 1.6)
            formantShelf2.setPeaking(2600.0, 0.7, -effectiveFormant * 1.2)
            lastFormantShift = effectiveFormant
        }
        if (abs(sToneEq - lastToneEq) > 0.005f || lastToneEq.isNaN()) {
            toneShelfL.setHighShelf(5000.0, sToneEq * 9.0)
            toneShelfR.setHighShelf(5000.0, sToneEq * 9.0)
            lastToneEq = sToneEq
        }
        tempoDelay.bpm = bpm
        if (sCompression > 0.001f) {
            pitcherComp.ratio = 2.0 + 8.0 * sCompression
            pitcherComp.thresholdDb = -10.0 - 14.0 * sCompression
            pitcherComp.makeupDb = 6.0 * sCompression
        }
        val breathAttack = exp(-1.0 / (0.004 * sampleRate))
        val breathRelease = exp(-1.0 / (0.090 * sampleRate))
        val breathNoiseCoef = exp(-2.0 * PI * 2500.0 / sampleRate)

        val gateAttack = exp(-1.0 / (0.005 * sampleRate))
        val gateRelease = exp(-1.0 / (0.120 * sampleRate))
        val cleanupAttack = exp(-1.0 / (0.003 * sampleRate)).toFloat()
        val cleanupRelease = exp(-1.0 / (0.09 * sampleRate)).toFloat()
        val deEssCoeff = exp(-1.0 / (0.004 * sampleRate)).toFloat()
        val vocoderCoeff = exp(-1.0 / (0.008 * sampleRate)).toFloat()

        // Activation resets for cleanup stages (see flags).
        if (params.humRemove > 0.001f && !wasHum) {
            for (n in humNotches) n.reset()
        }
        wasHum = params.humRemove > 0.001f
        if (sDeEss > 0.001f && !wasDeEss) {
            deEssBand.reset(); deEssEnv = 0f
        }
        wasDeEss = sDeEss > 0.001f
        if (grit > 0.01f && !wasGrit) { gritLpL.reset(); gritLpR.reset() }
        wasGrit = grit > 0.01f
        if (metal > 0.01f && !wasMetal) { ring.reset(); crush.reset() }
        wasMetal = metal > 0.01f

        for (i in 0 until count) {
            // One corrupt sample must never poison every
            // filter/delay state for the rest of the song.
            var x = Dsp.fin(input[inputOffset + i], 0f)
                .coerceIn(-1.5f, 1.5f)

            // ---- cleanup (streaming versions of the offline recipes) ----
            if (params.humRemove > 0.001f) {
                var wet = x
                for (notch in humNotches) wet = notch.process(wet)
                x = x * (1 - params.humRemove) + wet * params.humRemove
            }
            x = cleanupHp.process(x)
            if (params.clickReduce > 0.001f) {
                clickLocal += (abs(x) - clickLocal) * 0.002f
                if (abs(x) > clickLocal * 6f + 0.25f) {
                    x *= (1f - params.clickReduce * 0.85f)
                }
            }
            if (sGate > 0.001f || params.breathReduce > 0.001f) {
                val threshold = 0.004f + sGate * 0.25f
                val floorGain = 1f - maxOf(sGate, params.breathReduce * 0.7f) * 0.9f
                val level = abs(x)
                cleanupEnv = if (level > cleanupEnv) {
                    cleanupAttack * cleanupEnv + (1 - cleanupAttack) * level
                } else {
                    cleanupRelease * cleanupEnv + (1 - cleanupRelease) * level
                }
                val gain = if (cleanupEnv >= threshold) 1f
                else floorGain + (1f - floorGain) * (cleanupEnv / threshold)
                x *= gain
            }
            if (sDeEss > 0.001f) {
                val sibilant = deEssBand.process(x)
                deEssEnv = deEssCoeff * deEssEnv + (1 - deEssCoeff) * abs(sibilant)
                val reduction = (0.35f + (deEssEnv * 14f).coerceIn(0f, 1f) * 0.65f) * sDeEss * 0.95f
                x -= sibilant * reduction * 3.2f
                x *= 1f - sDeEss * (deEssEnv * 6f).coerceIn(0f, 0.45f)
            }
            if (abs(x) > 0.95f) x = 0.95f * Dsp.fastTanh(x / 0.95f)

            // ---- pitch correction (estimate from recent audio, shift live) ----
            if (params.correctionStrength > 0.001f) {
                if (!wasCorrection) {
                    correctionShifter.reset(); correctionShift = 0.0
                    pitchFrame.fill(0f); pitchFramePos = 0
                    sinceEstimate = 0
                }
                wasCorrection = true
                pitchFrame[pitchFramePos] = x
                pitchFramePos = (pitchFramePos + 1) % pitchFrame.size
                sinceEstimate++
                if (sinceEstimate >= 1024) {
                    sinceEstimate = 0
                    // Estimate on a 4x-decimated frame (v3.37):
                    // full-rate autocorrelation every 21 ms in
                    // every layer/side was a periodic CPU spike
                    // that chopped dense playback. Same pitch,
                    // ~16x cheaper, no allocation.
                    for (j in pitchFrameSmall.indices) {
                        var acc = 0f
                        for (k in 0 until 4) {
                            acc += pitchFrame[
                                (pitchFramePos + j * 4 + k) % pitchFrame.size]
                        }
                        pitchFrameSmall[j] = acc * 0.25f
                    }
                    val hz = StudioTools.estimatePitchHz(
                        pitchFrameSmall, sampleRate / 4)
                    var shift = 0.0
                    if (hz > 0) {
                        val midi = StudioTools.hzToMidi(hz)
                        val target = StudioTools.nearestScaleMidi(
                            midi, params.correctionKey, params.correctionMinor,
                            params.correctionScale
                        )
                        shift = (target - midi) * params.correctionStrength
                    }
                    val coeff = 1.0 - params.correctionSpeed.coerceIn(0f, 1f) * 0.92
                    correctionShift += (shift - correctionShift) * coeff
                    correctionShifter.semitones = correctionShift
                }
                x = correctionShifter.process(x)
            } else wasCorrection = false
            // Voice Pitcher: compression, then pitch + formant,
            // breathiness on the pitched voice, Mix blending the
            // original voice back in. Heard live, baked the same.
            if (sCompression > 0.001f) x = pitcherComp.processMono(x)
            val dryVoice = x
            if (abs(sPitchShift) > 0.01) {
                if (!wasPitchShift) pitchShifter.reset()
                wasPitchShift = true
                x = pitchShifter.process(x)
            } else wasPitchShift = false
            if (abs(lastFormantShift) > 0.01) {
                if (!wasFormant) {
                    formantShelf1.reset(); formantShelf2.reset()
                }
                wasFormant = true
                x = formantShelf2.process(formantShelf1.process(x))
            } else wasFormant = false
            if (sBreathiness > 0.001f) {
                val level = abs(x).toDouble()
                val bc = if (level > breathEnv) breathAttack else breathRelease
                breathEnv = bc * breathEnv + (1.0 - bc) * level
                breathSeed = breathSeed * 1103515245 + 12345
                val white = ((breathSeed ushr 9) and 0x7FFFFF) / 4194304.0 - 1.0
                breathNoiseLp = breathNoiseCoef * breathNoiseLp +
                    (1.0 - breathNoiseCoef) * white
                val breath = (white - breathNoiseLp) * breathEnv *
                    sBreathiness * 0.55
                x = (x + breathAir.process(x) * sBreathiness * 1.4f + breath)
                    .toFloat()
            }
            if (sPitcherMix < 0.999f) {
                x = dryVoice * (1f - sPitcherMix) + x * sPitcherMix
            }
            monoDry[i] = x

            // ---- base chain ----
            var v = hp.process(x)
            v -= mudCut.process(v) * 0.25f
            val level = abs(v).toDouble()
            val gc = if (level > gateEnv) gateAttack else gateRelease
            gateEnv = gc * gateEnv + (1.0 - gc) * level
            val gateGain = if (gateEnv > 0.004) 1f
                else cfg.gateFloor + (1f - cfg.gateFloor) * (gateEnv / 0.004).toFloat()
            v = comp1.processMono(v * gateGain)

            var l = 0f
            var r = 0f
            for (slot in 0 until 7) {
                if (gains[slot] <= 0.0005f) continue
                val shifted = if (abs(semis[slot]) < 0.001) v
                    else voiceShifters[slot].process(v)
                val delayed = voicePredelays[slot].process(shifted)
                l += delayed * gainsL[slot]
                r += delayed * gainsR[slot]
            }
            l *= clusterNorm
            r *= clusterNorm
            if (words > 0.01f) {
                val dry = v * words * 0.5f
                l += dry
                r += dry
            }
            if (grit > 0.01f) {
                val mixAmt = grit * 0.55f
                l += gritLpL.process(Dsp.drive(l, 0.35f + grit * 0.6f)) * mixAmt
                r += gritLpR.process(Dsp.drive(r, 0.35f + grit * 0.6f)) * mixAmt
            }
            if (metal > 0.01f) {
                val mono = (l + r) * 0.5f
                val metalSig = ring.process(mono) * 0.7f * sRingAmt +
                    crush.process(mono) * 0.5f * sCrushAmt
                l += metalSig * metal * cfg.metalScale
                r -= metalSig * metal * cfg.metalScale
            }
            l = lpL.process(l)
            r = lpR.process(r)

            val idx = (outOffset + i) * 2
            out[idx] = l
            out[idx + 1] = r
            chorusBus[i * 2] = l
            chorusBus[i * 2 + 1] = r
            delayBus[i * 2] = l * space * sDelayAmt
            delayBus[i * 2 + 1] = r * space * sDelayAmt
            reverbBus[i * 2] = l * space * sReverbAmt
            reverbBus[i * 2 + 1] = r * space * sReverbAmt
        }

        // Sends (stateful, so tails ring across blocks like
        // offline). A send at zero is skipped entirely
        // (v3.37: reverb combs on silence in every layer was
        // pure CPU) and reset when it comes back, so its
        // frozen tail never bursts in stale.
        val chorusAmt = cfg.chorusMix * sChorusAmt
        if (chorusAmt > 0.001f) {
            if (chorusStale) { chorus.reset(); chorusStale = false }
            chorus.processSend(chorusBus, out, outOffset, count, chorusAmt, sendOffset = 0)
        } else chorusStale = true
        if (space * sDelayAmt > 0.001f) {
            if (delayStale) { tempoDelay.reset(); delayStale = false }
            tempoDelay.processSend(delayBus, out, outOffset, count, 0.55f, sendOffset = 0)
        } else delayStale = true
        if (space * sReverbAmt > 0.001f) {
            if (reverbStale) { reverb.reset(); reverbStale = false }
            reverb.processSend(reverbBus, out, outOffset, count, 0.85f, sendOffset = 0)
        } else reverbStale = true
        comp2.process(out, outOffset, count)

        applyRack(out, outOffset, count, params, bpm, vocoderCoeff)

        // Normalize toward the raw peak, gliding so toggling doesn't jump.
        val targetGain = if (params.normalize && rawPeak > 0.001f) {
            (0.95f / rawPeak).coerceIn(0.1f, 8f)
        } else 1f
        sNormalizeGain = smooth(sNormalizeGain, targetGain)
        if (abs(sNormalizeGain - 1f) > 0.001f) {
            for (i in 0 until count * 2) out[outOffset * 2 + i] *= sNormalizeGain
        }
        limiter.process(out, outOffset, count)
    }

    private fun mixMonoAt(
        out: FloatArray, outOffset: Int, i: Int,
        wet: Float, amount: Float, pan: Float
    ) {
        Dsp.panGains(pan, rackPanTmp)
        val idx = (outOffset + i) * 2
        val w = Dsp.fin(wet, 0f) * amount
        out[idx] += w * rackPanTmp[0] * 1.4142f
        out[idx + 1] += w * rackPanTmp[1] * 1.4142f
    }

    /** Post-chain rack effects, streaming. Reads params fresh each block. */
    private fun applyRack(
        out: FloatArray, outOffset: Int, count: Int,
        params: VocalParams, bpm: Double, vocoderCoeff: Float
    ) {
        // Activation resets (v3.37): rack stages that were off
        // hold stale audio; clear each as it switches on.
        if (sScream > 0.001f && !wasScream) screamHp.reset()
        wasScream = sScream > 0.001f
        if (sHarmonizer > 0.001f && !wasHarmonizer) {
            for (s in harmonizerShifters) s.reset()
        }
        wasHarmonizer = sHarmonizer > 0.001f
        if (sVocoder > 0.001f && !wasVocoder) {
            for (b in vocoderBands) {
                b.analysis.reset(); b.synthesis.reset(); b.env = 0f
            }
            vocoderHp.reset()
        }
        wasVocoder = sVocoder > 0.001f
        if (sFlanger > 0.001f && !wasFlanger) flangerLine.reset()
        wasFlanger = sFlanger > 0.001f
        if (sPhaser > 0.001f && !wasPhaser) {
            for (s in phaserStages) s.reset()
        }
        wasPhaser = sPhaser > 0.001f
        if ((sTelephone > 0.001f || sMegaphone > 0.001f) && !wasTelephone) {
            telephoneHp.reset(); telephoneLp.reset()
        }
        wasTelephone = sTelephone > 0.001f || sMegaphone > 0.001f
        if ((sWhisper > 0.001f || sGrowl > 0.001f) && !wasWhisperGrowl) {
            whisperHp.reset(); growlLp.reset()
        }
        wasWhisperGrowl = sWhisper > 0.001f || sGrowl > 0.001f
        if (abs(sToneEq) > 0.001f && !wasTone) {
            toneShelfL.reset(); toneShelfR.reset()
        }
        wasTone = abs(sToneEq) > 0.001f
        if (sStutter > 0.001f && !wasStutter) {
            stutterPrev.fill(0f); stutterCurr.fill(0f)
            stutterPos = 0; stutterOdd = false
        }
        wasStutter = sStutter > 0.001f

        if (sScream > 0.001f) {
            for (i in 0 until count) {
                val driven = Dsp.fastTanh(
                    screamHp.process(monoDry[i]) * (1f + sScream * 20f))
                mixMonoAt(out, outOffset, i, driven * sScream * 0.65f, 1f, 0f)
            }
        }
        if (sHarmonizer > 0.001f) {
            for (i in 0 until count) {
                for (h in 0 until 4) {
                    val wet = harmonizerShifters[h].process(monoDry[i])
                    mixMonoAt(out, outOffset, i, wet, sHarmonizer * 0.32f, harmonizerPans[h])
                }
            }
        }
        if (sVocoder > 0.001f) {
            for (i in 0 until count) {
                vocoderPhase += 110.0 / sampleRate
                if (vocoderPhase >= 1.0) vocoderPhase -= 1.0
                vocoderNoise = vocoderNoise * 1664525 + 1013904223
                val noise = ((vocoderNoise ushr 9) / 8388608f) - 1f
                val carrier = ((2.0 * vocoderPhase - 1.0) * 0.8 + noise * 0.12).toFloat()
                var wet = 0f
                for (band in vocoderBands) {
                    val a = band.analysis.process(monoDry[i])
                    band.env = vocoderCoeff * band.env + (1 - vocoderCoeff) * abs(a)
                    wet += band.synthesis.process(carrier) * band.env * 3.2f
                }
                wet += vocoderHp.process(monoDry[i]) * 0.35f
                mixMonoAt(out, outOffset, i, wet, sVocoder * 0.9f, 0f)
            }
        }
        if (sDistortion > 0.001f) {
            val a = sDistortion
            for (i in 0 until count * 2) {
                val idx = outOffset * 2 + i
                val x = out[idx]
                val wet = when (params.distortionType) {
                    DistortionType.FUZZ -> Dsp.fastTanh(x * (1f + a * 24f))
                    DistortionType.HARSH_CLIP -> (x * (1f + a * 14f)).coerceIn(-1f, 1f)
                    DistortionType.BITCRUSH -> {
                        val levels = 64f - a * 56f
                        kotlin.math.round(x * levels) / levels
                    }
                    DistortionType.WAVEFOLD -> {
                        val y = x * (1f + a * 4f)
                        1f - abs(((y + 1f) % 4f + 4f) % 4f - 2f)
                    }
                    DistortionType.TUBE -> Dsp.fastTanh(x * (1f + a * 3f))
                    else -> Dsp.drive(x, a * 0.85f)
                }
                out[idx] = x * (1f - a * 0.7f) + wet * a * 0.7f
            }
        }
        if (sFlanger > 0.001f) {
            for (i in 0 until count) {
                val idx = (outOffset + i) * 2
                val mono = (out[idx] + out[idx + 1]) * 0.5f
                flangerLine.delaySamples =
                    (sampleRate * (0.002 + 0.0018 * sin(2 * PI * 0.7 * flangerTime))).toInt()
                flangerTime += 1.0 / sampleRate
                mixMonoAt(out, outOffset, i, flangerLine.process(mono), sFlanger * 0.55f, 0f)
            }
        }
        if (sPhaser > 0.001f) {
            for (i in 0 until count) {
                if (i % 256 == 0) {
                    val freq = 600.0 + 500.0 * sin(2 * PI * 0.35 * phaserTime)
                    for ((index, stage) in phaserStages.withIndex()) {
                        stage.setNotch(freq * (1.0 + index * 0.7), 2.5)
                    }
                }
                phaserTime += 1.0 / sampleRate
                val idx = (outOffset + i) * 2
                var v = (out[idx] + out[idx + 1]) * 0.5f
                for (stage in phaserStages) v = stage.process(v)
                mixMonoAt(out, outOffset, i, v, sPhaser * 0.6f, 0f)
            }
        }
        if (sTelephone > 0.001f || sMegaphone > 0.001f) {
            val amount = maxOf(sTelephone, sMegaphone)
            for (i in 0 until count) {
                val idx = (outOffset + i) * 2
                val mono = (out[idx] + out[idx + 1]) * 0.5f
                var wet = telephoneLp.process(telephoneHp.process(mono))
                if (sMegaphone > 0.001f) {
                    wet = Dsp.drive(wet, sMegaphone * 0.7f)
                }
                out[idx] = out[idx] * (1 - amount) + wet * amount
                out[idx + 1] = out[idx + 1] * (1 - amount) + wet * amount
            }
        }
        if (sWhisper > 0.001f || sGrowl > 0.001f) {
            for (i in 0 until count) {
                val idx = (outOffset + i) * 2
                val mono = (out[idx] + out[idx + 1]) * 0.5f
                val air = whisperHp.process(mono) * sWhisper * 2.2f +
                    mono * sWhisper * 0.12f
                val growl = Dsp.drive(growlLp.process(mono), sGrowl * 0.8f) *
                    sGrowl * 0.7f
                out[idx] += air + growl
                out[idx + 1] += air + growl
            }
        }
        if (abs(sToneEq) > 0.001f) {
            for (i in 0 until count) {
                val idx = (outOffset + i) * 2
                out[idx] = toneShelfL.process(out[idx])
                out[idx + 1] = toneShelfR.process(out[idx + 1])
            }
        }
        if (sStutter > 0.001f) {
            val slice = (sampleRate * 60.0 / bpm.coerceIn(30.0, 300.0) / 4.0)
                .toInt().coerceAtLeast(256)
            if (slice != stutterSlice) {
                stutterSlice = slice
                stutterPrev = FloatArray(slice * 2)
                stutterCurr = FloatArray(slice * 2)
                stutterPos = 0
                stutterOdd = false
            }
            for (i in 0 until count) {
                val idx = (outOffset + i) * 2
                stutterCurr[stutterPos * 2] = out[idx]
                stutterCurr[stutterPos * 2 + 1] = out[idx + 1]
                if (stutterOdd) {
                    out[idx] = out[idx] * (1 - sStutter) +
                        stutterPrev[stutterPos * 2] * sStutter
                    out[idx + 1] = out[idx + 1] * (1 - sStutter) +
                        stutterPrev[stutterPos * 2 + 1] * sStutter
                }
                stutterPos++
                if (stutterPos >= stutterSlice) {
                    stutterPos = 0
                    val tmp = stutterPrev
                    stutterPrev = stutterCurr
                    stutterCurr = tmp
                    stutterOdd = !stutterOdd
                }
            }
        }
    }
}

/**
 * Bake the adjusted vocal to stereo audio (effect tail included) using
 * the same live chain she hears while tweaking. The raw [input] is
 * never modified. Used by "Save Vocals This Way": bake a new clip and
 * export the adjusted vocal WAV, original recording kept.
 */
fun bakeAdjustedVocal(
    input: FloatArray,
    preset: VocalPreset,
    params: VocalParams,
    bpm: Double = 140.0,
    sampleRate: Int = SAMPLE_RATE
): FloatArray {
    val processor = LiveVocalProcessor(preset, sampleRate)
    processor.rawPeak = input.maxOfOrNull { abs(Dsp.fin(it, 0f)) } ?: 0f
    val total = input.size + processor.tailSamples(params)
    val out = FloatArray(total * 2)
    val block = 1024
    val inBuf = FloatArray(block)
    var pos = 0
    while (pos < total) {
        val n = minOf(block, total - pos)
        inBuf.fill(0f)
        for (i in 0 until n) {
            val at = pos + i
            if (at in input.indices) {
                inBuf[i] = if (params.reverse) input[input.size - 1 - at]
                else input[at]
            }
        }
        processor.processBlock(inBuf, 0, n, params, bpm, out, pos)
        pos += n
    }
    return out
}

/**
 * Live voice-effect stack (v3.22): layers in list order, top
 * first, each layer hearing the one before it. The layer list is
 * read fresh every block, so adding, removing, reordering or
 * bypassing a layer — or moving any knob on any layer — is heard
 * on the next block while she listens, no restart.
 *
 * Stereo is kept through the stack: each layer runs two live
 * processors, one fed the left side and one the right (the first
 * layer gets the mono recording on both), and each side keeps its
 * own output channel. Folding to mono between layers would comb
 * the pitch-cluster copies against each other and lose the width
 * the cluster is there for.
 */
class LiveVocalStackProcessor(sampleRateIn: Int = SAMPLE_RATE) {
    private val sampleRate = sampleRateIn.coerceIn(4000, 384000)
    var rawPeak: Float = 0f
        set(value) {
            field = Dsp.fin(value, 0f).coerceIn(0f, 4f)
            for ((l, r) in processors.values) {
                l.rawPeak = field; r.rawPeak = field
            }
        }

    // Keyed by layer id + occurrence (v3.37): two layers can
    // share an id after a copy/sync; sharing one processor
    // pair between them double-advanced its state every
    // block and sounded staticky. Each occurrence in the
    // stack gets its own pair.
    private val processors =
        HashMap<String, Pair<LiveVocalProcessor, LiveVocalProcessor>>()
    // Layers seen bypassed: when one comes back its frozen
    // state is reset instead of bursting stale audio.
    private val bypassedKeys = HashSet<String>()
    // Pairs last run mono (identical L/R input): their right
    // processor is fresh, reset before stereo use.
    private val monoKeys = HashSet<String>()
    private var curL = FloatArray(0)
    private var curR = FloatArray(0)
    private var outL = FloatArray(0)
    private var outR = FloatArray(0)
    // Hear Original dry/wet glide (v3.37): toggling used to
    // hard-switch dry<->wet mid-waveform and click.
    private var bypassMix = 0f
    private var bypassSkipped = false

    /** Back to brand-new: every layer processor dropped. */
    fun reset() {
        processors.clear()
        bypassedKeys.clear()
        monoKeys.clear()
        bypassMix = 0f
        bypassSkipped = false
    }

    private fun pairFor(
        layer: VocalEffectLayer, key: String
    ): Pair<LiveVocalProcessor, LiveVocalProcessor> {
        val pair = processors.getOrPut(key) {
            LiveVocalProcessor(layer.preset, sampleRate).apply { rawPeak = this@LiveVocalStackProcessor.rawPeak } to
                LiveVocalProcessor(layer.preset, sampleRate).apply { rawPeak = this@LiveVocalStackProcessor.rawPeak }
        }
        if (bypassedKeys.remove(key)) {
            pair.first.reset(); pair.second.reset()
        }
        pair.first.setPreset(layer.preset)
        pair.second.setPreset(layer.preset)
        return pair
    }

    /** Tail after the recording ends: every sounding layer rings. */
    fun tailSamples(layers: List<VocalEffectLayer>): Int {
        var total = 0L
        for (layer in layers.take(64)) {
            if (layer.bypass) continue
            total += (sampleRate * (0.6 + 1.8 *
                Dsp.fin(layer.params.space, 0.5f).coerceIn(0f, 1f))).toLong()
        }
        return total.coerceAtMost(sampleRate * 30L).toInt()
    }

    fun processBlock(
        input: FloatArray, inputOffset: Int, countIn: Int,
        layers: List<VocalEffectLayer>, bpm: Double,
        out: FloatArray, outOffset: Int = 0,
        bypassAll: Boolean = false
    ) {
        if (inputOffset < 0 || outOffset < 0) return
        val count = minOf(countIn,
            (input.size - inputOffset).coerceAtLeast(0),
            (out.size / 2 - outOffset).coerceAtLeast(0),
            sampleRate * 10)
        if (count <= 0) return
        // v3.39 Hear Original: once the dry/wet glide reaches
        // fully dry, stop running the whole stack underneath
        // (it was pure CPU over the music — plain voice +
        // music chopping). Processors reset when wet returns,
        // so no stale burst; the tail case (silent input)
        // still runs the stack so tails ring out.
        if (bypassAll && bypassMix >= 0.999f) {
            var silent = true
            for (i in 0 until count) {
                val v = input[inputOffset + i]
                if (v.isFinite() && v != 0f) { silent = false; break }
            }
            if (!silent) {
                for (i in 0 until count) {
                    val x = Dsp.fin(input[inputOffset + i], 0f)
                        .coerceIn(-1.5f, 1.5f)
                    out[(outOffset + i) * 2] = x
                    out[(outOffset + i) * 2 + 1] = x
                }
                if (!bypassSkipped) {
                    bypassSkipped = true
                    for ((l, r) in processors.values) { l.reset(); r.reset() }
                }
                return
            }
        }
        if (!bypassAll && bypassSkipped) {
            bypassSkipped = false
            for ((l, r) in processors.values) { l.reset(); r.reset() }
        }
        val capped = if (layers.size <= 64) layers else layers.take(64)
        // Occurrence keys + bypass bookkeeping in one pass.
        val seen = HashMap<Long, Int>()
        val active = ArrayList<Pair<VocalEffectLayer, String>>()
        val liveKeys = HashSet<String>()
        for (layer in capped) {
            val occ = seen.getOrPut(layer.id) { 0 }
            seen[layer.id] = occ + 1
            val key = layer.id.toString() + "#" + occ
            liveKeys.add(key)
            if (layer.bypass) bypassedKeys.add(key)
            else active.add(layer to key)
        }
        if (active.isEmpty()) {
            bypassMix = 0f
            for (i in 0 until count) {
                val x = Dsp.fin(input[inputOffset + i], 0f)
                    .coerceIn(-1.5f, 1.5f)
                out[(outOffset + i) * 2] = x
                out[(outOffset + i) * 2 + 1] = x
            }
            processors.keys.retainAll(liveKeys)
            bypassedKeys.retainAll(liveKeys)
            return
        }
        if (curL.size < count) {
            curL = FloatArray(count); curR = FloatArray(count)
            outL = FloatArray(count * 2); outR = FloatArray(count * 2)
        }
        // Drop processors for layers that left the stack
        // (bypassed layers keep theirs, reset on return).
        processors.keys.retainAll(liveKeys)
        bypassedKeys.retainAll(liveKeys)
        for (i in 0 until count) {
            val x = Dsp.fin(input[inputOffset + i], 0f)
                .coerceIn(-1.5f, 1.5f)
            curL[i] = x
            curR[i] = x
        }
        for ((layer, key) in active) {
            val (left, right) = pairFor(layer, key)
            // Identical L/R input (always true for the first
            // layer: mono recording on both sides) renders
            // once, not twice (v3.37): the two processors are
            // deterministic twins, so the sound is sample-
            // identical for half the CPU of that layer.
            var mono = true
            for (i in 0 until count) {
                if (curL[i] != curR[i]) { mono = false; break }
            }
            if (mono) {
                monoKeys.add(key)
                left.processBlock(curL, 0, count, layer.params, bpm, outL, 0)
                for (i in 0 until count) {
                    curL[i] = Dsp.fin(outL[i * 2], 0f)
                    curR[i] = Dsp.fin(outL[i * 2 + 1], 0f)
                }
            } else {
                if (monoKeys.remove(key)) right.reset()
                left.processBlock(curL, 0, count, layer.params, bpm, outL, 0)
                right.processBlock(curR, 0, count, layer.params, bpm, outR, 0)
                for (i in 0 until count) {
                    curL[i] = Dsp.fin(outL[i * 2], 0f)
                    curR[i] = Dsp.fin(outR[i * 2 + 1], 0f)
                }
            }
        }
        // Hear Original: dry recording, but layers keep running
        // underneath so toggling back is seamless and the effect
        // tail still rings after the recording ends (as before).
        // The dry/wet switch glides over ~5 ms, never clicks.
        var inputSilent = true
        if (bypassAll) {
            for (i in 0 until count) {
                val v = input[inputOffset + i]
                if (v.isFinite() && v != 0f) { inputSilent = false; break }
            }
        }
        val target = if (bypassAll && !inputSilent) 1f else 0f
        val step = 1f / (0.005f * sampleRate)
        for (i in 0 until count) {
            bypassMix = when {
                bypassMix < target -> minOf(target, bypassMix + step)
                bypassMix > target -> maxOf(target, bypassMix - step)
                else -> bypassMix
            }
            if (bypassMix <= 0.0005f) {
                out[(outOffset + i) * 2] = curL[i]
                out[(outOffset + i) * 2 + 1] = curR[i]
            } else {
                val x = Dsp.fin(input[inputOffset + i], 0f)
                    .coerceIn(-1.5f, 1.5f)
                val wet = 1f - bypassMix
                out[(outOffset + i) * 2] = curL[i] * wet + x * bypassMix
                out[(outOffset + i) * 2 + 1] = curR[i] * wet + x * bypassMix
            }
        }
    }
}

/**
 * Bake a whole stack to stereo audio (tails included) with the
 * same live chain she hears while tweaking. The raw [input] is
 * never modified, so Apply/Bake can be repeated: bake, add more
 * layers on the baked copy, bake again. Reverse layers flip the
 * voice overall when their count is odd, as live playback does.
 */
fun bakeVocalStack(
    input: FloatArray,
    layers: List<VocalEffectLayer>,
    bpm: Double = 140.0,
    sampleRate: Int = SAMPLE_RATE
): FloatArray {
    val processor = LiveVocalStackProcessor(sampleRate)
    processor.rawPeak = input.maxOfOrNull { abs(Dsp.fin(it, 0f)) } ?: 0f
    val total = input.size + processor.tailSamples(layers)
    val out = FloatArray(total * 2)
    val reverse = VocalStack.reverses(layers)
    val block = 1024
    val inBuf = FloatArray(block)
    var pos = 0
    while (pos < total) {
        val n = minOf(block, total - pos)
        inBuf.fill(0f)
        for (i in 0 until n) {
            val at = pos + i
            if (at in input.indices) {
                inBuf[i] = if (reverse) input[input.size - 1 - at] else input[at]
            }
        }
        processor.processBlock(inBuf, 0, n, layers, bpm, out, pos)
        pos += n
    }
    // DC blocker (~8 Hz one-pole, per channel): asymmetric
    // vocal distortion can leave a steady offset in the baked
    // copy; remove it so bakes/exports sit centred.
    var inL = 0f; var outL = 0f; var inR = 0f; var outR = 0f
    var i = 0
    while (i + 1 < out.size) {
        val l = out[i]; val r = out[i + 1]
        outL = l - inL + 0.999f * outL; inL = l
        outR = r - inR + 0.999f * outR; inR = r
        out[i] = outL; out[i + 1] = outR
        i += 2
    }
    // Ceiling: a wild stack must never bake/export clipped
    // (Cyber Demon peaked at 1.18). Scale the whole bake down
    // evenly — shape kept, no harsh clipping.
    var peak = 0f
    for (j in out.indices) {
        if (!out[j].isFinite()) out[j] = 0f
        if (abs(out[j]) > peak) peak = abs(out[j])
    }
    if (peak > 0.99f) {
        val g = 0.99f / peak
        for (j in out.indices) out[j] *= g
    }
    return out
}
