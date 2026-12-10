package com.example

import androidx.compose.ui.graphics.ImageBitmap
import com.example.audio.VoicePlayerManager
import com.example.data.model.AppMode
import com.example.data.model.KikimoraStatusState
import com.example.data.model.StageOutfit
import com.example.pet.PetActionClip
import com.example.pet.PetAssetProvider
import com.example.pet.PetBodyPart
import com.example.pet.PetCanvasSpec
import com.example.pet.PetFrameRef
import com.example.pet.PetHitZone
import com.example.pet.PetLoopMode
import com.example.pet.PetMotionController
import com.example.pet.PetMotionPhase
import com.example.pet.PetVisualSprite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests (no Robolectric SDK download required) verifying desktop-pet physics,
 * hit-zone mapping, deferred reply action sequencing, outfit inference, and playable audio guards.
 */
class PetMotionControllerUnitTest {

    private class FakePetAssetProvider(private val casualPickups: Set<String> = emptySet()) : PetAssetProvider {
        private val canvas = PetCanvasSpec(2894, 4093, 0.5f, 1.0f)
        private val zones = listOf(
            PetHitZone(PetBodyPart.EARS, 0.34f, 0.035f, 0.29f, 0.088f),
            PetHitZone(PetBodyPart.HEAD, 0.35f, 0.095f, 0.27f, 0.095f),
            PetHitZone(PetBodyPart.CHEEK, 0.40f, 0.175f, 0.17f, 0.060f),
            PetHitZone(PetBodyPart.CHEST, 0.36f, 0.240f, 0.25f, 0.125f),
            PetHitZone(PetBodyPart.BELLY, 0.34f, 0.365f, 0.29f, 0.130f),
            PetHitZone(PetBodyPart.TAIL, 0.56f, 0.535f, 0.37f, 0.190f)
        )

        override fun resolveExpressionId(mood: String, blush: Boolean): String =
            if (blush) "blush" else mood.lowercase().ifBlank { "neutral" }

        override fun resolveSprite(outfit: StageOutfit, expressionId: String) = PetVisualSprite(
            outfitId = outfit.id,
            expressionId = expressionId,
            frame = PetFrameRef.DrawableResRef(0),
            canvas = canvas,
            isPlaceholder = true
        )

        override fun resolveAction(outfit: StageOutfit, actionId: String): PetActionClip? {
            if (outfit != StageOutfit.CASUAL || actionId.removeSuffix("_loop").removeSuffix("_land") !in casualPickups) return null
            val loopMode = if (actionId.endsWith("_loop")) PetLoopMode.LOOP else PetLoopMode.NONE
            return PetActionClip(actionId, listOf(PetFrameRef.DrawableResRef(0)), loopMode = loopMode)
        }

        override fun blushesAfter(actionId: String, outfit: StageOutfit): Boolean =
            outfit == StageOutfit.CASUAL && actionId == "casual_drag_cover_face"
        override fun getHitZones(outfit: StageOutfit): List<PetHitZone> = zones
        override fun hitTest(outfit: StageOutfit, normalizedX: Float, normalizedY: Float): PetHitZone? =
            zones.firstOrNull { it.containsNormalized(normalizedX, normalizedY) }

        override fun getCanvasSpec(outfit: StageOutfit): PetCanvasSpec = canvas
        override fun getDecodedBitmap(frame: PetFrameRef): ImageBitmap? = null
        override suspend fun preloadCommonAssets() = Unit
        override fun hasExternalManifest(): Boolean = casualPickups.isNotEmpty()
    }

