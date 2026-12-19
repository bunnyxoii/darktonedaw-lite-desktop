package com.bunny.darktonedawlite.engine

/**
 * Full vocal panel on the Pattern grid (v2.4.3): every vocal
 * adjustment, filter and voice-changing effect from the Vocals
 * page, per vocal row, right on the grid page — the same full
 * panel DarkFamiliar Studio carries, minus the AI assistant
 * (that stays in DarkFamiliar only, Bunny Dec 17 2026).
 *
 * Live after every change: every panel control writes the chosen
 * row's preset/params (and that row's blocks) the moment it
 * moves — see [applyLive]. The audio thread reads track preset/
 * params, volume, pan, mute/solo and reverse fresh every block,
 * so the next block of the already-playing music+vocals carries
 * the change. No Apply button, no restart, no seek. Timing
 * offset and speed land on the next play of the block (they
 * decide where/how long it sounds).
 *
 * Per-row independence: [applyLive] touches only the named row
 * and its blocks. The panel and the Vocals tab edit the same
 * VocalTrack objects, so a change in either place is the change
 * in both. Pattern notes never change from panel work.
 */
object GridVocalPanel {

    /**
     * Every control the grid vocal panel carries — the whole
     * Vocals page, nothing left behind. The panel builder in the
     * desktop UI adds exactly these, and the test suite asserts
     * this inventory stays complete against [VocalParams].
     */
    val CONTROL_IDS: List<String> = listOf(
        // Record / play deck (grouped, same as Vocals page)
        "record-alone", "record-over-music",
        "alone-count-in", "alone-metronome", "over-music-count-in",
        "music-mute-toggle", "vocals-mute-toggle",
        "music-solo-toggle", "vocals-solo-toggle",
        "track-chooser", "new-vocal-row", "sync-align-all",
        // Vocal Music Match (v3.25): one big sync/tone/pitch button
        "vocal-music-match",
        // Voice clip editing (v3.26): cut/copy/paste/delete/overlay
        "clip-edit-part-start", "clip-edit-part-end",
        "clip-edit-paste-at", "clip-split-here", "clip-split-playhead",
        "clip-trim-start", "clip-trim-end", "clip-crop-to-part",
        "clip-copy-part", "clip-paste-insert", "clip-paste-overwrite",
        "clip-paste-overlay", "clip-delete-part-gap",
        "clip-delete-part-close", "clip-edit-small-part-own-effect",
        "clip-own-preset", "clip-own-voice-pitcher", "clip-own-pitch",
        "clip-own-formant", "clip-volume", "clip-pan",
        "clip-fade-in", "clip-fade-out", "clip-crossfade-edges",
        "clip-use-row-effect", "clip-edit-undo",
        "play-both", "just-vocals", "play-vocals-pattern",
        "play-this-row", "play-vocal-with-effect",
        "stop-vocals", "stop-vocals-and-music",
        "record-whole-mix", "loop-preview", "hear-original",
        // Preset + shape (voice-changing)
        "vocal-preset", "user-presets", "delete-saved-preset",
        "preset-description",
        "pitch", "tone", "cluster", "monster", "grit", "metal",
        "space", "words", "distortion", "distortion-kind",
        "macro-buttons", "reset-to-preset", "undo-voice-changes",
        // Voice-effect stack (v3.22): ordered layers, presets as layers
        "effect-stack", "add-layer-preset", "add-layer-saved",
        "layer-edit", "layer-bypass", "layer-up", "layer-down",
        "layer-remove", "apply-bake-stack",
        // Voice Pitcher (v3.24): presets + full chain in one panel
        "voice-pitcher-presets", "voice-pitcher-pitch",
        "voice-pitcher-formant", "breathiness", "voice-pitcher-mix",
        "scream-amount", "compression-amount",
        // Own live controls (v3.22)
        "chorus-amount", "delay-amount", "reverb-amount",
        "ring-mod-amount", "bitcrush-amount",
        // Vocal Rack: pitch correction
        "correction-strength", "correction-speed", "correction-key",
        "correction-minor", "correction-preset", "correction-scale",
        "formant-keep",
        // Vocal Rack: cleanup filters
        "noise-gate", "de-esser", "breath-reducer", "hum-remover",
        "mouth-click-reducer", "cleanup-eq-preset", "normalize",
        // Vocal Rack: shape more + effects
        "formant", "harmonizer", "vocoder", "flanger", "phaser",
        "telephone", "megaphone", "whisper-enhancer",
        "growl-enhancer", "stutter", "reverse",
        // Row itself
        "row-volume", "row-pan", "row-mute", "row-solo",
        "timing-offset", "track-speed", "sync-align-row",
        "rename-row", "duplicate-row", "remove-row",
        // Takes/blocks on this row (comping)
        "take-play", "use-this-take", "take-mute", "take-solo",
        "rename-take", "move-take", "delete-take", "take-volume",
        "take-start-bar", "take-start-step", "take-length",
        "hear-all-takes",
        // Save / library / safety / timing
        "save-vocals-this-way", "save-my-version", "my-vocals",
        "load-voice-file", "vocal-starts-at-bar", "add-vocal-to-song",
        "latency-calibration", "voice-safety", "close-panel"
    )

