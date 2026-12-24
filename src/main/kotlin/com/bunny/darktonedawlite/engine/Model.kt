package com.bunny.darktonedawlite.engine

/**
 * DarkToneDAW Lite data model. Pure Kotlin, no Android imports.
 * All loops/patterns here are composed by us in code (clean-room).
 * Steps are 16th notes: 16 steps = 1 bar of 4/4.
 */

enum class InstrumentCategory(val displayName: String) {
    HELLEKTRO("Dark Industrial / Hellektro"),
    DRUMS("Drums"), BASS("Bass"), LEADS("Leads"), PADS("Pads"),
    PLUCKS("Plucks and Arps"), GUITAR("Guitar-ish (synth)"),
    FX("FX and Atmosphere"), KEYS("Keys")
}

enum class InstrumentId(val displayName: String, val category: InstrumentCategory) {
    // Original ten (names/order kept so old projects load exactly).
    KICK("Club Kick", InstrumentCategory.DRUMS),
    SNARE("Dark Snare", InstrumentCategory.DRUMS),
    HAT("Metal Hat", InstrumentCategory.DRUMS),
    CLAP("Industrial Clap", InstrumentCategory.DRUMS),
    INDUSTRIAL("Pipe Hit", InstrumentCategory.DRUMS),
    BASS("Hellektro Bass", InstrumentCategory.BASS),
    LEAD("Supersaw Lead", InstrumentCategory.LEADS),
    PAD("Dark Pad", InstrumentCategory.PADS),
    PLUCK("Goth Pluck", InstrumentCategory.PLUCKS),
    CHOIR("Dark Choir", InstrumentCategory.PADS),
    // Drums
    EBM_KICK("EBM Kick", InstrumentCategory.DRUMS),
    GABBER_KICK("Gabber Kick", InstrumentCategory.DRUMS),
    INDUSTRIAL_KICK("Industrial Kick", InstrumentCategory.DRUMS),
    STEEL_SNARE("Steel Snare", InstrumentCategory.DRUMS),
    SNAP_CLAP("Snap Clap", InstrumentCategory.DRUMS),
    OPEN_HAT("Open Hat", InstrumentCategory.DRUMS),
    TICK_HAT("Tick Hat", InstrumentCategory.DRUMS),
    RIDE("Ride Cymbal", InstrumentCategory.DRUMS),
    CRASH("Crash Cymbal", InstrumentCategory.DRUMS),
    LOW_TOM("Low Tom", InstrumentCategory.DRUMS),
    HIGH_TOM("High Tom", InstrumentCategory.DRUMS),
    ANVIL("Anvil Hit", InstrumentCategory.DRUMS),
    CHAIN("Chain Rattle", InstrumentCategory.DRUMS),
    NOISE_SWEEP("Noise Sweep", InstrumentCategory.DRUMS),
    RIM("Rim Click", InstrumentCategory.DRUMS),
    SHAKER("Shaker", InstrumentCategory.DRUMS),
    // Bass
    EBM_BASS("EBM Rolling Bass", InstrumentCategory.BASS),
    ACID_BASS("Acid Bass", InstrumentCategory.BASS),
    REESE_BASS("Reese Bass", InstrumentCategory.BASS),
    SUB_BASS("Sub Bass", InstrumentCategory.BASS),
    DIST_SAW_BASS("Distorted Saw Bass", InstrumentCategory.BASS),
    FM_GROWL("FM Growl Bass", InstrumentCategory.BASS),
    PLUCK_BASS("Pluck Bass", InstrumentCategory.BASS),
    // Leads
    TRANCE_LEAD("Trance Lead", InstrumentCategory.LEADS),
    HARSH_LEAD("Harsh Lead", InstrumentCategory.LEADS),
    SQUARE_LEAD("Square Lead", InstrumentCategory.LEADS),
    PWM_LEAD("PWM Lead", InstrumentCategory.LEADS),
    SYNC_LEAD("Sync Lead", InstrumentCategory.LEADS),
    WHISTLE("Whistle Lead", InstrumentCategory.LEADS),
    // Pads
    CATHEDRAL_CHOIR("Cathedral Choir", InstrumentCategory.PADS),
    STRINGS("Dark Strings", InstrumentCategory.PADS),
    HORROR_CLUSTER("Horror Cluster", InstrumentCategory.PADS),
    GLASS_PAD("Glass Pad", InstrumentCategory.PADS),
    // Plucks / arps
    BELL("Dark Bell", InstrumentCategory.PLUCKS),
    MUSIC_BOX("Music Box", InstrumentCategory.PLUCKS),
    KALIMBA("Kalimba-ish", InstrumentCategory.PLUCKS),
    HARP("Harp Pluck", InstrumentCategory.PLUCKS),
    // Guitar-ish (honestly synth, no guitar samples)
    POWER_CHORD("Power Chord Synth", InstrumentCategory.GUITAR),
    PALM_MUTE("Palm Mute Chug Synth", InstrumentCategory.GUITAR),
    CLEAN_PICKED("Clean Picked Synth", InstrumentCategory.GUITAR),
    // FX / atmosphere
    RISER("Riser", InstrumentCategory.FX),
    DOWNLIFTER("Downlifter", InstrumentCategory.FX),
    IMPACT("Impact Hit", InstrumentCategory.FX),
    REVERSE_CYMBAL("Reverse Cymbal", InstrumentCategory.FX),
    DRONE("Dark Drone", InstrumentCategory.FX),
    WIND("Wind", InstrumentCategory.FX),
    HEARTBEAT("Heartbeat", InstrumentCategory.FX),
    SIREN("Siren", InstrumentCategory.FX),
    // Keys
    DARK_PIANO("Dark Piano-ish", InstrumentCategory.KEYS),
    HARPSICHORD("Harpsichord-ish", InstrumentCategory.KEYS),
    CHURCH_ORGAN("Church Organ", InstrumentCategory.KEYS),
    DRAWBAR_ORGAN("Drawbar Organ", InstrumentCategory.KEYS),
    RHODES("Rhodes-ish Keys", InstrumentCategory.KEYS),
    // Dark Industrial / Hellektro: pre-shaped, THAT sound from the start.
    HK_ROLLING_BASS("Hellektro Rolling Bass", InstrumentCategory.HELLEKTRO),
    HK_STOMP_BASS("Hellektro Stomping Bass", InstrumentCategory.HELLEKTRO),
    HK_ACID_BASS("Acid Hellektro Bass", InstrumentCategory.HELLEKTRO),
    HK_MONSTER_BASS("Monster Hellektro Bass", InstrumentCategory.HELLEKTRO),
    HK_TERROR_BASS("Terror EBM Bass", InstrumentCategory.HELLEKTRO),
    HK_SUB_DROP("Sub Drop", InstrumentCategory.HELLEKTRO),
    HK_AGGRO_LEAD("Aggrotech Lead", InstrumentCategory.HELLEKTRO),
    HK_FUTUREPOP_LEAD("Futurepop Lead", InstrumentCategory.HELLEKTRO),
    HK_DARK_ARP("Dark Electro Arp", InstrumentCategory.HELLEKTRO),
    HK_GATED_SYNTH("Gated Synth", InstrumentCategory.HELLEKTRO),
    HK_DARK_SUPERSAW("Dark Supersaw", InstrumentCategory.HELLEKTRO),
    HK_FM_TERROR("FM Terror", InstrumentCategory.HELLEKTRO),
    HK_BITCRUSH_LEAD("Bitcrush Lead", InstrumentCategory.HELLEKTRO),
    HK_RING_CLANG("Ring-Mod Clang", InstrumentCategory.HELLEKTRO),
    HK_NOISE_STAB("Harsh Noise Stab", InstrumentCategory.HELLEKTRO),
    HK_DIST_CHOIR("Distorted Choir", InstrumentCategory.HELLEKTRO),
    HK_HORROR_PAD("Horror Pad", InstrumentCategory.HELLEKTRO),
    HK_SIREN_SYNTH("Siren Synth", InstrumentCategory.HELLEKTRO),
    HK_KICK("Industrial Hellektro Kick", InstrumentCategory.HELLEKTRO),
    HK_SNARE("Industrial Snare", InstrumentCategory.HELLEKTRO),
    HK_HAT("Industrial Hat", InstrumentCategory.HELLEKTRO),
    HK_CLAP("Industrial Clap Hit", InstrumentCategory.HELLEKTRO),
    HK_METAL_PERC("Metal Percussion", InstrumentCategory.HELLEKTRO),
    HK_CHAIN_HIT("Chain Hit", InstrumentCategory.HELLEKTRO),
    HK_ANVIL_HIT("Anvil Hit Dark", InstrumentCategory.HELLEKTRO),
    HK_TOM("Industrial Tom", InstrumentCategory.HELLEKTRO),
    HK_CRASH("Industrial Crash", InstrumentCategory.HELLEKTRO),
    HK_RIDE("Industrial Ride", InstrumentCategory.HELLEKTRO),
    // v2.3 dedicated sounds, synth-only lightweight form (appended; old projects load exactly).
    CATHEDRAL_SCREAM_LEAD("Cathedral Scream Lead", InstrumentCategory.HELLEKTRO),
    FACTORY_BASS("Factory Bass", InstrumentCategory.HELLEKTRO),
    STEAM_HISS("Steam Hiss", InstrumentCategory.HELLEKTRO),
    COMB_CLANG("Comb Clang", InstrumentCategory.HELLEKTRO),
    RUST_DRONE("Rust Drone", InstrumentCategory.HELLEKTRO),
    TERROR_CHOIR("Terror Choir", InstrumentCategory.HELLEKTRO),
    CLUB_STAB("Club Stab", InstrumentCategory.HELLEKTRO),
    SUB_PULSE("Sub Pulse", InstrumentCategory.HELLEKTRO),
    FUNERAL_ORGAN("Funeral Organ", InstrumentCategory.HELLEKTRO),
    WIDOW_STRINGS("Widow Strings", InstrumentCategory.HELLEKTRO),
    CRYPT_BELL("Crypt Bell", InstrumentCategory.HELLEKTRO),
    MOONLIT_PIANO("Moonlit Piano", InstrumentCategory.HELLEKTRO),
    FACTORY_KICK("Factory Kick", InstrumentCategory.HELLEKTRO),
    FACTORY_SNARE("Factory Snare", InstrumentCategory.HELLEKTRO),
    SHEET_METAL("Sheet Metal", InstrumentCategory.HELLEKTRO),
    STEAM_HAT("Steam Hat", InstrumentCategory.HELLEKTRO),
    BREAKDOWN_CHUG("Breakdown Chug", InstrumentCategory.HELLEKTRO),
    TWINKLE_LEAD("Twinkle Lead", InstrumentCategory.HELLEKTRO);

    val isDrum: Boolean
        get() = category == InstrumentCategory.DRUMS || this in HELLEKTRO_DRUMS

    val isBassLike: Boolean
        get() = category == InstrumentCategory.BASS || this in HELLEKTRO_BASSES

