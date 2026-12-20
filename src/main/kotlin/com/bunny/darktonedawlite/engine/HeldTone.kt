package com.bunny.darktonedawlite.engine

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * Held Tone / Long Tone (v2.4.4, Bunny Dec 17 2026): one tone that
 * sustains constantly through as many blocks (grid squares) as she
 * chooses, pitch gliding/bending up or down while it holds — witch
 * house drones, industrial sirens, deep sub holds.
 *
 * A held tone lives on one music block ([NoteEvent.heldTone]). The
 * block's length in steps is how long the tone holds; it is ONE
 * voice the whole time, never retriggered per square. The sound is
 * either the row's own sound ("" = row sound, all Shape Sound and
 * per-block tweaks still apply) or any of the 260 synth sounds by
 * name. Pitch is in semitones from the block's note: it starts at
 * [HeldToneSpec.startSemitones], ends at [HeldToneSpec.endSemitones],
 * following the chosen bend shape; [HeldToneSpec.amountSemitones] is
 * the extra excursion for Dip / Rise-Fall (for Straight / Curve the
 * amount is end-start, and moving the Amount control moves the end).
 *
 * The spec is immutable: the panel replaces it on the block, so
 * copy/paste/drag copies can share it safely and a sounding voice
 * reading the block sees every change live, mid-tone.
 */
enum class HeldBendShape(val displayName: String) {
    STRAIGHT("Straight (steady bend)"),
    CURVE("Curve (slow, then fast)"),
    DIP("Dip (down and back)"),
    RISE_FALL("Rise-Fall / S (up and back)")
}

data class HeldToneSpec @JvmOverloads constructor(
    val enabled: Boolean = true,
    /** "" = the row's own sound; otherwise one of the 260 synth sounds. */
    val synthSound: String = "",
    /** Pitch at the start, semitones from the block note (-24..24). */
    val startSemitones: Double = 0.0,
    /** Pitch at the end, semitones from the block note (-24..24). */
    val endSemitones: Double = 0.0,
    val shape: HeldBendShape = HeldBendShape.STRAIGHT,
    /** Extra excursion for Dip / Rise-Fall, semitones (-24..24). */
    val amountSemitones: Double = 0.0,
    /** Fade-in seconds (0.001..8). */
    val attackSec: Double = 0.05,
    /** Fade-out seconds after the held length ends (0.01..8). */
    val releaseSec: Double = 0.4,
    /** Constant held level 0..1 (never decays away while holding). */
    val sustainLevel: Float = 0.9f,
    /** Pitch smoothing seconds: bends glide instead of jumping (0..4). */
    val glideSec: Double = 0.0
) {
    fun clamped(): HeldToneSpec {
        fun d(v: Double, lo: Double, hi: Double, def: Double) =
            (if (v.isFinite()) v else def).coerceIn(lo, hi)
        return copy(
            startSemitones = d(startSemitones, -24.0, 24.0, 0.0),
            endSemitones = d(endSemitones, -24.0, 24.0, 0.0),
            amountSemitones = d(amountSemitones, -24.0, 24.0, 0.0),
            attackSec = d(attackSec, 0.001, 8.0, 0.05),
            releaseSec = d(releaseSec, 0.01, 8.0, 0.4),
            sustainLevel = (if (sustainLevel.isFinite()) sustainLevel else 0.9f)
                .coerceIn(0.0f, 1.0f),
            glideSec = d(glideSec, 0.0, 4.0, 0.0)
        )
    }
}

object HeldTone {

    /** Every control in the Held Tone panel (inventory for tests/UI). */
    val CONTROL_IDS: List<String> = listOf(
        "onOff", "sound", "soundSearch", "lengthBlocks", "lengthQuick",
        "startPitch", "endPitch", "bendShape", "bendAmount",
        "attack", "release", "sustainLevel", "glide", "velocity",
        "presets", "preview", "remove", "close"
    )

    /** Pitch (semitones from the block note) at fraction [t] 0..1 of the hold. */
    fun pitchAt(specIn: HeldToneSpec, t: Double): Double {
        val spec = specIn.clamped()
        val x = (if (t.isFinite()) t else 0.0).coerceIn(0.0, 1.0)
        val progress = when (spec.shape) {
            HeldBendShape.STRAIGHT -> x
            HeldBendShape.CURVE -> x * x
            HeldBendShape.DIP, HeldBendShape.RISE_FALL -> x
        }
        var pitch = spec.startSemitones +
            (spec.endSemitones - spec.startSemitones) * progress
        when (spec.shape) {
            // Dip: sinks by the amount in the middle, back by the end.
            HeldBendShape.DIP -> pitch -= spec.amountSemitones * sin(PI * x)
            // Rise-Fall: climbs by the amount in the middle, back by the end.
            HeldBendShape.RISE_FALL -> pitch += spec.amountSemitones * sin(PI * x)
            else -> { }
        }
        return pitch.coerceIn(-36.0, 36.0)
    }

