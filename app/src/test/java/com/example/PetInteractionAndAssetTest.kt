package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.audio.InteractionVoiceBank
import com.example.audio.VoicePlayerManager
import com.example.data.model.StageOutfit
import com.example.pet.AssetManagerPetAssetProvider
import com.example.pet.PetBodyPart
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
        controller.enterLanding()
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