    /** Sensible default note when the user taps a step / key for this instrument. */
    val defaultMidi: Int
        get() = when {
            isDrum -> 36
            isBassLike -> 38
            category == InstrumentCategory.HELLEKTRO -> 57
            category == InstrumentCategory.BASS -> 38
            category == InstrumentCategory.LEADS -> 62
            category == InstrumentCategory.PADS -> 57
            category == InstrumentCategory.PLUCKS -> 64
            category == InstrumentCategory.GUITAR -> 45
            category == InstrumentCategory.FX -> 48
            else -> 60
        }

    val defaultLengthSteps: Double
        get() = when (this) {
            LEAD, TRANCE_LEAD, HARSH_LEAD -> 2.0
            PAD, CHOIR, CATHEDRAL_CHOIR, STRINGS, HORROR_CLUSTER, GLASS_PAD,
            HK_DIST_CHOIR, HK_HORROR_PAD, HK_DARK_SUPERSAW,
            DRONE, WIND, RISER, DOWNLIFTER, REVERSE_CYMBAL, NOISE_SWEEP,
            RUST_DRONE, TERROR_CHOIR, FUNERAL_ORGAN, WIDOW_STRINGS -> 16.0
            else -> if (category == InstrumentCategory.PADS) 16.0 else 1.0
        }

    companion object {
        /** The ten channels a fresh pattern starts with. */
        val CORE: List<InstrumentId> =
            listOf(KICK, SNARE, HAT, CLAP, INDUSTRIAL, BASS, LEAD, PAD, PLUCK, CHOIR)

        val HELLEKTRO_DRUMS: Set<InstrumentId> = setOf(
            HK_KICK, HK_SNARE, HK_HAT, HK_CLAP, HK_METAL_PERC, HK_CHAIN_HIT,
            HK_ANVIL_HIT, HK_TOM, HK_CRASH, HK_RIDE,
            FACTORY_KICK, FACTORY_SNARE, SHEET_METAL, STEAM_HAT, STEAM_HISS
        )
        val HELLEKTRO_BASSES: Set<InstrumentId> = setOf(
            HK_ROLLING_BASS, HK_STOMP_BASS, HK_ACID_BASS, HK_MONSTER_BASS,
            HK_TERROR_BASS, HK_SUB_DROP, FACTORY_BASS, SUB_PULSE
        )
    }
}

/** Rows a fresh pattern starts with (the ten core sounds). */
const val DEFAULT_ROW_COUNT = 10

/**
 * Corrupt-file safety bound ONLY, applied while loading a project file.
 * Adding, duplicating and importing rows in the app has NO limit at all:
 * add as many rows as you want. This bound exists so a damaged or hostile
 * project file claiming millions of rows cannot exhaust memory on open;
 * no real song comes near it.
 */
const val MAX_CHANNELS_ON_LOAD = 4096

enum class DistortionType(val displayName: String) {
    GRIT("Grit"), CRUNCH("Crunch"), FUZZ("Fuzz"), BITCRUSH("Bitcrush"),
    WAVEFOLD("Wavefold"), TUBE("Tube Warmth"), HARSH_CLIP("Harsh Clip")
}

/**
 * Per-channel sound shaping (Shape Sound pop-up). Every default is neutral,
 * so a channel nobody shaped sounds exactly like it did before V3.
 * Volume/pan/drive/cutoff/sends live on [Channel] itself; this holds the rest.
 */
class SoundShape(
    var distortion: Float = 0f,                 // 0..1 amount
    var distortionType: DistortionType = DistortionType.GRIT,
    var pitchSemitones: Double = 0.0,           // -24..24
    var fineCents: Double = 0.0,                // -100..100
    var octave: Int = 0,                        // -2..2
    var tone: Float = 0f,                       // -1 dark .. +1 bright (0 = original)
    var resonance: Float = 0.25f,               // 0..1 (0.25 = original filter Q)
    var attackScale: Float = 1f,                // 0.1..6 (1 = original)
    var lengthScale: Float = 1f,                // 0.08..5 decay/length (1 = original)
    var warmth: Float = 0f,                     // 0..1 low warmth
    var glide: Float = 0f,                      // 0..1 portamento (melodic)
    var detuneWidth: Float = 1f,                // 0..2.5 spread (supersaw/pad/choir)
    var sidechain: Float = 0.68f,               // 0..1 kick duck amount (bass)
    var sustain: Float = -1f,                   // -1 = instrument's own, else 0..1
    var lfoAmount: Float = 0f,                  // 0..1 wobble/tremolo depth
    var lfoRate: Float = 0.35f,                 // 0..1 -> 0.2..12 Hz
    var gateAmount: Float = 0f,                 // 0..1 trance gate depth
    var stutterAmount: Float = 0f               // 0..1 beat-repeat stutter
) {
    fun copy(): SoundShape = SoundShape(
        distortion, distortionType, pitchSemitones, fineCents, octave, tone,
        resonance, attackScale, lengthScale, warmth, glide, detuneWidth, sidechain,
        sustain, lfoAmount, lfoRate, gateAmount, stutterAmount
    )

    /** Copy with every knob finite and in range (deep 3.28: a NaN
     *  shape knob must never poison a voice). Normal shapes are
     *  returned value-identical. */
    fun sanitized(): SoundShape {
        fun f(v: Float, d: Float, lo: Float, hi: Float) =
            (if (v.isFinite()) v else d).coerceIn(lo, hi)
        fun d(v: Double, def: Double, lo: Double, hi: Double) =
            (if (v.isFinite()) v else def).coerceIn(lo, hi)
        return SoundShape(
            f(distortion, 0f, 0f, 1f), distortionType,
            d(pitchSemitones, 0.0, -24.0, 24.0),
            d(fineCents, 0.0, -100.0, 100.0), octave.coerceIn(-2, 2),
            f(tone, 0f, -1f, 1f), f(resonance, 0.25f, 0f, 1f),
            f(attackScale, 1f, 0.05f, 8f), f(lengthScale, 1f, 0.03f, 8f),
            f(warmth, 0f, 0f, 1f), f(glide, 0f, 0f, 1f),
            f(detuneWidth, 1f, 0f, 2.5f), f(sidechain, 0.68f, 0f, 1f),
            if (sustain.isFinite()) sustain.coerceIn(-1f, 1f) else -1f,
            f(lfoAmount, 0f, 0f, 1f), f(lfoRate, 0.35f, 0f, 1f),
            f(gateAmount, 0f, 0f, 1f), f(stutterAmount, 0f, 0f, 1f)
        )
    }

    fun isNeutral(): Boolean =
        distortion == 0f && pitchSemitones == 0.0 && fineCents == 0.0 && octave == 0 &&
            tone == 0f && resonance == 0.25f && attackScale == 1f && lengthScale == 1f &&
            warmth == 0f && glide == 0f && detuneWidth == 1f && sidechain == 0.68f

    /** Total pitch offset in semitones. */
    fun pitchOffset(): Double {
        val semi = if (pitchSemitones.isFinite()) pitchSemitones else 0.0
        val cents = if (fineCents.isFinite()) fineCents else 0.0
        return semi.coerceIn(-24.0, 24.0) +
            octave.coerceIn(-2, 2) * 12.0 + cents.coerceIn(-100.0, 100.0) / 100.0
    }
}

/** A sound the user saved themselves ("My Sounds"), reusable across songs. */
class UserSoundPreset(
    var name: String,
    var instrument: InstrumentId,
    var shape: SoundShape,
    var drive: Float = 0.25f,
    var cutoff: Float = 0.75f,
    var delaySend: Float = 0f,
    var reverbSend: Float = 0.12f,
    var chorusSend: Float = 0f
) {
    fun copy(): UserSoundPreset = UserSoundPreset(
        name, instrument, shape.copy(), drive, cutoff, delaySend, reverbSend, chorusSend
    )

    fun applyTo(channel: Channel) {
        channel.instrument = instrument
        channel.shape = shape.copy()
        channel.drive = drive; channel.cutoff = cutoff
        channel.delaySend = delaySend; channel.reverbSend = reverbSend
        channel.chorusSend = chorusSend
    }

    companion object {
        fun fromChannel(name: String, channel: Channel): UserSoundPreset = UserSoundPreset(
            name, channel.instrument, channel.shape.copy(), channel.drive, channel.cutoff,
            channel.delaySend, channel.reverbSend, channel.chorusSend
        )
    }
}

/** Built-in starting-point sound presets, per instrument. Ours, in code. */
object SoundPresets {
    fun forInstrument(inst: InstrumentId): List<UserSoundPreset> {
        fun preset(name: String, drive: Float, cutoff: Float, block: SoundShape.() -> Unit) =
            UserSoundPreset(name, inst, SoundShape().apply(block), drive, cutoff,
                delaySend = 0f, reverbSend = 0.12f, chorusSend = 0f)
        return when (inst.category) {
            InstrumentCategory.HELLEKTRO -> listOf(
                preset("As Designed", 0.6f, 0.6f) {
                    distortion = 0.55f; distortionType = DistortionType.CRUNCH
                    sidechain = 0.8f
                },
                preset("Cleaner", 0.3f, 0.7f) {
                    distortion = 0.2f; distortionType = DistortionType.GRIT
                },
                preset("Monster", 0.85f, 0.45f) {
                    distortion = 0.85f; distortionType = DistortionType.FUZZ
                    pitchSemitones = -12.0; tone = -0.2f; sidechain = 0.9f
                },
                preset("Torn Digital", 0.5f, 0.65f) {
                    distortion = 0.75f; distortionType = DistortionType.BITCRUSH
                }
            )
            InstrumentCategory.DRUMS -> listOf(
                preset("Punch", 0.35f, 0.8f) { lengthScale = 0.8f; tone = 0.15f },
                preset("Boom", 0.3f, 0.55f) { lengthScale = 1.8f; tone = -0.3f; pitchSemitones = -2.0 },
                preset("Industrial", 0.6f, 0.7f) {
                    distortion = 0.55f; distortionType = DistortionType.CRUNCH; tone = 0.2f
                },
                preset("Crushed", 0.4f, 0.6f) {
                    distortion = 0.7f; distortionType = DistortionType.BITCRUSH
                }
            )
            InstrumentCategory.BASS -> listOf(
                preset("Clean", 0.15f, 0.6f) { sidechain = 0.68f },
                preset("Gritty", 0.65f, 0.55f) {
                    distortion = 0.45f; distortionType = DistortionType.GRIT; warmth = 0.3f
                },
                preset("Monster", 0.85f, 0.45f) {
                    distortion = 0.8f; distortionType = DistortionType.FUZZ
                    pitchSemitones = -12.0; tone = -0.2f; sidechain = 0.85f
                },
                preset("Acid Squelch", 0.5f, 0.85f) { resonance = 0.95f; glide = 0.35f }
            )
            InstrumentCategory.LEADS -> listOf(
                preset("Clean", 0.2f, 0.8f) { },
                preset("Wide", 0.3f, 0.85f) { detuneWidth = 2.0f; tone = 0.2f },
                preset("Harsh", 0.7f, 0.7f) {
                    distortion = 0.6f; distortionType = DistortionType.CRUNCH
                },
                preset("Glide", 0.3f, 0.75f) { glide = 0.6f }
            )
            InstrumentCategory.PADS -> listOf(
                preset("Dark", 0.15f, 0.4f) { tone = -0.35f; attackScale = 1.6f },
                preset("Cathedral", 0.1f, 0.6f) { lengthScale = 1.8f; detuneWidth = 1.4f },
                preset("Horror", 0.4f, 0.5f) {
                    distortion = 0.35f; distortionType = DistortionType.GRIT
                    detuneWidth = 2.2f; pitchSemitones = -5.0
                }
            )
            InstrumentCategory.PLUCKS -> listOf(
                preset("Clean", 0.15f, 0.8f) { },
                preset("Echo Dark", 0.25f, 0.55f) { tone = -0.25f; lengthScale = 1.5f },
                preset("Crushed", 0.35f, 0.65f) {
                    distortion = 0.55f; distortionType = DistortionType.BITCRUSH
                }
            )
            InstrumentCategory.GUITAR -> listOf(
                preset("Clean", 0.15f, 0.75f) { },
                preset("Crunch", 0.6f, 0.65f) {
                    distortion = 0.5f; distortionType = DistortionType.CRUNCH
                },
                preset("Doom", 0.85f, 0.45f) {
                    distortion = 0.8f; distortionType = DistortionType.FUZZ
                    pitchSemitones = -12.0; tone = -0.3f
                }
            )
            InstrumentCategory.FX -> listOf(
                preset("Plain", 0.15f, 0.7f) { },
                preset("Huge", 0.4f, 0.6f) { lengthScale = 2.0f; tone = -0.2f },
                preset("Torn", 0.6f, 0.65f) {
                    distortion = 0.65f; distortionType = DistortionType.FUZZ
                }
            )
            InstrumentCategory.KEYS -> listOf(
                preset("Clean", 0.1f, 0.75f) { },
                preset("Dark Room", 0.2f, 0.5f) { tone = -0.3f; warmth = 0.4f },
                preset("Old Tape", 0.35f, 0.55f) {
                    distortion = 0.3f; distortionType = DistortionType.GRIT
                    fineCents = -18.0; warmth = 0.5f
                }
            )
        }
    }
}

