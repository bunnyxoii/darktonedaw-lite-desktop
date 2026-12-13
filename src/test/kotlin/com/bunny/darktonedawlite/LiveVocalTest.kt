package com.bunny.darktonedawlite

import com.bunny.darktonedawlite.engine.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.*

/**
 * V3.1: adjust-while-listening vocals. Params/preset changes made
 * mid-stream must change the very next blocks, with no restart, and
 * the original recording must stay untouched.
 */
class LiveVocalTest {

    private fun vocalLike(seconds: Double = 2.0, hz: Double = 196.0): FloatArray {
        val n = (seconds * SAMPLE_RATE).toInt()
        return FloatArray(n) { i ->
            val t = i.toDouble() / SAMPLE_RATE
            val env = 0.75 + 0.25 * sin(2 * PI * 4.0 * t)
            ((sin(2 * PI * hz * t) * 0.55 +
                sin(2 * PI * hz * 2 * t) * 0.25 +
                sin(2 * PI * hz * 3.01 * t) * 0.12) * env * 0.6).toFloat()
        }
    }

    private fun rms(a: FloatArray, from: Int, to: Int): Double {
        var sum = 0.0
        var count = 0
        for (i in from until minOf(to, a.size)) {
            sum += a[i].toDouble() * a[i]; count++
        }
        return sqrt(sum / maxOf(1, count))
    }

    private fun diffRms(a: FloatArray, b: FloatArray, from: Int, to: Int): Double {
        var sum = 0.0
        var count = 0
        for (i in from until minOf(to, minOf(a.size, b.size))) {
            val d = (a[i] - b[i]).toDouble()
            sum += d * d; count++
        }
        return sqrt(sum / maxOf(1, count))
    }

    /** Stream [input] in 1024 blocks; [atBlock] can mutate params/preset. */
    private fun stream(
        input: FloatArray,
        preset: VocalPreset,
        params: VocalParams,
        atBlock: (Int, LiveVocalProcessor) -> Unit = { _, _ -> }
    ): FloatArray {
        val processor = LiveVocalProcessor(preset)
        processor.rawPeak = input.maxOfOrNull { abs(it) } ?: 0f
        val block = 1024
        val out = FloatArray(input.size * 2)
        val inBuf = FloatArray(block)
        val outBuf = FloatArray(block * 2)
        var pos = 0
        var blockIndex = 0
        while (pos < input.size) {
            atBlock(blockIndex, processor)
            val n = minOf(block, input.size - pos)
            inBuf.fill(0f)
            input.copyInto(inBuf, 0, pos, pos + n)
            processor.processBlock(inBuf, 0, block, params, 140.0, outBuf, 0)
            outBuf.copyInto(out, pos * 2, 0, n * 2)
            pos += n
            blockIndex++
        }
        return out
    }

    @Test
    fun sliderMoveMidPlaybackChangesNextBlocks() {
        val input = vocalLike()
        val original = input.copyOf()
        // Control: clean, no grit/cluster the whole way.
        val controlParams = VocalChain.paramsFor(VocalPreset.CLEAN).apply {
            cluster = 0f; grit = 0f; metal = 0f; monster = 0f
        }
        val control = stream(input, VocalPreset.CLEAN, controlParams)
        // Live: same start, then at block 40 (about 0.85 s) slam the
        // sliders like Bunny dragging them while it plays.
        val liveParams = VocalChain.paramsFor(VocalPreset.CLEAN).apply {
            cluster = 0f; grit = 0f; metal = 0f; monster = 0f
        }
        val live = stream(input, VocalPreset.CLEAN, liveParams) { block, _ ->
            if (block == 40) {
                liveParams.cluster = 1f
                liveParams.grit = 1f
                liveParams.metal = 0.8f
                liveParams.monster = 0.9f
                liveParams.distortionAmount = 0.7f
            }
        }
        val changeFrame = 40 * 1024
        val before = diffRms(control, live, SAMPLE_RATE / 2, changeFrame * 2 - 2048)
        val after = diffRms(control, live, (changeFrame + 8192) * 2, live.size)
        println("live vocal slider: before diff=$before after diff=$after")
        // Before the move both streams are the same sound...
        assertTrue("streams should match before the slider move: $before", before < 0.01)
        // ...and right after it, the sound is plainly different.
        assertTrue("slider move must be heard immediately: $after", after > 0.05)
        assertTrue("peak safe", (live.maxOfOrNull { abs(it) } ?: 0f) <= 0.98f)
        // Original recording untouched.
        assertArrayEquals(original, input, 0f)
    }

