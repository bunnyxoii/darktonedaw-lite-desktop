package com.bunny.darktonedawlite.engine

import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Standard MIDI File export, written from scratch (pure Kotlin).
 *
 * Format 1: a conductor track (name, tempo, 4/4) plus one track per
 * channel row that has notes (as many rows as the song has — no row
 * limit; duplicate instruments get
 * their own tracks). PPQ 480, one 16th-note step = 120 ticks.
 * Drums go on MIDI channel 10 with General-MIDI-style drum notes;
 * melodic rows get MIDI channels in turn (skipping 10) and a generic
 * program number so other music makers open the file sounding roughly right.
 *
 * Shape Sound / per-block pitch is written into the notes themselves
 * (rounded to the nearest semitone) for melodic rows; drum rows keep
 * their drum note, because changing it would change the drum. Block
 * volume becomes velocity, block length becomes note length, pan and
 * brightness/resonance become standard controllers. Distortion has no
 * standard MIDI meaning, so it does not travel in MIDI — export WAV or
 * stems to keep the exact sound. Vocal clips are audio, not MIDI.
 *
 * Held Tones (v2.4.4) export as one long note plus real pitch-bend
 * events following the bend shape (bend range set to +/-24 semitones
 * with the standard RPN, bend sampled every half step, centred again
 * after the note). The note itself is the start pitch.
 */
object MidiExport {

    const val PPQ = 480
    const val TICKS_PER_STEP = PPQ / 4   // 120

    private class Event(val tick: Long, val order: Int, val bytes: ByteArray)

    private class RowTrack(
        val rowIndex: Int,
        val channel: Channel,
        val notes: MutableList<Pair<Long, NoteEvent>> = mutableListOf()
    )

    private fun program(inst: InstrumentId): Int = when (inst.category) {
        InstrumentCategory.BASS -> 38
        InstrumentCategory.LEADS -> 81
        InstrumentCategory.PADS -> if (inst == InstrumentId.CHOIR ||
            inst == InstrumentId.CATHEDRAL_CHOIR) 52 else 89
        InstrumentCategory.PLUCKS -> 46
        InstrumentCategory.GUITAR -> 30
        InstrumentCategory.KEYS -> when (inst) {
            InstrumentId.CHURCH_ORGAN -> 19
            InstrumentId.DRAWBAR_ORGAN -> 16
            InstrumentId.RHODES -> 4
            InstrumentId.HARPSICHORD -> 6
            else -> 0
        }
        InstrumentCategory.FX -> 95
        InstrumentCategory.DRUMS -> 0
        InstrumentCategory.HELLEKTRO -> if (inst.isBassLike) 38 else 81
    }

    private fun drumNote(inst: InstrumentId, midi: Int): Int = when (inst) {
        InstrumentId.KICK, InstrumentId.EBM_KICK, InstrumentId.GABBER_KICK,
        InstrumentId.INDUSTRIAL_KICK, InstrumentId.HK_KICK -> 36
        InstrumentId.SNARE, InstrumentId.STEEL_SNARE -> 38
        InstrumentId.HAT, InstrumentId.TICK_HAT -> if (midi == 46) 46 else 42
        InstrumentId.OPEN_HAT -> 46
        InstrumentId.CLAP, InstrumentId.SNAP_CLAP -> 39
        InstrumentId.RIDE -> 51
        InstrumentId.CRASH -> 49
        InstrumentId.LOW_TOM -> 45
        InstrumentId.HIGH_TOM -> 50
        InstrumentId.RIM -> 37
        InstrumentId.SHAKER -> 70
        else -> 56   // pipe / anvil / chain / sweep: cowbell-ish metal
    }

    /** Notes that would actually be written (finite, on the grid). */
    fun exportableSongNotes(project: Project): Int {
        var n = 0
        for (block in project.blocks) {
            val pattern = project.patterns.getOrNull(block.patternIndex) ?: continue
            for (channel in pattern.channels) for (note in channel.notes) {
                if (note.startStep.isFinite() && note.startStep >= 0 &&
                    note.startStep < pattern.lengthSteps) n++
            }
        }
        return n
    }