    /** VocalParams fields the panel adjusts live, by control id. */
    val PARAM_CONTROL_FIELDS: Map<String, String> = mapOf(
        "pitch" to "pitchShift",
        "tone" to "toneEq",
        "cluster" to "cluster",
        "monster" to "monster",
        "grit" to "grit",
        "metal" to "metal",
        "space" to "space",
        "words" to "words",
        "distortion" to "distortionAmount",
        "distortion-kind" to "distortionType",
        "correction-strength" to "correctionStrength",
        "correction-speed" to "correctionSpeed",
        "correction-key" to "correctionKey",
        "correction-minor" to "correctionMinor",
        "noise-gate" to "gateAmount",
        "de-esser" to "deEss",
        "breath-reducer" to "breathReduce",
        "hum-remover" to "humRemove",
        "mouth-click-reducer" to "clickReduce",
        "normalize" to "normalize",
        "formant" to "formantShift",
        "harmonizer" to "harmonizer",
        "vocoder" to "vocoderAmount",
        "flanger" to "flanger",
        "phaser" to "phaser",
        "telephone" to "telephone",
        "megaphone" to "megaphone",
        "whisper-enhancer" to "whisperEnhance",
        "growl-enhancer" to "growlEnhance",
        "stutter" to "stutter",
        "reverse" to "reverse",
        "chorus-amount" to "chorusAmount",
        "delay-amount" to "delayAmount",
        "reverb-amount" to "reverbAmount",
        "ring-mod-amount" to "ringModAmount",
        "bitcrush-amount" to "bitcrushAmount",
        "correction-scale" to "correctionScale",
        "formant-keep" to "formantKeep",
        "breathiness" to "breathiness",
        "voice-pitcher-mix" to "voicePitcherMix",
        "scream-amount" to "screamAmount",
        "compression-amount" to "compressionAmount"
    )

    /** Adjust button toggles: same row closes, another row switches. */
    fun toggle(openTrackId: Int?, trackId: Int): Int? =
        if (openTrackId == trackId) null else trackId

    /**
     * Write [preset]/[params] onto exactly one vocal row, live.
     * Returns how many of that row's blocks were updated. Other
     * rows and their blocks are not touched, and no pattern note
     * moves. The audio thread picks this up on its next block.
     */
    fun applyLive(
        project: Project,
        trackId: Int,
        preset: VocalPreset,
        params: VocalParams
    ): Int {
        val track = project.vocalTracks.firstOrNull { it.id == trackId }
            ?: return 0
        // Aimed at Layer 1: other layers in the stack stay as
        // they are, in their order (v3.22).
        VocalStack.replaceLayer(track, 0, preset, params)
        return VocalStack.syncToClips(project, track)
    }

    /** Pitch-correction starting points (same as DarkFamiliar). */
    val CORRECTION_PRESETS: List<Triple<String, Float, Float>> = listOf(
        Triple("Natural (gentle)", 0.45f, 0.25f),
        Triple("Polished", 0.75f, 0.55f),
        Triple("Hard Snap (robotic)", 1f, 0.98f),
        Triple("Soft Emo", 0.35f, 0.2f)
    )

    /** Cleanup EQ starting points, as tone shaping (same values). */
    val CLEANUP_EQ_PRESETS: List<Pair<String, Float>> = listOf(
        "Clean Vocal" to 0.1f,
        "Bright Pop" to 0.45f,
        "Warm" to -0.3f,
        "Podcast-ish" to 0.25f
    )

