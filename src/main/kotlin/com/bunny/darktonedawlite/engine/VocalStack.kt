package com.bunny.darktonedawlite.engine

/**
 * Voice-effect stack (v3.22): a plain ordered list of layers on a
 * vocal row. Layer 1 hears the recording, layer 2 hears layer 1,
 * and so on down the list — order matters and is hers to change
 * with the up/down buttons. Every layer is a preset (any of the
 * 57, or a saved version) with its own full set of knobs, its own
 * bypass, and can be removed. Adding a preset never replaces the
 * layers already there unless she picks Replace on that layer.
 *
 * Old songs have no stack saved: they load with an empty list and
 * sound exactly as before through their single preset/params.
 * The stack only materialises when she first touches it
 * ([ensure] turns that single preset into Layer 1, same sound).
 * preset/params on the row/clip always mirror Layer 1, so older
 * versions opening a new song still hear the first layer.
 */
object VocalStack {

    /** Practical ceiling so a weak computer stays alive; the UI
     *  says so plainly instead of silently refusing. */
    const val MAX_LAYERS = 12

    fun ensure(track: VocalTrack): MutableList<VocalEffectLayer> {
        if (track.effectLayers.isEmpty()) {
            track.effectLayers.add(
                VocalEffectLayer(track.preset.displayName, track.preset, track.params)
            )
        }
        syncMirror(track)
        return track.effectLayers
    }

    fun ensure(clip: VocalClip): MutableList<VocalEffectLayer> {
        if (clip.effectLayers.isEmpty()) {
            clip.effectLayers.add(
                VocalEffectLayer(clip.preset.displayName, clip.preset, clip.params)
            )
        }
        if (clip.effectLayers.isNotEmpty()) {
            clip.preset = clip.effectLayers[0].preset
            clip.params = clip.effectLayers[0].params
        }
        return clip.effectLayers
    }

    fun ensure(clip: AudioClip): MutableList<VocalEffectLayer> {
        if (clip.effectLayers.isEmpty()) {
            clip.effectLayers.add(
                VocalEffectLayer(clip.preset.displayName, clip.preset, clip.params)
            )
        }
        if (clip.effectLayers.isNotEmpty()) {
            clip.preset = clip.effectLayers[0].preset
            clip.params = clip.effectLayers[0].params
        }
        return clip.effectLayers
    }

    /** Index copy (v3.37): the audio/mic threads read the
     *  stack every block while the UI edits it; toList() on
     *  a list being mutated threw and chopped that block. */
    private fun safeCopy(
        src: List<VocalEffectLayer>
    ): List<VocalEffectLayer> {
        val n = minOf(src.size, MAX_LAYERS * 2)
        val out = ArrayList<VocalEffectLayer>(n)
        for (i in 0 until n) {
            val layer = src.getOrNull(i) ?: break
            out.add(layer)
        }
        return out
    }

    /** Layers that actually sound, without forcing a stack into an
     *  old song: empty stack = its one legacy preset as a layer. */
    fun effective(track: VocalTrack): List<VocalEffectLayer> =
        if (track.effectLayers.isNotEmpty()) safeCopy(track.effectLayers)
        else listOf(VocalEffectLayer(track.preset.displayName, track.preset, track.params))

    fun effective(clip: VocalClip): List<VocalEffectLayer> =
        if (clip.effectLayers.isNotEmpty()) safeCopy(clip.effectLayers)
        else listOf(VocalEffectLayer(clip.preset.displayName, clip.preset, clip.params))

    fun effective(clip: AudioClip): List<VocalEffectLayer> =
        if (clip.effectLayers.isNotEmpty()) safeCopy(clip.effectLayers)
        else listOf(VocalEffectLayer(clip.preset.displayName, clip.preset, clip.params))

    fun effective(user: UserVocalPreset): List<VocalEffectLayer> =
        if (user.effectLayers.isNotEmpty()) user.effectLayers.map { it.copy() }
        else listOf(VocalEffectLayer(user.name, user.basePreset, user.params.copy()))

    private fun syncMirror(track: VocalTrack) {
        if (track.effectLayers.isNotEmpty()) {
            track.preset = track.effectLayers[0].preset
            track.params = track.effectLayers[0].params
        }
    }