data class NoteEvent @JvmOverloads constructor(
    var startStep: Double,
    var lengthSteps: Double,
    var midi: Int,
    var velocity: Float = 0.9f,
    /**
     * For chopped audio: where inside the channel's loaded sample this note
     * starts, in seconds. -1 = play the sample from its start (normal).
     */
    var sampleOffsetSec: Double = -1.0,
    /** Beatbox layer this note came from (0 = not beatbox / always plays). */
    var layerId: Int = 0,
    // ---- Per-block adjustments (this hit only; defaults = channel settings) ----
    /** Pitch offset for this block only, in semitones. */
    var blockPitch: Double = 0.0,
    /** Tone offset for this block only, -1 dark .. +1 bright, added to channel tone. */
    var blockTone: Float = 0f,
    /** Distortion amount for this block only; -1 = use the channel's amount. */
    var blockDistortion: Float = -1f,
    /** Length/gate multiplier for this block only (1 = normal). */
    var blockLength: Double = 1.0,
    /** Pan offset for this block only, added to channel pan. */
    var blockPan: Float = 0f,
    /** Distortion kind for this block only; null = use the channel's kind. */
    var blockDistortionType: DistortionType? = null,
    /**
     * Held Tone / Long Tone (v2.4.4): when set and enabled, this block
     * is one constant sustained tone for its whole length in steps,
     * pitch bending while it holds. Immutable spec — the panel
     * replaces it, so copies share it safely. Null = normal block
     * (every old song loads and sounds exactly as before).
     */
    var heldTone: HeldToneSpec? = null
) {
    fun hasBlockAdjustments(): Boolean =
        blockPitch != 0.0 || blockTone != 0f || blockDistortion >= 0f ||
            blockLength != 1.0 || blockPan != 0f || blockDistortionType != null

    fun clearBlockAdjustments() {
        blockPitch = 0.0; blockTone = 0f; blockDistortion = -1f
        blockLength = 1.0; blockPan = 0f; blockDistortionType = null
    }
}

/** One mouth-beatbox take layered into a pattern. Mute/solo per layer. */
class BeatboxLayer(
    var id: Int,
    var name: String,
    var mute: Boolean = false,
    var solo: Boolean = false
) {
    fun copy(): BeatboxLayer = BeatboxLayer(id, name, mute, solo)
}