    /**
     * The Amount control: for Dip / Rise-Fall it is the excursion;
     * for Straight / Curve it is the whole bend, so it moves the end
     * pitch (amount = end - start). Never a dead control.
     */
    fun withAmount(spec: HeldToneSpec, amount: Double): HeldToneSpec {
        val a = amount.coerceIn(-24.0, 24.0)
        return when (spec.shape) {
            HeldBendShape.DIP, HeldBendShape.RISE_FALL ->
                spec.copy(amountSemitones = a).clamped()
            else -> spec.copy(
                amountSemitones = a,
                endSemitones = spec.startSemitones + a
            ).clamped()
        }
    }

    // Panel updaters (one per control; spec stays immutable).
    fun withEnabled(spec: HeldToneSpec, on: Boolean): HeldToneSpec =
        spec.copy(enabled = on).clamped()
    fun withSound(spec: HeldToneSpec, synthSound: String): HeldToneSpec =
        spec.copy(synthSound = synthSound).clamped()
    fun withStart(spec: HeldToneSpec, semitones: Double): HeldToneSpec =
        spec.copy(startSemitones = semitones).clamped()
    fun withEnd(spec: HeldToneSpec, semitones: Double): HeldToneSpec =
        spec.copy(endSemitones = semitones,
            amountSemitones = if (spec.shape == HeldBendShape.DIP ||
                spec.shape == HeldBendShape.RISE_FALL) {
                spec.amountSemitones
            } else semitones - spec.startSemitones).clamped()
    fun withShape(spec: HeldToneSpec, shape: HeldBendShape): HeldToneSpec =
        spec.copy(shape = shape).clamped()
    fun withAttack(spec: HeldToneSpec, sec: Double): HeldToneSpec =
        spec.copy(attackSec = sec).clamped()
    fun withRelease(spec: HeldToneSpec, sec: Double): HeldToneSpec =
        spec.copy(releaseSec = sec).clamped()
    fun withSustain(spec: HeldToneSpec, level: Float): HeldToneSpec =
        spec.copy(sustainLevel = level).clamped()
    fun withGlide(spec: HeldToneSpec, sec: Double): HeldToneSpec =
        spec.copy(glideSec = sec).clamped()

    /** What the Amount control shows for this spec. */
    fun amountShown(spec: HeldToneSpec): Double = when (spec.shape) {
        HeldBendShape.DIP, HeldBendShape.RISE_FALL -> spec.amountSemitones
        else -> spec.endSemitones - spec.startSemitones
    }

    /** One-pole pitch smoothing step (glide). glideSec 0 = instant. */
    fun smoothPitch(current: Double, target: Double, glideSec: Double,
                    sampleRate: Int = SAMPLE_RATE): Double {
        if (glideSec <= 0.0005) return target
        val coeff = exp(-1.0 / (glideSec * sampleRate))
        return target + (current - target) * coeff
    }

    fun ratio(semitones: Double): Double = 2.0.pow(semitones / 12.0)

    class Preset(
        val name: String,
        val lengthSteps: Double,
        val spec: HeldToneSpec,
        val plainWords: String
    )

    /** Starting points, ours. Every knob stays changeable after. */
    val PRESETS: List<Preset> = listOf(
        Preset(
            "Witch House Drone", 32.0,
            HeldToneSpec(
                synthSound = "Dark Pad",
                startSemitones = 0.0, endSemitones = -2.0,
                shape = HeldBendShape.CURVE, amountSemitones = -2.0,
                attackSec = 1.2, releaseSec = 1.5,
                sustainLevel = 0.9f, glideSec = 0.4
            ),
            "Slow dark drone, sinking a little over 32 blocks."
        ),
        Preset(
            "Industrial Siren", 16.0,
            HeldToneSpec(
                synthSound = "Siren Lead",
                startSemitones = 0.0, endSemitones = 0.0,
                shape = HeldBendShape.RISE_FALL, amountSemitones = 7.0,
                attackSec = 0.05, releaseSec = 0.4,
                sustainLevel = 0.85f, glideSec = 0.15
            ),
            "Siren climbs up and falls back over 16 blocks."
        ),
        Preset(
            "Deep Sub Hold", 32.0,
            HeldToneSpec(
                synthSound = "Coffin Sub Bass",
                startSemitones = 0.0, endSemitones = 0.0,
                shape = HeldBendShape.STRAIGHT, amountSemitones = 0.0,
                attackSec = 0.3, releaseSec = 0.8,
                sustainLevel = 0.95f, glideSec = 0.0
            ),
            "One deep sub note held flat and constant for 32 blocks."
        ),
        Preset(
            "Rising Dread", 32.0,
            HeldToneSpec(
                synthSound = "Dread Bloom Pad",
                startSemitones = 0.0, endSemitones = 12.0,
                shape = HeldBendShape.CURVE, amountSemitones = 12.0,
                attackSec = 2.0, releaseSec = 1.2,
                sustainLevel = 0.9f, glideSec = 0.6
            ),
            "Dread pad climbing a whole octave, faster near the end."
        ),
        Preset(
            "Falling Doom", 32.0,
            HeldToneSpec(
                synthSound = "Factory Drone",
                startSemitones = 0.0, endSemitones = -12.0,
                shape = HeldBendShape.STRAIGHT, amountSemitones = -12.0,
                attackSec = 0.2, releaseSec = 2.0,
                sustainLevel = 0.9f, glideSec = 0.3
            ),
            "Industrial drone sinking a whole octave over 32 blocks."
        )
    )

