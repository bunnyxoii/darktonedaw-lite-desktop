package com.bunny.darktonedawlite.engine

import kotlin.math.floor

/**
 * Simple "Record My Keys" (v2.2). Pure (no Android), unit-tested.
 *
 * The plain flow Bunny asked for: pick the row (grid line) you want to
 * fill, tap Record, play the keys, tap Done — the notes you played are
 * written into that row of the pattern as blocks, ready to play back
 * from the chart. No Play button needed first: timing runs from the
 * moment recording starts (after the optional count-in) at the project
 * BPM. It also works while the song/pattern is playing; then the UI
 * passes the playhead position at the start moment as
 * [SimpleRecordSession.startOffsetSteps] so notes land where in the
 * loop they were played.
 *
 * A take is one layer (same layer list as overdub passes / beatbox
 * takes), so it can be muted/soloed/deleted in Layers, and Undo Last
 * Take removes exactly this take — in Replace mode it also puts back
 * every note the take cleared, exactly as it was.
 *
 * Timing maths: steps are 16th notes, so one step lasts
 * 60000 / bpm / 4 milliseconds and elapsed steps = ms * bpm / 15000.
 * Starts are quantised with the existing [QuantizeStrength] (LIGHT is
 * the default: halfway to the grid, so the feel stays but blocks line
 * up; OFF keeps timing exactly as played; FULL snaps to blocks).
 * A note's block on the chart is floor(startStep), same as everywhere
 * else in the app. Takes longer than the pattern wrap around into it,
 * like playing over a loop.
 */

/** What a finished take does to the row(s) it was played into. */
enum class TakeMode(val displayName: String, val plainWords: String) {
    LAYER(
        "Add on top",
        "Add on top — keep what is already in the row and add this take over it"
    ),
    REPLACE(
        "Replace the row",
        "Replace the row — clear the row(s) I play and put only this take there"
    )
}

/**
 * One key press captured during a take. Times are milliseconds from
 * the moment recording started (after any count-in), so 0 is the
 * first block of the pattern (plus the session's start offset).
 * [channelIndex] is the row that was chosen when the key went down —
 * switching rows mid-take fills each row with what was played into it.
 */
data class PlayedKey(
    val midi: Int,
    val velocity: Float,
    val channelIndex: Int,
    val startMs: Long,
    val endMs: Long
)

/** A note a Replace take cleared, kept so Undo can put it back exactly. */
data class RemovedNote(
    val patternIndex: Int,
    val channelIndex: Int,
    val note: NoteEvent
)

/** What [SimpleRecord.applyTake] did, and everything Undo needs. */
class TakeResult(
    val layerId: Int,
    val layerName: String,
    val patternIndex: Int,
    val mode: TakeMode,
    /** Blocks actually written (after same-block de-duplication). */
    val notesWritten: Int,
    /** Rows (channel indexes) the take filled. */
    val channelIndices: Set<Int>,
    /** Notes a Replace take cleared (empty in Add-on-top mode). */
    val removedNotes: List<RemovedNote>,
    /** Layer entries pruned because Replace emptied them everywhere. */
    val removedLayers: List<BeatboxLayer>
)

/**
 * One Record My Keys session. The clock is injected ([nowMs] values,
 * e.g. SystemClock.uptimeMillis in the UI) so timing is exact and
 * testable. Keys pressed during the count-in are heard but not
 * recorded — recording starts when the count-in ends.
 */
