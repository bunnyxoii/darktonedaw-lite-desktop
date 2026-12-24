package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.sin

/**
 * v2.4.6 resource guards (Bunny Dec 18 2026): a long session
 * and a complex long song must not pile up until the app dies.
 * Same family as the DarkFamiliar metal crash, plus complex
 * long songs: many rows/sections/held tones/vocals/synth,
 * sustained playback, repeated edits and sound changes.
 */
class ResourceGuardTest {
    private fun peak(a: FloatArray) = a.maxOfOrNull { abs(it) } ?: 0f
    private fun finite(a: FloatArray) = a.all { it.isFinite() }

    @Test fun undoSnapshotsCappedBySizeAndCount() {
        val stack = ArrayDeque<String>()
        val big = "x".repeat(4 * 1024 * 1024)
        repeat(60) { stack.push(big); UndoGuard.trim(stack) }
        assertTrue("total capped", UndoGuard.totalChars(stack) <= UndoGuard.MAX_CHARS)
        assertTrue("newest kept", stack.size >= UndoGuard.KEEP_AT_LEAST)
        // Small song: all 60 kept.
        val small = ArrayDeque<String>()
        repeat(60) { small.push("song$it"); UndoGuard.trim(small) }
        assertEquals(60, small.size)
        repeat(10) { small.push("more$it"); UndoGuard.trim(small) }
        assertEquals(UndoGuard.MAX_COUNT, small.size)
        assertEquals("more9", small.peek())
    }

    @Test fun audioCachesBounded() {
        val cache = BoundedAudioCache(4, 1000)
        repeat(50) { i -> cache.getOrPut("k$i") { FloatArray(300) } }
        assertTrue(cache.size <= 4)
        assertTrue(cache.totalFloats <= 1000)
        // One oversize render is used once, never kept.
        val huge = cache.getOrPut("huge") { FloatArray(5000) }
        assertEquals(5000, huge.size)
        assertTrue(cache.totalFloats <= 1000)
        cache.clear()
        assertEquals(0, cache.size)
    }

    @Test fun synthPlaybackQueueKeepsEverySound() {
        // v3.36: no dropping cap — every queued sound plays,
        // gain staging keeps the sum clean.
        val session = RenderSession(Project())
        repeat(100) { session.queueSynthBuffer(FloatArray(9600) { 0.1f }, loop = true) }
        assertEquals(100, session.synthPlaybackCount())
        val block = session.renderBlock(1024)
        assertTrue(finite(block))
        assertTrue("clean peak ${peak(block)}", peak(block) <= 0.9901f)
    }

    @Test fun denseMetalVoicesAllSound() {
        // 30 rows, same-note 16ths with long tails: every note
        // sounds (v3.36, no choke/steal), internal quality
        // thins under the stack instead.
        val p = Project(); p.bpm = 180.0
        val channels = (0 until 30).map { r ->
            Channel.defaultFor(InstrumentId.values()[r % InstrumentId.values().size]).apply {
                for (s in 0 until 64) notes.add(
                    NoteEvent(s.toDouble(), 4.0, instrument.defaultMidi, 0.9f))
            }
        }.toMutableList()
        p.patterns.clear(); p.patterns.add(Pattern("Metal", 64, channels))
        p.blocks.clear(); p.blocks.add(Block(0, 0))
        VocalGridRows.ensure(p)
        val session = RenderSession(p)
        session.mode = PlayMode.PATTERN
        session.livePlayback = true
        var heard = 0f
        repeat(500) {
            val block = session.renderBlock(1024)
            assertTrue(finite(block))
            assertTrue("voices bounded", session.voiceCount() <=
                RenderSession.MAX_VOICES)
            heard = maxOf(heard, peak(block))
        }
        assertTrue("audible", heard > 0.01f)
        assertTrue(session.voiceCap in 12..RenderSession.MAX_VOICES)
    }