class Channel(
    var instrument: InstrumentId,
    val notes: MutableList<NoteEvent> = mutableListOf(),
    var volume: Float = 0.85f,
    var pan: Float = 0f,            // -1 left .. +1 right
    var mute: Boolean = false,
    var solo: Boolean = false,
    var drive: Float = 0.25f,       // 0..1
    var cutoff: Float = 0.75f,      // 0..1
    var delaySend: Float = 0f,      // 0..1
    var reverbSend: Float = 0.12f,  // 0..1
    var chorusSend: Float = 0f,     // 0..1
    /**
     * A sound the user loaded from their own files. When set (and the audio
     * is loaded), notes on this channel play this sample instead of the
     * built-in synthesized instrument. The notes stay fully editable.
     */
    var sampleFileName: String? = null,
    /** Plain name of the loaded sound, shown in the app. */
    var sampleDisplayName: String = "",
    /** The note the sample was recorded at; other notes pitch it up/down. */
    var sampleRootMidi: Int = 60,
    /** User name for this row ("" = just the instrument name). */
    var name: String = "",
    /** Shape Sound settings for this channel. */
    var shape: SoundShape = SoundShape(),
    /** 3-band EQ, -1 cut .. +1 boost (0 = flat). */
    var eqLow: Float = 0f,
    var eqMid: Float = 0f,
    var eqHigh: Float = 0f,
    /** Compressor amount 0..1 (0 = off). */
    var compAmount: Float = 0f,
    /** Mixer bus/group name ("Drums", "Bass", "Music", "Vocals", ""). */
    var bus: String = "",
    /**
     * Exact synth patch for a dedicated synth grid row (Record
     * Keys to Grid, Dec 20 2026), encoded with SynthIO. When set,
     * this row's blocks render through that patch — tweaks and
     * all — in playback, mix export and stems. "" = ordinary row
     * (every old song loads and sounds exactly as before, and
     * saves without this field at all).
     */
    var synthPatchData: String = ""
) {
    fun displayName(): String =
        if (name.isNotBlank()) name else instrument.displayName

    fun copy(): Channel {
        val c = Channel(instrument, mutableListOf(), volume, pan, mute, solo,
            drive, cutoff, delaySend, reverbSend, chorusSend,
            sampleFileName, sampleDisplayName, sampleRootMidi, name, shape.copy(),
            eqLow, eqMid, eqHigh, compAmount, bus, synthPatchData)
        for (n in notes) c.notes.add(n.copy())
        return c
    }

    companion object {
        /** The ten core channels a fresh pattern starts with. */
        fun defaultChannels(): MutableList<Channel> =
            InstrumentId.CORE.map { inst ->
                Channel(inst).apply {
                    when (inst) {
                        InstrumentId.KICK -> { volume = 1.0f; drive = 0.35f; reverbSend = 0f }
                        InstrumentId.SNARE -> { volume = 0.8f; reverbSend = 0.25f }
                        InstrumentId.HAT -> { volume = 0.55f; pan = 0.15f; reverbSend = 0.08f }
                        InstrumentId.CLAP -> { volume = 0.7f; pan = -0.1f; reverbSend = 0.3f }
                        InstrumentId.INDUSTRIAL -> { volume = 0.6f; pan = -0.25f; reverbSend = 0.35f; delaySend = 0.15f }
                        InstrumentId.BASS -> { volume = 0.9f; drive = 0.55f; cutoff = 0.55f; reverbSend = 0f }
                        InstrumentId.LEAD -> { volume = 0.62f; drive = 0.3f; cutoff = 0.8f; delaySend = 0.3f; reverbSend = 0.25f; chorusSend = 0.25f }
                        InstrumentId.PAD -> { volume = 0.55f; cutoff = 0.5f; reverbSend = 0.45f; chorusSend = 0.4f }
                        InstrumentId.PLUCK -> { volume = 0.65f; delaySend = 0.4f; reverbSend = 0.3f; chorusSend = 0.2f }
                        InstrumentId.CHOIR -> { volume = 0.6f; cutoff = 0.65f; reverbSend = 0.55f; chorusSend = 0.35f }
                        else -> { }
                    }
                }
            }.toMutableList()

        /** A fresh channel for any instrument, sensible starting settings. */
        fun defaultFor(inst: InstrumentId): Channel {
            defaultChannels().firstOrNull { it.instrument == inst }?.let { return it }
            return Channel(inst).apply {
                if (inst.category == InstrumentCategory.HELLEKTRO) {
                    // Pre-shaped: THAT sound from the start. All of this is
                    // the row's main sound, fully changeable in Shape Sound.
                    when (inst) {
                        InstrumentId.HK_ROLLING_BASS -> {
                            volume = 0.92f; drive = 0.65f; cutoff = 0.52f
                            shape.distortion = 0.5f
                            shape.distortionType = DistortionType.CRUNCH
                            shape.sidechain = 0.82f; shape.tone = -0.1f
                        }
                        InstrumentId.HK_STOMP_BASS -> {
                            volume = 0.95f; drive = 0.7f; cutoff = 0.45f
                            shape.distortion = 0.62f
                            shape.distortionType = DistortionType.GRIT
                            shape.sidechain = 0.9f; shape.lengthScale = 0.8f
                        }
                        InstrumentId.HK_ACID_BASS -> {
                            volume = 0.88f; drive = 0.55f; cutoff = 0.85f
                            shape.distortion = 0.42f
                            shape.distortionType = DistortionType.GRIT
                            shape.resonance = 0.95f; shape.glide = 0.3f
                            shape.sidechain = 0.75f
                        }
                        InstrumentId.HK_MONSTER_BASS -> {
                            volume = 0.95f; drive = 0.85f; cutoff = 0.42f
                            shape.distortion = 0.85f
                            shape.distortionType = DistortionType.FUZZ
                            shape.pitchSemitones = -12.0; shape.tone = -0.25f
                            shape.sidechain = 0.88f; shape.warmth = 0.4f
                        }
                        InstrumentId.HK_TERROR_BASS -> {
                            volume = 0.92f; drive = 0.8f; cutoff = 0.5f
                            shape.distortion = 0.78f
                            shape.distortionType = DistortionType.HARSH_CLIP
                            shape.sidechain = 0.85f; shape.tone = 0.1f
                        }
                        InstrumentId.HK_SUB_DROP -> {
                            volume = 0.95f; drive = 0.4f; cutoff = 0.35f
                            shape.distortion = 0.3f
                            shape.distortionType = DistortionType.TUBE
                            shape.lengthScale = 2.2f; shape.tone = -0.4f
                            shape.sidechain = 0.5f
                        }
                        InstrumentId.HK_AGGRO_LEAD -> {
                            volume = 0.66f; drive = 0.7f; cutoff = 0.68f
                            delaySend = 0.22f; reverbSend = 0.28f; chorusSend = 0.15f
                            shape.distortion = 0.65f
                            shape.distortionType = DistortionType.CRUNCH
                            shape.detuneWidth = 0.7f
                        }
                        InstrumentId.HK_FUTUREPOP_LEAD -> {
                            volume = 0.64f; drive = 0.35f; cutoff = 0.85f
                            delaySend = 0.35f; reverbSend = 0.35f; chorusSend = 0.35f
                            shape.distortion = 0.28f
                            shape.distortionType = DistortionType.GRIT
                            shape.detuneWidth = 1.6f; shape.tone = 0.2f
                        }
                        InstrumentId.HK_DARK_ARP -> {
                            volume = 0.66f; drive = 0.45f; cutoff = 0.62f
                            delaySend = 0.45f; reverbSend = 0.3f
                            shape.distortion = 0.4f
                            shape.distortionType = DistortionType.GRIT
                            shape.lengthScale = 0.7f; shape.tone = -0.1f
                        }
                        InstrumentId.HK_GATED_SYNTH -> {
                            volume = 0.68f; drive = 0.5f; cutoff = 0.6f
                            reverbSend = 0.2f
                            shape.distortion = 0.45f
                            shape.distortionType = DistortionType.CRUNCH
                            shape.lengthScale = 0.45f; shape.attackScale = 0.5f
                        }
                        InstrumentId.HK_DARK_SUPERSAW -> {
                            volume = 0.6f; drive = 0.45f; cutoff = 0.55f
                            reverbSend = 0.4f; chorusSend = 0.3f
                            shape.distortion = 0.38f
                            shape.distortionType = DistortionType.GRIT
                            shape.detuneWidth = 2.1f; shape.tone = -0.2f
                        }
                        InstrumentId.HK_FM_TERROR -> {
                            volume = 0.68f; drive = 0.6f; cutoff = 0.6f
                            delaySend = 0.25f; reverbSend = 0.3f
                            shape.distortion = 0.55f
                            shape.distortionType = DistortionType.WAVEFOLD
                        }
                        InstrumentId.HK_BITCRUSH_LEAD -> {
                            volume = 0.64f; drive = 0.4f; cutoff = 0.7f
                            delaySend = 0.3f; reverbSend = 0.25f
                            shape.distortion = 0.72f
                            shape.distortionType = DistortionType.BITCRUSH
                        }
                        InstrumentId.HK_RING_CLANG -> {
                            volume = 0.62f; drive = 0.5f; cutoff = 0.75f
                            delaySend = 0.35f; reverbSend = 0.45f
                            shape.distortion = 0.45f
                            shape.distortionType = DistortionType.GRIT
                            shape.tone = 0.25f
                        }
                        InstrumentId.HK_NOISE_STAB -> {
                            volume = 0.7f; drive = 0.65f; cutoff = 0.8f
                            reverbSend = 0.35f
                            shape.distortion = 0.7f
                            shape.distortionType = DistortionType.HARSH_CLIP
                            shape.lengthScale = 0.6f
                        }
                        InstrumentId.HK_DIST_CHOIR -> {
                            volume = 0.6f; drive = 0.55f; cutoff = 0.55f
                            reverbSend = 0.6f; chorusSend = 0.3f
                            shape.distortion = 0.5f
                            shape.distortionType = DistortionType.FUZZ
                            shape.tone = -0.15f; shape.detuneWidth = 1.5f
                        }
                        InstrumentId.HK_HORROR_PAD -> {
                            volume = 0.58f; drive = 0.45f; cutoff = 0.45f
                            reverbSend = 0.6f; chorusSend = 0.35f
                            shape.distortion = 0.42f
                            shape.distortionType = DistortionType.GRIT
                            shape.detuneWidth = 2.4f; shape.tone = -0.3f
                            shape.pitchSemitones = -5.0
                        }
                        InstrumentId.HK_SIREN_SYNTH -> {
                            volume = 0.6f; drive = 0.4f; cutoff = 0.75f
                            delaySend = 0.4f; reverbSend = 0.4f
                            shape.distortion = 0.35f
                            shape.distortionType = DistortionType.GRIT
                            shape.glide = 0.55f
                        }
                        InstrumentId.HK_KICK -> {
                            volume = 1.0f; drive = 0.6f; cutoff = 0.7f; reverbSend = 0.05f
                            shape.distortion = 0.55f
                            shape.distortionType = DistortionType.CRUNCH
                            shape.tone = 0.1f
                        }
                        InstrumentId.HK_SNARE -> {
                            volume = 0.85f; drive = 0.55f; reverbSend = 0.3f
                            shape.distortion = 0.5f
                            shape.distortionType = DistortionType.GRIT
                        }
                        InstrumentId.HK_HAT -> {
                            volume = 0.55f; pan = 0.15f; reverbSend = 0.1f
                            shape.distortion = 0.35f
                            shape.distortionType = DistortionType.BITCRUSH
                            shape.tone = 0.2f
                        }
                        InstrumentId.HK_CLAP -> {
                            volume = 0.72f; pan = -0.1f; reverbSend = 0.35f
                            shape.distortion = 0.45f
                            shape.distortionType = DistortionType.CRUNCH
                        }
                        InstrumentId.HK_METAL_PERC, InstrumentId.HK_CHAIN_HIT,
                        InstrumentId.HK_ANVIL_HIT -> {
                            volume = 0.62f; pan = -0.2f; reverbSend = 0.4f
                            delaySend = 0.2f
                            shape.distortion = 0.5f
                            shape.distortionType = DistortionType.GRIT
                            shape.tone = 0.15f
                        }
                        InstrumentId.HK_TOM -> {
                            volume = 0.85f; drive = 0.5f; reverbSend = 0.3f
                            shape.distortion = 0.45f
                            shape.distortionType = DistortionType.TUBE
                            shape.pitchSemitones = -3.0
                        }
                        InstrumentId.HK_CRASH, InstrumentId.HK_RIDE -> {
                            volume = 0.6f; reverbSend = 0.35f
                            shape.distortion = 0.4f
                            shape.distortionType = DistortionType.GRIT
                            shape.tone = 0.1f
                        }
                        else -> { volume = 0.7f }
                    }
                } else when (inst.category) {
                    InstrumentCategory.DRUMS -> { volume = 0.8f; reverbSend = 0.15f }
                    InstrumentCategory.BASS -> { volume = 0.9f; drive = 0.5f; cutoff = 0.55f; reverbSend = 0f }
                    InstrumentCategory.LEADS -> { volume = 0.62f; delaySend = 0.25f; reverbSend = 0.25f; chorusSend = 0.2f }
                    InstrumentCategory.PADS -> { volume = 0.55f; cutoff = 0.55f; reverbSend = 0.5f; chorusSend = 0.35f }
                    InstrumentCategory.PLUCKS -> { volume = 0.65f; delaySend = 0.35f; reverbSend = 0.3f }
                    InstrumentCategory.GUITAR -> { volume = 0.7f; drive = 0.55f; cutoff = 0.6f; reverbSend = 0.15f }
                    InstrumentCategory.FX -> { volume = 0.7f; reverbSend = 0.4f }
                    InstrumentCategory.KEYS -> { volume = 0.7f; reverbSend = 0.3f; chorusSend = 0.15f }
                    InstrumentCategory.HELLEKTRO -> { volume = 0.7f }
                }
            }
        }
    }
}