    fun exportablePatternNotes(project: Project, patternIndex: Int): Int {
        val pattern = project.patterns.getOrNull(patternIndex) ?: return 0
        var n = 0
        for (channel in pattern.channels) for (note in channel.notes) {
            if (note.startStep.isFinite() && note.startStep >= 0 &&
                note.startStep < pattern.lengthSteps) n++
        }
        return n
    }

    /** Full song: every block, in place, one track per channel row. */
    fun exportSong(project: Project): ByteArray {
        val rows = LinkedHashMap<Int, RowTrack>()
        for (block in project.blocks) {
            val pattern = project.patterns.getOrNull(block.patternIndex) ?: continue
            val blockTick = block.startBar.coerceIn(0, 1024).toLong() *
                STEPS_PER_BAR * TICKS_PER_STEP
            for ((rowIndex, channel) in pattern.channels.withIndex()) {
                if (channel.notes.isEmpty()) continue
                val row = rows.getOrPut(rowIndex) { RowTrack(rowIndex, channel) }
                for (note in channel.notes) {
                    // Kept-but-past-the-grid notes do not play, so
                    // they do not export either (see Engine).
                    if (!note.startStep.isFinite() || note.startStep < 0 ||
                        note.startStep >= pattern.lengthSteps) continue
                    row.notes.add(
                        (blockTick + (note.startStep * TICKS_PER_STEP).roundToLong()) to note)
                }
            }
        }
        return buildFile(project.name, project.bpm, rows.values.toList())
    }

    /** A single pattern, as written (not looped). */
    fun exportPattern(project: Project, patternIndex: Int): ByteArray {
        val pattern = project.patterns.getOrNull(patternIndex)
            ?: throw IllegalArgumentException("No pattern at index $patternIndex")
        val rows = mutableListOf<RowTrack>()
        for ((rowIndex, channel) in pattern.channels.withIndex()) {
            if (channel.notes.isEmpty()) continue
            val row = RowTrack(rowIndex, channel)
            for (note in channel.notes) {
                if (!note.startStep.isFinite() || note.startStep < 0 ||
                    note.startStep >= pattern.lengthSteps) continue
                row.notes.add(((note.startStep * TICKS_PER_STEP).roundToLong()) to note)
            }
            rows.add(row)
        }
        return buildFile(pattern.name, project.bpm, rows)
    }

