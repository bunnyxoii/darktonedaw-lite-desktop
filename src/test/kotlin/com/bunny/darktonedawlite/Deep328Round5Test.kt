package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

/**
 * Deep 3.28 hunt, round 5: 400-op storm with periodic
 * save/load/render, user presets/sounds in project, sections,
 * stems zip roundtrip, playlist gaps.
 */
class Deep328Round5Test {

    private fun finite(name: String, a: FloatArray) {
        for (s in a) assertTrue("$name non-finite", s.isFinite())
    }

    @Test fun opStormSaveLoadRender() {
        val rnd = Random(328)
        val p = Project(); p.bpm = 140.0
        VocalGridRows.ensure(p)
        val pat = p.patterns[0]; pat.lengthSteps = 64
        p.blocks.add(Block(0, 0)); p.blocks.add(Block(0, 4))
        val vc = VocalClip("v.wav", 0, VocalPreset.CLEAN)
        vc.durationSteps = 64.0; p.vocalClips.add(vc)
        val audio = mapOf("v.wav" to FloatArray(48000 * 4) {
            (sin(it * 0.04) * 0.3).toFloat()
        })
        repeat(400) { op ->
            val ch = pat.channels[rnd.nextInt(pat.channels.size)]
            when (rnd.nextInt(10)) {
                0 -> ch.notes.add(NoteEvent(rnd.nextInt(64).toDouble(), 1.0,
                    rnd.nextInt(36, 84), rnd.nextFloat()))
                1 -> if (ch.notes.isNotEmpty())
                    ch.notes.removeAt(rnd.nextInt(ch.notes.size))
                2 -> ch.volume = rnd.nextFloat() * 1.5f
                3 -> ch.pan = rnd.nextFloat() * 2f - 1f
                4 -> StudioTools.applyGroove(pat, rnd.nextFloat() * 0.6f,
                    rnd.nextFloat(), op)
                5 -> GridDrag.moveMusicBlock(p, 0,
                    pat.channels.indexOf(ch),
                    ch.notes.firstOrNull() ?: NoteEvent(0.0, 1.0, 36, 1f),
                    rnd.nextInt(pat.channels.size), rnd.nextInt(64))
                6 -> VocalStack.addPreset(p.vocalTracks[0],
                    VocalPreset.values()[rnd.nextInt(VocalPreset.values().size)])
                7 -> p.bpm = 60.0 + rnd.nextInt(180)
                8 -> ch.shape.tone = rnd.nextFloat() * 2f - 1f
                else -> ch.mute = rnd.nextBoolean()
            }
            if (op % 50 == 49) {
                val saved = ProjectIO.save(p)
                assertEquals("storm save/load op $op", saved,
                    ProjectIO.save(ProjectIO.load(saved)))
                finite("storm render op $op",
                    Renderer.renderRange(p, 0.0, 24000, audio))
            }
        }
        val saved = ProjectIO.save(p)
        assertEquals(saved, ProjectIO.save(ProjectIO.load(saved)))
        finite("storm final", Engine.renderProject(p, audio))
    }

    @Test fun userPresetsSoundsSectionsStemsZip() {
        val p = Project(); p.bpm = 120.0
        VocalGridRows.ensure(p)
        val pat = p.patterns[0]; pat.lengthSteps = 64
        pat.channels.first { it.instrument == InstrumentId.KICK }
            .notes.add(NoteEvent(0.0, 1.0, 36, 1f))
        p.blocks.add(Block(0, 0)); p.blocks.add(Block(0, 8)) // gap bars 4-7
        p.sections.add(SectionLabel(0, "Intro"))
        p.sections.add(SectionLabel(8, "Drop 🦇"))
        val user = UserVocalPreset("My Voice 🦇", VocalPreset.CLASSIC_HELLEKTRO,
            VocalChain.paramsFor(VocalPreset.CLASSIC_HELLEKTRO))
        p.userVocalPresets.add(user)
        val saved = ProjectIO.save(p)
        val loaded = ProjectIO.load(saved)
        assertEquals(saved, ProjectIO.save(loaded))
        assertEquals(2, loaded.sections.size)
        assertEquals("My Voice 🦇", loaded.userVocalPresets[0].name)
        // Gap is silent-ish, drop sounds.
        val mix = Engine.renderProject(p, emptyMap())
        finite("gap song", mix)
        fun rms(fromSec: Double, toSec: Double): Double {
            val from = (fromSec * 48000).toInt() * 2
            val to = minOf(mix.size, (toSec * 48000).toInt() * 2)
            var s = 0.0
            for (i in from until to) s += mix[i].toDouble() * mix[i]
            return sqrt(s / maxOf(1, to - from))
        }
        assertTrue(rms(0.05, 1.0) > 0.001)
        assertTrue("gap not quiet ${rms(10.0, 14.0)}", rms(10.0, 14.0) < 0.001)
        assertTrue(rms(16.05, 17.0) > 0.001)
        // Stems zip: bundle with stem wavs reads back plain names.
        val stem = WavIO.write(Engine.renderMusicStem(p, emptyMap()))
        val bundle = ZipImport.writeProjectBundle(p,
            mapOf("music stem.wav" to stem))
        val read = ZipImport.read(bundle)
        assertNotNull(read.projectJson)
        assertEquals(1, read.media.size)
        val decoded = WavIO.read(read.media[0].bytes)
        assertTrue(decoded.isNotEmpty())
        finite("stem wav", decoded)
    }
}