class Pattern(
    var name: String = "Pattern 1",
    // New grids are 32 steps (2 bars of 4/4) so vocals and grid
    // music loop evenly; choices are 16 / 32 / 64 (see GridLength).
    // Saved patterns keep their saved length exactly.
    var lengthSteps: Int = GridLength.DEFAULT_STEPS,
    val channels: MutableList<Channel> = Channel.defaultChannels()
) {
    fun channel(instrument: InstrumentId): Channel =
        channels.firstOrNull { it.instrument == instrument }
            ?: channels.getOrElse(instrument.ordinal) { channels.first() }

    /**
     * The row for [instrument], adding a fresh row at the end when this
     * pattern has none yet. No row limit: imports that bring more sounds
     * than the pattern has rows simply grow the grid.
     */
    fun channelOrAdd(instrument: InstrumentId): Channel =
        channels.firstOrNull { it.instrument == instrument }
            ?: Channel.defaultFor(instrument).also { channels.add(it) }

    fun copy(newName: String = name): Pattern {
        val p = Pattern(newName, lengthSteps, mutableListOf())
        for (c in channels) p.channels.add(c.copy())
        return p
    }

    val lengthBars: Int get() =
        maxOf(1L, (lengthSteps.coerceAtLeast(0).toLong() + 15L) / 16L)
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

data class Block(var patternIndex: Int, var startBar: Int)

enum class VocalPreset(val displayName: String) {
    CLASSIC_HELLEKTRO("Classic Hellektro"),
    MODERN_AGGROTECH("Modern Aggrotech"),
    DARK_WHISPER("Dark Whisper"),
    EBM_SHOUT("EBM Shout"),
    GOTH_CATHEDRAL("Goth Cathedral"),
    FUTUREPOP("Futurepop"),
    EMO_CLEAN("Emo Clean"),
    EMO_METAL_SCREAM("Emo-Metal Scream"),
    ROBOT("Robot Voice"),
    CHOIR("Choir"),
    CLEAN("Clean"),
    // Hellektro research presets (generic names only, our own settings).
    HELLEKTRO_SCREAM("Classic Hellektro Scream"),
    AGGROTECH_TERROR("Aggrotech Terror"),
    DARK_ELECTRO_WHISPER("Dark Electro Whisper"),
    INDUSTRIAL_SHOUT("Industrial Shout"),
    CYBER_DEMON("Cyber Demon"),
    TERROR_CLUSTER_WIDE("Terror Cluster Wide"),
    CLUB_STOMP_SHOUT("Club Stomp Shout"),
    PIERCING_HIGH_SCREAM("Piercing High Scream"),
    RAW_EXCESS_SCREAM("Raw Excess Scream"),
    ALIEN_ROBOT("Alien Robot"),
    EBM_COMMAND("EBM Command"),
    GANG_CHANT("Gang Chant"),
    // Mid + high distorted screams (generic names, our own
    // settings, from MID-HIGH-SCREAM-RESEARCH.md): mid = pitch
    // -2..+2 with the classic cluster, high = whole voice pitched
    // UP +4..+9 with a strong cluster and heavy distortion. The
    // pitch lives in the preset params, so the Pitch slider shows
    // it and can move it live.
    MID_RIOT_SCREAM("Mid Riot Scream"),
    MID_CLUSTER_SHOUT("Mid Cluster Shout"),
    FACTORY_MID_GROWL("Factory Mid Growl"),
    HIGH_TERROR_SCREAM("High Terror Scream"),
    HIGH_CLUSTER_BANSHEE("High Cluster Banshee"),
    GLASS_SHRIEK("Glass Shriek"),
    SIREN_RIOT("Siren Riot"),
    // v2.3 voice tools presets (generic names, our settings).
    CATHEDRAL_SCREAM("Cathedral Scream"),
    FACTORY_ROBOT("Factory Robot"),
    TERROR_WHISPER("Terror Whisper"),
    MEGAPHONE_RIOT("Megaphone Riot"),
    GRAVE_CHOIR("Grave Choir"),
    CLUB_TERROR_SHOUT("Club Terror Shout"),
    // v3.22: more high screams, shrieks and growls (generic
    // names, our settings). Pitch/formant live in the params,
    // so the Pitch and Formant sliders show and move them live.
    HARPY_SHRIEK("Harpy Shriek"),
    WITCH_SHRIEK("Witch Shriek"),
    SIREN_SCREAM("Siren Scream"),
    DEMON_GROWL("Demon Growl"),
    GORE_GROWL("Gore Growl"),
    DEATH_GROWL("Death Growl"),
    // v3.22 genre screams (generic genre names, our settings):
    // aggrotech / hellektro / harsh EBM, tweakable and stackable
    // like every preset — Pitch, Formant, distortion kind and
    // every own control move live on the layer.
    AGGROTECH_SCREAM("Aggrotech Scream"),
    AGGROTECH_GROWL("Aggrotech Growl"),
    HELLEKTRO_SHRIEK("Hellektro Shriek"),
    HELLEKTRO_TERROR_SCREAM("Hellektro Terror Scream"),
    HARSH_EBM_SCREAM("Harsh EBM Scream"),
    HARSH_EBM_SHOUT("Harsh EBM Shout"),
    // v3.24 Voice Pitcher: pitch + formant together so a voice
    // can sound more feminine, more masculine, childlike or
    // monstrous, plus full-chain aggrotech / hellektro / harsh
    // variants. Starting points only — every knob moves live.
    VOICE_PITCHER_SOFT_FEMININE("Voice Pitcher — Soft Feminine"),
    VOICE_PITCHER_FEMININE("Voice Pitcher — Feminine"),
    VOICE_PITCHER_MASCULINE("Voice Pitcher — Masculine"),
    VOICE_PITCHER_DEEP_MASCULINE("Voice Pitcher — Deep Masculine"),
    VOICE_PITCHER_CHILDLIKE("Voice Pitcher — Childlike"),
    VOICE_PITCHER_MONSTER("Voice Pitcher — Monster"),
    VOICE_PITCHER_AGGROTECH("Voice Pitcher — Aggrotech"),
    VOICE_PITCHER_HELLEKTRO("Voice Pitcher — Hellektro"),
    VOICE_PITCHER_HARSH("Voice Pitcher — Harsh Industrial")
}

/**
 * One voice-effect layer in a stack (v3.22). Layers run in list
 * order, top first: layer 1 hears the recording, layer 2 hears
 * layer 1, and so on. A preset is just a layer with a name, so
 * any of the 57 presets (or a saved version) can be added on top
 * of another. Bypass skips the layer without removing it.
 */
class VocalEffectLayer @JvmOverloads constructor(
    var name: String,
    @Volatile var preset: VocalPreset,
    @Volatile var params: VocalParams = VocalChain.paramsFor(preset),
    @Volatile var bypass: Boolean = false,
    var id: Long = nextId()
) {
    @JvmOverloads
    fun copy(keepId: Boolean = false): VocalEffectLayer =
        VocalEffectLayer(name, preset, params.copy(), bypass, if (keepId) id else nextId())

    companion object {
        private val counter = java.util.concurrent.atomic.AtomicLong(1)
        @JvmStatic fun nextId(): Long = counter.getAndIncrement()
        @JvmStatic fun fromPreset(preset: VocalPreset): VocalEffectLayer =
            VocalEffectLayer(preset.displayName, preset, VocalChain.paramsFor(preset))
    }
}

class VocalClip @JvmOverloads constructor(
    var fileName: String,
    var startBar: Int,
    // Volatile: the audio thread reads these every block while the UI
    // thread tweaks them live (adjust-while-listening).
    @Volatile var preset: VocalPreset,
    @Volatile var volume: Float = 0.9f,
    /** The user's own macro tweaks for this clip; starts at the preset defaults. */
    @Volatile var params: VocalParams = VocalChain.paramsFor(preset),
    /** Which named vocal track this take belongs to (see VocalTrack). */
    @Volatile var trackId: Int = 1,
    /** Comping: muted takes stay saved but silent. */
    @Volatile var mute: Boolean = false,
    /** Comping: soloed takes are the only ones heard on their track. */
    @Volatile var solo: Boolean = false,
    /**
     * Where this vocal block starts inside its bar, in 16th-note steps
     * (v2.4.2 vocal grid rows). 0 = on the bar, exactly as old songs
     * behaved. Blocks are moved/copied on the grid like music blocks,
     * so a take can start on any step, not only on a bar line.
     */
    @Volatile var startStepOffset: Double = 0.0,
    /**
     * How long the block is on the grid, in steps. 0 = the whole
     * recording (old songs, and takes whose length is not known yet);
     * a positive value cuts the block at that many steps, the way a
     * music block has a length. The recording itself is never cut.
     */
    @Volatile var durationSteps: Double = 0.0,
    /** Trim: play only from trimStartSec to trimEndSec of the recording
     *  (-1 = to the end). Splitting/trimming a block moves these, so
     *  each piece plays its own part of the one original recording. */
    @Volatile var trimStartSec: Double = 0.0,
    @Volatile var trimEndSec: Double = -1.0,
    /** Voice-effect stack for this take (v3.22). Empty = old songs:
     *  the single preset/params above, sounding exactly as before. */
    val effectLayers: MutableList<VocalEffectLayer> = mutableListOf(),
    /** Clip-edit fades (v3.26), in grid steps. 0 = no fade, exactly
     *  as every old song sounded. Overlay/overwrite edges get a
     *  short crossfade so joins do not click; each piece keeps its
     *  own fade and volume. The recording is never changed. */
    @Volatile var fadeInSteps: Double = 0.0,
    @Volatile var fadeOutSteps: Double = 0.0,
    /** This piece has its OWN voice effect (v3.26 "edit a small
     *  part only"): its effectLayers/preset/params sound instead
     *  of the row's, and row edits / Vocal Music Match leave it
     *  alone. False = follow the row, as every old song did. */
    @Volatile var ownEffect: Boolean = false,
    /** Per-piece pan added to the row pan (-1..+1, 0 = row pan). */
    @Volatile var pan: Float = 0f
) {
    /** Absolute start on the song grid, in steps. */
    fun startStep(stepsPerBar: Int): Double =
        startBar.coerceAtLeast(0).toDouble() *
            stepsPerBar.coerceIn(4, 32).toDouble() +
            (if (startStepOffset.isFinite()) startStepOffset else 0.0)
                .coerceIn(0.0, 8192.0)

    /** Absolute end on the song grid, in steps (start + block length;
     *  a whole-recording block counts as one bar until its length is
     *  known, matching how song length always treated it). */
    fun endStep(stepsPerBar: Int): Double =
        startStep(stepsPerBar) +
            if (durationSteps.isFinite() && durationSteps > 0)
                durationSteps.coerceAtMost(8192.0)
            else stepsPerBar.coerceIn(4, 32).toDouble()

    fun copy(): VocalClip {
        val layers = effectLayers.map { it.copy() }.toMutableList()
        val c = VocalClip(
            fileName, startBar, preset, volume, params.copy(), trackId, mute, solo,
            startStepOffset, durationSteps, trimStartSec, trimEndSec, layers,
            fadeInSteps, fadeOutSteps, ownEffect, pan
        )
        if (layers.isNotEmpty()) { c.preset = layers[0].preset; c.params = layers[0].params }
        return c
    }
}

/**
 * One named vocal track layered over the music (v2.2). Own volume,
 * pan, effects (preset + params) and Mute/Solo; takes (VocalClips)
 * belong to a track and layer/comp inside it. Several tracks overlay:
 * harmonies, doubles, ad-libs — each shaped separately, each recorded
 * while the music and the other tracks keep playing.
 */
class VocalTrack @JvmOverloads constructor(
    var id: Int,
    var name: String,
    @Volatile var volume: Float = 0.9f,
    @Volatile var pan: Float = 0f,            // -1 left .. +1 right
    @Volatile var mute: Boolean = false,
    @Volatile var solo: Boolean = false,
    @Volatile var preset: VocalPreset = VocalPreset.CLASSIC_HELLEKTRO,
    @Volatile var params: VocalParams = VocalChain.paramsFor(preset),
    /** Timing nudge for every take on this track, milliseconds.
     *  Positive = later, negative = earlier. 0 = on the bar. */
    @Volatile var offsetMs: Double = 0.0,
    /** Speed as a fraction: 1.0 = 100%, 1.1 = 110% faster.
     *  Pitch is kept (granular stretch); far from 100% can sound grainy. */
    @Volatile var speed: Double = 1.0,
    /** Voice-effect stack for this row (v3.22), in order, top first.
     *  Empty = old songs: the single preset/params above. When the
     *  stack exists, preset/params mirror layer 1 so older versions
     *  and plain descriptions still make sense. */
    val effectLayers: MutableList<VocalEffectLayer> = mutableListOf()
) {
    fun copy(): VocalTrack {
        val layers = effectLayers.map { it.copy() }.toMutableList()
        val t = VocalTrack(
            id, name, volume, pan, mute, solo, preset, params.copy(), offsetMs, speed, layers
        )
        if (layers.isNotEmpty()) { t.preset = layers[0].preset; t.params = layers[0].params }
        return t
    }
}

class VocalParams(
    var cluster: Float = 0.85f,   // pitch-cluster voice level
    var grit: Float = 0.3f,       // parallel saturation
    var metal: Float = 0.15f,     // ring mod + bitcrush
    var space: Float = 0.45f,     // delay + reverb sends
    var monster: Float = 0.25f,   // extra -12 st layer + heavier low cluster
    var words: Float = 0.5f,      // dry/clean blend so the words stay understandable
    // ---- Vocal rack (every knob adjustable; defaults = preset as before) ----
    var pitchShift: Double = 0.0,        // semitones, whole voice
    var formantShift: Double = 0.0,      // semitones-ish formant move
    var toneEq: Float = 0f,              // -1 dark .. +1 bright
    var distortionAmount: Float = 0f,    // extra distortion 0..1
    var distortionType: DistortionType = DistortionType.GRIT,
    var correctionStrength: Float = 0f,  // pitch correction 0..1
    var correctionSpeed: Float = 0.5f,   // 0 natural .. 1 hard robotic
    var correctionKey: Int = 0,          // root pitch class 0=C
    var correctionMinor: Boolean = true,
    var harmonizer: Float = 0f,          // interval copies level
    var flanger: Float = 0f,
    var phaser: Float = 0f,
    var gateAmount: Float = 0f,         // noise gate
    var deEss: Float = 0f,
    var breathReduce: Float = 0f,
    var humRemove: Float = 0f,          // 50/60 Hz notch amount
    var clickReduce: Float = 0f,
    var telephone: Float = 0f,
    var megaphone: Float = 0f,
    var whisperEnhance: Float = 0f,
    var growlEnhance: Float = 0f,
    var reverse: Boolean = false,
    var stutter: Float = 0f,
    var vocoderAmount: Float = 0f,       // true filterbank vocoder mix
    var normalize: Boolean = false,
    // ---- Own live controls (v3.22): each effect its own knob,
    // 1 = exactly as the preset always sounded, 0 = off, up to
    // 2 = double. Space still sets the overall echo+reverb send
    // and Metal the overall ring+crush; these split them apart.
    var chorusAmount: Float = 1f,        // chorus mix multiplier
    var delayAmount: Float = 1f,         // echo/delay send multiplier
    var reverbAmount: Float = 1f,        // reverb send multiplier
    var ringModAmount: Float = 1f,       // ring-mod part of Metal
    var bitcrushAmount: Float = 1f,      // bitcrush part of Metal
    // Pitch correction (generic, v3.22): scale to snap to, and
    // formant keep. Empty scale = follow correctionMinor, exactly
    // as old songs behaved.
    var correctionScale: String = "",
    var formantKeep: Boolean = false,    // keep voice body while pitch moves
    // Voice Pitcher (v3.24), each its own live knob. Defaults
    // leave every older preset/song sounding exactly as before.
    var breathiness: Float = 0f,         // airy breath added, 0..1
    var voicePitcherMix: Float = 1f,     // 1 = all pitched, 0 = original voice
    var screamAmount: Float = 0f,        // driven scream layer, 0..1
    var compressionAmount: Float = 0f    // extra compression, 0..1
) {
    fun copy(): VocalParams = VocalParams(
        cluster, grit, metal, space, monster, words, pitchShift, formantShift,
        toneEq, distortionAmount, distortionType, correctionStrength,
        correctionSpeed, correctionKey, correctionMinor, harmonizer, flanger,
        phaser, gateAmount, deEss, breathReduce, humRemove, clickReduce,
        telephone, megaphone, whisperEnhance, growlEnhance, reverse, stutter,
        vocoderAmount, normalize, chorusAmount, delayAmount, reverbAmount,
        ringModAmount, bitcrushAmount, correctionScale, formantKeep,
        breathiness, voicePitcherMix, screamAmount, compressionAmount
    )

    /** Copy every knob into [dst] (v3.39: no per-block alloc). */
    fun copyInto(dst: VocalParams) {
        dst.cluster=cluster;dst.grit=grit;dst.metal=metal;dst.space=space
        dst.monster=monster;dst.words=words;dst.pitchShift=pitchShift
        dst.formantShift=formantShift;dst.toneEq=toneEq
        dst.distortionAmount=distortionAmount;dst.distortionType=distortionType
        dst.correctionStrength=correctionStrength;dst.correctionSpeed=correctionSpeed
        dst.correctionKey=correctionKey;dst.correctionMinor=correctionMinor
        dst.harmonizer=harmonizer;dst.flanger=flanger;dst.phaser=phaser
        dst.gateAmount=gateAmount;dst.deEss=deEss;dst.breathReduce=breathReduce
        dst.humRemove=humRemove;dst.clickReduce=clickReduce;dst.telephone=telephone
        dst.megaphone=megaphone;dst.whisperEnhance=whisperEnhance
        dst.growlEnhance=growlEnhance;dst.reverse=reverse;dst.stutter=stutter
        dst.vocoderAmount=vocoderAmount;dst.normalize=normalize
        dst.chorusAmount=chorusAmount;dst.delayAmount=delayAmount
        dst.reverbAmount=reverbAmount;dst.ringModAmount=ringModAmount
        dst.bitcrushAmount=bitcrushAmount;dst.correctionScale=correctionScale
        dst.formantKeep=formantKeep;dst.breathiness=breathiness
        dst.voicePitcherMix=voicePitcherMix;dst.screamAmount=screamAmount
        dst.compressionAmount=compressionAmount
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is VocalParams) return false
        return cluster == other.cluster && grit == other.grit && metal == other.metal &&
            space == other.space && monster == other.monster && words == other.words &&
            pitchShift == other.pitchShift && correctionStrength == other.correctionStrength &&
            distortionAmount == other.distortionAmount && reverse == other.reverse
    }

    override fun hashCode(): Int {
        var r = cluster.hashCode()
        r = 31 * r + grit.hashCode()
        r = 31 * r + metal.hashCode()
        r = 31 * r + space.hashCode()
        r = 31 * r + monster.hashCode()
        r = 31 * r + words.hashCode()
        return r
    }
}