    private fun buildFile(title: String, bpm: Double, rows: List<RowTrack>): ByteArray {
        val out = ByteSink()
        out.ascii("MThd")
        out.int32(6)
        out.int16(1)
        out.int16(1 + rows.size)
        out.int16(PPQ)

        val conductor = ArrayList<Event>()
        conductor.add(Event(0, 0, metaText(0x03, title)))
        val safeBpm = if (bpm.isFinite()) bpm else 140.0
        val microsPerQuarter = (60_000_000.0 / safeBpm.coerceIn(20.0, 400.0)).roundToInt()
        conductor.add(Event(0, 1, byteArrayOf(
            0xFF.toByte(), 0x51, 0x03,
            ((microsPerQuarter shr 16) and 0xFF).toByte(),
            ((microsPerQuarter shr 8) and 0xFF).toByte(),
            (microsPerQuarter and 0xFF).toByte()
        )))
        conductor.add(Event(0, 2, byteArrayOf(
            0xFF.toByte(), 0x58, 0x04, 0x04, 0x02, 0x18, 0x08)))
        writeTrack(out, conductor)

        var nextMelodicChannel = 0
        for (row in rows) {
            val channel = row.channel
            val inst = channel.instrument
            // MIDI itself has only 16 channels (10 = drums), so with more
            // than 15 melodic rows the channel numbers cycle round again
            // (skipping the drum channel) while every row keeps its own
            // track in the file.
            val ch = if (inst.isDrum) 9 else {
                val c = nextMelodicChannel
                nextMelodicChannel++
                if (nextMelodicChannel == 9) nextMelodicChannel++
                if (nextMelodicChannel >= 16) nextMelodicChannel = 0
                c
            }
            val events = ArrayList<Event>()
            events.add(Event(0, 0, metaText(0x03,
                "${row.rowIndex + 1}. ${channel.displayName()}")))
            if (!inst.isDrum) {
                events.add(Event(0, 1, byteArrayOf(
                    (0xC0 or ch).toByte(), program(inst).toByte())))
            }
            fun fin(v: Float, d: Float) = if (v.isFinite()) v else d
            val vol = (fin(channel.volume, 0.85f).coerceIn(0f, 1f) * 127).roundToInt()
            val pan = ((fin(channel.pan, 0f).coerceIn(-1f, 1f) + 1f) * 63.5f).roundToInt()
            events.add(Event(0, 2, byteArrayOf((0xB0 or ch).toByte(), 7, vol.toByte())))
            events.add(Event(0, 3, byteArrayOf((0xB0 or ch).toByte(), 10, pan.toByte())))
            // Brightness (CC74) from cutoff+tone, resonance (CC71).
            val bright = ((fin(channel.cutoff, 0.75f) +
                fin(channel.shape.tone, 0f) * 0.4f)
                .coerceIn(0f, 1f) * 127).roundToInt()
            events.add(Event(0, 4, byteArrayOf((0xB0 or ch).toByte(), 74, bright.toByte())))
            val reso = (fin(channel.shape.resonance, 0.25f).coerceIn(0f, 1f) * 127).roundToInt()
            events.add(Event(0, 4, byteArrayOf((0xB0 or ch).toByte(), 71, reso.toByte())))
            val reverb = (fin(channel.reverbSend, 0f).coerceIn(0f, 1f) * 127).roundToInt()
            events.add(Event(0, 4, byteArrayOf((0xB0 or ch).toByte(), 91, reverb.toByte())))
            val chorus = (fin(channel.chorusSend, 0f).coerceIn(0f, 1f) * 127).roundToInt()
            events.add(Event(0, 4, byteArrayOf((0xB0 or ch).toByte(), 93, chorus.toByte())))

            val pitchOffset = channel.shape.pitchOffset()
            val pitchShift = (if (pitchOffset.isFinite()) pitchOffset else 0.0)
                .coerceIn(-48.0, 48.0).roundToInt()
            val sorted = row.notes.sortedBy { it.first }
            val nextOnSamePitch = HashMap<Int, Long>()
            val prepared = ArrayList<Triple<Long, Long, NoteEvent>>()
            for (i in sorted.indices.reversed()) {
                val (tick, note) = sorted[i]
                fun finD(v: Double, d: Double) = if (v.isFinite()) v else d
                val pitch = if (inst.isDrum) drumNote(inst, note.midi)
                    else (note.midi.coerceIn(0, 127) + pitchShift +
                        finD(note.blockPitch, 0.0).coerceIn(-24.0, 24.0).roundToInt())
                        .coerceIn(0, 127)
                var dur = (finD(note.lengthSteps, 1.0).coerceIn(0.0, 8192.0) *
                    finD(note.blockLength, 1.0).coerceIn(0.05, 8.0) *
                    TICKS_PER_STEP).roundToLong().coerceIn(30, 8192L * TICKS_PER_STEP)
                val held = note.heldTone?.takeIf { it.enabled }
                if (inst.isDrum && held == null) {
                    dur = minOf(dur, TICKS_PER_STEP.toLong())
                }
                val next = nextOnSamePitch[pitch]
                if (next != null && tick + dur > next) dur = maxOf(1, next - tick)
                nextOnSamePitch[pitch] = tick
                prepared.add(Triple(tick, dur, note))
            }
            var bendRangeSet = false
            for ((tick, dur, note) in prepared) {
                val held = note.heldTone?.takeIf { it.enabled }
                fun finD(v: Double, d: Double) = if (v.isFinite()) v else d
                val pitch = if (inst.isDrum && held == null) {
                    drumNote(inst, note.midi)
                } else {
                    (note.midi.coerceIn(0, 127) + pitchShift +
                        finD(note.blockPitch, 0.0).coerceIn(-24.0, 24.0).roundToInt() +
                        finD(held?.startSemitones ?: 0.0, 0.0)
                            .coerceIn(-24.0, 24.0).roundToInt())
                        .coerceIn(0, 127)
                }
                if (note.blockPan.isFinite() && note.blockPan != 0f) {
                    val blockPan = (((fin(channel.pan, 0f) + note.blockPan)
                        .coerceIn(-1f, 1f) + 1f) * 63.5f).roundToInt()
                    events.add(Event(tick, 8, byteArrayOf(
                        (0xB0 or ch).toByte(), 10, blockPan.toByte())))
                }
                val vel = (fin(note.velocity, 0.9f).coerceIn(0.01f, 1f) * 127)
                    .roundToInt().coerceIn(1, 127)
                if (held != null && !bendRangeSet) {
                    // Pitch bend range +/-24 semitones (RPN 0,0).
                    bendRangeSet = true
                    for ((cc, v) in listOf(101 to 0, 100 to 0, 6 to 24, 38 to 0)) {
                        events.add(Event(tick, 6, byteArrayOf(
                            (0xB0 or ch).toByte(), cc.toByte(), v.toByte())))
                    }
                }
                events.add(Event(tick, 10, byteArrayOf(
                    (0x90 or ch).toByte(), pitch.toByte(), vel.toByte())))
                if (held != null) {
                    // Bend follows the shape, sampled every half step.
                    val steps = maxOf(2, (dur / (TICKS_PER_STEP / 2)).toInt())
                        .coerceAtMost(4096)
                    for (i in 0..steps) {
                        val frac = i.toDouble() / steps
                        val semisRaw = HeldTone.pitchAt(held, frac) -
                            finD(held.startSemitones, 0.0)
                                .coerceIn(-24.0, 24.0).roundToInt()
                        val semis = finD(semisRaw, 0.0).coerceIn(-24.0, 24.0)
                        val bend = (8192 + (semis / 24.0 * 8192)
                            .roundToInt()).coerceIn(0, 16383)
                        events.add(Event(
                            tick + (dur * frac).roundToLong(), 7,
                            byteArrayOf((0xE0 or ch).toByte(),
                                (bend and 0x7F).toByte(),
                                ((bend shr 7) and 0x7F).toByte())))
                    }
                    // Centre the bend again after the note ends.
                    events.add(Event(tick + dur, 6, byteArrayOf(
                        (0xE0 or ch).toByte(), 0x00, 0x40)))
                }
                events.add(Event(tick + dur, 5, byteArrayOf(
                    (0x80 or ch).toByte(), pitch.toByte(), 0x40)))
            }
            writeTrack(out, events)
        }
        return out.toByteArray()
    }

