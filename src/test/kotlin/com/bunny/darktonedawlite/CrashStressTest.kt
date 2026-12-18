package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/** v2.4.5 crash hunt (Bunny Dec 17 2026): dense patterns, long
 * held tones, section loop, many rows, save/load, export — the
 * free product people are using must not crash. */
class CrashStressTest {
    private fun peak(a: FloatArray) = a.maxOfOrNull { abs(it) } ?: 0f
    private fun finite(a: FloatArray) = a.all { it.isFinite() }

    @Test fun denseSixtyRowsHeldTonesLoopRender() {
        val channels = (0 until 60).map { i ->
            Channel.defaultFor(InstrumentId.values()[i % InstrumentId.values().size]).apply {
                name = "Row ${i + 1}"
                for (s in 0 until 64 step 2)
                    notes.add(NoteEvent(s.toDouble(), 1.0, instrument.defaultMidi, 0.7f))
            }
        }.toMutableList()
        // Long held tones on several rows, row sound + synth sounds.
        for ((row, sound) in listOf(0 to "", 1 to SynthPresets.ALL[10].name,
                2 to SynthPresets.ALL[100].name, 3 to SynthPresets.ALL[259].name)) {
            val n = NoteEvent(0.0, 256.0, 45, 0.9f)
            n.heldTone = HeldToneSpec(synthSound = sound, endSemitones = -12.0,
                shape = HeldBendShape.DIP, amountSemitones = 7.0, glideSec = 0.5)
            channels[row].notes.add(n)
        }
        val p = Project("Stress", 140.0)
        p.patterns.clear(); p.patterns.add(Pattern("Stress", 256, channels))
        p.blocks.clear(); p.blocks.add(Block(0, 0))
        VocalGridRows.ensure(p)
        val session = RenderSession(p)
        session.mode = PlayMode.PATTERN
        var heard = 0f
        repeat(400) {
            val block = session.renderBlock(4096)
            assertTrue(finite(block)); heard = maxOf(heard, peak(block))
        }
        assertTrue("dense render audible", heard > 0.01f)
        // Save/load roundtrip keeps everything, renders again.
        val loaded = ProjectIO.load(ProjectIO.save(p))
        assertEquals(60, loaded.patterns[0].channels.size)
        assertEquals(ProjectIO.save(p), ProjectIO.save(loaded))
        val mix = Engine.renderProject(loaded, emptyMap(), emptyMap(), emptyMap(), emptyMap())
        assertTrue(finite(mix)); assertTrue(peak(mix) > 0.01f)
        assertTrue(WavIO.write(mix).isNotEmpty())
        assertTrue(MidiExport.exportPattern(loaded, 0).isNotEmpty())
    }

    @Test fun everySynthSoundHeldBriefly() {
        for (patch in SynthPresets.ALL) {
            val p = Project("H", 120.0)
            p.patterns.clear()
            p.patterns.add(Pattern("H", 16, mutableListOf(
                Channel.defaultFor(InstrumentId.values()[0]))))
            p.blocks.clear(); p.blocks.add(Block(0, 0))
            VocalGridRows.ensure(p)
            val n = NoteEvent(0.0, 16.0, 50, 0.9f)
            n.heldTone = HeldToneSpec(synthSound = patch.name, endSemitones = 5.0)
            p.patterns[0].channels[0].notes.add(n)
            val s = RenderSession(p); s.mode = PlayMode.PATTERN
            val block = s.renderBlock(8192)
            assertTrue(patch.name, finite(block))
        }
    }
}