/** A vocal preset the user saved themselves: a base chain plus their macro tweaks. */
class UserVocalPreset @JvmOverloads constructor(
    var name: String,
    var basePreset: VocalPreset,
    var params: VocalParams,
    /** Whole stack this saved version carries (v3.22). Empty = a
     *  single-preset version saved by an older build. */
    val effectLayers: MutableList<VocalEffectLayer> = mutableListOf()
) {
    fun copy(): UserVocalPreset {
        val layers = effectLayers.map { it.copy() }.toMutableList()
        val u = UserVocalPreset(name, basePreset, params.copy(), layers)
        if (layers.isNotEmpty()) { u.basePreset = layers[0].preset; u.params = layers[0].params }
        return u
    }
}

/**
 * An audio file the user loaded from somewhere else (their own recording, a
 * loop, a stem from another music maker...) placed on the playlist.
 * The audio itself lives in a WAV file next to the project; this is the
 * editable placement: where it starts, trim, looping, pitch, speed,
 * volume/pan, effect sends, and optionally a vocal preset over it.
 */
class AudioClip @JvmOverloads constructor(
    var fileName: String,
    var displayName: String,
    var startBar: Int = 0,
    /** Extra offset inside the bar, in 16th-note steps (0 = on the bar). */
    var startStepOffset: Double = 0.0,
    /** Trim: play only from trimStartSec to trimEndSec (-1 = to the end). */
    var trimStartSec: Double = 0.0,
    var trimEndSec: Double = -1.0,
    /** How many times the trimmed piece plays (1 = once, 2 = twice...). */
    var loopCount: Int = 1,
    var volume: Float = 0.9f,
    var pan: Float = 0f,
    /** Pitch up/down in semitones, length stays the same (granular shift). */
    var pitchSemitones: Double = 0.0,
    /**
     * Speed: 1 = normal, 2 = twice as fast, 0.5 = half speed.
     * Like tape/vinyl, changing speed changes the pitch too.
     */
    var speed: Double = 1.0,
    /** When true, the clip runs through the vocal preset chain below. */
    var useVocalPreset: Boolean = false,
    var preset: VocalPreset = VocalPreset.CLEAN,
    var params: VocalParams = VocalChain.paramsFor(VocalPreset.CLEAN),
    var delaySend: Float = 0f,
    var reverbSend: Float = 0f,
    var chorusSend: Float = 0f,
    /** Length of the loaded audio in seconds (for display/song length). */
    var durationSec: Double = 0.0,
    var fadeInSec: Double = 0.0,
    var fadeOutSec: Double = 0.0,
    var reversed: Boolean = false,
    /** Time-stretch keeping pitch: 1 = normal, 2 = twice as long. */
    var stretch: Double = 1.0,
    /** Voice-effect stack over this clip (v3.22). Empty = single preset. */
    val effectLayers: MutableList<VocalEffectLayer> = mutableListOf()
) {
    fun copy(): AudioClip {
        val layers = effectLayers.map { it.copy() }.toMutableList()
        val c = AudioClip(
            fileName, displayName, startBar, startStepOffset, trimStartSec, trimEndSec,
            loopCount, volume, pan, pitchSemitones, speed, useVocalPreset, preset,
            params.copy(), delaySend, reverbSend, chorusSend, durationSec,
            fadeInSec, fadeOutSec, reversed, stretch, layers
        )
        if (layers.isNotEmpty()) { c.preset = layers[0].preset; c.params = layers[0].params }
        return c
    }

    /** Seconds one play-through of the trimmed, speed-adjusted piece lasts. */
    fun playLengthSec(): Double {
        fun fin(v: Double, d: Double) = if (v.isFinite()) v else d
        val start = fin(trimStartSec, 0.0).coerceAtLeast(0.0)
        val end = if (fin(trimEndSec, -1.0) > start) fin(trimEndSec, -1.0)
            else fin(durationSec, 0.0)
        val trimmed = maxOf(0.0, end - start).coerceAtMost(86400.0)
        return trimmed / fin(speed, 1.0).coerceIn(0.25, 4.0) *
            fin(stretch, 1.0).coerceIn(0.25, 4.0) * loopCount.coerceIn(1, 64)
    }
}

data class SectionLabel(var bar: Int, var name: String)

data class AutoPoint(var songStep: Double, var value: Float)

/** Finger-drawn automation lane for one channel parameter over the song. */
class AutomationLane(
    var channelIndex: Int,
    /** "volume", "tone", "distortion", "reverb", "delay" */
    var param: String,
    val points: MutableList<AutoPoint> = mutableListOf()
) {
    fun copy(): AutomationLane = AutomationLane(
        channelIndex, param, points.map { it.copy() }.toMutableList()
    )

    /** Value at a song step, linear between points; null if no points. */
    fun valueAt(songStep: Double): Float? {
        if (!songStep.isFinite()) return null
        val usable = points.filter { it.songStep.isFinite() && it.value.isFinite() }
        if (usable.isEmpty()) return null
        val sorted = usable.sortedBy { it.songStep }
        if (songStep <= sorted.first().songStep) return sorted.first().value
        if (songStep >= sorted.last().songStep) return sorted.last().value
        for (i in 0 until sorted.size - 1) {
            val a = sorted[i]; val b = sorted[i + 1]
            if (songStep in a.songStep..b.songStep) {
                val t = if (b.songStep > a.songStep) {
                    (songStep - a.songStep) / (b.songStep - a.songStep)
                } else 0.0
                return (a.value + (b.value - a.value) * t).toFloat()
            }
        }
        return sorted.last().value
    }
}

