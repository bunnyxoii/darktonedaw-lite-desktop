package com.bunny.darktonedawlite.engine

/**
 * Project save/load as JSON (hand-written, no dependencies) and 16-bit PCM
 * WAV read/write. Vocal clips are referenced by file name only; the audio
 * files themselves live next to the project.
 */
object ProjectIO {

    // Saving must never write NaN/Infinity into the JSON: that is
    // not valid JSON and the song would not load back (deep 3.28).
    // Finite values keep their exact text, so normal songs save
    // byte-for-byte as before.
    private fun num(v: Double, d: Double = 0.0): String =
        (if (v.isFinite()) v else d).toString()
    private fun num(v: Float, d: Float = 0f): String =
        (if (v.isFinite()) v else d).toString()
    private fun num(v: Int): String = v.toString()

    // Synth text inside the project is re-encoded through the
    // synth reader/writer on save and load, so corrupt numbers
    // (NaN/Infinity from a damaged file) never travel further
    // and a saved song always loads back (deep 3.28). Normal
    // synth text is already in this exact form.
    private fun cleanSynthData(s: String): String =
        if (s.isBlank()) "" else SynthIO.encodeSongs(SynthIO.decodeSongs(s))
    private fun cleanSynthUserData(s: String): String =
        if (s.isBlank()) "" else SynthIO.encodePatches(SynthIO.decodePatches(s))
    private fun cleanSynthPatch(s: String): String =
        if (s.isBlank()) "" else SynthIO.encodePatch(SynthIO.decodePatch(s))