    /** Copy the row's stack onto every take on the row, so a take
     *  carries its sound even if the row is later removed. */
    fun syncToClips(project: Project, track: VocalTrack): Int {
        ensure(track)
        var n = 0
        for (clip in project.vocalClips) {
            if (clip.trackId != track.id) continue
            // A piece with its own effect (v3.26) is left alone:
            // row edits shape the row, that piece keeps its sound.
            if (clip.ownEffect) continue
            clip.effectLayers.clear()
            clip.effectLayers.addAll(track.effectLayers.map { it.copy(keepId = true) })
            clip.preset = track.preset
            clip.params = clip.effectLayers[0].params
            n++
        }
        return n
    }

    /** Add a preset as a new layer at the end (heard last).
     *  Returns its index, or -1 at the ceiling. */
    fun addPreset(track: VocalTrack, preset: VocalPreset): Int {
        val layers = ensure(track)
        if (layers.size >= MAX_LAYERS) return -1
        layers.add(VocalEffectLayer.fromPreset(preset))
        return layers.size - 1
    }

    /** Add a saved version as layer(s) at the end. A saved stack
     *  adds all of its layers, in its order. Returns first new
     *  index, or -1 if it would pass the ceiling (nothing added). */
    fun addUserPreset(track: VocalTrack, user: UserVocalPreset): Int {
        val layers = ensure(track)
        val incoming = effective(user)
        if (layers.size + incoming.size > MAX_LAYERS) return -1
        val at = layers.size
        layers.addAll(incoming)
        return at
    }

    /** Add a preset as a layer on one vocal piece (v3.26). The
     *  piece becomes own-effect so the row cannot overwrite it. */
    fun addPreset(clip: VocalClip, preset: VocalPreset): Int {
        val layers = ensure(clip)
        if (layers.size >= MAX_LAYERS) return -1
        layers.add(VocalEffectLayer.fromPreset(preset))
        clip.ownEffect = true
        return layers.size - 1
    }

    /** Replace one layer on one vocal piece (its own effect). */
    fun replaceLayer(clip: VocalClip, index: Int, preset: VocalPreset, params: VocalParams): Boolean {
        val layers = ensure(clip)
        val layer = layers.getOrNull(index) ?: return false
        layer.name = preset.displayName
        layer.preset = preset
        layer.params = params.copy()
        clip.preset = layers[0].preset; clip.params = layers[0].params
        clip.ownEffect = true
        return true
    }

    fun move(clip: VocalClip, index: Int, delta: Int): Int {
        val layers = ensure(clip)
        val to = index + delta
        if (index !in layers.indices || to !in layers.indices) return index
        val layer = layers.removeAt(index)
        layers.add(to, layer)
        clip.preset = layers[0].preset; clip.params = layers[0].params
        clip.ownEffect = true
        return to
    }

    fun remove(clip: VocalClip, index: Int): Boolean {
        val layers = ensure(clip)
        if (index !in layers.indices) return false
        layers.removeAt(index)
        if (layers.isEmpty()) layers.add(VocalEffectLayer.fromPreset(VocalPreset.CLEAN))
        clip.preset = layers[0].preset; clip.params = layers[0].params
        clip.ownEffect = true
        return true
    }

    fun setBypass(clip: VocalClip, index: Int, bypass: Boolean): Boolean {
        val layer = ensure(clip).getOrNull(index) ?: return false
        layer.bypass = bypass
        clip.ownEffect = true
        return true
    }

    fun addPreset(clip: AudioClip, preset: VocalPreset): Int {
        val layers = ensure(clip)
        if (layers.size >= MAX_LAYERS) return -1
        layers.add(VocalEffectLayer.fromPreset(preset))
        clip.useVocalPreset = true
        return layers.size - 1
    }

    /** Replace one layer's preset + knobs, keeping its place and
     *  bypass. This is the old "pick a preset" behaviour, aimed
     *  at exactly one layer. */
    fun replaceLayer(track: VocalTrack, index: Int, preset: VocalPreset, params: VocalParams): Boolean {
        val layers = ensure(track)
        val layer = layers.getOrNull(index) ?: return false
        layer.name = preset.displayName
        layer.preset = preset
        layer.params = params.copy()
        syncMirror(track)
        return true
    }