class Project(
    var name: String = "Untitled",
    var bpm: Double = 140.0,
    val patterns: MutableList<Pattern> = mutableListOf(Pattern()),
    val blocks: MutableList<Block> = mutableListOf(),
    val vocalClips: MutableList<VocalClip> = mutableListOf(),
    var masterVolume: Float = 0.9f,
    val userVocalPresets: MutableList<UserVocalPreset> = mutableListOf(),
    /** Audio files loaded from other places, placed on the playlist. */
    val audioClips: MutableList<AudioClip> = mutableListOf(),
    /** Mouth-beatbox takes layered into patterns (mute/solo per take). */
    val beatboxLayers: MutableList<BeatboxLayer> = mutableListOf(),
    /** "My Sounds": sound presets the user saved, reusable across songs. */
    val userSoundPresets: MutableList<UserSoundPreset> = mutableListOf(),
    /** Global swing 0..0.6 (delays odd 16ths) and humanize 0..1. */
    var swing: Float = 0f,
    var humanize: Float = 0f,
    /** Mastering preset name: Raw Demo / Streaming / Club Loud. */
    var masterPreset: String = "Streaming",
    var exportNormalize: Boolean = true,
    var exportFadeOut: Boolean = false,
    /** Steps per bar: 16 = 4/4, 12 = 3/4, 24 = 6/8. */
    var stepsPerBar: Int = 16,
    val sections: MutableList<SectionLabel> = mutableListOf(),
    val automation: MutableList<AutomationLane> = mutableListOf(),
    /** Vocal latency compensation in milliseconds (calibration). */
    var vocalLatencyMs: Double = 0.0,
    /** Bus/group fader levels by bus name. */
    val busLevels: MutableMap<String, Float> = mutableMapOf(),
    /** Named vocal tracks layered over the music (at least one). */
    val vocalTracks: MutableList<VocalTrack> = mutableListOf(),
    // Music side vs Vocals side, separate Mute/Solo (v2.2). Volatile:
    // the audio thread reads them every block.
    @Volatile var musicMute: Boolean = false,
    @Volatile var musicSolo: Boolean = false,
    @Volatile var vocalMute: Boolean = false,
    @Volatile var vocalSolo: Boolean = false,
    /** Music timing nudge in milliseconds (positive = music later).
     *  Music speed is the tempo (BPM) itself. */
    @Volatile var musicOffsetMs: Double = 0.0,
    /** Synth songs (SynthIO text) saved inside the project (v2.4.0). */
    var synthData: String = "",
    /** User-saved synth sounds (SynthIO text), travel with the project. */
    var synthUserData: String = "",
    // Global send effects (v2.4.3): every knob exposed, defaults
    // are exactly the old fixed values so old songs sound the same.
    @Volatile var delayBeats: Double = 0.75,
    @Volatile var delayFeedback: Float = 0.38f,
    @Volatile var delayLevel: Float = 0.6f,
    @Volatile var reverbRoom: Float = 0.85f,
    @Volatile var reverbDamping: Float = 0.4f,
    @Volatile var reverbLevel: Float = 0.9f,
    @Volatile var chorusRateHz: Double = 0.6,
    @Volatile var chorusDepthMs: Double = 6.0,
    @Volatile var chorusBaseMs: Double = 14.0,
    @Volatile var chorusLevel: Float = 0.55f,
    // Loop Region (v2.4.3): replay only between two grid numbers.
    // 0-based steps, end exclusive; UI shows start+1 .. end.
    // Default off — old songs load exactly as before.
    @Volatile var loopRegionOn: Boolean = false,
    @Volatile var loopStartStep: Int = 0,
    @Volatile var loopEndStep: Int = 16
) {
    fun songLengthBars(): Int {
        // Long maths throughout: a corrupt/huge start bar must cap
        // at 1024, never wrap round to a tiny song (deep 3.28).
        var end = 0L
        for (b in blocks) {
            val bars = if (b.patternIndex in patterns.indices)
                patterns[b.patternIndex].lengthBars else 1
            end = maxOf(end, b.startBar.coerceAtLeast(0).toLong() + bars)
        }
        for (v in vocalClips) {
            // A vocal block counts to where it ends on the grid, so a
            // block placed far along a Full grid lengthens the song
            // (and its export) to fit, exactly like a music block.
            val spb = stepsPerBar.coerceIn(4, 32)
            val endBar = kotlin.math.ceil(v.endStep(spb) / spb)
            val endBarLong = if (endBar.isFinite())
                endBar.coerceIn(0.0, 1e9).toLong() else 1024L
            end = maxOf(end, maxOf(
                v.startBar.coerceAtLeast(0).toLong() + 1L, endBarLong))
        }
        val safeBpm = if (bpm.isFinite()) bpm else 140.0
        val barSec = 4.0 * 60.0 / safeBpm.coerceIn(30.0, 300.0)
        for (clip in audioClips) {
            val clipBars = kotlin.math.ceil(clip.playLengthSec() / barSec)
                .coerceIn(1.0, 1024.0).toLong()
            end = maxOf(end, clip.startBar.coerceIn(0, 1024).toLong() + clipBars)
        }
        // Corrupt-file safety: never report a song so long that
        // export would try to allocate gigabytes (1024 bars is
        // over half an hour even at the slowest tempo).
        return end.coerceIn(0L, 1024L).toInt()
    }
}

/**
 * Adding, duplicating and removing grid rows (channel rows).
 *
 * There is NO limit on how many rows a song can have: add as many as you
 * want. Rows are kept in step across every pattern (the same row number
 * is the same sound in each pattern), and automation lanes follow their
 * row when one is removed. The only floor is one row: a song always
 * keeps at least one.
 */
object Rows {

    fun canRemove(rowCount: Int): Boolean = rowCount > 1

    /**
     * Plain heads-up for very large grids, or null. This only ever warns;
     * it never blocks adding another row.
     */
    fun cpuWarning(rowCount: Int): String? = when {
        rowCount >= 128 ->
            "That is $rowCount rows — a very big grid. It still works, but " +
                "playing and exporting may be slow on weaker computers. " +
                "You can keep adding rows; there is no limit."
        rowCount >= 64 ->
            "That is $rowCount rows — a big grid. Playing and exporting " +
                "may use more computer power. You can keep adding rows; " +
                "there is no limit."
        else -> null
    }

    /** Add a fresh row for [instrument] to every pattern. Returns its row number. */
    fun addRow(project: Project, instrument: InstrumentId): Int {
        val fresh = Channel.defaultFor(instrument)
        for (pattern in project.patterns) pattern.channels.add(fresh.copy())
        return (project.patterns.firstOrNull()?.channels?.size ?: 1) - 1
    }

    /**
     * Duplicate row [rowIndex] (sound, settings and notes) in every
     * pattern, appended at the end. No limit. Returns the new row number,
     * or -1 when there is no such row.
     */
    fun duplicateRow(project: Project, rowIndex: Int): Int {
        val source = project.patterns.firstNotNullOfOrNull {
            it.channels.getOrNull(rowIndex)
        } ?: return -1
        for (pattern in project.patterns) {
            val from = pattern.channels.getOrNull(rowIndex) ?: source
            pattern.channels.add(from.copy())
        }
        return (project.patterns.firstOrNull()?.channels?.size ?: 1) - 1
    }

    /**
     * After rows were appended to [source] (an import or a beatbox take
     * growing that one pattern), pad every other pattern that was the
     * same length with the same sounds (no notes), so row numbers keep
     * meaning the same sound in every pattern.
     */
    fun syncAddedRows(project: Project, source: Pattern, fromIndex: Int) {
        for (i in fromIndex until source.channels.size) {
            for (pattern in project.patterns) {
                if (pattern !== source && pattern.channels.size == i) {
                    val copy = source.channels[i].copy()
                    copy.notes.clear()
                    pattern.channels.add(copy)
                }
            }
        }
    }

    /**
     * Remove row [rowIndex] from every pattern. Automation lanes for the
     * row go with it and lanes below it shift up one, so they keep
     * pointing at their own row. Returns false (changing nothing) when
     * it is the last row or there is no such row.
     */
    fun removeRow(project: Project, rowIndex: Int): Boolean {
        if (rowIndex < 0) return false
        if (project.patterns.any { it.channels.size <= 1 }) return false
        if (project.patterns.none { rowIndex < it.channels.size }) return false
        for (pattern in project.patterns) {
            if (rowIndex < pattern.channels.size) pattern.channels.removeAt(rowIndex)
        }
        project.automation.removeAll { it.channelIndex == rowIndex }
        for (lane in project.automation) {
            if (lane.channelIndex > rowIndex) lane.channelIndex--
        }
        return true
    }
}

// ---------------------------------------------------------------------------
// Built-in editable loops. Every call returns fresh, independent copies so the
// user can edit a loaded loop without touching the library.
// ---------------------------------------------------------------------------

object Loops {

    private class B(val name: String, val len: Int = 16) {
        val p = Pattern(name, len)
        fun n(inst: InstrumentId, step: Double, midi: Int, length: Double = 1.0, vel: Float = 0.9f): B {
            p.channel(inst).notes.add(NoteEvent(step, length, midi, vel)); return this
        }
        /** Notes on each listed step, same pitch. */
        fun steps(inst: InstrumentId, steps: IntArray, midi: Int, length: Double = 1.0, vel: Float = 0.9f): B {
            for (s in steps) n(inst, s.toDouble(), midi, length, vel); return this
        }
        /** One note per step from a pitch list; -1 = rest. */
        fun line(inst: InstrumentId, midis: IntArray, length: Double = 1.0, vel: Float = 0.9f, start: Int = 0): B {
            for (i in midis.indices) if (midis[i] >= 0) n(inst, (start + i).toDouble(), midis[i], length, vel)
            return this
        }
        fun chord(inst: InstrumentId, step: Double, midis: IntArray, length: Double, vel: Float = 0.8f): B {
            for (m in midis) n(inst, step, m, length, vel); return this
        }
        fun build(): Pattern = p
    }

    private val fourFloor = intArrayOf(0, 4, 8, 12)
    private val backBeat = intArrayOf(4, 12)
    private val offBeat = intArrayOf(2, 6, 10, 14)

    fun library(): List<Pattern> = listOf(
        hellektroClub(), ebmStomp(), darkElectro(), futurepop(), gothRock(),
        emoTwinkle(), breakdown(), rollingBassline(), midnightArp(), cathedralPad(),
        industrialPercussion()
    )

    // 140 BPM centre: saturated 4-floor, rolling 16th bass in D minor,
    // tritone-tinged supersaw stabs, pipe hits.
    private fun hellektroClub(): Pattern {
        val b = B("Hellektro Club 140")
        b.steps(InstrumentId.KICK, fourFloor, 36, 1.0, 1.0f)
        b.steps(InstrumentId.CLAP, backBeat, 36, 1.0, 0.85f)
        b.steps(InstrumentId.HAT, offBeat, 42, 1.0, 0.7f)
        b.steps(InstrumentId.HAT, intArrayOf(15), 46, 2.0, 0.5f) // open hat pickup
        // Rolling bass: D D D D ... with octave pops and a tritone jab (Ab).
        b.line(InstrumentId.BASS, intArrayOf(38, 38, 38, 50, 38, 38, 38, 50, 38, 38, 41, 38, 44, 38, 50, 38), 0.9, 0.95f)
        b.n(InstrumentId.LEAD, 0.0, 74, 3.0, 0.8f).n(InstrumentId.LEAD, 6.0, 73, 2.0, 0.75f)
            .n(InstrumentId.LEAD, 8.0, 74, 3.0, 0.8f).n(InstrumentId.LEAD, 14.0, 68, 2.0, 0.8f)
        b.n(InstrumentId.INDUSTRIAL, 7.0, 50, 1.0, 0.6f).n(InstrumentId.INDUSTRIAL, 15.0, 45, 1.0, 0.55f)
        return b.build()
    }