    fun save(project: Project): String {
        // A saved song always carries its named vocal track(s), so
        // save -> load -> save reproduces the identical file.
        TrackMix.ensureTracks(project)
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"format\": \"darktonedaw-project\", \"version\": 3,\n")
        sb.append("  \"name\": ").append(jsonString(project.name)).append(",\n")
        sb.append("  \"bpm\": ").append(num(project.bpm, 140.0)).append(",\n")
        sb.append("  \"masterVolume\": ").append(num(project.masterVolume)).append(",\n")
        sb.append("  \"swing\": ").append(num(project.swing))
            .append(", \"humanize\": ").append(num(project.humanize))
            .append(", \"masterPreset\": ").append(jsonString(project.masterPreset))
            .append(", \"exportNormalize\": ").append(project.exportNormalize)
            .append(", \"exportFadeOut\": ").append(project.exportFadeOut)
            .append(", \"stepsPerBar\": ").append(num(project.stepsPerBar))
            .append(", \"vocalLatencyMs\": ").append(num(project.vocalLatencyMs))
            .append(", \"musicMute\": ").append(project.musicMute)
            .append(", \"musicSolo\": ").append(project.musicSolo)
            .append(", \"vocalMute\": ").append(project.vocalMute)
            .append(", \"vocalSolo\": ").append(project.vocalSolo)
            .append(", \"musicOffsetMs\": ").append(num(project.musicOffsetMs))
            .append(", \"delayBeats\": ").append(num(project.delayBeats))
            .append(", \"delayFeedback\": ").append(num(project.delayFeedback))
            .append(", \"delayLevel\": ").append(num(project.delayLevel))
            .append(", \"reverbRoom\": ").append(num(project.reverbRoom))
            .append(", \"reverbDamping\": ").append(num(project.reverbDamping))
            .append(", \"reverbLevel\": ").append(num(project.reverbLevel))
            .append(", \"chorusRateHz\": ").append(num(project.chorusRateHz))
            .append(", \"chorusDepthMs\": ").append(num(project.chorusDepthMs))
            .append(", \"chorusBaseMs\": ").append(num(project.chorusBaseMs))
            .append(", \"chorusLevel\": ").append(num(project.chorusLevel))
            .append(", \"loopRegionOn\": ").append(project.loopRegionOn)
            .append(", \"loopStartStep\": ").append(num(project.loopStartStep))
            .append(", \"loopEndStep\": ").append(num(project.loopEndStep))
            .append(",\n")
        sb.append("  \"sections\": [")
        for ((si, sec) in project.sections.withIndex()) {
            if (si > 0) sb.append(", ")
            sb.append("{\"bar\": ").append(num(sec.bar))
                .append(", \"name\": ").append(jsonString(sec.name)).append("}")
        }
        sb.append("],\n  \"automation\": [")
        for ((ai, lane) in project.automation.withIndex()) {
            if (ai > 0) sb.append(", ")
            sb.append("{\"channel\": ").append(num(lane.channelIndex))
                .append(", \"param\": ").append(jsonString(lane.param))
                .append(", \"points\": [")
            for ((pi2, pt) in lane.points.withIndex()) {
                if (pi2 > 0) sb.append(", ")
                sb.append("{\"step\": ").append(num(pt.songStep))
                    .append(", \"value\": ").append(num(pt.value)).append("}")
            }
            sb.append("]}")
        }
        sb.append("],\n  \"busLevels\": {")
        for ((bi2, entry) in project.busLevels.entries.withIndex()) {
            if (bi2 > 0) sb.append(", ")
            sb.append(jsonString(entry.key)).append(": ").append(num(entry.value))
        }
        sb.append("},\n")
        sb.append("  \"patterns\": [\n")
        for ((pi, pattern) in project.patterns.withIndex()) {
            sb.append("    {\"name\": ").append(jsonString(pattern.name))
                .append(", \"lengthSteps\": ").append(num(pattern.lengthSteps))
                .append(", \"channels\": [\n")
            for ((ci, ch) in pattern.channels.withIndex()) {
                sb.append("      {\"instrument\": ").append(jsonString(ch.instrument.name))
                    .append(", \"volume\": ").append(num(ch.volume))
                    .append(", \"pan\": ").append(num(ch.pan))
                    .append(", \"mute\": ").append(ch.mute)
                    .append(", \"solo\": ").append(ch.solo)
                    .append(", \"drive\": ").append(num(ch.drive))
                    .append(", \"cutoff\": ").append(num(ch.cutoff))
                    .append(", \"delaySend\": ").append(num(ch.delaySend))
                    .append(", \"reverbSend\": ").append(num(ch.reverbSend))
                    .append(", \"chorusSend\": ").append(num(ch.chorusSend))
                    .append(", \"sampleFile\": ")
                    .append(if (ch.sampleFileName == null) "null" else jsonString(ch.sampleFileName!!))
                    .append(", \"sampleName\": ").append(jsonString(ch.sampleDisplayName))
                    .append(", \"sampleRoot\": ").append(num(ch.sampleRootMidi))
                    .append(", \"name\": ").append(jsonString(ch.name))
                    .append(", \"eqLow\": ").append(num(ch.eqLow))
                    .append(", \"eqMid\": ").append(num(ch.eqMid))
                    .append(", \"eqHigh\": ").append(num(ch.eqHigh))
                    .append(", \"compAmount\": ").append(num(ch.compAmount))
                    .append(", \"bus\": ").append(jsonString(ch.bus))
                // Synth grid row patch: only written when present,
                // so ordinary songs save exactly as before. Cleaned
                // through the synth reader/writer like synthData.
                if (ch.synthPatchData.isNotBlank()) {
                    sb.append(", \"synthPatch\": ")
                        .append(jsonString(cleanSynthPatch(ch.synthPatchData)))
                }
                sb.append(", \"shape\": ").append(shapeJson(ch.shape))
                    .append(", \"notes\": [")
                for ((ni, n) in ch.notes.withIndex()) {
                    if (ni > 0) sb.append(", ")
                    sb.append("{\"start\": ").append(num(n.startStep))
                        .append(", \"length\": ").append(num(n.lengthSteps))
                        .append(", \"midi\": ").append(num(n.midi))
                        .append(", \"velocity\": ").append(num(n.velocity))
                        .append(", \"sampleOffset\": ").append(num(n.sampleOffsetSec))
                        .append(", \"layer\": ").append(num(n.layerId))
                        .append(", \"blockPitch\": ").append(num(n.blockPitch))
                        .append(", \"blockTone\": ").append(num(n.blockTone))
                        .append(", \"blockDistortion\": ").append(num(n.blockDistortion))
                        .append(", \"blockLength\": ").append(num(n.blockLength))
                        .append(", \"blockPan\": ").append(num(n.blockPan))
                        .append(", \"blockDistortionType\": \"")
                        .append(n.blockDistortionType?.name ?: "").append("\"")
                    // Held Tone (v2.4.4): only written when present,
                    // so songs without one save exactly as before.
                    val held = n.heldTone?.clamped()
                    if (held != null) {
                        sb.append(", \"heldTone\": {\"enabled\": ")
                            .append(held.enabled)
                            .append(", \"synthSound\": ")
                            .append(jsonString(held.synthSound))
                            .append(", \"start\": ").append(num(held.startSemitones))
                            .append(", \"end\": ").append(num(held.endSemitones))
                            .append(", \"shape\": ")
                            .append(jsonString(held.shape.name))
                            .append(", \"amount\": ")
                            .append(num(held.amountSemitones))
                            .append(", \"attack\": ").append(num(held.attackSec))
                            .append(", \"release\": ").append(num(held.releaseSec))
                            .append(", \"sustain\": ").append(num(held.sustainLevel))
                            .append(", \"glide\": ").append(num(held.glideSec))
                            .append("}")
                    }
                    sb.append("}")
                }
                sb.append("]}")
                if (ci < pattern.channels.size - 1) sb.append(",")
                sb.append("\n")
            }
            sb.append("    ]}")
            if (pi < project.patterns.size - 1) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ],\n  \"blocks\": [")
        for ((bi, b) in project.blocks.withIndex()) {
            if (bi > 0) sb.append(", ")
            sb.append("{\"pattern\": ").append(num(b.patternIndex))
                .append(", \"bar\": ").append(num(b.startBar)).append("}")
        }
        sb.append("],\n  \"vocalTracks\": [")
        for ((ti, t) in project.vocalTracks.withIndex()) {
            if (ti > 0) sb.append(", ")
            sb.append("{\"id\": ").append(num(t.id))
                .append(", \"name\": ").append(jsonString(t.name))
                .append(", \"volume\": ").append(num(t.volume))
                .append(", \"pan\": ").append(num(t.pan))
                .append(", \"mute\": ").append(t.mute)
                .append(", \"solo\": ").append(t.solo)
                .append(", \"preset\": ").append(jsonString(t.preset.name))
                .append(", \"offsetMs\": ").append(num(t.offsetMs))
                .append(", \"speed\": ").append(num(t.speed))
                .append(", \"params\": ").append(paramsJson(t.params))
            if (t.effectLayers.isNotEmpty()) {
                sb.append(", \"effectLayers\": ").append(layersJson(t.effectLayers))
            }
            sb.append("}")
        }
        sb.append("],\n  \"vocalClips\": [")
        for ((vi, v) in project.vocalClips.withIndex()) {
            if (vi > 0) sb.append(", ")
            sb.append("{\"file\": ").append(jsonString(v.fileName))
                .append(", \"bar\": ").append(num(v.startBar))
                .append(", \"preset\": ").append(jsonString(v.preset.name))
                .append(", \"volume\": ").append(num(v.volume))
                .append(", \"track\": ").append(num(v.trackId))
                .append(", \"mute\": ").append(v.mute)
                .append(", \"solo\": ").append(v.solo)
                // Vocal grid block placement (v2.4.2): step inside the
                // bar, block length in steps, trim into the recording.
                .append(", \"stepOffset\": ").append(num(v.startStepOffset))
                .append(", \"durationSteps\": ").append(num(v.durationSteps))
                .append(", \"trimStart\": ").append(num(v.trimStartSec))
                .append(", \"trimEnd\": ").append(num(v.trimEndSec))
                .append(", \"params\": ").append(paramsJson(v.params))
            // Clip-edit fields (v3.26) only when used, so a song
            // with no clip edits saves exactly as it always did.
            if (v.fadeInSteps > 0) sb.append(", \"fadeInSteps\": ").append(num(v.fadeInSteps))
            if (v.fadeOutSteps > 0) sb.append(", \"fadeOutSteps\": ").append(num(v.fadeOutSteps))
            if (v.ownEffect) sb.append(", \"ownEffect\": true")
            if (v.pan != 0f) sb.append(", \"pan\": ").append(num(v.pan))
            if (v.effectLayers.isNotEmpty()) {
                sb.append(", \"effectLayers\": ").append(layersJson(v.effectLayers))
            }
            sb.append("}")
        }
        sb.append("],\n  \"userVocalPresets\": [")
        for ((ui, u) in project.userVocalPresets.withIndex()) {
            if (ui > 0) sb.append(", ")
            sb.append("{\"name\": ").append(jsonString(u.name))
                .append(", \"basePreset\": ").append(jsonString(u.basePreset.name))
                .append(", \"params\": ").append(paramsJson(u.params))
            if (u.effectLayers.isNotEmpty()) {
                sb.append(", \"effectLayers\": ").append(layersJson(u.effectLayers))
            }
            sb.append("}")
        }
        sb.append("],\n  \"audioClips\": [")
        for ((ai, a) in project.audioClips.withIndex()) {
            if (ai > 0) sb.append(", ")
            sb.append("{\"file\": ").append(jsonString(a.fileName))
                .append(", \"name\": ").append(jsonString(a.displayName))
                .append(", \"bar\": ").append(num(a.startBar))
                .append(", \"stepOffset\": ").append(num(a.startStepOffset))
                .append(", \"trimStart\": ").append(num(a.trimStartSec))
                .append(", \"trimEnd\": ").append(num(a.trimEndSec))
                .append(", \"loops\": ").append(num(a.loopCount))
                .append(", \"volume\": ").append(num(a.volume))
                .append(", \"pan\": ").append(num(a.pan))
                .append(", \"pitch\": ").append(num(a.pitchSemitones))
                .append(", \"speed\": ").append(num(a.speed))
                .append(", \"useVocalPreset\": ").append(a.useVocalPreset)
                .append(", \"preset\": ").append(jsonString(a.preset.name))
                .append(", \"params\": ").append(paramsJson(a.params))
                .append(", \"delaySend\": ").append(num(a.delaySend))
                .append(", \"reverbSend\": ").append(num(a.reverbSend))
                .append(", \"chorusSend\": ").append(num(a.chorusSend))
                .append(", \"duration\": ").append(num(a.durationSec))
                .append(", \"fadeIn\": ").append(num(a.fadeInSec))
                .append(", \"fadeOut\": ").append(num(a.fadeOutSec))
                .append(", \"reversed\": ").append(a.reversed)
                .append(", \"stretch\": ").append(num(a.stretch))
            if (a.effectLayers.isNotEmpty()) {
                sb.append(", \"effectLayers\": ").append(layersJson(a.effectLayers))
            }
            sb.append("}")
        }
        sb.append("],\n  \"beatboxLayers\": [")
        for ((li, layer) in project.beatboxLayers.withIndex()) {
            if (li > 0) sb.append(", ")
            sb.append("{\"id\": ").append(num(layer.id))
                .append(", \"name\": ").append(jsonString(layer.name))
                .append(", \"mute\": ").append(layer.mute)
                .append(", \"solo\": ").append(layer.solo).append("}")
        }
        sb.append("],\n  \"userSoundPresets\": [")
        for ((ui, u) in project.userSoundPresets.withIndex()) {
            if (ui > 0) sb.append(", ")
            sb.append("{\"name\": ").append(jsonString(u.name))
                .append(", \"instrument\": ").append(jsonString(u.instrument.name))
                .append(", \"shape\": ").append(shapeJson(u.shape))
                .append(", \"drive\": ").append(num(u.drive))
                .append(", \"cutoff\": ").append(num(u.cutoff))
                .append(", \"delaySend\": ").append(num(u.delaySend))
                .append(", \"reverbSend\": ").append(num(u.reverbSend))
                .append(", \"chorusSend\": ").append(num(u.chorusSend)).append("}")
        }
        sb.append("],\n  \"synthData\": ")
            .append(jsonString(cleanSynthData(project.synthData)))
        sb.append(",\n  \"synthUserData\": ")
            .append(jsonString(cleanSynthUserData(project.synthUserData)))
        sb.append("\n}\n")
        return sb.toString()
    }

    private fun paramsJson(p: VocalParams): String =
        "{\"cluster\": ${num(p.cluster)}, \"grit\": ${num(p.grit)}, \"metal\": ${num(p.metal)}, " +
            "\"space\": ${num(p.space)}, \"monster\": ${num(p.monster)}, \"words\": ${num(p.words)}, " +
            "\"pitchShift\": ${num(p.pitchShift)}, \"formantShift\": ${num(p.formantShift)}, " +
            "\"toneEq\": ${num(p.toneEq)}, \"distortionAmount\": ${num(p.distortionAmount)}, " +
            "\"distortionType\": " + jsonString(p.distortionType.name) + ", " +
            "\"correctionStrength\": ${num(p.correctionStrength)}, " +
            "\"correctionSpeed\": ${num(p.correctionSpeed)}, " +
            "\"correctionKey\": ${num(p.correctionKey)}, " +
            "\"correctionMinor\": ${p.correctionMinor}, " +
            "\"harmonizer\": ${num(p.harmonizer)}, \"flanger\": ${num(p.flanger)}, " +
            "\"phaser\": ${num(p.phaser)}, \"gateAmount\": ${num(p.gateAmount)}, " +
            "\"deEss\": ${num(p.deEss)}, \"breathReduce\": ${num(p.breathReduce)}, " +
            "\"humRemove\": ${num(p.humRemove)}, \"clickReduce\": ${num(p.clickReduce)}, " +
            "\"telephone\": ${num(p.telephone)}, \"megaphone\": ${num(p.megaphone)}, " +
            "\"whisperEnhance\": ${num(p.whisperEnhance)}, " +
            "\"growlEnhance\": ${num(p.growlEnhance)}, \"reverse\": ${p.reverse}, " +
            "\"stutter\": ${num(p.stutter)}, \"vocoderAmount\": ${num(p.vocoderAmount)}, " +
            "\"normalize\": ${p.normalize}, \"chorusAmount\": ${num(p.chorusAmount)}, " +
            "\"delayAmount\": ${num(p.delayAmount)}, \"reverbAmount\": ${num(p.reverbAmount)}, " +
            "\"ringModAmount\": ${num(p.ringModAmount)}, " +
            "\"bitcrushAmount\": ${num(p.bitcrushAmount)}, " +
            "\"correctionScale\": " + jsonString(p.correctionScale) + ", " +
            "\"formantKeep\": ${p.formantKeep}, " +
            "\"breathiness\": ${num(p.breathiness)}, " +
            "\"voicePitcherMix\": ${num(p.voicePitcherMix)}, " +
            "\"screamAmount\": ${num(p.screamAmount)}, " +
            "\"compressionAmount\": ${num(p.compressionAmount)}}"

    /** Voice-effect stack (v3.22), in order, top first. Only
     *  written when a stack exists, so old songs save unchanged
     *  and older versions ignore the extra field. */
    private fun layersJson(layers: List<VocalEffectLayer>): String {
        val sb = StringBuilder("[")
        for ((i, l) in layers.withIndex()) {
            if (i > 0) sb.append(", ")
            sb.append("{\"name\": ").append(jsonString(l.name))
                .append(", \"preset\": ").append(jsonString(l.preset.name))
                .append(", \"bypass\": ").append(l.bypass)
                .append(", \"params\": ").append(paramsJson(l.params)).append("}")
        }
        return sb.append("]").toString()
    }

    private fun shapeJson(sh: SoundShape): String =
        "{\"distortion\": ${num(sh.distortion)}, \"distortionType\": " +
            jsonString(sh.distortionType.name) +
            ", \"pitchSemitones\": ${num(sh.pitchSemitones)}, \"fineCents\": ${num(sh.fineCents)}" +
            ", \"octave\": ${num(sh.octave)}, \"tone\": ${num(sh.tone)}" +
            ", \"resonance\": ${num(sh.resonance)}, \"attackScale\": ${num(sh.attackScale)}" +
            ", \"lengthScale\": ${num(sh.lengthScale)}, \"warmth\": ${num(sh.warmth)}" +
            ", \"glide\": ${num(sh.glide)}, \"detuneWidth\": ${num(sh.detuneWidth)}" +
            ", \"sidechain\": ${num(sh.sidechain)}, \"sustain\": ${num(sh.sustain)}" +
            ", \"lfoAmount\": ${num(sh.lfoAmount)}, \"lfoRate\": ${num(sh.lfoRate)}" +
            ", \"gateAmount\": ${num(sh.gateAmount)}, \"stutterAmount\": ${num(sh.stutterAmount)}}"

    private fun shapeFrom(map: Map<*, *>?): SoundShape {
        if (map == null) return SoundShape()
        val type = try {
            DistortionType.valueOf(map.str("distortionType", "GRIT"))
        } catch (e: IllegalArgumentException) {
            DistortionType.GRIT
        }
        return SoundShape(
            distortion = map.dbl("distortion", 0.0).toFloat().coerceIn(0f, 1f),
            distortionType = type,
            pitchSemitones = map.dbl("pitchSemitones", 0.0).coerceIn(-24.0, 24.0),
            fineCents = map.dbl("fineCents", 0.0).coerceIn(-100.0, 100.0),
            octave = map.dbl("octave", 0.0).toInt().coerceIn(-2, 2),
            tone = map.dbl("tone", 0.0).toFloat().coerceIn(-1f, 1f),
            resonance = map.dbl("resonance", 0.25).toFloat().coerceIn(0f, 1f),
            attackScale = map.dbl("attackScale", 1.0).toFloat().coerceIn(0.05f, 8f),
            lengthScale = map.dbl("lengthScale", 1.0).toFloat().coerceIn(0.05f, 6f),
            warmth = map.dbl("warmth", 0.0).toFloat().coerceIn(0f, 1f),
            glide = map.dbl("glide", 0.0).toFloat().coerceIn(0f, 1f),
            detuneWidth = map.dbl("detuneWidth", 1.0).toFloat().coerceIn(0f, 2.5f),
            sidechain = map.dbl("sidechain", 0.68).toFloat().coerceIn(0f, 1f),
            sustain = map.dbl("sustain", -1.0).toFloat().coerceIn(-1f, 1f),
            lfoAmount = map.dbl("lfoAmount", 0.0).toFloat().coerceIn(0f, 1f),
            lfoRate = map.dbl("lfoRate", 0.35).toFloat().coerceIn(0f, 1f),
            gateAmount = map.dbl("gateAmount", 0.0).toFloat().coerceIn(0f, 1f),
            stutterAmount = map.dbl("stutterAmount", 0.0).toFloat().coerceIn(0f, 1f)
        )
    }

    /** "My Sounds" as standalone JSON, so they can live outside one song. */
    fun saveUserSoundPresets(presets: List<UserSoundPreset>): String {
        val holder = Project(userSoundPresets = presets.map { it.copy() }.toMutableList())
        return save(holder)
    }

    fun loadUserSoundPresets(json: String): List<UserSoundPreset> =
        load(json).userSoundPresets

    private fun paramsFrom(map: Map<*, *>?, fallback: VocalParams): VocalParams {
        if (map == null) return fallback
        val p = fallback.copy()
        // Every knob clamped to its slider range on load: a
        // corrupt 1e9 pitchShift used to crash the pitch shifter
        // during export (deep 3.28).
        p.cluster = map.dbl("cluster", p.cluster.toDouble()).toFloat().coerceIn(0f, 1f)
        p.grit = map.dbl("grit", p.grit.toDouble()).toFloat().coerceIn(0f, 1f)
        p.metal = map.dbl("metal", p.metal.toDouble()).toFloat().coerceIn(0f, 1f)
        p.space = map.dbl("space", p.space.toDouble()).toFloat().coerceIn(0f, 1f)
        p.monster = map.dbl("monster", p.monster.toDouble()).toFloat().coerceIn(0f, 1f)
        p.words = map.dbl("words", p.words.toDouble()).toFloat().coerceIn(0f, 1f)
        p.pitchShift = map.dbl("pitchShift", p.pitchShift).coerceIn(-24.0, 24.0)
        p.formantShift = map.dbl("formantShift", p.formantShift).coerceIn(-24.0, 24.0)
        p.toneEq = map.dbl("toneEq", p.toneEq.toDouble()).toFloat().coerceIn(-1f, 1f)
        p.distortionAmount = map.dbl("distortionAmount", p.distortionAmount.toDouble()).toFloat().coerceIn(0f, 1f)
        p.distortionType = try {
            DistortionType.valueOf(map.str("distortionType", p.distortionType.name))
        } catch (e: Exception) { p.distortionType }
        p.correctionStrength = map.dbl("correctionStrength", p.correctionStrength.toDouble()).toFloat().coerceIn(0f, 1f)
        p.correctionSpeed = map.dbl("correctionSpeed", p.correctionSpeed.toDouble()).toFloat().coerceIn(0f, 1f)
        p.correctionKey = map.dbl("correctionKey", p.correctionKey.toDouble()).toInt().coerceIn(0, 11)
        p.correctionMinor = map.bool("correctionMinor", p.correctionMinor)
        p.harmonizer = map.dbl("harmonizer", p.harmonizer.toDouble()).toFloat().coerceIn(0f, 1f)
        p.flanger = map.dbl("flanger", p.flanger.toDouble()).toFloat().coerceIn(0f, 1f)
        p.phaser = map.dbl("phaser", p.phaser.toDouble()).toFloat().coerceIn(0f, 1f)
        p.gateAmount = map.dbl("gateAmount", p.gateAmount.toDouble()).toFloat().coerceIn(0f, 1f)
        p.deEss = map.dbl("deEss", p.deEss.toDouble()).toFloat().coerceIn(0f, 1f)
        p.breathReduce = map.dbl("breathReduce", p.breathReduce.toDouble()).toFloat().coerceIn(0f, 1f)
        p.humRemove = map.dbl("humRemove", p.humRemove.toDouble()).toFloat().coerceIn(0f, 1f)
        p.clickReduce = map.dbl("clickReduce", p.clickReduce.toDouble()).toFloat().coerceIn(0f, 1f)
        p.telephone = map.dbl("telephone", p.telephone.toDouble()).toFloat().coerceIn(0f, 1f)
        p.megaphone = map.dbl("megaphone", p.megaphone.toDouble()).toFloat().coerceIn(0f, 1f)
        p.whisperEnhance = map.dbl("whisperEnhance", p.whisperEnhance.toDouble()).toFloat().coerceIn(0f, 1f)
        p.growlEnhance = map.dbl("growlEnhance", p.growlEnhance.toDouble()).toFloat().coerceIn(0f, 1f)
        p.reverse = map.bool("reverse", p.reverse)
        p.stutter = map.dbl("stutter", p.stutter.toDouble()).toFloat().coerceIn(0f, 1f)
        p.vocoderAmount = map.dbl("vocoderAmount", p.vocoderAmount.toDouble()).toFloat().coerceIn(0f, 1f)
        p.normalize = map.bool("normalize", p.normalize)
        p.chorusAmount = map.dbl("chorusAmount", p.chorusAmount.toDouble())
            .toFloat().coerceIn(0f, 2f)
        p.delayAmount = map.dbl("delayAmount", p.delayAmount.toDouble())
            .toFloat().coerceIn(0f, 2f)
        p.reverbAmount = map.dbl("reverbAmount", p.reverbAmount.toDouble())
            .toFloat().coerceIn(0f, 2f)
        p.ringModAmount = map.dbl("ringModAmount", p.ringModAmount.toDouble())
            .toFloat().coerceIn(0f, 2f)
        p.bitcrushAmount = map.dbl("bitcrushAmount", p.bitcrushAmount.toDouble())
            .toFloat().coerceIn(0f, 2f)
        p.correctionScale = map.str("correctionScale", p.correctionScale)
            .takeIf { it in StudioTools.CORRECTION_SCALES } ?: ""
        p.formantKeep = map.bool("formantKeep", p.formantKeep)
        // Voice Pitcher (v3.24); absent in old songs = defaults,
        // so they load and sound exactly as before.
        p.breathiness = map.dbl("breathiness", p.breathiness.toDouble())
            .toFloat().coerceIn(0f, 1f)
        p.voicePitcherMix = map.dbl("voicePitcherMix", p.voicePitcherMix.toDouble())
            .toFloat().coerceIn(0f, 1f)
        p.screamAmount = map.dbl("screamAmount", p.screamAmount.toDouble())
            .toFloat().coerceIn(0f, 1f)
        p.compressionAmount = map.dbl("compressionAmount", p.compressionAmount.toDouble())
            .toFloat().coerceIn(0f, 1f)
        return p
    }

    /** Read a saved stack. Absent in old songs: empty list, and
     *  the single preset/params sound exactly as they always did.
     *  A damaged layer is skipped, never fatal. */
    private fun layersFrom(owner: Map<*, *>): MutableList<VocalEffectLayer> {
        val out = mutableListOf<VocalEffectLayer>()
        for (lAny in owner.list("effectLayers")) {
            val l = lAny as? Map<*, *> ?: continue
            if (out.size >= VocalStack.MAX_LAYERS) break
            val preset = try {
                VocalPreset.valueOf(l.str("preset", "CLEAN"))
            } catch (e: IllegalArgumentException) {
                VocalPreset.CLEAN
            }
            out.add(
                VocalEffectLayer(
                    name = l.str("name", preset.displayName),
                    preset = preset,
                    params = paramsFrom(l["params"] as? Map<*, *>, VocalChain.paramsFor(preset)),
                    bypass = l.bool("bypass", false)
                )
            )
        }
        return out
    }

    fun toJson(project: Project): String = save(project)
    fun fromJson(json: String): Project = load(json)

    fun load(json: String): Project {
        val root = JsonParser(json).parse() as? Map<*, *>
            ?: throw IllegalArgumentException("Project file is not a JSON object")
        val project = Project(
            name = root.str("name", "Untitled"),
            bpm = root.dbl("bpm", 140.0).coerceIn(30.0, 300.0),
            patterns = mutableListOf(),
            blocks = mutableListOf(),
            vocalClips = mutableListOf(),
            masterVolume = root.dbl("masterVolume", 0.9).toFloat().coerceIn(0f, 1.5f),
            swing = root.dbl("swing", 0.0).toFloat().coerceIn(0f, 0.6f),
            humanize = root.dbl("humanize", 0.0).toFloat().coerceIn(0f, 1f),
            masterPreset = root.str("masterPreset", "Streaming"),
            exportNormalize = root.bool("exportNormalize", true),
            exportFadeOut = root.bool("exportFadeOut", false),
            stepsPerBar = root.dbl("stepsPerBar", 16.0).toInt().coerceIn(4, 32),
            vocalLatencyMs = root.dbl("vocalLatencyMs", 0.0).coerceIn(-4000.0, 4000.0),
            musicMute = root.bool("musicMute", false),
            musicSolo = root.bool("musicSolo", false),
            vocalMute = root.bool("vocalMute", false),
            vocalSolo = root.bool("vocalSolo", false),
            musicOffsetMs = root.dbl("musicOffsetMs", 0.0).coerceIn(-4000.0, 4000.0),
            synthData = cleanSynthData(root.str("synthData", "")),
            synthUserData = cleanSynthUserData(root.str("synthUserData", "")),
            delayBeats = root.dbl("delayBeats", 0.75).coerceIn(0.05, 2.0),
            delayFeedback = root.dbl("delayFeedback", 0.38).toFloat().coerceIn(0f, 0.95f),
            delayLevel = root.dbl("delayLevel", 0.6).toFloat().coerceIn(0f, 1.5f),
            reverbRoom = root.dbl("reverbRoom", 0.85).toFloat().coerceIn(0f, 1f),
            reverbDamping = root.dbl("reverbDamping", 0.4).toFloat().coerceIn(0f, 1f),
            reverbLevel = root.dbl("reverbLevel", 0.9).toFloat().coerceIn(0f, 1.5f),
            chorusRateHz = root.dbl("chorusRateHz", 0.6).coerceIn(0.01, 8.0),
            chorusDepthMs = root.dbl("chorusDepthMs", 6.0).coerceIn(0.0, 25.0),
            chorusBaseMs = root.dbl("chorusBaseMs", 14.0).coerceIn(1.0, 40.0),
            chorusLevel = root.dbl("chorusLevel", 0.55).toFloat().coerceIn(0f, 1.5f),
            loopRegionOn = root.bool("loopRegionOn", false),
            loopStartStep = root.dbl("loopStartStep", 0.0).toInt().coerceIn(0, GridLength.MAX_STEPS),
            loopEndStep = root.dbl("loopEndStep", 16.0).toInt().coerceIn(1, GridLength.MAX_STEPS)
        )
        // Corrupt-file list caps (deep 3.28): a real song is nowhere
        // near these; a hostile file cannot OOM the load.
        for (sAny in root.list("sections").take(1024)) {
            val sec = sAny as? Map<*, *> ?: continue
            project.sections.add(
                SectionLabel(sec.dbl("bar", 0.0).toInt().coerceIn(0, 1024), sec.str("name", "Section"))
            )
        }
        for (aAny in root.list("automation").take(512)) {
            val laneMap = aAny as? Map<*, *> ?: continue
            val lane = AutomationLane(
                laneMap.dbl("channel", 0.0).toInt(), laneMap.str("param", "volume")
            )
            for (pAny in laneMap.list("points").take(8192)) {
                val pt = pAny as? Map<*, *> ?: continue
                lane.points.add(
                    AutoPoint(pt.dbl("step", 0.0).coerceIn(0.0, GridLength.MAX_STEPS.toDouble()),
                        pt.dbl("value", 0.0).toFloat().coerceIn(0f, 2f))
                )
            }
            project.automation.add(lane)
        }
        (root["busLevels"] as? Map<*, *>)?.forEach { (k, v) ->
            if (k is String && v is Number && v.toDouble().isFinite())
                project.busLevels[k] = v.toFloat().coerceIn(0f, 1.5f)
        }
        for (pAny in root.list("patterns").take(1024)) {
            val p = pAny as? Map<*, *> ?: continue
            val pattern = Pattern(
                name = p.str("name", "Pattern"),
                // A saved length is preserved exactly (old 16-step
                // songs stay 16); a missing one is an old file, so
                // it means the old 16-step grid, not the new default.
                lengthSteps = p.dbl("lengthSteps", 16.0).toInt().coerceIn(1, GridLength.MAX_STEPS),
                channels = mutableListOf()
            )
            for (cAny in p.list("channels").take(MAX_CHANNELS_ON_LOAD)) {
                val c = cAny as? Map<*, *> ?: continue
                val instrument = try {
                    InstrumentId.valueOf(c.str("instrument", "KICK"))
                } catch (e: IllegalArgumentException) {
                    InstrumentId.KICK
                }
                val channel = Channel(
                    instrument = instrument,
                    notes = mutableListOf(),
                    volume = c.dbl("volume", 0.85).toFloat().coerceIn(0f, 1.5f),
                    pan = c.dbl("pan", 0.0).toFloat().coerceIn(-1f, 1f),
                    mute = c.bool("mute", false),
                    solo = c.bool("solo", false),
                    drive = c.dbl("drive", 0.25).toFloat().coerceIn(0f, 1f),
                    cutoff = c.dbl("cutoff", 0.75).toFloat().coerceIn(0f, 1f),
                    delaySend = c.dbl("delaySend", 0.0).toFloat().coerceIn(0f, 2f),
                    reverbSend = c.dbl("reverbSend", 0.12).toFloat().coerceIn(0f, 2f),
                    chorusSend = c.dbl("chorusSend", 0.0).toFloat().coerceIn(0f, 2f),
                    sampleFileName = (c["sampleFile"] as? String)?.takeIf { it.isNotBlank() },
                    sampleDisplayName = c.str("sampleName", ""),
                    sampleRootMidi = c.dbl("sampleRoot", 60.0).toInt().coerceIn(0, 127),
                    name = c.str("name", ""),
                    shape = shapeFrom(c["shape"] as? Map<*, *>),
                    eqLow = c.dbl("eqLow", 0.0).toFloat().coerceIn(-1f, 1f),
                    eqMid = c.dbl("eqMid", 0.0).toFloat().coerceIn(-1f, 1f),
                    eqHigh = c.dbl("eqHigh", 0.0).toFloat().coerceIn(-1f, 1f),
                    compAmount = c.dbl("compAmount", 0.0).toFloat().coerceIn(0f, 1f),
                    bus = c.str("bus", ""),
                    // Absent in old songs: ordinary row, unchanged.
                    synthPatchData = cleanSynthPatch(c.str("synthPatch", ""))
                )
                for (nAny in c.list("notes").take(100000)) {
                    val n = nAny as? Map<*, *> ?: continue
                    channel.notes.add(
                        NoteEvent(
                            startStep = n.dbl("start", 0.0).coerceIn(0.0, GridLength.MAX_STEPS.toDouble()),
                            lengthSteps = n.dbl("length", 1.0).coerceIn(0.0, GridLength.MAX_STEPS.toDouble()),
                            midi = n.dbl("midi", 36.0).toInt().coerceIn(0, 127),
                            velocity = n.dbl("velocity", 0.9).toFloat().coerceIn(0f, 1.5f),
                            sampleOffsetSec = n.dbl("sampleOffset", -1.0).coerceIn(-1.0, 86400.0),
                            layerId = n.dbl("layer", 0.0).toInt(),
                            blockPitch = n.dbl("blockPitch", 0.0).coerceIn(-24.0, 24.0),
                            blockTone = n.dbl("blockTone", 0.0).toFloat().coerceIn(-1f, 1f),
                            blockDistortion = n.dbl("blockDistortion", -1.0).toFloat()
                                .coerceIn(-1f, 1f),
                            blockLength = n.dbl("blockLength", 1.0).coerceIn(0.05, 8.0),
                            blockPan = n.dbl("blockPan", 0.0).toFloat().coerceIn(-1f, 1f),
                            blockDistortionType = try {
                                val t = n["blockDistortionType"] as? String
                                if (t.isNullOrEmpty()) null else DistortionType.valueOf(t)
                            } catch (e: Exception) { null },
                            // Held Tone (v2.4.4); absent in old songs.
                            heldTone = (n["heldTone"] as? Map<*, *>)?.let { h ->
                                HeldToneSpec(
                                    enabled = h.bool("enabled", true),
                                    synthSound = h.str("synthSound", ""),
                                    startSemitones = h.dbl("start", 0.0),
                                    endSemitones = h.dbl("end", 0.0),
                                    shape = try {
                                        HeldBendShape.valueOf(
                                            h.str("shape", "STRAIGHT"))
                                    } catch (e: Exception) {
                                        HeldBendShape.STRAIGHT
                                    },
                                    amountSemitones = h.dbl("amount", 0.0),
                                    attackSec = h.dbl("attack", 0.05),
                                    releaseSec = h.dbl("release", 0.4),
                                    sustainLevel = h.dbl("sustain", 0.9)
                                        .toFloat(),
                                    glideSec = h.dbl("glide", 0.0)
                                ).clamped()
                            }
                        )
                    )
                }
                pattern.channels.add(channel)
            }
            // Channels are rows: as many as the song has (no row limit),
            // any instruments, duplicates allowed. Old projects have the
            // ten core rows and load as-is.
            if (pattern.channels.isEmpty()) {
                pattern.channels.addAll(Channel.defaultChannels())
            }
            // Pre-V3 projects always had the ten core rows; pad missing ones
            // so old songs open with the full grid they were made on.
            if (root.dbl("version", 1.0) < 3.0) {
                for (core in InstrumentId.CORE) {
                    if (pattern.channels.none { it.instrument == core }) {
                        pattern.channels.add(Channel.defaultFor(core))
                    }
                }
            }
            // Corrupt-file safety only (see MAX_CHANNELS_ON_LOAD): a real
            // song never has anywhere near this many rows, and adding rows
            // in the app is unlimited.
            while (pattern.channels.size > MAX_CHANNELS_ON_LOAD) {
                pattern.channels.removeAt(pattern.channels.size - 1)
            }
            project.patterns.add(pattern)
        }
        if (project.patterns.isEmpty()) project.patterns.add(Pattern())
        for (bAny in root.list("blocks").take(8192)) {
            val b = bAny as? Map<*, *> ?: continue
            project.blocks.add(
                Block(b.dbl("pattern", 0.0).toInt().coerceAtLeast(0),
                    b.dbl("bar", 0.0).toInt().coerceIn(0, 1024))
            )
        }
        for (tAny in root.list("vocalTracks").take(256)) {
            val t = tAny as? Map<*, *> ?: continue
            val preset = try {
                VocalPreset.valueOf(t.str("preset", "CLASSIC_HELLEKTRO"))
            } catch (e: IllegalArgumentException) {
                VocalPreset.CLASSIC_HELLEKTRO
            }
            project.vocalTracks.add(
                VocalTrack(
                    id = t.dbl("id", 1.0).toInt(),
                    name = t.str("name", "Vocal"),
                    volume = t.dbl("volume", 0.9).toFloat().coerceIn(0f, 1.5f),
                    pan = t.dbl("pan", 0.0).toFloat().coerceIn(-1f, 1f),
                    mute = t.bool("mute", false),
                    solo = t.bool("solo", false),
                    preset = preset,
                    params = paramsFrom(
                        t["params"] as? Map<*, *>, VocalChain.paramsFor(preset)
                    ),
                    offsetMs = t.dbl("offsetMs", 0.0).coerceIn(-4000.0, 4000.0),
                    speed = t.dbl("speed", 1.0).coerceIn(0.5, 1.5),
                    effectLayers = layersFrom(t)
                ).also { track ->
                    if (track.effectLayers.isNotEmpty()) {
                        track.preset = track.effectLayers[0].preset
                        track.params = track.effectLayers[0].params
                    }
                }
            )
        }
        for (vAny in root.list("vocalClips").take(4096)) {
            val v = vAny as? Map<*, *> ?: continue
            val preset = try {
                VocalPreset.valueOf(v.str("preset", "CLASSIC_HELLEKTRO"))
            } catch (e: IllegalArgumentException) {
                VocalPreset.CLASSIC_HELLEKTRO
            }
            // Old songs have none of the grid-block fields: they load
            // exactly as they always sounded (on the bar, whole take,
            // no trim), then the vocal grid rows grow underneath them.
            val trimStart = v.dbl("trimStart", 0.0).coerceIn(0.0, 86400.0)
            var trimEnd = v.dbl("trimEnd", -1.0).coerceIn(-1.0, 86400.0)
            if (trimEnd <= trimStart) trimEnd = -1.0
            var bar = v.dbl("bar", 0.0).toInt().coerceIn(0, 1024)
            var stepOffset = v.dbl("stepOffset", 0.0).coerceIn(0.0, GridLength.MAX_STEPS.toDouble())
            val spb = project.stepsPerBar.coerceIn(4, 32)
            if (stepOffset >= spb) {
                bar += (stepOffset / spb).toInt()
                stepOffset -= (stepOffset / spb).toInt() * spb
            }
            project.vocalClips.add(
                VocalClip(
                    fileName = v.str("file", ""),
                    startBar = bar,
                    preset = preset,
                    volume = v.dbl("volume", 0.9).toFloat().coerceIn(0f, 1.5f),
                    params = paramsFrom(v["params"] as? Map<*, *>, VocalChain.paramsFor(preset)),
                    trackId = v.dbl("track", 1.0).toInt(),
                    mute = v.bool("mute", false),
                    solo = v.bool("solo", false),
                    startStepOffset = stepOffset,
                    durationSteps = v.dbl("durationSteps", 0.0)
                        .coerceIn(0.0, GridLength.MAX_STEPS.toDouble()),
                    trimStartSec = trimStart,
                    trimEndSec = trimEnd,
                    effectLayers = layersFrom(v),
                    fadeInSteps = v.dbl("fadeInSteps", 0.0).coerceIn(0.0, 4096.0),
                    fadeOutSteps = v.dbl("fadeOutSteps", 0.0).coerceIn(0.0, 4096.0),
                    ownEffect = v.bool("ownEffect", false),
                    pan = v.dbl("pan", 0.0).toFloat().coerceIn(-1f, 1f)
                ).also { clip ->
                    if (clip.effectLayers.isNotEmpty()) {
                        clip.preset = clip.effectLayers[0].preset
                        clip.params = clip.effectLayers[0].params
                    }
                }
            )
        }
        for (uAny in root.list("userVocalPresets").take(1024)) {
            val u = uAny as? Map<*, *> ?: continue
            val base = try {
                VocalPreset.valueOf(u.str("basePreset", "CLASSIC_HELLEKTRO"))
            } catch (e: IllegalArgumentException) {
                VocalPreset.CLASSIC_HELLEKTRO
            }
            project.userVocalPresets.add(
                UserVocalPreset(
                    name = u.str("name", "My Preset"),
                    basePreset = base,
                    params = paramsFrom(u["params"] as? Map<*, *>, VocalChain.paramsFor(base)),
                    effectLayers = layersFrom(u)
                ).also { user ->
                    if (user.effectLayers.isNotEmpty()) {
                        user.basePreset = user.effectLayers[0].preset
                        user.params = user.effectLayers[0].params
                    }
                }
            )
        }
        for (aAny in root.list("audioClips").take(1024)) {
            val a = aAny as? Map<*, *> ?: continue
            val preset = try {
                VocalPreset.valueOf(a.str("preset", "CLEAN"))
            } catch (e: IllegalArgumentException) {
                VocalPreset.CLEAN
            }
            val fileName = a.str("file", "")
            if (fileName.isBlank()) continue
            project.audioClips.add(
                AudioClip(
                    fileName = fileName,
                    displayName = a.str("name", fileName),
                    startBar = a.dbl("bar", 0.0).toInt().coerceIn(0, 1024),
                    startStepOffset = a.dbl("stepOffset", 0.0).coerceIn(0.0, 32.0),
                    trimStartSec = a.dbl("trimStart", 0.0).coerceIn(0.0, 86400.0),
                    trimEndSec = a.dbl("trimEnd", -1.0).coerceIn(-1.0, 86400.0),
                    loopCount = a.dbl("loops", 1.0).toInt().coerceIn(1, 64),
                    volume = a.dbl("volume", 0.9).toFloat().coerceIn(0f, 1.5f),
                    pan = a.dbl("pan", 0.0).toFloat().coerceIn(-1f, 1f),
                    pitchSemitones = a.dbl("pitch", 0.0).coerceIn(-24.0, 24.0),
                    speed = a.dbl("speed", 1.0).coerceIn(0.25, 4.0),
                    useVocalPreset = a.bool("useVocalPreset", false),
                    preset = preset,
                    params = paramsFrom(a["params"] as? Map<*, *>, VocalChain.paramsFor(preset)),
                    delaySend = a.dbl("delaySend", 0.0).toFloat().coerceIn(0f, 2f),
                    reverbSend = a.dbl("reverbSend", 0.0).toFloat().coerceIn(0f, 2f),
                    chorusSend = a.dbl("chorusSend", 0.0).toFloat().coerceIn(0f, 2f),
                    durationSec = a.dbl("duration", 0.0).coerceIn(0.0, 86400.0),
                    fadeInSec = a.dbl("fadeIn", 0.0).coerceIn(0.0, 3600.0),
                    fadeOutSec = a.dbl("fadeOut", 0.0).coerceIn(0.0, 3600.0),
                    reversed = a.bool("reversed", false),
                    stretch = a.dbl("stretch", 1.0).coerceIn(0.25, 4.0),
                    effectLayers = layersFrom(a)
                ).also { clip ->
                    if (clip.effectLayers.isNotEmpty()) {
                        clip.preset = clip.effectLayers[0].preset
                        clip.params = clip.effectLayers[0].params
                    }
                }
            )
        }
        for (lAny in root.list("beatboxLayers")) {
            val l = lAny as? Map<*, *> ?: continue
            project.beatboxLayers.add(
                BeatboxLayer(
                    id = l.dbl("id", 0.0).toInt(),
                    name = l.str("name", "Beatbox take"),
                    mute = l.bool("mute", false),
                    solo = l.bool("solo", false)
                )
            )
        }
        for (uAny in root.list("userSoundPresets")) {
            val u = uAny as? Map<*, *> ?: continue
            val inst = try {
                InstrumentId.valueOf(u.str("instrument", "BASS"))
            } catch (e: IllegalArgumentException) {
                InstrumentId.BASS
            }
            project.userSoundPresets.add(
                UserSoundPreset(
                    name = u.str("name", "My Sound"),
                    instrument = inst,
                    shape = shapeFrom(u["shape"] as? Map<*, *>),
                    drive = u.dbl("drive", 0.25).toFloat().coerceIn(0f, 1f),
                    cutoff = u.dbl("cutoff", 0.75).toFloat().coerceIn(0f, 1f),
                    delaySend = u.dbl("delaySend", 0.0).toFloat().coerceIn(0f, 2f),
                    reverbSend = u.dbl("reverbSend", 0.12).toFloat().coerceIn(0f, 2f),
                    chorusSend = u.dbl("chorusSend", 0.0).toFloat().coerceIn(0f, 2f)
                )
            )
        }
        TrackMix.ensureTracks(project)
        return project
    }

    private fun Map<*, *>.str(key: String, default: String): String =
        (this[key] as? String) ?: default

    private fun Map<*, *>.dbl(key: String, default: Double): Double {
        // Corrupt-file safety: NaN/Infinity in a song file must
        // never reach the engine (a 1e999 duration made the song
        // length overflow and export try to allocate forever).
        val v = (this[key] as? Number)?.toDouble() ?: return default
        return if (v.isFinite()) v else default
    }

    private fun Map<*, *>.bool(key: String, default: Boolean): Boolean =
        (this[key] as? Boolean) ?: default

    private fun Map<*, *>.list(key: String): List<*> =
        (this[key] as? List<*>) ?: emptyList<Any>()

    private fun jsonString(s: String): String {
        val sb = StringBuilder()
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) sb.append("\\u%04x".format(c.code)) else sb.append(c)
            }
        }
        sb.append('"')
        return sb.toString()
    }
}