    @Test
    fun presetChangeMidPlayback() {
        val input = vocalLike()
        val params = VocalChain.paramsFor(VocalPreset.CLEAN)
        val control = stream(input, VocalPreset.CLEAN, params.copy())
        val liveParams = VocalChain.paramsFor(VocalPreset.HELLEKTRO_SCREAM)
        var current = VocalChain.paramsFor(VocalPreset.CLEAN)
        val live = stream(input, VocalPreset.CLEAN, current) { block, processor ->
            if (block == 40) {
                processor.setPreset(VocalPreset.HELLEKTRO_SCREAM)
                // Params object swap, like applyVocalTweaksToClip does:
                // copy the new preset values into the live object.
                val p = liveParams
                current.cluster = p.cluster; current.grit = p.grit
                current.metal = p.metal; current.space = p.space
                current.monster = p.monster; current.words = p.words
                current.distortionAmount = p.distortionAmount
                current.distortionType = p.distortionType
            }
        }
        val after = diffRms(control, live, (40 * 1024 + 8192) * 2, live.size)
        println("live vocal preset change diff=$after")
        assertTrue("preset change must be heard mid-playback: $after", after > 0.05)
    }

    @Test
    fun everyRackKnobLive() {
        val input = vocalLike(seconds = 1.2)
        val knobs: List<Pair<String, (VocalParams) -> Unit>> = listOf(
            "pitchShift" to { it.pitchShift = -5.0 },
            "formantShift" to { it.formantShift = -4.0 },
            "toneEq" to { it.toneEq = -1f },
            "distortion" to { it.distortionAmount = 0.9f; it.distortionType = DistortionType.FUZZ },
            "correction" to { it.correctionStrength = 1f; it.correctionSpeed = 1f },
            "harmonizer" to { it.harmonizer = 1f },
            "flanger" to { it.flanger = 1f },
            "phaser" to { it.phaser = 1f },
            "gate" to { it.gateAmount = 1f },
            "deEss" to { it.deEss = 1f },
            "telephone" to { it.telephone = 1f },
            "megaphone" to { it.megaphone = 1f },
            "whisper" to { it.whisperEnhance = 1f },
            "growl" to { it.growlEnhance = 1f },
            "stutter" to { it.stutter = 1f },
            "vocoder" to { it.vocoderAmount = 1f },
            "space" to { it.space = 1f },
            "words" to { it.words = 0f }
        )
        val baseParams = VocalChain.paramsFor(VocalPreset.CLEAN)
        val base = stream(input, VocalPreset.CLEAN, baseParams.copy())
        for ((name, apply) in knobs) {
            val params = baseParams.copy()
            val out = stream(input, VocalPreset.CLEAN, params) { block, _ ->
                if (block == 20) apply(params)
            }
            val d = diffRms(base, out, (20 * 1024 + 4096) * 2, out.size)
            val peak = out.maxOfOrNull { abs(it) } ?: 0f
            println("live knob $name diff=$d peak=$peak")
            assertTrue("knob $name must change sound live: diff=$d", d > 0.005)
            assertTrue("knob $name peak safe: $peak", peak <= 0.98f)
            assertTrue("knob $name non-silent", rms(out, out.size / 2, out.size) > 0.01)
        }
    }

    @Test
    fun sliderRampIsSmoothNoClicks() {
        val input = vocalLike(seconds = 1.5)
        val params = VocalChain.paramsFor(VocalPreset.CLEAN).apply {
            cluster = 0f; grit = 0f; metal = 0f; distortionAmount = 0f
        }
        val out = stream(input, VocalPreset.CLEAN, params) { block, _ ->
            if (block == 30) {
                // Slam every slider at once, worst case for clicks.
                params.cluster = 1f; params.grit = 1f; params.metal = 1f
                params.monster = 1f; params.distortionAmount = 1f
                params.flanger = 1f; params.telephone = 1f
                params.pitchShift = -7.0
            }
        }
        // Biggest sample-to-sample jump around the change.
        var maxJump = 0f
        val from = 28 * 1024 * 2
        val to = minOf(out.size - 2, 45 * 1024 * 2)
        for (i in from until to step 2) {
            val jump = abs(out[i + 2] - out[i])
            if (jump > maxJump) maxJump = jump
        }
        println("slider ramp max jump=$maxJump")
        assertTrue("no click jump: $maxJump", maxJump < 0.45f)
        assertTrue((out.maxOfOrNull { abs(it) } ?: 0f) <= 0.98f)
    }

    @Test
    fun bypassHearsOriginal() {
        val input = vocalLike(seconds = 0.5)
        val processor = LiveVocalProcessor(VocalPreset.AGGROTECH_TERROR)
        val params = VocalChain.paramsFor(VocalPreset.AGGROTECH_TERROR)
        val out = FloatArray(2048)
        processor.processBlock(input, 0, 1024, params, 140.0, out, 0, bypass = true)
        for (i in 0 until 1024) {
            assertEquals(input[i], out[i * 2], 0f)
            assertEquals(input[i], out[i * 2 + 1], 0f)
        }
    }