    /** Plain-words description of a vocal preset, for the panel. */
    fun presetDescription(preset: VocalPreset): String = when (preset) {
        VocalPreset.CLEAN ->
            "Clean: your voice as recorded, just tidied. Start here to hear the truth."
        VocalPreset.EMO_CLEAN ->
            "Emo Clean: mostly your voice, a little polish and space."
        VocalPreset.CLASSIC_HELLEKTRO ->
            "Classic Hellektro: pitch-cluster monster voice, the genre sound."
        VocalPreset.MODERN_AGGROTECH ->
            "Modern Aggrotech: harder, brighter cluster with more bite."
        VocalPreset.DARK_WHISPER ->
            "Dark Whisper: close, breathy and haunted."
        VocalPreset.EBM_SHOUT ->
            "EBM Shout: barked commands over a stomping beat."
        VocalPreset.GOTH_CATHEDRAL ->
            "Goth Cathedral: your voice in a huge dark stone hall."
        VocalPreset.FUTUREPOP ->
            "Futurepop: bright, smooth and soaring."
        VocalPreset.EMO_METAL_SCREAM ->
            "Emo-Metal Scream: torn-up scream with the words still in there."
        VocalPreset.ROBOT ->
            "Robot Voice: machine voice, ring-mod and correction."
        VocalPreset.CHOIR ->
            "Choir: many of you, singing together."
        VocalPreset.HELLEKTRO_SCREAM ->
            "Classic Hellektro Scream: the scream version of the cluster voice."
        VocalPreset.AGGROTECH_TERROR ->
            "Aggrotech Terror: maximum terror cluster."
        VocalPreset.DARK_ELECTRO_WHISPER ->
            "Dark Electro Whisper: whispered threat over dark electro."
        VocalPreset.INDUSTRIAL_SHOUT ->
            "Industrial Shout: factory-floor shout, distorted and loud."
        VocalPreset.CYBER_DEMON ->
            "Cyber Demon: deep demon layer under a machine voice."
        VocalPreset.TERROR_CLUSTER_WIDE ->
            "Terror Cluster Wide: the cluster spread wide and scary."
        VocalPreset.CLUB_STOMP_SHOUT ->
            "Club Stomp Shout: shout built for the dancefloor stomp."
        VocalPreset.PIERCING_HIGH_SCREAM ->
            "Piercing High Scream: high, sharp and cutting."
        VocalPreset.RAW_EXCESS_SCREAM ->
            "Raw Excess Scream: raw, overloaded, too much on purpose."
        VocalPreset.ALIEN_ROBOT ->
            "Alien Robot: not from this planet, not quite a machine."
        VocalPreset.EBM_COMMAND ->
            "EBM Command: orders barked in time with the beat."
        VocalPreset.GANG_CHANT ->
            "Gang Chant: a crowd chanting your words back."
        VocalPreset.MID_RIOT_SCREAM ->
            "Mid Riot Scream: mid-pitch riot scream, words still clear."
        VocalPreset.MID_CLUSTER_SHOUT ->
            "Mid Cluster Shout: mid cluster shout for verses."
        VocalPreset.FACTORY_MID_GROWL ->
            "Factory Mid Growl: growling machine-room voice."
        VocalPreset.HIGH_TERROR_SCREAM ->
            "High Terror Scream: pitched-up terror scream."
        VocalPreset.HIGH_CLUSTER_BANSHEE ->
            "High Cluster Banshee: banshee wail with cluster copies."
        VocalPreset.GLASS_SHRIEK ->
            "Glass Shriek: bright shattering shriek."
        VocalPreset.SIREN_RIOT ->
            "Siren Riot: siren-high riot voice."
        VocalPreset.CATHEDRAL_SCREAM ->
            "Cathedral Scream: scream echoing in the cathedral."
        VocalPreset.FACTORY_ROBOT ->
            "Factory Robot: assembly-line robot voice."
        VocalPreset.TERROR_WHISPER ->
            "Terror Whisper: quiet and terrifying."
        VocalPreset.MEGAPHONE_RIOT ->
            "Megaphone Riot: protest megaphone, torn edges."
        VocalPreset.GRAVE_CHOIR ->
            "Grave Choir: the dead sing harmony."
        VocalPreset.CLUB_TERROR_SHOUT ->
            "Club Terror Shout: terror shout for the club."
        VocalPreset.HARPY_SHRIEK ->
            "Harpy Shriek: high pitched-up shriek, bright and torn."
        VocalPreset.WITCH_SHRIEK ->
            "Witch Shriek: shrieking witch voice in a big echoing space."
        VocalPreset.SIREN_SCREAM ->
            "Siren Scream: highest scream, siren-bright and crushed."
        VocalPreset.DEMON_GROWL ->
            "Demon Growl: deep pitched-down demon growl."
        VocalPreset.GORE_GROWL ->
            "Gore Growl: lowest, nastiest growl, heavily distorted."
        VocalPreset.DEATH_GROWL ->
            "Death Growl: huge dark growl in a cathedral of reverb."
        VocalPreset.AGGROTECH_SCREAM ->
            "Aggrotech Scream: hard cluster scream, fuzz mids, machine edge."
        VocalPreset.AGGROTECH_GROWL ->
            "Aggrotech Growl: pitched-down aggrotech growl, crunch and crush."
        VocalPreset.HELLEKTRO_SHRIEK ->
            "Hellektro Shriek: classic cluster pushed up into a shriek, wide chorus."
        VocalPreset.HELLEKTRO_TERROR_SCREAM ->
            "Hellektro Terror Scream: full classic cluster, terror distortion."
        VocalPreset.HARSH_EBM_SCREAM ->
            "Harsh EBM Scream: dry barked scream, slapback, words clear."
        VocalPreset.HARSH_EBM_SHOUT ->
            "Harsh EBM Shout: dry commanding shout, tight and distorted."
        VocalPreset.VOICE_PITCHER_SOFT_FEMININE,
        VocalPreset.VOICE_PITCHER_FEMININE,
        VocalPreset.VOICE_PITCHER_MASCULINE,
        VocalPreset.VOICE_PITCHER_DEEP_MASCULINE,
        VocalPreset.VOICE_PITCHER_CHILDLIKE,
        VocalPreset.VOICE_PITCHER_MONSTER,
        VocalPreset.VOICE_PITCHER_AGGROTECH,
        VocalPreset.VOICE_PITCHER_HELLEKTRO,
        VocalPreset.VOICE_PITCHER_HARSH -> VoicePitcher.describe(preset)
    }
}