/** Minimal JSON parser: objects, arrays, strings, numbers, booleans, null. */
private class JsonParser(private val text: String) {
    private var pos = 0
    private var depth = 0

    fun parse(): Any? {
        val value = readValue()
        skipWhitespace()
        // Trailing junk after the song means a damaged file:
        // refuse plainly instead of loading half of it.
        if (pos != text.length)
            throw IllegalArgumentException("Extra data after the end of the project file")
        return value
    }

    private fun skipWhitespace() {
        while (pos < text.length && text[pos].isWhitespace()) pos++
    }

    private fun readValue(): Any? {
        skipWhitespace()
        if (pos >= text.length) throw IllegalArgumentException("Unexpected end of JSON")
        // Deep nesting in a corrupt file must refuse plainly,
        // not overflow the stack and crash (deep 3.28). Real
        // songs nest about six levels.
        if (++depth > 100)
            throw IllegalArgumentException("Project file is nested too deeply")
        try {
            return readValueInner()
        } finally {
            depth--
        }
    }

    private fun readValueInner(): Any? {
        return when (text[pos]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> readString()
            't' -> { expect("true"); true }
            'f' -> { expect("false"); false }
            'n' -> { expect("null"); null }
            else -> readNumber()
        }
    }

    private fun expect(word: String) {
        if (!text.startsWith(word, pos)) throw IllegalArgumentException("Bad JSON at $pos")
        pos += word.length
    }

