package com.bunny.darktonedawlite.engine

import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Layer / overdub recording logic. Pure (no Android), unit-tested.
 * Each pass over the loop is a layer: notes carry the layer id, previous
 * layers are never erased, undo removes only the last pass, layers can be
 * muted/soloed (same list beatbox takes use — one plain Layers list).
 */
enum class QuantizeStrength(val displayName: String) {
    OFF("Off (exactly as played)"),
    LIGHT("Light (halfway to the grid)"),
    FULL("Full (snap to blocks)")
}

object Overdub {
    /** Quantize a fractional step position. */
    fun quantize(stepIn: Double, strength: QuantizeStrength): Double {
        val step = Dsp.fin(stepIn, 0.0).coerceIn(0.0, GridLength.MAX_STEPS.toDouble())
        return when (strength) {
            QuantizeStrength.OFF -> step
            QuantizeStrength.FULL -> step.roundToInt().toDouble()
            QuantizeStrength.LIGHT -> {
                val nearest = step.roundToInt().toDouble()
                step + (nearest - step) * 0.5
            }
        }
    }

    /** Start a new pass/layer in the project. Returns its id. */
    fun beginPass(project: Project, name: String): Int {
        val id = (project.beatboxLayers.maxOfOrNull { it.id } ?: 0) + 1
        project.beatboxLayers.add(BeatboxLayer(id, name))
        return id
    }

    /**
     * Record one played note into a pattern channel as part of [layerId].
     * [stepFloat] is the playhead position in steps (may be fractional).
     * Wraps into the pattern. Never erases other layers' notes; a same-pitch
     * note from the SAME layer at the same block is replaced (re-playing a
     * hit in the same pass).
     */
    fun recordNote(
        pattern: Pattern, channelIndex: Int, midi: Int, velocity: Float,
        stepFloat: Double, heldSteps: Double, layerId: Int,
        strength: QuantizeStrength
    ): NoteEvent? {
        val channel = pattern.channels.getOrNull(channelIndex) ?: return null
        val length = pattern.lengthSteps.coerceIn(1, GridLength.MAX_STEPS)
        var wrapped = Dsp.fin(stepFloat, 0.0) % length
        if (wrapped < 0) wrapped += length
        var start = quantize(wrapped, strength)
        if (start >= length) start -= length
        if (start < 0) start += length
        channel.notes.removeAll {
            it.layerId == layerId && it.midi == midi &&
                floor(it.startStep).toInt() == floor(start).toInt()
        }
        val note = NoteEvent(
            start,
            Dsp.fin(heldSteps, 1.0).coerceIn(0.25, length.toDouble()),
            midi.coerceIn(0, 127),
            Dsp.fin(velocity, 0.9f).coerceIn(0.05f, 1.5f),
            layerId = layerId
        )
        channel.notes.add(note)
        return note
    }

    /** Remove one layer's notes everywhere. Returns notes removed. */
    fun removeLayer(project: Project, layerId: Int): Int {
        var count = 0
        for (pattern in project.patterns) {
            for (channel in pattern.channels) {
                val before = channel.notes.size
                channel.notes.removeAll { it.layerId == layerId }
                count += before - channel.notes.size
            }
        }
        project.beatboxLayers.removeAll { it.id == layerId }
        return count
    }

    /** Undo the most recent pass. Returns its name, or null if none. */
    fun undoLastPass(project: Project): String? {
        val last = project.beatboxLayers.maxByOrNull { it.id } ?: return null
        removeLayer(project, last.id)
        return last.name
    }

    fun layerNoteCount(project: Project, layerId: Int): Int =
        project.patterns.sumOf { pattern ->
            pattern.channels.sumOf { channel ->
                channel.notes.count { it.layerId == layerId }
            }
        }
}