class SimpleRecordSession(
    /** Tempo captured when Record was tapped; the take is timed at it. */
    val bpm: Double,
    /** Pattern the take fills, captured when Record was tapped. */
    val patternIndex: Int,
    /** Row chosen when Record was tapped (rows can switch mid-take). */
    val startChannelIndex: Int,
    /** Clock value when Record was tapped. */
    val tappedAtMs: Long,
    /** Count-in length in ms (0 = start straight away). */
    val countInMs: Long = 0L
) {
    /** Clock value recording actually starts (tap + count-in). */
    val startsAtMs: Long = tappedAtMs + countInMs.coerceAtLeast(0L)

    /**
     * Where in the pattern step 0 of the take sits. 0 when nothing was
     * playing (the take starts at the first block). When the loop was
     * playing, the UI sets this to the playhead step at [startsAtMs]
     * so notes land where in the loop they were played.
     */
    var startOffsetSteps: Double = 0.0

    private val finished = mutableListOf<PlayedKey>()
    private val open = mutableMapOf<Int, PlayedKey>() // midi -> key down

    fun hasStarted(nowMs: Long): Boolean = nowMs >= startsAtMs

    /** Milliseconds of count-in left (0 once recording has started). */
    fun countInLeftMs(nowMs: Long): Long = (startsAtMs - nowMs).coerceAtLeast(0L)

    /** Steps elapsed since recording started (negative in count-in). */
    fun elapsedSteps(nowMs: Long): Double =
        SimpleRecord.msToSteps(nowMs - startsAtMs, bpm)

    /** Notes captured so far, including keys still held down. */
    fun noteCount(): Int = finished.size + open.size

    /** Rows played into so far. */
    fun channelIndices(): Set<Int> =
        (finished.map { it.channelIndex } + open.values.map { it.channelIndex }).toSet()

    /**
     * A key went down on [channelIndex] (the chosen row — its
     * instrument is what sounds). Returns false during the count-in
     * (heard, not recorded). Re-pressing a key that is still down
     * closes the earlier press at this moment and starts a new one.
     */
    fun noteOn(midi: Int, velocity: Float, channelIndex: Int, nowMs: Long): Boolean {
        if (!hasStarted(nowMs)) return false
        open.remove(midi)?.let { previous ->
            finished.add(previous.copy(endMs = maxOf(previous.startMs, nowMs - startsAtMs)))
        }
        open[midi.coerceIn(0, 127)] = PlayedKey(
            midi = midi.coerceIn(0, 127),
            velocity = Dsp.fin(velocity, 0.9f).coerceIn(0.05f, 1.5f),
            channelIndex = channelIndex,
            startMs = nowMs - startsAtMs,
            endMs = nowMs - startsAtMs
        )
        return true
    }

    /** A key came up. Returns the captured note, or null if none was down. */
    fun noteOff(midi: Int, nowMs: Long): PlayedKey? {
        val started = open.remove(midi) ?: return null
        val done = started.copy(endMs = maxOf(started.startMs, nowMs - startsAtMs))
        finished.add(done)
        return done
    }

    /**
     * Done: close every key still held at [nowMs] and return the whole
     * take in the order it was played. Empty if nothing was played
     * (or Done was tapped during the count-in).
     */
    fun finish(nowMs: Long): List<PlayedKey> {
        for (midi in open.keys.toList()) noteOff(midi, nowMs)
        return finished.sortedWith(compareBy({ it.startMs }, { it.midi }))
    }
}

object SimpleRecord {

    /** Quantize default for Record My Keys: light, feel kept. */
    val DEFAULT_QUANTIZE: QuantizeStrength = QuantizeStrength.LIGHT

    /** Milliseconds one 16th-note step lasts at [bpm]. */
    fun stepDurationMs(bpm: Double): Double =
        15000.0 / Dsp.fin(bpm, 140.0).coerceIn(40.0, 240.0)

    /** Elapsed milliseconds -> elapsed steps (16ths) at [bpm]. */
    fun msToSteps(elapsedMs: Long, bpm: Double): Double =
        elapsedMs.coerceIn(-86400000L, 86400000L) *
            Dsp.fin(bpm, 140.0).coerceIn(40.0, 240.0) / 15000.0

    /** One bar (4 beats) of count-in clicks at [bpm], in milliseconds. */
    fun countInMs(bpm: Double): Long =
        (240000.0 / Dsp.fin(bpm, 140.0).coerceIn(40.0, 240.0)).toLong()

    /** The chart block a note starting at [startStep] shows in. */
    fun blockForStep(startStep: Double): Int =
        floor(Dsp.fin(startStep, 0.0)
            .coerceIn(0.0, GridLength.MAX_STEPS.toDouble())).toInt()