    @Test
    fun `casual drag chooses both matched pairs and blushes on cover-face release`() {
        val outfit = StageOutfit.CASUAL
        val pickups = setOf("casual_drag_cover_face", "casual_drag_sleeves")
        val controller = PetMotionController(FakePetAssetProvider(pickups), kotlin.random.Random(17))
        controller.updateBounds(500f, 700f, 100f, 200f)
        val seen = mutableSetOf<String>()
        repeat(16) {
            controller.onGrabStart(outfit)
            val start = requireNotNull(controller.state.value.activeActionId)
            val runId = controller.state.value.actionRunId
            assertTrue(start in pickups)
            assertTrue(PetMotionController.isPickupAction(start))
            seen.add(start)
            controller.onDragTo(-20f, 700f, outfit)
            assertEquals(start, controller.state.value.activeActionId)
            assertEquals(0f, controller.state.value.offsetX, 0.01f)
            assertEquals(500f, controller.state.value.offsetY, 0.01f)

            controller.finishPickup(runId - 1)
            assertEquals(start, controller.state.value.activeActionId)
            controller.finishPickup(runId)
            assertEquals(start + "_loop", controller.state.value.activeActionId)
            assertFalse(PetMotionController.isPickupAction(controller.state.value.activeActionId))

            controller.onDragRelease(2200f, 0f, outfit)
            assertEquals(PetMotionPhase.FINISHING_DRAG_LOOP, controller.state.value.motionPhase)
            assertEquals("${start}_loop", controller.state.value.activeActionId)
            controller.finishLanding(outfit)
            controller.finishDragRelease(outfit, runId - 1)
            assertEquals(PetMotionPhase.FINISHING_DRAG_LOOP, controller.state.value.motionPhase)
            controller.finishDragRelease(outfit, runId)
            assertEquals(PetMotionPhase.LANDING, controller.state.value.motionPhase)
            assertEquals("${start}_land", controller.state.value.activeActionId)
            controller.finishLanding(outfit, runId)
            val phase = if (start == "casual_drag_cover_face") PetMotionPhase.BLUSH_IDLE else PetMotionPhase.IDLE
            assertEquals(phase, controller.state.value.motionPhase)
            controller.finishPickup(runId)
            assertEquals(phase, controller.state.value.motionPhase)
        }
        assertEquals(pickups, seen)
    }

    @Test
    fun `release during pickup rewinds under the same run and ignores pickup completion`() {
        for (outfit in listOf(StageOutfit.MAID, StageOutfit.CASUAL)) {
            val controller = PetMotionController(FakePetAssetProvider(setOf("casual_drag_sleeves")))
            controller.onGrabStart(outfit)
            val pickup = controller.state.value
            controller.onDragRelease(4000f, 0f, outfit)
            controller.finishPickup(pickup.actionRunId)
            assertEquals(PetMotionPhase.REWINDING_PICKUP, controller.state.value.motionPhase)
            assertEquals(pickup.activeActionId, controller.state.value.activeActionId)
            controller.finishDragRelease(outfit, pickup.actionRunId)
            assertEquals(PetMotionPhase.IDLE, controller.state.value.motionPhase)
        }
    }

    @Test
    fun `grab crosses the wall freely and only a released throw collides`() {
        val controller = PetMotionController(FakePetAssetProvider())
        controller.updateBounds(
            viewportWidthPx = 1080f,
            viewportHeightPx = 1600f,
            petWidthPx = 300f,
            petHeightPx = 420f
        )

        val defaultX = controller.state.value.offsetX
        val defaultY = controller.state.value.offsetY

        controller.onGrabStart()
        assertEquals(PetMotionPhase.PICKED_UP, controller.state.value.motionPhase)
        assertEquals(PetMotionController.ACTION_PICKUP, controller.state.value.activeActionId)

        controller.onDragTo(-80f, -55f)
        assertEquals(PetMotionPhase.PICKED_UP, controller.state.value.motionPhase)
        assertEquals(-80f, controller.state.value.offsetX, 0.01f)
        assertEquals(-55f, controller.state.value.offsetY, 0.01f)

        // 2. Fast flick enters inertial flight and bounces within safe bounds
        controller.finishPickup()
        controller.onDragRelease(velocityXPxPerSec = 1900f, velocityYPxPerSec = -600f)
        assertEquals(PetMotionPhase.THROWN_FLIGHT, controller.state.value.motionPhase)

        repeat(15) {
            controller.stepPhysics(0.016f)
            assertTrue(controller.state.value.offsetX in 0f..780f)
            assertTrue(controller.state.value.offsetY in 0f..1180f)
        }

        // 3. Catch mid-air stops flight velocity and returns to grab state
        controller.onGrabStart()
        assertEquals(PetMotionPhase.AIRBORNE_DRAG, controller.state.value.motionPhase)
        assertEquals(PetMotionController.ACTION_AIRBORNE_LOOP, controller.state.value.activeActionId)
        assertEquals(0f, controller.state.value.velocityX, 0.001f)
        assertEquals(0f, controller.state.value.velocityY, 0.001f)

        // Slow release plays the outro at the drop point, as on desktop.
        controller.onDragTo(100f, 250f)
        controller.onDragRelease(velocityXPxPerSec = 40f, velocityYPxPerSec = 20f)
        assertEquals(PetMotionPhase.FINISHING_DRAG_LOOP, controller.state.value.motionPhase)
        assertEquals("airborne_loop", controller.state.value.activeActionId)
        controller.finishDragRelease(StageOutfit.MAID)
        assertEquals(PetMotionPhase.LANDING, controller.state.value.motionPhase)
        assertEquals(100f, controller.state.value.offsetX, 0.01f)
        assertEquals(250f, controller.state.value.offsetY, 0.01f)

        controller.finishLanding()
        assertEquals(PetMotionPhase.IDLE, controller.state.value.motionPhase)

        // 5. Reset restores exact default stage position
        controller.resetPosition()
        assertEquals(defaultX, controller.state.value.offsetX, 0.01f)
        assertEquals(defaultY, controller.state.value.offsetY, 0.01f)
        assertFalse(controller.state.value.hasCustomPosition)
    }