    fun replaceLayer(track: VocalTrack, index: Int, user: UserVocalPreset): Boolean {
        val layers = ensure(track)
        if (index !in layers.indices) return false
        val incoming = effective(user)
        if (layers.size - 1 + incoming.size > MAX_LAYERS) return false
        layers.removeAt(index)
        layers.addAll(index, incoming)
        syncMirror(track)
        return true
    }

    /** Move a layer one step up (-1, heard earlier) or down (+1). */
    fun move(track: VocalTrack, index: Int, delta: Int): Int {
        val layers = ensure(track)
        val to = index + delta
        if (index !in layers.indices || to !in layers.indices) return index
        val layer = layers.removeAt(index)
        layers.add(to, layer)
        syncMirror(track)
        return to
    }

    fun move(clip: AudioClip, index: Int, delta: Int): Int {
        val layers = ensure(clip)
        val to = index + delta
        if (index !in layers.indices || to !in layers.indices) return index
        val layer = layers.removeAt(index)
        layers.add(to, layer)
        if (layers.isNotEmpty()) { clip.preset = layers[0].preset; clip.params = layers[0].params }
        return to
    }

    /** Remove a layer. Removing the last one leaves one Clean
     *  layer, so the row is never left with no way to shape it. */
    fun remove(track: VocalTrack, index: Int): Boolean {
        val layers = ensure(track)
        if (index !in layers.indices) return false
        layers.removeAt(index)
        if (layers.isEmpty()) layers.add(VocalEffectLayer.fromPreset(VocalPreset.CLEAN))
        syncMirror(track)
        return true
    }

    fun remove(clip: AudioClip, index: Int): Boolean {
        val layers = ensure(clip)
        if (index !in layers.indices) return false
        layers.removeAt(index)
        if (layers.isEmpty()) layers.add(VocalEffectLayer.fromPreset(VocalPreset.CLEAN))
        clip.preset = layers[0].preset; clip.params = layers[0].params
        return true
    }

    fun setBypass(track: VocalTrack, index: Int, bypass: Boolean): Boolean {
        val layer = ensure(track).getOrNull(index) ?: return false
        layer.bypass = bypass
        return true
    }

    fun setBypass(clip: AudioClip, index: Int, bypass: Boolean): Boolean {
        val layer = ensure(clip).getOrNull(index) ?: return false
        layer.bypass = bypass
        return true
    }

    /** True when the stack reverses the voice overall (odd count
     *  of reverse layers that are not bypassed). */
    fun reverses(layers: List<VocalEffectLayer>): Boolean =
        layers.count { !it.bypass && it.params.reverse } % 2 == 1

    /** Plain-words list, top first, for status lines and tests. */
    fun describe(layers: List<VocalEffectLayer>): String =
        layers.mapIndexed { i, l ->
            "${i + 1}. ${l.name}" + if (l.bypass) " (bypassed)" else ""
        }.joinToString(" → ")

    /** Cache signature: every layer, in order, with its knobs. */
    fun signature(layers: List<VocalEffectLayer>): String =
        layers.joinToString(";") { l ->
            val p = l.params
            "${l.preset.name}:${l.bypass}:${p.cluster},${p.grit},${p.metal}," +
                "${p.space},${p.monster},${p.words},${p.pitchShift},${p.formantShift}," +
                "${p.toneEq},${p.distortionAmount},${p.distortionType.name}," +
                "${p.correctionStrength},${p.harmonizer},${p.flanger},${p.phaser}," +
                "${p.gateAmount},${p.deEss},${p.telephone},${p.megaphone}," +
                "${p.whisperEnhance},${p.growlEnhance},${p.reverse},${p.stutter}," +
                "${p.vocoderAmount},${p.normalize},${p.chorusAmount}," +
                "${p.delayAmount},${p.reverbAmount},${p.ringModAmount}," +
                "${p.bitcrushAmount},${p.correctionScale},${p.formantKeep}," +
                "${p.correctionSpeed},${p.correctionKey},${p.correctionMinor}," +
                "${p.breathiness},${p.voicePitcherMix},${p.screamAmount}," +
                "${p.compressionAmount},${p.breathReduce},${p.humRemove}," +
                "${p.clickReduce}"
        }
}