    @Test
    fun songPlaybackTweakMidSongAndExportApplies() {
        // Project with one vocal clip at bar 0, no instrument notes.
        fun projectWith(params: VocalParams): Project {
            val project = Project(name = "Live Vocal", bpm = 140.0)
            project.patterns.clear()
            project.patterns.add(Pattern("P1", 16, mutableListOf()))
            project.blocks.add(Block(0, 0))
            project.blocks.add(Block(0, 1))
            project.blocks.add(Block(0, 2))
            project.blocks.add(Block(0, 3))
            val clip = VocalClip("voice.wav", 0, VocalPreset.CLEAN, 0.9f, params)
            project.vocalClips.add(clip)
            return project
        }
        val input = vocalLike(seconds = 3.0)
        val vocals = mapOf("voice.wav" to input)

        // Control session: untouched params.
        val controlProject = projectWith(
            VocalChain.paramsFor(VocalPreset.CLEAN).apply {
                cluster = 0f; grit = 0f; metal = 0f; monster = 0f
            }
        )
        val controlSession = RenderSession(controlProject, vocals)
        controlSession.mode = PlayMode.SONG
        controlSession.seekStep(0.0)

        // Live session: tweak the clip params mid-song, like the sliders.
        val liveProject = projectWith(
            VocalChain.paramsFor(VocalPreset.CLEAN).apply {
                cluster = 0f; grit = 0f; metal = 0f; monster = 0f
            }
        )
        val liveSession = RenderSession(liveProject, vocals)
        liveSession.mode = PlayMode.SONG
        liveSession.seekStep(0.0)

        val blocks = 140 // about 3 s at 1024/block
        val controlOut = FloatArray(blocks * 1024 * 2)
        val liveOut = FloatArray(blocks * 1024 * 2)
        for (b in 0 until blocks) {
            if (b == 60) {
                val clip = liveProject.vocalClips[0]
                clip.preset = VocalPreset.HELLEKTRO_SCREAM
                clip.params = VocalChain.paramsFor(VocalPreset.HELLEKTRO_SCREAM)
            }
            controlSession.renderBlock(1024)
                .copyInto(controlOut, b * 1024 * 2)
            liveSession.renderBlock(1024)
                .copyInto(liveOut, b * 1024 * 2)
        }
        val before = diffRms(controlOut, liveOut, 4096, 58 * 1024 * 2)
        val after = diffRms(controlOut, liveOut, 70 * 1024 * 2, liveOut.size)
        println("song live tweak: before=$before after=$after")
        assertTrue("same before tweak: $before", before < 0.01)
        assertTrue("tweak heard in song mid-playback: $after", after > 0.03)

        // Export applies the tweaked settings (same live chain).
        val exported = Engine.renderVocalStem(liveProject, vocals)
        val cleanExport = Engine.renderVocalStem(controlProject, vocals)
        val exportDiff = diffRms(exported, cleanExport, 8192, minOf(exported.size, cleanExport.size))
        println("export applies tweak diff=$exportDiff rms=${rms(exported, 0, exported.size)}")
        assertTrue("export must carry the tweak: $exportDiff", exportDiff > 0.03)
        assertTrue("export non-silent", rms(exported, 0, exported.size) > 0.01)
    }

    @Test
    fun bakeAdjustedVocalKeepsOriginal() {
        val input = vocalLike(seconds = 1.0)
        val original = input.copyOf()
        val params = VocalChain.paramsFor(VocalPreset.HELLEKTRO_SCREAM)
        val baked = bakeAdjustedVocal(input, VocalPreset.HELLEKTRO_SCREAM, params, 140.0)
        // Stereo + effect tail, non-silent, peak safe, differs from dry.
        assertTrue(baked.size > input.size * 2)
        assertTrue(rms(baked, 0, baked.size) > 0.01)
        assertTrue((baked.maxOfOrNull { abs(it) } ?: 0f) <= 0.98f)
        val dry = FloatArray(baked.size)
        for (i in input.indices) { dry[i * 2] = input[i]; dry[i * 2 + 1] = input[i] }
        assertTrue(diffRms(baked, dry, 4096, input.size * 2) > 0.03)
        assertArrayEquals(original, input, 0f)
        println("bake: in=${input.size} outFrames=${baked.size / 2} rms=${rms(baked, 0, baked.size)}")
    }

    @Test
    fun saveRestoreKeepsTweaks() {
        val project = Project(name = "Tweaks", bpm = 132.0)
        val params = VocalChain.paramsFor(VocalPreset.CYBER_DEMON).apply {
            cluster = 0.42f; grit = 0.77f; distortionAmount = 0.33f
            pitchShift = -3.0; reverse = true
        }
        project.vocalClips.add(
            VocalClip("voice.wav", 2, VocalPreset.CYBER_DEMON, 0.8f, params)
        )
        val json = ProjectIO.toJson(project)
        val restored = ProjectIO.fromJson(json)
        assertEquals(1, restored.vocalClips.size)
        val clip = restored.vocalClips[0]
        assertEquals(VocalPreset.CYBER_DEMON, clip.preset)
        assertEquals(0.42f, clip.params.cluster, 0.001f)
        assertEquals(0.77f, clip.params.grit, 0.001f)
        assertEquals(0.33f, clip.params.distortionAmount, 0.001f)
        assertEquals(-3.0, clip.params.pitchShift, 0.001)
        assertTrue(clip.params.reverse)
    }
}