    @Test
    fun `single tap paw feedback and double tap ears head and tail reactions work cleanly`() {
        val controller = PetMotionController(FakePetAssetProvider())
        controller.updateBounds(1000f, 1500f, 300f, 400f)

        controller.onSingleTap(120f, 200f)
        val paw = controller.state.value.pawFeedback
        assertNotNull(paw)
        controller.clearPawFeedback(paw!!.id)
        assertNull(controller.state.value.pawFeedback)

        val ears = controller.onDoubleTap(300f * 0.48f, 400f * 0.07f, StageOutfit.MAID)
        assertEquals(PetBodyPart.EARS, ears?.part)
        assertEquals(PetMotionPhase.PART_REACTION, controller.state.value.motionPhase)
        assertNull(controller.onDoubleTap(144f, 58f, StageOutfit.CASUAL))
        controller.finishReactionOrAction()

        val head = controller.onDoubleTap(300f * 0.48f, 400f * 0.145f, StageOutfit.CASUAL)
        assertEquals(PetBodyPart.HEAD, head?.part)
        controller.finishReactionOrAction()

        val tail = controller.onDoubleTap(300f * 0.76f, 400f * 0.62f, StageOutfit.MAID)
        assertEquals(PetBodyPart.TAIL, tail?.part)

        controller.finishReactionOrAction()
        assertEquals(PetMotionPhase.IDLE, controller.state.value.motionPhase)
    }

    @Test
    fun `deferred backend reply action_sequence waits for drag to finish and deduplicates turn_id`() {
        val controller = PetMotionController(FakePetAssetProvider())
        controller.updateBounds(1000f, 1500f, 300f, 400f)

        controller.onGrabStart()
        controller.finishPickup()
        controller.onDragTo(20f, 80f)
        controller.enqueueReplyActions(turnId = "turn-7", actions = listOf("greet", "curtsy"))
        assertEquals(PetMotionPhase.AIRBORNE_DRAG, controller.state.value.motionPhase)
        assertEquals(listOf("greet", "curtsy"), controller.state.value.pendingReplyActions)

        controller.finishPickup()
        controller.onDragRelease(0f, 0f)
        controller.finishDragRelease(StageOutfit.MAID)
        controller.finishLanding()
        assertEquals(PetMotionPhase.REPLY_ACTION, controller.state.value.motionPhase)
        assertEquals("greet", controller.state.value.activeActionId)

        // Duplicate turn_id ignored
        controller.enqueueReplyActions(turnId = "turn-7", actions = listOf("greet"))
        controller.finishReactionOrAction()
        assertEquals("curtsy", controller.state.value.activeActionId)

        controller.finishReactionOrAction()
        assertEquals(PetMotionPhase.IDLE, controller.state.value.motionPhase)
    }

    @Test
    fun `drag follows the pointer during pickup and transitions to the airborne loop`() {
        val controller = PetMotionController(FakePetAssetProvider())
        controller.updateBounds(1000f, 1500f, 300f, 400f)
        val startY = controller.state.value.offsetY

        controller.onGrabStart()
        controller.onDragTo(0f, startY - 100f)
        assertEquals(PetMotionPhase.PICKED_UP, controller.state.value.motionPhase)
        assertEquals(PetMotionController.ACTION_PICKUP, controller.state.value.activeActionId)
        assertEquals(startY - 100f, controller.state.value.offsetY, 0.01f)

        controller.finishPickup()
        assertEquals(PetMotionController.ACTION_AIRBORNE_LOOP, controller.state.value.activeActionId)
    }

