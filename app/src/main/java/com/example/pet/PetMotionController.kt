package com.example.pet

import com.example.data.model.StageOutfit
import com.example.util.AppDiagnostics
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.random.Random

enum class PetMotionPhase {
    IDLE,
    BLUSH_IDLE,
    BLUSH_TRANSITION,
    PICKED_UP,
    AIRBORNE_DRAG,
    THROWN_FLIGHT,
    FINISHING_DRAG_LOOP,
    REWINDING_PICKUP,
    LANDING,
    PART_REACTION,
    REPLY_ACTION
}

data class PawFeedbackState(
    val id: Long,
    val localX: Float,
    val localY: Float
)

data class PetInteractionState(
    val motionPhase: PetMotionPhase = PetMotionPhase.IDLE,
    val activeActionId: String? = null,
    val actionRunId: Long = 0,
    val presentedActionRunId: Long? = null,
    val activeBodyPart: PetBodyPart? = null,
    val expressionId: String = "neutral",
    val blushActive: Boolean = false,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val velocityX: Float = 0f,
    val velocityY: Float = 0f,
    val hasCustomPosition: Boolean = false,
    val reactionWhisper: String? = null,
    val reactionWhisperMs: Long = 0,
    val blushIdleMs: Long = 0,
    val pawFeedback: PawFeedbackState? = null,
    val pendingReplyActions: List<String> = emptyList(),
    val upcomingReplyActionId: String? = null,
    val lastProcessedTurnId: String? = null
) {
    val isUserInteracting: Boolean
        get() = motionPhase == PetMotionPhase.PICKED_UP ||
            motionPhase == PetMotionPhase.AIRBORNE_DRAG ||
            motionPhase == PetMotionPhase.THROWN_FLIGHT ||
            motionPhase == PetMotionPhase.FINISHING_DRAG_LOOP ||
            motionPhase == PetMotionPhase.REWINDING_PICKUP ||
            motionPhase == PetMotionPhase.LANDING
}

/**
 * Pure-Kotlin physics & action state machine for the interactive desktop pet.
 * Implements: pickup -> airborne loop -> slow drop or inertial flick -> mid-air catch ->
 * viewport-clamped landing -> idle, plus double-tap body part reactions and deferred
 * backend reply action_sequence playback.
 */