    /**
     * Write a finished take into the pattern as blocks.
     *
     * Each played key becomes one note in its row: start from its
     * played time at [bpm] (plus [startOffsetSteps]), quantised by
     * [strength], length from how long the key was held (at least a
     * quarter step, at most the whole pattern), velocity as played.
     * Notes wrap into the pattern if the take ran longer than it.
     * Playing the same pitch again into the same block of the same
     * take replaces the earlier hit (same rule as overdub passes);
     * different pitches in one block stack as a chord.
     *
     * [TakeMode.LAYER] keeps everything already in the rows.
     * [TakeMode.REPLACE] first clears every existing note in the
     * row(s) this take played into (this pattern only — other rows
     * and other patterns are untouched), then writes the take.
     * Channel settings (volume, pan, shape, sound…) are never touched
     * either way: only notes change.
     *
     * Returns null — changing nothing at all — when there is nothing
     * to write (no notes, or the pattern/rows no longer exist), so an
     * empty Replace take can never clear a row.
     */
    fun applyTake(
        project: Project,
        patternIndex: Int,
        played: List<PlayedKey>,
        bpm: Double,
        mode: TakeMode,
        strength: QuantizeStrength,
        startOffsetSteps: Double,
        takeName: String
    ): TakeResult? {
        val pattern = project.patterns.getOrNull(patternIndex) ?: return null
        val usable = played.filter { it.channelIndex in pattern.channels.indices }
        if (usable.isEmpty()) return null
        val rows = usable.map { it.channelIndex }.toSet()

        val removedNotes = mutableListOf<RemovedNote>()
        val removedLayers = mutableListOf<BeatboxLayer>()
        if (mode == TakeMode.REPLACE) {
            for (row in rows) {
                val channel = pattern.channels[row]
                for (note in channel.notes) {
                    removedNotes.add(RemovedNote(patternIndex, row, note.copy()))
                }
                channel.notes.clear()
            }
            // A layer this Replace emptied everywhere is just a stale
            // empty entry in the Layers list; prune it (Undo puts it
            // back). Layers still holding notes elsewhere, and layers
            // this take never touched, stay exactly as they were.
            val touchedLayerIds = removedNotes.map { it.note.layerId }.toSet()
            val emptied = project.beatboxLayers.filter { layer ->
                layer.id in touchedLayerIds &&
                    Overdub.layerNoteCount(project, layer.id) == 0
            }
            for (layer in emptied) {
                removedLayers.add(layer.copy())
                project.beatboxLayers.remove(layer)
            }
        }

        val layerId = Overdub.beginPass(project, takeName)
        for (key in usable) {
            val startStep = startOffsetSteps + msToSteps(key.startMs.coerceAtLeast(0L), bpm)
            val heldSteps = msToSteps((key.endMs - key.startMs).coerceAtLeast(0L), bpm)
            Overdub.recordNote(
                pattern, key.channelIndex, key.midi, key.velocity,
                startStep, heldSteps, layerId, strength
            )
        }
        return TakeResult(
            layerId = layerId,
            layerName = takeName,
            patternIndex = patternIndex,
            mode = mode,
            notesWritten = Overdub.layerNoteCount(project, layerId),
            channelIndices = rows,
            removedNotes = removedNotes,
            removedLayers = removedLayers
        )
    }

    /**
     * Undo one take: remove its notes (and its layer entry) and, for a
     * Replace take, put back every note it cleared exactly as it was
     * (pitch, block, length, velocity, layer, per-block adjustments)
     * plus any layer entries that were pruned. Notes added by hand
     * after the take are left alone. Returns notes removed.
     */
    fun undoTake(project: Project, take: TakeResult): Int {
        val removed = Overdub.removeLayer(project, take.layerId)
        for (layer in take.removedLayers) {
            if (project.beatboxLayers.none { it.id == layer.id }) {
                project.beatboxLayers.add(layer.copy())
            }
        }
        for (removedNote in take.removedNotes) {
            val channel = project.patterns.getOrNull(removedNote.patternIndex)
                ?.channels?.getOrNull(removedNote.channelIndex) ?: continue
            channel.notes.add(removedNote.note.copy())
        }
        return removed
    }
}