    /** Complex long song builder: patterns x rows x steps, blocks,
     *  sections, automation, held tones, vocal blocks. */
    private fun longSong(): Pair<Project, Map<String, FloatArray>> {
        val p = Project(); p.name = "Long"; p.bpm = 150.0
        p.patterns.clear(); p.blocks.clear()
        val ids = InstrumentId.values()
        for (pat in 0 until 8) {
            val channels = (0 until 40).map { r ->
                Channel.defaultFor(ids[(r + pat) % ids.size]).apply {
                    name = "Row$r"
                    for (s in 0 until 256 step 2) notes.add(
                        NoteEvent(s.toDouble(), 1.0, instrument.defaultMidi, 0.7f))
                }
            }.toMutableList()
            val heldSynth = NoteEvent(0.0, 256.0, 45, 0.9f)
            heldSynth.heldTone = HeldToneSpec(
                synthSound = "Dark Pad", endSemitones = -2.0,
                shape = HeldBendShape.CURVE, amountSemitones = -2.0,
                attackSec = 1.2, releaseSec = 1.5, sustainLevel = 0.9f, glideSec = 0.4)
            channels[1].notes.add(heldSynth)
            val heldRow = NoteEvent(0.0, 256.0, 38, 0.9f)
            heldRow.heldTone = HeldToneSpec(endSemitones = 5.0)
            channels[2].notes.add(heldRow)
            p.patterns.add(Pattern("P$pat", 256, channels))
        }
        for (b in 0 until 64) p.blocks.add(Block(b * 16, b % 8))
        for (sec in 0 until 16) p.sections.add(SectionLabel(sec * 64, "Section $sec"))
        p.automation.add(AutomationLane(0, "volume",
            mutableListOf(AutoPoint(0.0, 0.8f), AutoPoint(4096.0, 1.0f))))
        p.automation.add(AutomationLane(1, "distortion",
            mutableListOf(AutoPoint(0.0, 0.2f), AutoPoint(8192.0, 0.7f))))
        VocalGridRows.ensure(p)
        val tone = FloatArray(48000 * 4) {
            (sin(2 * Math.PI * 220 * it / 48000.0) * 0.4).toFloat()
        }
        for (v in 0 until 60) {
            val vc = VocalClip("v.wav", 0, VocalPreset.CLEAN)
            vc.durationSteps = 64.0
            p.vocalClips.add(vc)
            VocalGridRows.moveBlock(p, vc, v % 3, v * 64.0)
        }
        return p to mapOf("v.wav" to tone)
    }

    @Test fun complexLongSongSustainedPlayback() {
        val (p, voc) = longSong()
        val session = RenderSession(p, voc, emptyMap(), emptyMap())
        session.mode = PlayMode.SONG
        session.loopSong = true
        session.livePlayback = true
        session.seekStep(0.0)
        var heard = 0f
        val t0 = System.nanoTime()
        // ~13 seconds of sustained playback in realtime blocks,
        // then jump deep into the song and keep going.
        repeat(600) {
            val block = session.renderBlock(1024)
            assertTrue(finite(block))
            assertTrue(session.voiceCount() <= RenderSession.MAX_VOICES)
            heard = maxOf(heard, peak(block))
        }
        session.seekStep(12000.0)
        repeat(300) {
            val block = session.renderBlock(1024)
            assertTrue(finite(block))
            heard = maxOf(heard, peak(block))
        }
        val ms = (System.nanoTime() - t0) / 1e6
        println("longSong900blocksMs=$ms avgBlockMs=${ms / 900}")
        assertTrue("audible", heard > 0.01f)
        // Save/load exact at this size, undo snapshot bounded.
        val json = ProjectIO.save(p)
        assertEquals(json, ProjectIO.save(ProjectIO.load(json)))
        val stack = ArrayDeque<String>()
        repeat(60) { stack.push(json); UndoGuard.trim(stack) }
        assertTrue(UndoGuard.totalChars(stack) <=
            maxOf(UndoGuard.MAX_CHARS.toLong(),
                UndoGuard.KEEP_AT_LEAST.toLong() * json.length))
    }