class PetMotionController(
    private val assetProvider: PetAssetProvider,
    private val random: Random = Random.Default
) {
    private val _state = MutableStateFlow(PetInteractionState())
    val state: StateFlow<PetInteractionState> = _state.asStateFlow()

    private var viewportW = 0f
    private var viewportH = 0f
    private var petW = 0f
    private var petH = 0f
    private var pixelsPerDp = 1f
    private var defaultRestX = 0f
    private var defaultRestY = 0f
    private var pawSeq = 0L
    private var restingExpressionId = "neutral"
    private var restingBlush = false

    fun updateBounds(
        viewportWidthPx: Float,
        viewportHeightPx: Float,
        petWidthPx: Float,
        petHeightPx: Float,
        centerHorizontallyByDefault: Boolean = false,
        density: Float = 1f
    ) {
        if (viewportWidthPx <= 0f || viewportHeightPx <= 0f || petWidthPx <= 0f || petHeightPx <= 0f) return
        viewportW = viewportWidthPx
        viewportH = viewportHeightPx
        petW = petWidthPx
        petH = petHeightPx
        pixelsPerDp = density

        val maxX = (viewportW - petW).coerceAtLeast(0f)
        val maxY = (viewportH - petH).coerceAtLeast(0f)
        val sideMargin = (viewportW * 0.03f).coerceAtMost(24f)

        defaultRestX = if (centerHorizontallyByDefault) {
            (maxX / 2f).coerceIn(0f, maxX)
        } else {
            (maxX - sideMargin).coerceIn(0f, maxX)
        }
        defaultRestY = (maxY - 12f * pixelsPerDp).coerceAtLeast(0f)

        _state.update { cur ->
            if (!cur.hasCustomPosition) {
                cur.copy(offsetX = defaultRestX, offsetY = defaultRestY)
            } else {
                cur.copy(
                    offsetX = cur.offsetX.coerceIn(0f, maxX),
                    offsetY = cur.offsetY.coerceIn(0f, maxY)
                )
            }
        }
    }

    fun onGrabStart(outfit: StageOutfit = StageOutfit.MAID) {
        val casual = outfit == StageOutfit.CASUAL
        val pickup = if (casual) {
            CASUAL_DRAG_PAIRS.keys.filter { start ->
                assetProvider.resolveAction(outfit, start) != null &&
                    assetProvider.resolveAction(outfit, CASUAL_DRAG_PAIRS.getValue(start)) != null &&
                    assetProvider.resolveAction(outfit, "${start}_land") != null
            }.randomOrNull(random)
        } else {
            ACTION_PICKUP
        }
        _state.update { cur ->
            val catching = !casual && cur.motionPhase == PetMotionPhase.THROWN_FLIGHT
            cur.copy(
                motionPhase = if (pickup == null || catching) PetMotionPhase.AIRBORNE_DRAG else PetMotionPhase.PICKED_UP,
                activeActionId = if (catching) ACTION_AIRBORNE_LOOP else pickup,
                actionRunId = if (catching) cur.actionRunId else cur.actionRunId + 1,
                activeBodyPart = null,
                velocityX = 0f,
                velocityY = 0f,
                hasCustomPosition = true,
                reactionWhisper = null
            )
        }
    }

    fun onDragTo(x: Float, y: Float, outfit: StageOutfit = StageOutfit.MAID) {
        _state.update { cur ->
            if (cur.motionPhase != PetMotionPhase.PICKED_UP && cur.motionPhase != PetMotionPhase.AIRBORNE_DRAG) {
                return@update cur
            }
            cur.copy(
                offsetX = if (outfit == StageOutfit.CASUAL) x.coerceIn(0f, (viewportW - petW).coerceAtLeast(0f)) else x,
                offsetY = if (outfit == StageOutfit.CASUAL) y.coerceIn(0f, (viewportH - petH).coerceAtLeast(0f)) else y,
                hasCustomPosition = true
            )
        }
    }

    fun finishPickup(runId: Long = _state.value.actionRunId) {
        _state.update { cur ->
            if (cur.actionRunId != runId || cur.motionPhase != PetMotionPhase.PICKED_UP) return@update cur
            val loop = if (cur.activeActionId == ACTION_PICKUP) ACTION_AIRBORNE_LOOP
                else CASUAL_DRAG_PAIRS[cur.activeActionId]
            if (loop == null) return@update cur
            cur.copy(motionPhase = PetMotionPhase.AIRBORNE_DRAG, activeActionId = loop)
        }
    }

    fun onDragRelease(velocityXPxPerSec: Float, velocityYPxPerSec: Float, outfit: StageOutfit = StageOutfit.MAID) {
        val phase = _state.value.motionPhase
        if (phase == PetMotionPhase.PICKED_UP) {
            _state.update { it.copy(motionPhase = PetMotionPhase.REWINDING_PICKUP) }
            return
        }
        if (phase != PetMotionPhase.AIRBORNE_DRAG) return
        if (outfit == StageOutfit.CASUAL) {
            finishAirborneMotion()
            return
        }
        val scaledSpeed = hypot(velocityXPxPerSec, velocityYPxPerSec) * 0.42f
        if (scaledSpeed < 360f * pixelsPerDp) {
            val reachX = minOf(petW, viewportW) / 2f
            val reachY = minOf(petH, viewportH) / 2f
            _state.update { cur ->
                cur.copy(
                    offsetX = cur.offsetX.coerceIn(reachX - petW, viewportW - reachX),
                    offsetY = cur.offsetY.coerceIn(reachY - petH, viewportH - reachY)
                )
            }
            finishAirborneMotion()
            return
        }

        val ratio = 0.42f * minOf(1f, 950f * pixelsPerDp / scaledSpeed)
        _state.update { cur ->
            cur.copy(
                motionPhase = PetMotionPhase.THROWN_FLIGHT,
                activeActionId = ACTION_AIRBORNE_LOOP,
                velocityX = velocityXPxPerSec * ratio,
                velocityY = velocityYPxPerSec * ratio
            )
        }
    }

    /**
     * Advances physics for airborne flight / gravity drop.
     * Returns true while physics is still active; false once settled into LANDING.
     */
    fun stepPhysics(dtSeconds: Float): Boolean {
        val cur = _state.value
        if (cur.motionPhase != PetMotionPhase.THROWN_FLIGHT) return false
        val dt = dtSeconds.coerceIn(0.001f, 0.05f)
        val maxX = (viewportW - petW).coerceAtLeast(0f)
        val ground = defaultRestY
        var vx = cur.velocityX * 0.988f.pow(dt * 60f)
        var vy = cur.velocityY + (2000f * pixelsPerDp) * dt
        var nextX = cur.offsetX + vx * dt
        var nextY = cur.offsetY + vy * dt

        if (nextX <= 0f) {
            nextX = 0f
            vx = abs(vx) * 0.45f
        } else if (nextX >= maxX) {
            nextX = maxX
            vx = -abs(vx) * 0.45f
        }

        if (nextY <= 0f) {
            nextY = 0f
            vy = abs(vy) * 0.35f
        }

        if (nextY >= ground) {
            nextY = ground
            val impactVy = abs(vy)
            if (impactVy > 480f * pixelsPerDp) {
                vy = -impactVy * 0.18f
                vx *= 0.65f
            } else {
                vy = 0f
                vx *= 0.78f.pow(dt * 60f)
            }
        }

        _state.update {
            it.copy(
                offsetX = nextX,
                offsetY = nextY,
                velocityX = vx,
                velocityY = vy
            )
        }
        if (nextY >= ground && abs(vy) < 40f * pixelsPerDp && abs(vx) < 110f * pixelsPerDp) {
            finishAirborneMotion()
            return false
        }
        return true
    }

    private fun finishAirborneMotion() {
        _state.update {
            it.copy(motionPhase = PetMotionPhase.FINISHING_DRAG_LOOP, velocityX = 0f, velocityY = 0f)
        }
    }

    fun finishDragRelease(outfit: StageOutfit, runId: Long = _state.value.actionRunId) {
        val cur = _state.value
        if (cur.actionRunId != runId) return
        when (cur.motionPhase) {
            PetMotionPhase.REWINDING_PICKUP -> returnToIdleOrPlayQueued(outfit, restingBlush)
            PetMotionPhase.FINISHING_DRAG_LOOP -> {
                val pickup = CASUAL_DRAG_PAIRS.entries.firstOrNull { it.value == cur.activeActionId }?.key
                val landing = when {
                    outfit == StageOutfit.MAID -> ACTION_LANDING
                    pickup != null -> "${pickup}_land"
                    else -> null
                }
                if (landing == null) {
                    returnToIdleOrPlayQueued(outfit, restingBlush)
                } else {
                    _state.update { it.copy(motionPhase = PetMotionPhase.LANDING, activeActionId = landing) }
                }
            }
            else -> Unit
        }
    }

    fun finishLanding(outfit: StageOutfit = StageOutfit.MAID, runId: Long = _state.value.actionRunId) {
        val cur = _state.value
        if (cur.motionPhase != PetMotionPhase.LANDING || cur.actionRunId != runId) return
        val pickup = cur.activeActionId?.removeSuffix("_land")
        val blush = outfit == StageOutfit.MAID || (pickup != null && assetProvider.blushesAfter(pickup, outfit))
        if (!blush && outfit == StageOutfit.CASUAL) {
            restingBlush = false
            if (restingExpressionId == "blush") restingExpressionId = "neutral"
        }
        returnToIdleOrPlayQueued(outfit, blush)
    }

    fun onSingleTap(localX: Float, localY: Float) {
        pawSeq += 1L
        _state.update { cur ->
            cur.copy(
                pawFeedback = PawFeedbackState(
                    id = pawSeq,
                    localX = localX,
                    localY = localY
                )
            )
        }
    }

    fun clearPawFeedback(id: Long) {
        _state.update { cur ->
            if (cur.pawFeedback?.id == id) cur.copy(pawFeedback = null) else cur
        }
    }

    fun onDoubleTap(localX: Float, localY: Float, outfit: StageOutfit): PetHitZone? {
        if (petW <= 0f || petH <= 0f) return null
        val current = _state.value
        if (current.isUserInteracting || current.motionPhase == PetMotionPhase.PART_REACTION ||
            current.motionPhase == PetMotionPhase.REPLY_ACTION
        ) return null
        val nx = (localX / petW).coerceIn(0f, 1f)
        val ny = (localY / petH).coerceIn(0f, 1f)
        val hit = assetProvider.hitTest(outfit, nx, ny)
        val actionId = assetProvider.chooseInteraction(outfit, hit) ?: return null
        val causesBlush = assetProvider.blushesAfter(actionId, outfit)

        _state.update { cur ->
            cur.copy(
                motionPhase = PetMotionPhase.PART_REACTION,
                activeActionId = actionId,
                actionRunId = cur.actionRunId + 1,
                activeBodyPart = hit?.part,
                expressionId = if (causesBlush) "blush" else "smile",
                blushActive = causesBlush,
                reactionWhisper = null
            )
        }
        return hit
    }

    fun finishReactionOrAction(
        outfit: StageOutfit = StageOutfit.MAID,
        runId: Long = _state.value.actionRunId
    ) {
        val current = _state.value
        if (current.actionRunId != runId) return
        val phase = current.motionPhase
        if (phase == PetMotionPhase.BLUSH_TRANSITION) {
            returnToIdleOrPlayQueued(outfit, blush = false)
            return
        }
        if (phase != PetMotionPhase.PART_REACTION && phase != PetMotionPhase.REPLY_ACTION) return
        val marked = current.activeActionId?.let { assetProvider.blushesAfter(it, outfit) } ?: false
        returnToIdleOrPlayQueued(outfit, marked || (phase == PetMotionPhase.REPLY_ACTION && restingBlush))
    }

    fun onActionFramePresented(actionId: String, runId: Long) {
        val active = _state.value
        if (active.activeActionId != actionId || active.actionRunId != runId ||
            active.presentedActionRunId == runId
        ) return
        _state.update { cur ->
            if ((cur.motionPhase == PetMotionPhase.PART_REACTION || cur.motionPhase == PetMotionPhase.BLUSH_IDLE ||
                    cur.motionPhase == PetMotionPhase.REPLY_ACTION) &&
                cur.activeActionId == actionId && cur.actionRunId == runId
            ) cur.copy(presentedActionRunId = runId)
            else cur
        }
        if (active.motionPhase == PetMotionPhase.REPLY_ACTION) AppDiagnostics.record(AppDiagnostics.Event.REPLY_ACTION_FRAME)
    }

    fun showInteractionCaption(text: String, durationMs: Long) {
        _state.update { it.copy(reactionWhisper = text, reactionWhisperMs = durationMs) }
    }

    fun finishBlushIdle(outfit: StageOutfit = StageOutfit.MAID) {
        if (_state.value.motionPhase != PetMotionPhase.BLUSH_IDLE) return
        if (restingBlush) {
            restingBlush = false
            restingExpressionId = "neutral"
        }
        val transition = assetProvider.resolveAction(outfit, if (outfit == StageOutfit.CASUAL) "casual_blush_to_calm" else "blush_to_calm")
        if (transition == null) {
            enterRest()
        } else {
            _state.update { cur ->
                cur.copy(
                    motionPhase = PetMotionPhase.BLUSH_TRANSITION,
                    activeActionId = transition.actionId,
                    actionRunId = cur.actionRunId + 1,
                    expressionId = restingExpressionId,
                    blushActive = false
                )
            }
        }
    }

    fun clearReactionWhisper() {
        _state.update { it.copy(reactionWhisper = null) }
    }

    fun applyReplyExpression(mood: String, blush: Boolean) {
        val expr = assetProvider.resolveExpressionId(mood, blush)
        restingExpressionId = expr
        restingBlush = blush || expr == "blush"
        _state.update { cur ->
            if (cur.motionPhase == PetMotionPhase.PART_REACTION || cur.motionPhase == PetMotionPhase.BLUSH_IDLE ||
                cur.motionPhase == PetMotionPhase.REPLY_ACTION
            ) cur
            else cur.copy(expressionId = restingExpressionId, blushActive = restingBlush)
        }
    }

    /**
     * Queues optional backend reply actions (`turn_id` + `action_sequence`).
     * Never interrupts an active user drag/throw; plays sequentially once pet returns to IDLE.
     */
    fun enqueueReplyActions(turnId: String?, actions: List<String>) {
        val clean = actions.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) return
        val cur = _state.value
        if (!turnId.isNullOrBlank() && cur.lastProcessedTurnId == turnId) return
        AppDiagnostics.record(AppDiagnostics.Event.REPLY_ACTION_QUEUED)

        val mergedQueue = cur.pendingReplyActions + clean
        _state.update {
            it.copy(
                pendingReplyActions = mergedQueue,
                upcomingReplyActionId = mergedQueue.first(),
                lastProcessedTurnId = turnId ?: it.lastProcessedTurnId
            )
        }
        if (cur.motionPhase == PetMotionPhase.IDLE || cur.motionPhase == PetMotionPhase.BLUSH_IDLE) {
            playNextQueuedAction()
        }
    }

    fun resetPosition() {
        _state.update { cur ->
            cur.copy(
                motionPhase = PetMotionPhase.IDLE,
                activeActionId = null,
                activeBodyPart = null,
                expressionId = restingExpressionId,
                blushActive = restingBlush,
                offsetX = defaultRestX,
                offsetY = defaultRestY,
                velocityX = 0f,
                velocityY = 0f,
                hasCustomPosition = false,
                reactionWhisper = null
            )
        }
    }

    private fun returnToIdleOrPlayQueued(outfit: StageOutfit, blush: Boolean) {
        if (_state.value.pendingReplyActions.isNotEmpty()) {
            playNextQueuedAction()
            return
        }
        if (blush && assetProvider.hasExternalManifest()) {
            val idleAction = assetProvider.chooseBlushIdle(outfit)
            _state.update { cur ->
                cur.copy(
                    motionPhase = PetMotionPhase.BLUSH_IDLE,
                    activeActionId = idleAction,
                    actionRunId = cur.actionRunId + 1,
                    activeBodyPart = null,
                    expressionId = "blush",
                    blushActive = true,
                    blushIdleMs = Random.nextLong(4000L, 8001L)
                )
            }
        } else {
            enterRest()
        }
    }

    private fun enterRest() {
        _state.update {
            it.copy(
                motionPhase = PetMotionPhase.IDLE,
                activeActionId = null,
                activeBodyPart = null,
                expressionId = restingExpressionId,
                blushActive = restingBlush
            )
        }
    }

    private fun playNextQueuedAction() {
        val queue = _state.value.pendingReplyActions
        if (queue.isEmpty()) {
            _state.update {
                it.copy(
                    motionPhase = PetMotionPhase.IDLE,
                    activeActionId = null
                )
            }
            return
        }
        val nextAction = queue.first()
        val remaining = queue.drop(1)
        _state.update { cur ->
            cur.copy(
                motionPhase = PetMotionPhase.REPLY_ACTION,
                activeActionId = nextAction,
                actionRunId = cur.actionRunId + 1,
                activeBodyPart = null,
                pendingReplyActions = remaining,
                upcomingReplyActionId = remaining.firstOrNull()
            )
        }
    }

    companion object {
        const val ACTION_PICKUP = "pickup"
        const val ACTION_AIRBORNE_LOOP = "airborne_loop"
        const val ACTION_LANDING = "landing"
        const val ACTION_IDLE_BLINK = "idle_blink"

        private val CASUAL_DRAG_PAIRS = mapOf(
            "casual_drag_cover_face" to "casual_drag_cover_face_loop",
            "casual_drag_sleeves" to "casual_drag_sleeves_loop"
        )

        fun isPickupAction(actionId: String?): Boolean =
            actionId == ACTION_PICKUP || actionId in CASUAL_DRAG_PAIRS
    }
}