/** What a Record Keys to Grid take did (or plainly did not do). */
class SynthGridTakeResult(
    /** Blocks written (0 = empty take, nothing changed). */
    val notesWritten: Int,
    /** Dedicated synth row the blocks landed on (-1 = empty). */
    val rowIndex: Int,
    /** True when this take created the dedicated row. */
    val createdRow: Boolean,
    /** Row name for plain-words status ("Synth: Cathedral…"). */
    val rowName: String,
    /** Underlying take, so Undo Last Take removes its blocks. */
    val take: TakeResult?
)

/**
 * Record Keys to Grid (Dec 20 2026): synth keys become editable
 * grid blocks on a dedicated row that carries the EXACT patch
 * (encoded on the channel, saved in the project file), so the
 * blocks sound like the synth sound that was played — in
 * playback, mix export and stems — not like a nearest instrument.
 *
 * Plain conflict rules, nothing silent:
 * - Same exact patch again: the same dedicated row is reused and
 *   the take adds on top; blocks already there stay.
 * - A different patch (even a tweaked copy with the same name):
 *   a new dedicated row is made. Existing blocks never change
 *   sound because a later take used another sound.
 * - Empty take: no row is created and nothing changes at all.
 * Timing/quantize are SimpleRecord's: playhead offset + project
 * BPM captured at Record, [QuantizeStrength] as chosen.
 */
object SynthGridRow {

    /**
     * Next auto-name for a synth recording: "Synth Recording 1",
     * "Synth Recording 2", … — always one past the highest
     * number already used, so a new take never overwrites or
     * reuses an old take's name, and nobody is asked to type a
     * name before their recording is saved (Bunny, Dec 20 2026).
     * Both save places share the numbering: synth songs and
     * grid takes pass all their existing names in together.
     */
    fun nextRecordingName(existing: Collection<String>): String {
        var max = 0
        for (name in existing) {
            val m = Regex("^Synth Recording (\\d+)$").matchEntire(name.trim())
            if (m != null) max = maxOf(max, m.groupValues[1].toIntOrNull() ?: 0)
        }
        return "Synth Recording ${max + 1}"
    }

    /** Row name for a patch's dedicated grid row. */
    fun rowNameFor(patch: SynthPatch): String = "Synth: " + patch.name

    /** Index of the row carrying exactly this encoded patch, or -1. */
    fun rowIndexFor(pattern: Pattern, patchData: String): Int =
        pattern.channels.indexOfFirst {
            it.synthPatchData.isNotBlank() && it.synthPatchData == patchData
        }

    /**
     * Write a finished take into the pattern's dedicated synth
     * row for [patch], creating that row only when there is a
     * note to write. [played] channel indexes are ignored: every
     * note lands on the dedicated row.
     */
    @JvmOverloads
    fun applyGridTake(
        project: Project,
        patternIndex: Int,
        played: List<PlayedKey>,
        bpm: Double,
        strength: QuantizeStrength,
        startOffsetSteps: Double,
        patch: SynthPatch,
        takeName: String = "Synth keys to grid"
    ): SynthGridTakeResult {
        val pattern = project.patterns.getOrNull(patternIndex)
        if (pattern == null || played.isEmpty()) {
            return SynthGridTakeResult(0, -1, false, rowNameFor(patch), null)
        }
        val patchData = SynthIO.encodePatch(patch.copy().clampAll())
        var rowIndex = rowIndexFor(pattern, patchData)
        var created = false
        if (rowIndex < 0) {
            var name = rowNameFor(patch)
            if (pattern.channels.any { it.displayName() == name }) {
                var n = 2
                while (pattern.channels.any {
                        it.displayName() == "$name ($n)"
                    }) n++
                name = "$name ($n)"
            }
            val row = Channel(InstrumentId.LEAD).apply {
                this.name = name
                volume = 0.85f
                synthPatchData = patchData
            }
            pattern.channels.add(row)
            rowIndex = pattern.channels.size - 1
            created = true
        }
        val remapped = played.map { it.copy(channelIndex = rowIndex) }
        val take = SimpleRecord.applyTake(
            project, patternIndex, remapped, bpm,
            TakeMode.LAYER, strength, startOffsetSteps,
            takeName
        )
        return SynthGridTakeResult(
            notesWritten = take?.notesWritten ?: 0,
            rowIndex = rowIndex,
            createdRow = created,
            rowName = pattern.channels[rowIndex].displayName(),
            take = take
        )
    }
}