    // Rigid sequenced root/octave bass, dry kick, clap 2&4, metallic perc.
    private fun ebmStomp(): Pattern {
        val b = B("EBM Stomp 124")
        b.steps(InstrumentId.KICK, fourFloor, 36, 1.0, 0.95f)
        b.steps(InstrumentId.SNARE, backBeat, 36, 1.0, 0.8f)
        b.steps(InstrumentId.HAT, intArrayOf(0, 2, 4, 6, 8, 10, 12, 14), 42, 1.0, 0.45f)
        b.line(InstrumentId.BASS, intArrayOf(33, 45, 33, 45, 33, 45, 33, 48, 33, 45, 33, 45, 36, 45, 40, 45), 0.85, 0.95f)
        b.n(InstrumentId.INDUSTRIAL, 3.0, 57, 1.0, 0.45f).n(InstrumentId.INDUSTRIAL, 11.0, 57, 1.0, 0.45f)
        b.chord(InstrumentId.PAD, 0.0, intArrayOf(57, 60, 64), 16.0, 0.5f)
        return b.build()
    }

    // Dry kick, long-reverb snare, minor bass arp, icy pad, pitched choir.
    private fun darkElectro(): Pattern {
        val b = B("Dark Electro 128", 32)
        for (bar in 0..1) {
            val o = bar * 16
            b.steps(InstrumentId.KICK, intArrayOf(o, o + 8, o + 10), 36, 1.0, 0.9f)
            b.steps(InstrumentId.SNARE, intArrayOf(o + 4, o + 12), 36, 1.0, 0.85f)
            b.steps(InstrumentId.HAT, intArrayOf(o + 2, o + 6, o + 14), 42, 1.0, 0.5f)
        }
        b.line(InstrumentId.BASS, intArrayOf(38, -1, 38, 50, -1, 38, -1, 41, 38, -1, 38, 50, -1, 44, 41, -1), 0.9, 0.9f)
        b.line(InstrumentId.BASS, intArrayOf(36, -1, 36, 48, -1, 36, -1, 39, 36, -1, 36, 48, -1, 43, 39, -1), 0.9, 0.9f, start = 16)
        b.chord(InstrumentId.PAD, 0.0, intArrayOf(62, 65, 69), 32.0, 0.55f)
        b.chord(InstrumentId.CHOIR, 16.0, intArrayOf(50, 53, 57), 16.0, 0.55f)
        b.n(InstrumentId.INDUSTRIAL, 15.0, 62, 1.0, 0.5f).n(InstrumentId.INDUSTRIAL, 31.0, 58, 1.0, 0.5f)
        return b.build()
    }

    // Clean kick, rolling bass, i-VI-III-VII pads (Am F C G), supersaw arp.
    private fun futurepop(): Pattern {
        val b = B("Futurepop 132", 64)
        val roots = intArrayOf(33, 29, 36, 31)                 // A F C G (bass)
        val chords = arrayOf(
            intArrayOf(57, 60, 64), intArrayOf(53, 57, 60),
            intArrayOf(60, 64, 67), intArrayOf(55, 59, 62))
        for (bar in 0..3) {
            val o = bar * 16
            b.steps(InstrumentId.KICK, intArrayOf(o, o + 4, o + 8, o + 12), 36, 1.0, 0.9f)
            b.steps(InstrumentId.CLAP, intArrayOf(o + 4, o + 12), 36, 1.0, 0.7f)
            b.steps(InstrumentId.HAT, intArrayOf(o + 2, o + 6, o + 10, o + 14), 42, 1.0, 0.55f)
            for (s in 0..15) b.n(InstrumentId.BASS, (o + s).toDouble(),
                roots[bar] + if (s % 4 == 3) 12 else 0, 0.9, 0.85f)
            b.chord(InstrumentId.PAD, o.toDouble(), chords[bar], 16.0, 0.6f)
            val arp = chords[bar]
            for (s in 0..7) b.n(InstrumentId.LEAD, (o + s * 2).toDouble(),
                arp[s % 3] + 12, 1.8, 0.6f)
        }
        return b.build()
    }

    // Chorused pluck arpeggio over a melodic bass, tribal-ish toms via pipe.
    private fun gothRock(): Pattern {
        val b = B("Goth Rock 110", 32)
        for (bar in 0..1) {
            val o = bar * 16
            b.steps(InstrumentId.KICK, intArrayOf(o, o + 8), 36, 1.0, 0.9f)
            b.steps(InstrumentId.SNARE, intArrayOf(o + 4, o + 12), 36, 1.0, 0.8f)
            b.steps(InstrumentId.HAT, intArrayOf(o, o + 2, o + 4, o + 6, o + 8, o + 10, o + 12, o + 14), 42, 1.0, 0.4f)
        }
        // Em - C arpeggio, twinkly but dark.
        b.line(InstrumentId.PLUCK, intArrayOf(64, 71, 67, 71, 64, 71, 67, 74, 64, 71, 67, 71, 76, 74, 71, 67), 1.5, 0.75f)
        b.line(InstrumentId.PLUCK, intArrayOf(60, 67, 64, 67, 60, 67, 64, 71, 60, 67, 64, 67, 72, 71, 67, 64), 1.5, 0.75f, start = 16)
        b.n(InstrumentId.BASS, 0.0, 40, 7.0, 0.9f).n(InstrumentId.BASS, 8.0, 47, 7.0, 0.85f)
            .n(InstrumentId.BASS, 16.0, 36, 7.0, 0.9f).n(InstrumentId.BASS, 24.0, 43, 7.0, 0.85f)
        b.chord(InstrumentId.PAD, 0.0, intArrayOf(52, 55, 59), 32.0, 0.45f)
        return b.build()
    }

    // Maj7/add9 twinkle arp, quiet/loud feel, dotted-delay pluck.
    private fun emoTwinkle(): Pattern {
        val b = B("Emo Twinkle 120", 32)
        b.steps(InstrumentId.KICK, intArrayOf(0, 8, 16, 24), 36, 1.0, 0.75f)
        b.steps(InstrumentId.SNARE, intArrayOf(4, 12, 20, 28), 36, 1.0, 0.7f)
        b.steps(InstrumentId.HAT, intArrayOf(2, 6, 10, 14, 18, 22, 26, 30), 42, 1.0, 0.4f)
        // Cmaj7 -> Am9 voicings picked one note at a time.
        b.line(InstrumentId.PLUCK, intArrayOf(72, 76, 71, 79, 76, 71, 72, 76, 69, 76, 71, 79, 76, 71, 69, -1), 1.8, 0.8f)
        b.line(InstrumentId.PLUCK, intArrayOf(69, 72, 76, 83, 76, 72, 69, 72, 65, 72, 76, 81, 76, 72, 69, -1), 1.8, 0.8f, start = 16)
        b.n(InstrumentId.BASS, 0.0, 36, 15.0, 0.8f).n(InstrumentId.BASS, 16.0, 33, 15.0, 0.8f)
        b.chord(InstrumentId.PAD, 0.0, intArrayOf(60, 64, 71), 16.0, 0.4f)
        b.chord(InstrumentId.PAD, 16.0, intArrayOf(57, 60, 71), 16.0, 0.4f)
        return b.build()
    }

    // Palm-mute style 3-3-2 chugs, kick locked to chugs, choir stab.
    private fun breakdown(): Pattern {
        val b = B("Breakdown 160")
        val chugs = intArrayOf(0, 1, 2, 4, 5, 6, 8, 9, 11, 12, 13, 14)
        b.steps(InstrumentId.KICK, chugs, 36, 1.0, 1.0f)
        b.steps(InstrumentId.BASS, chugs, 31, 0.8, 1.0f)   // low G chug
        b.steps(InstrumentId.SNARE, intArrayOf(8), 36, 1.0, 0.95f)
        b.n(InstrumentId.BASS, 15.0, 37, 0.8, 0.9f)         // tritone pickup
        b.chord(InstrumentId.CHOIR, 0.0, intArrayOf(55, 58, 62), 4.0, 0.6f)
        b.n(InstrumentId.INDUSTRIAL, 8.0, 43, 1.0, 0.7f)
        b.steps(InstrumentId.HAT, intArrayOf(0, 8), 46, 3.0, 0.6f)
        return b.build()
    }

    private fun rollingBassline(): Pattern {
        val b = B("Rolling Bassline")
        b.line(InstrumentId.BASS, intArrayOf(36, 36, 48, 36, 36, 36, 48, 39, 36, 36, 48, 36, 41, 39, 36, 34), 0.9, 0.95f)
        return b.build()
    }

    private fun midnightArp(): Pattern {
        val b = B("Midnight Arp")
        b.line(InstrumentId.LEAD, intArrayOf(62, 65, 69, 74, 69, 65, 62, 65, 60, 65, 69, 74, 77, 74, 69, 65), 0.9, 0.7f)
        b.line(InstrumentId.PLUCK, intArrayOf(74, -1, -1, 77, -1, -1, 74, -1, -1, 72, -1, -1, 69, -1, -1, -1), 1.5, 0.6f)
        return b.build()
    }

    private fun cathedralPad(): Pattern {
        val b = B("Cathedral Pad", 32)
        b.chord(InstrumentId.PAD, 0.0, intArrayOf(50, 53, 57, 62), 32.0, 0.6f)
        b.chord(InstrumentId.CHOIR, 0.0, intArrayOf(57, 62, 65), 16.0, 0.6f)
        b.chord(InstrumentId.CHOIR, 16.0, intArrayOf(55, 58, 62), 16.0, 0.6f)
        b.n(InstrumentId.BASS, 0.0, 38, 31.0, 0.7f)
        return b.build()
    }

    private fun industrialPercussion(): Pattern {
        val b = B("Industrial Percussion")
        b.steps(InstrumentId.KICK, intArrayOf(0, 8, 11), 36, 1.0, 0.95f)
        b.steps(InstrumentId.INDUSTRIAL, intArrayOf(2, 7, 10, 14), 50, 1.0, 0.7f)
        b.n(InstrumentId.INDUSTRIAL, 5.0, 57, 1.0, 0.55f).n(InstrumentId.INDUSTRIAL, 13.0, 45, 1.0, 0.6f)
        b.steps(InstrumentId.CLAP, intArrayOf(4, 12), 36, 1.0, 0.8f)
        b.steps(InstrumentId.HAT, intArrayOf(0, 3, 6, 8, 11, 14), 42, 1.0, 0.5f)
        return b.build()
    }
}

object DemoProject {
    /** Starter song: 8 bars at 140 BPM built from the loop library. */
    fun create(): Project {
        val lib = Loops.library()
        val hellektro = lib[0].copy("Hellektro Club 140")
        val dark = lib[2].copy("Dark Electro 128")       // 32 steps = 2 bars
        val perc = lib[10].copy("Industrial Percussion")
        val p = Project(
            name = "StaticBlack DAW Demo",
            bpm = 140.0,
            patterns = mutableListOf(hellektro, dark, perc),
            blocks = mutableListOf(
                Block(0, 0), Block(0, 1), Block(0, 2), Block(0, 3), // bars 0-3
                Block(1, 4),                                          // bars 4-5 (2-bar pattern)
                Block(2, 6), Block(0, 7)                              // bars 6-7
            ),
            vocalClips = mutableListOf()
        )
        return p
    }
}