    @Test
    fun `air damping depends on elapsed time and desktop toss caps the whole velocity vector`() {
        fun thrownPet() = PetMotionController(FakePetAssetProvider()).apply {
            updateBounds(1600f, 2400f, 300f, 400f)
            onGrabStart()
            finishPickup()
            onDragTo(500f, 500f)
            onDragRelease(3500f, -3500f)
        }
        val normal = thrownPet()
        val slowerDisplay = thrownPet()
        assertEquals(950f, kotlin.math.hypot(normal.state.value.velocityX, normal.state.value.velocityY), 0.01f)
        repeat(10) { normal.stepPhysics(0.016f) }
        repeat(5) { slowerDisplay.stepPhysics(0.032f) }
        assertEquals(normal.state.value.velocityX, slowerDisplay.state.value.velocityX, 0.01f)
    }

    @Test
    fun `repeated reply actions each get a distinct playback run`() {
        val controller = PetMotionController(FakePetAssetProvider())
        controller.enqueueReplyActions("turn-repeat", listOf("greet", "greet"))
        val first = controller.state.value

        controller.finishReactionOrAction()
        val second = controller.state.value
        assertEquals(first.activeActionId, second.activeActionId)
        assertEquals(first.actionRunId + 1, second.actionRunId)

        controller.finishReactionOrAction()
        assertEquals(PetMotionPhase.IDLE, controller.state.value.motionPhase)
    }

    @Test
    fun `reply clips use one full cycle for every loop mode`() {
        val frames = (1..4).map { PetFrameRef.DrawableResRef(it) }
        val clip = PetActionClip("reply", frames)
        assertEquals(4, clip.cycleFrameCount)
        assertEquals(4, clip.copy(loopMode = PetLoopMode.LOOP).cycleFrameCount)
        assertEquals(6, clip.copy(loopMode = PetLoopMode.PING_PONG).cycleFrameCount)
        assertEquals(1, clip.copy(frames = frames.take(1), loopMode = PetLoopMode.PING_PONG).cycleFrameCount)
    }

    @Test
    fun `new replies and stale callbacks leave the current action running`() {
        val controller = PetMotionController(FakePetAssetProvider())
        controller.enqueueReplyActions("turn-multi", listOf("greet", "curtsy"))
        val first = controller.state.value
        controller.applyReplyExpression("gentle", true)
        controller.enqueueReplyActions("turn-later", listOf("wave"))

        assertEquals("greet", controller.state.value.activeActionId)
        assertEquals(first.actionRunId, controller.state.value.actionRunId)
        assertEquals(first.expressionId, controller.state.value.expressionId)
        assertEquals("curtsy", controller.state.value.upcomingReplyActionId)
        assertEquals(listOf("curtsy", "wave"), controller.state.value.pendingReplyActions)

        controller.finishReactionOrAction(runId = first.actionRunId)
        val second = controller.state.value
        assertEquals("curtsy", second.activeActionId)
        assertEquals("wave", second.upcomingReplyActionId)
        controller.finishReactionOrAction(runId = first.actionRunId)
        assertEquals(second, controller.state.value)

        controller.finishReactionOrAction(runId = second.actionRunId)
        assertEquals("wave", controller.state.value.activeActionId)
        assertNull(controller.state.value.upcomingReplyActionId)
    }

    @Test
    fun `audio url guard and outfit inference behave strictly`() {
        assertFalse(VoicePlayerManager.isPlayableAudioUrl(null))
        assertFalse(VoicePlayerManager.isPlayableAudioUrl(""))
        assertFalse(VoicePlayerManager.isPlayableAudioUrl("demo://voice/fake"))
        assertTrue(VoicePlayerManager.isPlayableAudioUrl("https://v3.local/api/mobile/audio/1.wav"))

        val casualState = KikimoraStatusState(outfit = "居家白裙与黑色拉链外套")
        assertEquals(StageOutfit.CASUAL, casualState.inferOutfit(AppMode.CHAT))
        val neutralState = KikimoraStatusState(outfit = "日常装")
        assertEquals(StageOutfit.CASUAL, neutralState.inferOutfit(AppMode.ENTERTAINMENT))
        assertEquals(StageOutfit.MAID, neutralState.inferOutfit(AppMode.CHAT))
    }
}