    private fun metaText(type: Int, text: String): ByteArray {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val sink = ByteSink()
        sink.byte(0xFF); sink.byte(type); sink.vlq(bytes.size.toLong()); sink.bytes(bytes)
        return sink.toByteArray()
    }

    private fun writeTrack(out: ByteSink, events: List<Event>) {
        val sorted = events.sortedWith(compareBy({ it.tick }, { it.order }))
        val body = ByteSink()
        var lastTick = 0L
        for (e in sorted) {
            body.vlq(maxOf(0, e.tick - lastTick))
            body.bytes(e.bytes)
            lastTick = e.tick
        }
        body.vlq(0)
        body.bytes(byteArrayOf(0xFF.toByte(), 0x2F, 0x00)) // end of track
        out.ascii("MTrk")
        out.int32(body.size)
        out.bytes(body.toByteArray())
    }

    private class ByteSink {
        private var buf = ByteArray(1024)
        var size = 0
            private set

        private fun ensure(n: Int) {
            if (size + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + n))
        }

        fun byte(v: Int) { ensure(1); buf[size++] = v.toByte() }
        fun bytes(b: ByteArray) { ensure(b.size); b.copyInto(buf, size); size += b.size }
        fun ascii(s: String) { for (c in s) byte(c.code) }
        fun int16(v: Int) { byte(v shr 8); byte(v) }
        fun int32(v: Int) { byte(v shr 24); byte(v shr 16); byte(v shr 8); byte(v) }

