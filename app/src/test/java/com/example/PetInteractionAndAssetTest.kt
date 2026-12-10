package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.audio.InteractionVoiceBank
import com.example.audio.VoicePlayerManager
import com.example.data.model.StageOutfit
import com.example.pet.AssetManagerPetAssetProvider
import com.example.pet.PetBodyPart
import com.example.pet.PetFrameRef
import com.example.pet.PetLoopMode
import com.example.pet.PetManifestParser
import com.example.pet.PetMotionController
import com.example.pet.PetMotionPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PetInteractionAndAssetTest {

    @Test
    fun `desktop interaction voice pool keeps the caption and skips the last phrase`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val bank = InteractionVoiceBank(context)
        val first = requireNotNull(bank.next("head_pat"))
        val second = requireNotNull(bank.next("head_pat"))
        assertTrue(first.audioUrl != second.audioUrl)
        assertTrue(first.text.isNotBlank() && second.text.isNotBlank())
        assertTrue(first.captionMs >= 1400L)
        assertTrue(VoicePlayerManager.isPlayableAudioUrl(first.audioUrl))

        for (action in listOf("casual_pat_head_2", "maid_heart_hands_2")) {
            val line = requireNotNull(bank.next(action))
            assertTrue(line.audioUrl.contains("pet_voice_${action}_"))
            assertTrue(VoicePlayerManager.isPlayableAudioUrl(line.audioUrl))
        }
    }

    @Test
    fun `asset provider boots cleanly without manifest json and preserves unified canvas`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = AssetManagerPetAssetProvider(context, explicitManifest = null)

        assertFalse(provider.hasExternalManifest())
        val maidSprite = provider.resolveSprite(StageOutfit.MAID, "smile")
        val casualSprite = provider.resolveSprite(StageOutfit.CASUAL, "blush")

        assertTrue(maidSprite.isPlaceholder)
        assertTrue(casualSprite.isPlaceholder)
        assertEquals(maidSprite.canvas, casualSprite.canvas)
        assertEquals(0.5f, maidSprite.canvas.anchorX, 0.001f)
        assertEquals(1.0f, maidSprite.canvas.anchorY, 0.001f)
        assertNull(provider.resolveAction(StageOutfit.MAID, "nonexistent_action"))
    }

    @Test
    fun `manifest parser reads example schema with outfits expressions actions aliases and hit zones`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sampleJson = context.assets.open("pet_assets/manifest.example.json")
            .bufferedReader()
            .use { it.readText() }

        val manifest = PetManifestParser.parse(sampleJson)
        assertEquals(1, manifest.version)
        assertEquals(2894, manifest.defaultCanvas.width)
        assertEquals("idle_blink", manifest.actionAliases["blink"])
        val maid = manifest.outfits["maid"]
        assertNotNull(maid)
        assertEquals(PetLoopMode.PING_PONG, maid?.actions?.get("idle_blink")?.loopMode)
        assertEquals(6, maid?.hitZones?.size)
    }

    @Test
    fun `double tap hit zones detect ears head and tail across maid and casual outfits`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = AssetManagerPetAssetProvider(context)
        val controller = PetMotionController(provider)
        controller.updateBounds(1000f, 1600f, 300f, 420f)

        // Ears priority zone
        val earsHit = controller.onDoubleTap(localX = 300f * 0.40f, localY = 420f * 0.07f, outfit = StageOutfit.MAID)
        assertEquals(PetBodyPart.EARS, earsHit?.part)
        assertEquals(PetMotionPhase.PART_REACTION, controller.state.value.motionPhase)
        controller.finishReactionOrAction(StageOutfit.MAID)

        // Head crown zone
        val headHit = controller.onDoubleTap(localX = 300f * 0.48f, localY = 420f * 0.145f, outfit = StageOutfit.CASUAL)
        assertEquals(PetBodyPart.HEAD, headHit?.part)
        controller.finishReactionOrAction(StageOutfit.CASUAL)

        // Tail lower-right zone
        val tailHit = controller.onDoubleTap(localX = 300f * 0.76f, localY = 420f * 0.63f, outfit = StageOutfit.MAID)
        assertEquals(PetBodyPart.TAIL, tailHit?.part)
        controller.finishReactionOrAction(StageOutfit.MAID)
        val blush = controller.state.value
        assertEquals(PetMotionPhase.BLUSH_IDLE, blush.motionPhase)
        assertTrue(blush.activeActionId in setOf("idle_blush", "idle_blush_2", "idle_blush_3"))
        assertTrue(blush.blushIdleMs in 4000L..8000L)
        controller.finishBlushIdle()
        assertEquals(PetMotionPhase.IDLE, controller.state.value.motionPhase)
    }

    @Test
    fun `casual outfit resolves full animation frames for every clip and backend alias`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = AssetManagerPetAssetProvider(context)
        val outfit = StageOutfit.CASUAL
        val counts = mapOf(
            "casual_calm_idle" to ("idle_blink" to 119),
            "casual_calm_idle_2" to ("idle_calm_2" to 143),
            "casual_gentle_idle" to ("idle_gentle" to 143),
            "casual_blush_idle" to ("idle_blush" to 129),
            "casual_blush_avert_gaze" to ("idle_blush_2" to 143),
            "casual_gentle_blush_idle" to ("idle_blush_3" to 143),
            "casual_blush_to_calm" to ("blush_to_calm" to 129),
            "casual_sleepy_idle" to ("sleepy_ears" to 143),
            "casual_stretch" to ("stretch_lazy" to 135),
            "casual_breeze" to ("breeze" to 135),
            "casual_tidy_clothes" to ("tidy_up" to 129),
            "casual_happy_wave" to ("soft_wave" to 129),
            "casual_touch_ear" to ("ear_twitch" to 130),
            "casual_pat_head" to ("head_pat" to 143),
            "casual_poke_cheek" to ("cheek_blush" to 129),
            "casual_poke_cheek_shy" to ("poke_cheek_shy" to 135),
            "casual_rub_chin" to ("chin_scratch" to 129),
            "casual_poke_chest" to ("paw_gesture" to 132),
            "casual_shy_hold_clothes" to ("shy_guard" to 143),
            "casual_touch_tail" to ("tail_swish" to 135),
        )
        for ((id, legacy) in counts) {
            val (oldId, count) = legacy
            val clip = requireNotNull(provider.resolveAction(outfit, id)) { id }
            assertEquals(id, clip.actionId)
            assertEquals(clip, provider.resolveAction(outfit, oldId))
            assertNull(provider.resolveAction(StageOutfit.MAID, id))
            assertEquals(count, clip.frames.size)
            assertEquals(24.0, clip.fps, 0.0)
            assertEquals(if (oldId.startsWith("idle_")) PetLoopMode.LOOP else PetLoopMode.NONE, clip.loopMode)
            clip.frames.forEachIndexed { index, frame ->
                val name = index.toString().padStart(3, '0')
                assertEquals(PetFrameRef.AssetPathRef("pet_assets/casual/actions/$oldId/$name.webp"), frame)
            }
        }
        // Backend ACTION_ALIASES pairs, including their canonical Chinese wire names.
        val aliases = mapOf(
            "bow_greet" to "礼仪_鞠躬问好",
            "soft_wave" to "礼仪_轻柔招手",
            "heart_hands" to "互动_比心心",
            "paw_gesture" to "互动_猫爪比划",
            "headpat_nuzzle" to "互动_被摸头蹭手",
            "headpat_enjoy" to "互动_被摸头享受",
            "headpat_blush" to "互动_享受摸头2",
            "cheek_nuzzle" to "互动_蹭脸颊",
            "chin_scratch" to "互动_挠下巴享受",
            "ear_rub" to "互动_揉耳朵",
            "ear_wiggle" to "互动_耳朵晃呀晃",
            "lean_clingy" to "互动_粘人前倾",
            "cover_face_peek" to "互动_捂脸偷看",
            "shy_fidget" to "互动_害羞扭捏",
            "blush_fidget" to "互动_脸红扭捏",
            "shy_apron" to "互动_害羞扯围裙",
            "belly_tickle" to "互动_挠肚子缩身",
            "tail_touch" to "互动_摸尾巴",
            "tail_shy" to "互动_害羞摸尾巴",
            "happy_jump" to "情绪_开心蹦跳",
            "happy_sway" to "情绪_开心轻晃",
            "cute_head_tilt" to "情绪_可爱晃脑袋",
            "ear_twitch" to "情绪_抖耳朵",
            "lonely_down" to "情绪_孤单低落",
            "pour_tea" to "家务_倒茶",
            "serve_tea" to "家务_端茶",
            "keep_ledger" to "家务_记账本",
            "sweep_floor" to "家务_拿扫把扫地",
            "feather_duster" to "家务_鸡毛掸子掸灰",
            "tidy_up" to "待机_整理仪容",
            "stretch_lazy" to "待机_伸懒腰",
            "sleepy_ears" to "待机_犯困垂耳",
            "doze_nod" to "待机_打瞌睡点头",
            "graceful_turn" to "移动_优雅转身",
            "sleepy_walk" to "移动_犯困拖步走",
            "light_jog" to "移动_轻快小跑",
            "blush_idle" to "待机_脸红呼吸1",
        )
        assertEquals(37, aliases.size)
        for ((alias, wireName) in aliases) {
            val clip = requireNotNull(provider.resolveAction(outfit, alias)) { alias }
            assertTrue(clip.actionId in counts)
            assertEquals(clip, provider.resolveAction(outfit, wireName))
            assertNotNull("Maid action $wireName", provider.resolveAction(StageOutfit.MAID, wireName))
        }
        for (drag in listOf("pickup", "airborne_loop", "landing")) {
            assertNull(provider.resolveAction(outfit, drag))
        }
        assertNull(provider.resolveAction(outfit, "unknown_reply_action"))
    }

    @Test
    fun `all casual hit zones play real clips and blush decays through a transition`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val provider = AssetManagerPetAssetProvider(context)
        val outfit = StageOutfit.CASUAL
        val controller = PetMotionController(provider)
        controller.updateBounds(1000f, 1600f, 300f, 420f)
        val bank = com.example.audio.InteractionVoiceBank(context)
        val zones = provider.getHitZones(outfit)
        assertEquals(PetBodyPart.entries.toSet(), zones.map { it.part }.toSet())
        for (zone in zones) {
            controller.resetPosition()
            val hit = controller.onDoubleTap(
                (zone.x + zone.width / 2) * 300f,
                (zone.y + zone.height / 2) * 420f,
                outfit
            )
            assertEquals(zone.part, hit?.part)
            val action = requireNotNull(controller.state.value.activeActionId)
            assertTrue(action.startsWith("casual_"))
            assertNotNull(provider.resolveAction(outfit, action))
            val line = requireNotNull(bank.next(action))
            assertTrue(line.text.isNotBlank())
            assertTrue(line.audioUrl.contains("pet_voice_casual_"))
        }
        controller.resetPosition()
        controller.onGrabStart(outfit)
        val dragStart = requireNotNull(controller.state.value.activeActionId)
        assertTrue(dragStart in setOf("casual_drag_cover_face", "casual_drag_sleeves"))
        val dragVoice = requireNotNull(bank.next(dragStart))
        assertTrue(dragVoice.text.isNotBlank())
        assertTrue(dragVoice.audioUrl.contains("pet_voice_casual_drag_"))
        controller.onDragTo(190f, 120f, outfit)
        assertEquals(dragStart, controller.state.value.activeActionId)
        controller.finishPickup()
        val expectedLoop = if (dragStart == "casual_drag_cover_face") {
            "casual_drag_cover_face_loop"
        } else {
            "casual_drag_sleeves_loop"
        }
        assertEquals(expectedLoop, controller.state.value.activeActionId)
        controller.onDragRelease(1800f, -900f, outfit)
        assertEquals(PetMotionPhase.FINISHING_DRAG_LOOP, controller.state.value.motionPhase)
        controller.finishDragRelease(outfit)
        assertEquals(PetMotionPhase.LANDING, controller.state.value.motionPhase)
        assertEquals("${dragStart}_land", controller.state.value.activeActionId)
        controller.finishLanding(outfit)
        val expectedReleasePhase = if (dragStart == "casual_drag_cover_face") {
            PetMotionPhase.BLUSH_IDLE
        } else {
            PetMotionPhase.IDLE
        }
        assertEquals(expectedReleasePhase, controller.state.value.motionPhase)
        assertEquals(190f, controller.state.value.offsetX)
        assertEquals(120f, controller.state.value.offsetY)
        for (id in listOf("casual_poke_cheek_shy", "casual_shy_hold_clothes", "casual_touch_tail", "casual_poke_chest", "tail_shy")) {
            controller.resetPosition()
            controller.enqueueReplyActions(id, listOf(id))
            controller.finishReactionOrAction(outfit)
            assertEquals(PetMotionPhase.BLUSH_IDLE, controller.state.value.motionPhase)
            assertTrue(controller.state.value.activeActionId in setOf("casual_blush_idle", "casual_blush_avert_gaze", "casual_gentle_blush_idle"))
            controller.finishBlushIdle(outfit)
            assertEquals(PetMotionPhase.BLUSH_TRANSITION, controller.state.value.motionPhase)
            assertEquals("casual_blush_to_calm", controller.state.value.activeActionId)
            controller.finishReactionOrAction(outfit)
            assertEquals(PetMotionPhase.IDLE, controller.state.value.motionPhase)
        }
    }

    @Test
    fun `drag assets have measured shared cuts and bounded loop exits`() {
        val provider = AssetManagerPetAssetProvider(ApplicationProvider.getApplicationContext<Context>())
        val casual = StageOutfit.CASUAL
        for ((id, loopCount) in listOf("casual_drag_cover_face" to 119, "casual_drag_sleeves" to 143)) {
            val pickup = requireNotNull(provider.resolveAction(casual, id))
            val landing = requireNotNull(provider.resolveAction(casual, "${id}_land"))
            val loop = requireNotNull(provider.resolveAction(casual, "${id}_loop"))
            assertEquals(72, pickup.frames.size)
            assertEquals(72, landing.frames.size)
            assertEquals(pickup.frames.last(), landing.frames.first())
            assertEquals(loopCount, loop.frames.size)
            assertEquals(loopCount, loop.releaseFrameCosts.size)
            for (step in loop.frames.indices) assertTrue(loop.releaseStep(step) in step..step + 28)
        }
        val maidLoop = requireNotNull(provider.resolveAction(StageOutfit.MAID, "airborne_loop"))
        val maidLanding = requireNotNull(provider.resolveAction(StageOutfit.MAID, "landing"))
        assertEquals(63, maidLanding.frames.size)
        assertEquals(119, maidLoop.releaseFrameCosts.size)
        for (step in maidLoop.frames.indices) assertTrue(maidLoop.releaseStep(step) in step..step + 28)
    }

    @Test
    fun `pet motion follows pickup airborne flick catch viewport bounds and reset`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = PetMotionController(AssetManagerPetAssetProvider(context))
        controller.updateBounds(viewportWidthPx = 1000f, viewportHeightPx = 1500f, petWidthPx = 300f, petHeightPx = 400f)

        val defaultX = controller.state.value.offsetX
        val defaultY = controller.state.value.offsetY

        // 1. Grab -> Drag -> Fast flick
        controller.onGrabStart()
        assertEquals(PetMotionPhase.PICKED_UP, controller.state.value.motionPhase)

        controller.onDragTo(defaultX - 200f, defaultY - 500f)
        controller.finishPickup()
        assertEquals(PetMotionPhase.AIRBORNE_DRAG, controller.state.value.motionPhase)
        assertTrue(controller.state.value.offsetX in 0f..700f)
        assertTrue(controller.state.value.offsetY in 0f..1100f)

        controller.onDragRelease(velocityXPxPerSec = 1800f, velocityYPxPerSec = -900f)
        assertEquals(PetMotionPhase.THROWN_FLIGHT, controller.state.value.motionPhase)

        // 2. Step physics several frames and assert strict viewport clamping
        repeat(12) {
            controller.stepPhysics(0.016f)
            assertTrue(controller.state.value.offsetX in 0f..700f)
            assertTrue(controller.state.value.offsetY in 0f..1100f)
        }

        // 3. Catch mid-air!
        controller.onGrabStart()
        assertEquals(PetMotionPhase.AIRBORNE_DRAG, controller.state.value.motionPhase)
        assertEquals(0f, controller.state.value.velocityX, 0.001f)
        assertEquals(0f, controller.state.value.velocityY, 0.001f)

        // 4. Queue backend reply actions while dragging -> must NOT interrupt drag
        controller.onDragTo(100f, 250f)
        controller.enqueueReplyActions("turn-42", listOf("wave", "bow"))
        assertEquals(PetMotionPhase.AIRBORNE_DRAG, controller.state.value.motionPhase)
        assertEquals(listOf("wave", "bow"), controller.state.value.pendingReplyActions)

        // 5. Land and verify deferred reply actions play sequentially and turn_id deduplicates
        controller.onDragRelease(0f, 0f)
        assertEquals(PetMotionPhase.FINISHING_DRAG_LOOP, controller.state.value.motionPhase)
        controller.finishDragRelease(StageOutfit.MAID)
        assertEquals(PetMotionPhase.LANDING, controller.state.value.motionPhase)
        controller.finishLanding()
        assertEquals(PetMotionPhase.REPLY_ACTION, controller.state.value.motionPhase)
        assertEquals("wave", controller.state.value.activeActionId)

        // Duplicate turn_id ignored
        controller.enqueueReplyActions("turn-42", listOf("wave"))
        controller.finishReactionOrAction()
        assertEquals("bow", controller.state.value.activeActionId)
        controller.finishReactionOrAction()
        assertEquals(PetMotionPhase.IDLE, controller.state.value.motionPhase)

        // 6. Reset returns pet to default stage position
        controller.resetPosition()
        assertEquals(defaultX, controller.state.value.offsetX, 0.01f)
        assertEquals(defaultY, controller.state.value.offsetY, 0.01f)
        assertFalse(controller.state.value.hasCustomPosition)
    }
}