    private fun readObject(): Map<String, Any?> {
        val map = LinkedHashMap<String, Any?>()
        pos++ // {
        skipWhitespace()
        if (pos < text.length && text[pos] == '}') { pos++; return map }
        while (true) {
            skipWhitespace()
            val key = readString()
            skipWhitespace()
            if (pos >= text.length || text[pos] != ':') throw IllegalArgumentException("Expected ':' at $pos")
            pos++
            map[key] = readValue()
            skipWhitespace()
            if (pos < text.length && text[pos] == ',') { pos++; continue }
            if (pos < text.length && text[pos] == '}') { pos++; return map }
            throw IllegalArgumentException("Expected ',' or '}' at $pos")
        }
    }

    private fun readArray(): List<Any?> {
        val list = ArrayList<Any?>()
        pos++ // [
        skipWhitespace()
        if (pos < text.length && text[pos] == ']') { pos++; return list }
        while (true) {
            list.add(readValue())
            skipWhitespace()
            if (pos < text.length && text[pos] == ',') { pos++; continue }
            if (pos < text.length && text[pos] == ']') { pos++; return list }
            throw IllegalArgumentException("Expected ',' or ']' at $pos")
        }
    }

    private fun readString(): String {
        if (pos >= text.length || text[pos] != '"')
            throw IllegalArgumentException("Expected string at $pos")
        pos++
        val sb = StringBuilder()
        while (pos < text.length) {
            val c = text[pos++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (pos >= text.length) break
                    when (val e = text[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('')
                        'u' -> {
                            if (pos + 4 > text.length)
                                throw IllegalArgumentException("Bad unicode escape in project file")
                            val hex = text.substring(pos, pos + 4)
                            val code = hex.toIntOrNull(16)
                                ?: throw IllegalArgumentException("Bad unicode escape in project file")
                            sb.append(code.toChar())
                            pos += 4
                        }
                        else -> sb.append(e)
                    }
                }
                else -> sb.append(c)
            }
        }
        throw IllegalArgumentException("Unterminated JSON string")
    }