        fun vlq(value: Long) {
            var v = value
            val stack = IntArray(8)
            var n = 0
            stack[n++] = (v and 0x7F).toInt()
            v = v shr 7
            while (v > 0) {
                stack[n++] = ((v and 0x7F) or 0x80).toInt()
                v = v shr 7
            }
            for (i in n - 1 downTo 0) byte(stack[i])
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)
    }

    // -- Minimal reader, for verifying our own exports (and UI sanity checks).

    data class MidiInfo(
        val format: Int,
        val trackCount: Int,
        val ppq: Int,
        val noteOnCount: Int,
        val tempoBpm: Double,
        val trackNames: List<String>
    )

    fun readInfo(bytes: ByteArray): MidiInfo {
        require(bytes.size >= 14) { "Too small to be a MIDI file" }
        fun asciiAt(o: Int, n: Int) = String(bytes, o, n, Charsets.US_ASCII)
        fun u16(o: Int) = ((bytes[o].toInt() and 0xFF) shl 8) or (bytes[o + 1].toInt() and 0xFF)
        fun u32(o: Int) = ((bytes[o].toInt() and 0xFF) shl 24) or
            ((bytes[o + 1].toInt() and 0xFF) shl 16) or
            ((bytes[o + 2].toInt() and 0xFF) shl 8) or (bytes[o + 3].toInt() and 0xFF)
        require(asciiAt(0, 4) == "MThd") { "Missing MThd header" }
        val format = u16(8)
        val trackCount = u16(10)
        val ppq = u16(12)
        var pos = 8 + u32(4)
        var noteOns = 0
        var tempoBpm = 0.0
        val names = ArrayList<String>()
        var tracksSeen = 0
        while (pos + 8 <= bytes.size && tracksSeen < trackCount) {
            require(asciiAt(pos, 4) == "MTrk") { "Missing MTrk at $pos" }
            val len = u32(pos + 4)
            var p = pos + 8
            val end = minOf(bytes.size, p + len)
            var runningStatus = 0
            while (p < end) {
                // delta time VLQ
                while (p < end && (bytes[p].toInt() and 0x80) != 0) p++
                p++
                if (p >= end) break
                var status = bytes[p].toInt() and 0xFF
                if (status < 0x80) {
                    status = runningStatus
                } else {
                    p++
                    if (status < 0xF0) runningStatus = status
                }
                when {
                    status == 0xFF -> {
                        val type = bytes[p].toInt() and 0xFF; p++
                        var metaLen = 0
                        while (true) {
                            val b = bytes[p].toInt() and 0xFF; p++
                            metaLen = (metaLen shl 7) or (b and 0x7F)
                            if (b and 0x80 == 0) break
                        }
                        if (type == 0x51 && metaLen == 3) {
                            val micros = ((bytes[p].toInt() and 0xFF) shl 16) or
                                ((bytes[p + 1].toInt() and 0xFF) shl 8) or
                                (bytes[p + 2].toInt() and 0xFF)
                            if (micros > 0) tempoBpm = 60_000_000.0 / micros
                        }
                        if (type == 0x03) {
                            names.add(String(bytes, p, metaLen, Charsets.UTF_8))
                        }
                        p += metaLen
                    }
                    status == 0xF0 || status == 0xF7 -> {
                        var sysexLen = 0
                        while (true) {
                            val b = bytes[p].toInt() and 0xFF; p++
                            sysexLen = (sysexLen shl 7) or (b and 0x7F)
                            if (b and 0x80 == 0) break
                        }
                        p += sysexLen
                    }
                    else -> {
                        val kind = status and 0xF0
                        val dataBytes = if (kind == 0xC0 || kind == 0xD0) 1 else 2
                        if (kind == 0x90 && p + 1 < end && bytes[p + 1].toInt() != 0) noteOns++
                        p += dataBytes
                    }
                }
            }
            tracksSeen++
            pos = end
        }
        return MidiInfo(format, trackCount, ppq, noteOns, tempoBpm, names)
    }
}