    fun preset(name: String): Preset? = PRESETS.firstOrNull { it.name == name }

    /**
     * The synth patch for a held tone: the chosen one of the 260
     * sounds with the held envelope forced constant — attack and
     * release from the panel, sustain held flat, no arp retrigger,
     * single note (no chord stack). Null = row sound.
     */
    fun patchFor(spec: HeldToneSpec): SynthPatch? {
        if (spec.synthSound.isBlank()) return null
        val patch = SynthPresets.byName(spec.synthSound).copy()
        patch.attack = spec.attackSec.toFloat().coerceIn(0.001f, 2f)
        patch.decay = 0.05f
        patch.sustain = spec.sustainLevel.coerceIn(0f, 1f)
        patch.release = spec.releaseSec.toFloat().coerceIn(0.01f, 4f)
        patch.filterAttack = spec.attackSec.toFloat().coerceIn(0.001f, 2f)
        patch.filterDecay = 0.05f
        patch.filterSustain = maxOf(patch.filterSustain, 0.7f)
        patch.filterRelease = spec.releaseSec.toFloat().coerceIn(0.01f, 4f)
        patch.arpMode = SynthArpMode.OFF
        patch.chord = SynthChord.OFF
        patch.glide = 0f
        return patch.clampAll()
    }

    /**
     * Render one held tone to stereo (gate + release tail), for the
     * panel Preview and for synth-sound held tones in the engine.
     * Row-sound tones render through the same [Voice] the grid uses,
     * so preview = playback. Channel volume/pan/sends are applied by
     * the caller for engine playback; preview applies volume+pan here.
     */
    @JvmOverloads
    fun renderTone(
        channel: Channel, note: NoteEvent, gateSec: Double, bpm: Double,
        sampleData: FloatArray? = null, sampleRootMidi: Int = 60,
        applyChannelGain: Boolean = true
    ): FloatArray {
        val spec = note.heldTone?.clamped() ?: HeldToneSpec()
        val gate = gateSec.coerceIn(0.05, 600.0)
        val tailSec = spec.releaseSec + 0.1
        val frames = ((gate + tailSec) * SAMPLE_RATE).toInt().coerceAtLeast(1)
        val out = FloatArray(frames * 2)
        val patch = patchFor(spec)
        if (patch != null) {
            DesktopSynth.renderNoteInto(
                out, 0, patch, note.midi, note.velocity, gate, bpm,
                heldSpec = spec
            )
            if (applyChannelGain) {
                val panTmp = FloatArray(2)
                Dsp.panGains((channel.pan + note.blockPan).coerceIn(-1f, 1f), panTmp)
                val gainL = channel.volume * panTmp[0] * 1.4142f
                val gainR = channel.volume * panTmp[1] * 1.4142f
                for (i in 0 until frames) {
                    out[i * 2] *= gainL
                    out[i * 2 + 1] *= gainR
                }
            }
        } else {
            val gateSamples = (gate * SAMPLE_RATE).toLong().coerceAtLeast(1)
            val voice = Voice.fromChannel(
                channel, note.midi, note.velocity, gateSamples,
                sampleData = sampleData,
                sampleOffsetSec = note.sampleOffsetSec,
                note = note,
                sampleRootOverride = sampleRootMidi
            )
            val mix = out
            val sink = FloatArray(frames * 2)
            val duck = FloatArray(frames)
            voice.render(mix, sink, sink, sink, 0, frames, duck)
        }
        return out
    }

    /** Plain-words summary for status lines and the panel. */
    fun describe(note: NoteEvent): String {
        val spec = note.heldTone ?: return "No held tone on this block."
        if (!spec.enabled) return "Held tone is off on this block."
        val sound = if (spec.synthSound.isBlank()) "row sound"
            else spec.synthSound
        return "Held tone: ${note.lengthSteps.toInt()} blocks, $sound, " +
            "pitch ${fmt(spec.startSemitones)} to ${fmt(spec.endSemitones)} " +
            "semitones (${spec.shape.displayName}), held constant."
    }

    private fun fmt(v: Double): String =
        if (v == v.toInt().toDouble()) v.toInt().toString()
        else String.format("%.1f", v)
}