    private fun readNumber(): Double {
        val start = pos
        while (pos < text.length && text[pos] in "-+0123456789.eE") pos++
        if (start == pos) throw IllegalArgumentException("Bad JSON value at $pos")
        return text.substring(start, pos).toDouble()
    }
}

/** 16-bit PCM WAV write; read handles 16/24-bit PCM and 32-bit float, mono or stereo. */
object WavIO {

    data class WavData(val samples: FloatArray, val sampleRate: Int, val channels: Int)

    /** Interleaved stereo -> WAV bytes. */
    fun write(stereo: FloatArray, sampleRate: Int = SAMPLE_RATE): ByteArray =
        writeInterleaved(stereo, sampleRate, 2)

    fun writeMono(mono: FloatArray, sampleRate: Int = SAMPLE_RATE): ByteArray =
        writeInterleaved(mono, sampleRate, 1)

    fun writeInterleaved(samples: FloatArray, sampleRate: Int, channels: Int): ByteArray {
        require(channels in 1..2) { "Only mono/stereo WAV supported" }
        require(sampleRate in 4000..384000) { "Bad WAV sample rate: $sampleRate" }
        val dataSize = samples.size * 2
        val out = ByteArray(44 + dataSize)
        fun putAscii(offset: Int, s: String) {
            for (i in s.indices) out[offset + i] = s[i].code.toByte()
        }
        fun putInt(offset: Int, v: Int) {
            out[offset] = (v and 0xFF).toByte()
            out[offset + 1] = ((v shr 8) and 0xFF).toByte()
            out[offset + 2] = ((v shr 16) and 0xFF).toByte()
            out[offset + 3] = ((v shr 24) and 0xFF).toByte()
        }
        fun putShort(offset: Int, v: Int) {
            out[offset] = (v and 0xFF).toByte()
            out[offset + 1] = ((v shr 8) and 0xFF).toByte()
        }
        putAscii(0, "RIFF"); putInt(4, 36 + dataSize); putAscii(8, "WAVE")
        putAscii(12, "fmt "); putInt(16, 16)
        putShort(20, 1)                       // PCM
        putShort(22, channels)
        putInt(24, sampleRate)
        putInt(28, sampleRate * channels * 2) // byte rate
        putShort(32, channels * 2)            // block align
        putShort(34, 16)                      // bits per sample
        putAscii(36, "data"); putInt(40, dataSize)
        var o = 44
        for (s in samples) {
            val clamped = (if (s.isFinite()) s else 0f).coerceIn(-1f, 1f)
            val v = (clamped * 32767f).toInt()
            out[o] = (v and 0xFF).toByte()
            out[o + 1] = ((v shr 8) and 0xFF).toByte()
            o += 2
        }
        return out
    }