    @Test fun repeatedEditsAndSoundChangesStayBounded() {
        // Her session shape: swap instruments, change sounds per
        // block, change the whole grid's sound, repeat — with
        // playback between rounds. Project must not grow.
        val (p, voc) = longSong()
        val patternCount = p.patterns.size
        val noteCount = p.patterns.sumOf { pat -> pat.channels.sumOf { it.notes.size } }
        val session = RenderSession(p, voc, emptyMap(), emptyMap())
        session.mode = PlayMode.PATTERN
        session.livePlayback = true
        val undo = ArrayDeque<String>()
        val ids = InstrumentId.values()
        repeat(10) { round ->
            undo.push(ProjectIO.save(p)); UndoGuard.trim(undo)
            val pat = p.patterns[round % p.patterns.size]
            for ((i, ch) in pat.channels.withIndex()) {
                ch.instrument = ids[(i + round * 7) % ids.size]
                ch.shape.distortion = (round % 10) / 10f
                ch.shape.tone = ((round % 5) - 2) / 2f
                for (n in ch.notes) {
                    n.blockDistortion = (round % 8) / 8f
                    n.blockTone = ((round % 3) - 1).toFloat()
                    n.blockPitch = (round % 5 - 2).toDouble()
                }
            }
            session.patternIndex = round % p.patterns.size
            session.seekStep(0.0)
            repeat(60) {
                val block = session.renderBlock(1024)
                assertTrue(finite(block))
            }
        }
        assertEquals(patternCount, p.patterns.size)
        assertEquals(noteCount,
            p.patterns.sumOf { pat -> pat.channels.sumOf { it.notes.size } })
        assertTrue(UndoGuard.totalChars(undo) <= UndoGuard.MAX_CHARS)
    }

    @Test fun longSynthHeldToneDoesNotBlockLivePlayback() {
        val p = Project(); p.bpm = 120.0
        val ch = Channel.defaultFor(InstrumentId.values()[0])
        val n = NoteEvent(0.0, 1024.0, 45, 0.9f)
        n.heldTone = HeldToneSpec(synthSound = "Dark Pad", endSemitones = -12.0)
        ch.notes.add(n)
        p.patterns.clear()
        p.patterns.add(Pattern("H", 1024, mutableListOf(ch)))
        p.blocks.clear(); p.blocks.add(Block(0, 0))
        VocalGridRows.ensure(p)
        val session = RenderSession(p)
        session.mode = PlayMode.PATTERN
        session.livePlayback = true
        session.seekStep(0.0)
        val t0 = System.nanoTime()
        var heard = 0f
        repeat(50) {
            val block = session.renderBlock(1024)
            assertTrue(finite(block))
            heard = maxOf(heard, peak(block))
        }
        val ms = (System.nanoTime() - t0) / 1e6
        println("liveLongHeld50blocksMs=$ms")
        assertTrue("audio thread not frozen rendering the tone", ms < 5000)
        // It lands when ready and sounds.
        val deadline = System.currentTimeMillis() + 30000
        while (heard <= 0.001f && System.currentTimeMillis() < deadline) {
            val block = session.renderBlock(4096)
            assertTrue(finite(block))
            heard = maxOf(heard, peak(block))
            if (heard <= 0.001f) Thread.sleep(50)
        }
        assertTrue("held tone audible once rendered", heard > 0.001f)
        // Offline stays exact/synchronous.
        val mix = Engine.renderProject(p, emptyMap(), emptyMap(), emptyMap(), emptyMap())
        assertTrue(finite(mix)); assertTrue(peak(mix) > 0.001f)
    }

    @Test fun denseSynthSongRendersFinite() {
        // All 260 sounds exist; a dense synth song with chord/arp
        // expansion renders finite, and every sound renders a
        // short note finite.
        assertEquals(260, SynthPresets.ALL.size)
        for (patch in SynthPresets.ALL) {
            val song = SynthSong(patch.name, patch,
                mutableListOf(SynthNote(60, 0.0, 4.0, 0.9f)), 140.0, 16)
            val audio = DesktopSynth.renderSong(song, 140.0)
            assertTrue(patch.name, finite(audio))
        }
        val dense = SynthSong("Dense", SynthPresets.ALL[100],
            (0 until 512).map { SynthNote(36 + it % 36, it.toDouble(), 8.0, 0.9f) }
                .toMutableList(), 180.0, 512)
        val audio = DesktopSynth.renderSong(dense, 180.0)
        assertTrue(finite(audio)); assertTrue(peak(audio) > 0.001f)
    }
}