    /** Read a WAV and mix down to mono. */
    fun read(bytes: ByteArray): FloatArray {
        val data = readFull(bytes)
        if (data.channels == 1) return data.samples
        val frames = data.samples.size / data.channels
        val mono = FloatArray(frames)
        for (i in 0 until frames) {
            var sum = 0f
            for (c in 0 until data.channels) sum += data.samples[i * data.channels + c]
            mono[i] = sum / data.channels
        }
        return mono
    }

    fun readStereo(bytes: ByteArray): FloatArray {
        val data = readFull(bytes)
        if (data.channels == 2) return data.samples
        if (data.channels == 1) {
            val stereo = FloatArray(data.samples.size * 2)
            for (i in data.samples.indices) {
                stereo[i * 2] = data.samples[i]
                stereo[i * 2 + 1] = data.samples[i]
            }
            return stereo
        }
        throw IllegalArgumentException("Unsupported channel count: ${data.channels}")
    }

    fun readFull(bytes: ByteArray): WavData {
        require(bytes.size >= 44) { "File too small to be a WAV" }
        fun ascii(offset: Int, len: Int): String =
            String(bytes, offset, len, Charsets.US_ASCII)
        fun intAt(offset: Int): Int =
            (bytes[offset].toInt() and 0xFF) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 3].toInt() and 0xFF) shl 24)
        fun shortAt(offset: Int): Int =
            (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
        require(ascii(0, 4) == "RIFF" && ascii(8, 4) == "WAVE") { "Not a WAV file" }

        var audioFormat = 1
        var channels = 1
        var sampleRate = SAMPLE_RATE
        var bitsPerSample = 16
        var dataOffset = -1
        var dataSize = 0

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val chunkId = ascii(pos, 4)
            val chunkSize = intAt(pos + 4)
            val body = pos + 8
            // A lying chunk size (negative, or past the end of
            // the file) must not wrap the walk or size an array
            // negative (deep 3.28).
            if (chunkSize < 0) {
                if (chunkId == "data") {
                    dataOffset = body
                    dataSize = bytes.size - body
                }
                break
            }
            when (chunkId) {
                "fmt " -> {
                    require(chunkSize >= 16 && body + 16 <= bytes.size) { "WAV format chunk is damaged" }
                    audioFormat = shortAt(body)
                    channels = shortAt(body + 2)
                    sampleRate = intAt(body + 4)
                    bitsPerSample = shortAt(body + 14)
                    // WAVE_FORMAT_EXTENSIBLE (0xFFFE): real format is the
                    // first two bytes of the SubFormat GUID at offset 24.
                    if (audioFormat == 0xFFFE && chunkSize >= 40 && body + 26 <= bytes.size) {
                        audioFormat = shortAt(body + 24)
                    }
                }
                "data" -> {
                    dataOffset = body
                    dataSize = minOf(chunkSize, bytes.size - body)
                }
            }
            val next = body.toLong() + chunkSize.toLong() + (chunkSize % 2)
            if (next > bytes.size) break
            pos = next.toInt()
        }
        require(dataOffset >= 0) { "WAV has no data chunk" }
        require(channels in 1..2) { "Only mono/stereo WAV supported" }
        require(sampleRate in 4000..384000) {
            "That WAV has a strange sample rate ($sampleRate)"
        }
        require(bitsPerSample in listOf(8, 16, 24, 32, 64)) {
            "Unsupported WAV bits per sample: $bitsPerSample"
        }
        val bytesPerSample = bitsPerSample / 8
        val count = dataSize / bytesPerSample
        val samples = FloatArray(count)
        for (i in 0 until count) {
            val o = dataOffset + i * bytesPerSample
            samples[i] = when {
                audioFormat == 3 && bitsPerSample == 32 ->
                    Float.fromBits(intAt(o)).let {
                        if (it.isFinite()) it.coerceIn(-1f, 1f) else 0f
                    }
                bitsPerSample == 16 -> {
                    val v = (bytes[o].toInt() and 0xFF) or (bytes[o + 1].toInt() shl 8)
                    v / 32768f
                }
                bitsPerSample == 24 -> {
                    val v = (bytes[o].toInt() and 0xFF) or
                        ((bytes[o + 1].toInt() and 0xFF) shl 8) or
                        (bytes[o + 2].toInt() shl 16)
                    v / 8388608f
                }
                bitsPerSample == 32 && audioFormat == 1 -> intAt(o) / 2147483648f
                bitsPerSample == 64 && audioFormat == 3 ->
                    Double.fromBits(
                        (intAt(o).toLong() and 0xFFFFFFFFL) or (intAt(o + 4).toLong() shl 32)
                    ).toFloat().let {
                        if (it.isFinite()) it.coerceIn(-1f, 1f) else 0f
                    }
                bitsPerSample == 8 -> ((bytes[o].toInt() and 0xFF) - 128) / 128f
                else -> throw IllegalArgumentException(
                    "Unsupported WAV format: format=$audioFormat bits=$bitsPerSample")
            }
        }
        return WavData(samples, sampleRate, channels)
    }
}
