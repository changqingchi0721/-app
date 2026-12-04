package com.example.pet

import com.example.data.model.StageOutfit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs
import kotlin.math.hypot

enum class PetMotionPhase(val badgeLabel: String) {
    IDLE("待机"),
    PICKED_UP("拎起"),
    AIRBORNE_DRAG("空中循环"),
    THROWN_FLIGHT("惯性飞行"),
    LANDING("松手落地"),
    PART_REACTION("部位反应"),
    REPLY_ACTION("回复动作")
}

data class PawFeedbackState(
    val id: Long,
    val localX: Float,
    val localY: Float
)

data class PetInteractionState(
    val motionPhase: PetMotionPhase = PetMotionPhase.IDLE,
    val activeActionId: String? = null,
    val activeBodyPart: PetBodyPart? = null,
    val expressionId: String = "neutral",
    val blushActive: Boolean = false,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val velocityX: Float = 0f,
    val velocityY: Float = 0f,
    val rotationDeg: Float = 0f,
    val squashX: Float = 1f,
    val squashY: Float = 1f,
    val hasCustomPosition: Boolean = false,
    val reactionWhisper: String? = null,
    val pawFeedback: PawFeedbackState? = null,
    val pendingReplyActions: List<String> = emptyList(),
    val lastProcessedTurnId: String? = null
) {
    val isUserInteracting: Boolean
        get() = motionPhase == PetMotionPhase.PICKED_UP ||
            motionPhase == PetMotionPhase.AIRBORNE_DRAG ||
            motionPhase == PetMotionPhase.THROWN_FLIGHT ||
            motionPhase == PetMotionPhase.LANDING
}

/**
 * Pure-Kotlin physics & action state machine for the interactive desktop pet.
 * Implements: pickup -> airborne loop -> slow drop or inertial flick -> mid-air catch ->
 * viewport-clamped landing -> idle, plus double-tap body part reactions and deferred
 * backend reply action_sequence playback.
 */
class PetMotionController(
    private val assetProvider: PetAssetProvider
) {
    private val _state = MutableStateFlow(PetInteractionState())
    val state: StateFlow<PetInteractionState> = _state.asStateFlow()

    private var viewportW = 0f
    private var viewportH = 0f
    private var petW = 0f
    private var petH = 0f
    private var defaultRestX = 0f
    private var defaultRestY = 0f
    private var pawSeq = 0L

    fun updateBounds(
        viewportWidthPx: Float,
        viewportHeightPx: Float,
        petWidthPx: Float,
        petHeightPx: Float,
        centerHorizontallyByDefault: Boolean = false
    ) {
        if (viewportWidthPx <= 0f || viewportHeightPx <= 0f || petWidthPx <= 0f || petHeightPx <= 0f) return
        viewportW = viewportWidthPx
        viewportH = viewportHeightPx
        petW = petWidthPx
        petH = petHeightPx

        val maxX = (viewportW - petW).coerceAtLeast(0f)
        val maxY = (viewportH - petH).coerceAtLeast(0f)
        val sideMargin = (viewportW * 0.03f).coerceAtMost(24f)

        defaultRestX = if (centerHorizontallyByDefault) {
            (maxX / 2f).coerceIn(0f, maxX)
        } else {
            (maxX - sideMargin).coerceIn(0f, maxX)
        }
        defaultRestY = maxY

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

    fun onGrabStart() {
        _state.update { cur ->
            cur.copy(
                motionPhase = PetMotionPhase.PICKED_UP,
                activeActionId = ACTION_PICKUP,
                activeBodyPart = null,
                velocityX = 0f,
                velocityY = 0f,
                rotationDeg = 0f,
                squashX = 0.95f,
                squashY = 1.05f,
                hasCustomPosition = true,
                reactionWhisper = null
            )
        }
    }

    fun onDragDelta(dx: Float, dy: Float) {
        val maxX = (viewportW - petW).coerceAtLeast(0f)
        val maxY = (viewportH - petH).coerceAtLeast(0f)
        _state.update { cur ->
            val nextX = (cur.offsetX + dx).coerceIn(0f, maxX)
            val nextY = (cur.offsetY + dy).coerceIn(0f, maxY)
            val targetTilt = (-dx * 0.45f).coerceIn(-16f, 16f)
            val smoothTilt = cur.rotationDeg * 0.72f + targetTilt * 0.28f
            cur.copy(
                motionPhase = PetMotionPhase.AIRBORNE_DRAG,
                activeActionId = ACTION_AIRBORNE_LOOP,
                offsetX = nextX,
                offsetY = nextY,
                velocityX = 0f,
                velocityY = 0f,
                rotationDeg = smoothTilt,
                squashX = 0.96f,
                squashY = 1.04f,
                hasCustomPosition = true
            )
        }
    }

    fun onDragRelease(velocityXPxPerSec: Float, velocityYPxPerSec: Float) {
        val maxY = (viewportH - petH).coerceAtLeast(0f)
        val cur = _state.value
        val speed = hypot(velocityXPxPerSec, velocityYPxPerSec)
        val isFlick = speed >= THROW_VELOCITY_THRESHOLD
        val isAboveFloor = cur.offsetY < (maxY - 4f)

        if (isFlick) {
            val clampedVx = velocityXPxPerSec.coerceIn(-MAX_THROW_SPEED, MAX_THROW_SPEED)
            val clampedVy = velocityYPxPerSec.coerceIn(-MAX_THROW_SPEED, MAX_THROW_SPEED)
            _state.update {
                it.copy(
                    motionPhase = PetMotionPhase.THROWN_FLIGHT,
                    activeActionId = ACTION_AIRBORNE_LOOP,
                    velocityX = clampedVx,
                    velocityY = clampedVy,
                    squashX = 0.96f,
                    squashY = 1.04f
                )
            }
        } else if (isAboveFloor) {
            // Slow release above floor: gently fall under gravity -> landing -> idle
            _state.update {
                it.copy(
                    motionPhase = PetMotionPhase.THROWN_FLIGHT,
                    activeActionId = ACTION_AIRBORNE_LOOP,
                    velocityX = velocityXPxPerSec * 0.15f,
                    velocityY = velocityYPxPerSec.coerceAtLeast(0f) * 0.15f,
                    squashX = 0.98f,
                    squashY = 1.02f
                )
            }
        } else {
            enterLanding()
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
        val maxY = (viewportH - petH).coerceAtLeast(0f)

        var vx = cur.velocityX * AIR_DRAG
        var vy = cur.velocityY + GRAVITY_PX_PER_SEC2 * dt
        var nextX = cur.offsetX + vx * dt
        var nextY = cur.offsetY + vy * dt

        // Bounce cleanly off left/right viewport edges so pet never leaves screen
        if (nextX <= 0f) {
            nextX = 0f
            vx = abs(vx) * WALL_RESTITUTION
        } else if (nextX >= maxX) {
            nextX = maxX
            vx = -abs(vx) * WALL_RESTITUTION
        }

        // Bounce off ceiling
        if (nextY <= 0f) {
            nextY = 0f
            vy = abs(vy) * WALL_RESTITUTION
        }

        // Floor contact -> landing squash & settle
        if (nextY >= maxY) {
            nextY = maxY
            val impactVy = abs(vy)
            if (impactVy > BOUNCE_STOP_VELOCITY) {
                vy = -impactVy * FLOOR_RESTITUTION
                vx *= 0.72f
                _state.update {
                    it.copy(
                        offsetX = nextX,
                        offsetY = nextY,
                        velocityX = vx,
                        velocityY = vy,
                        rotationDeg = (vx / 140f).coerceIn(-12f, 12f),
                        squashX = 1.06f,
                        squashY = 0.94f
                    )
                }
                return true
            } else {
                _state.update {
                    it.copy(
                        offsetX = nextX,
                        offsetY = maxY,
                        velocityX = 0f,
                        velocityY = 0f
                    )
                }
                enterLanding()
                return false
            }
        }

        _state.update {
            it.copy(
                offsetX = nextX,
                offsetY = nextY,
                velocityX = vx,
                velocityY = vy,
                rotationDeg = (vx / 110f).coerceIn(-16f, 16f),
                squashX = 0.97f,
                squashY = 1.03f
            )
        }
        return true
    }

    fun enterLanding() {
        _state.update { cur ->
            cur.copy(
                motionPhase = PetMotionPhase.LANDING,
                activeActionId = ACTION_LANDING,
                velocityX = 0f,
                velocityY = 0f,
                rotationDeg = 0f,
                squashX = 1.08f,
                squashY = 0.92f
            )
        }
    }

    fun finishLanding() {
        if (_state.value.motionPhase != PetMotionPhase.LANDING) return
        returnToIdleOrPlayQueued()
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
        val nx = (localX / petW).coerceIn(0f, 1f)
        val ny = (localY / petH).coerceIn(0f, 1f)
        val hit = assetProvider.hitTest(outfit, nx, ny) ?: return null

        val causesBlush = hit.part == PetBodyPart.EARS ||
            hit.part == PetBodyPart.CHEEK ||
            hit.part == PetBodyPart.CHEST ||
            hit.part == PetBodyPart.TAIL

        val tilt = when (hit.part) {
            PetBodyPart.EARS -> -6f
            PetBodyPart.HEAD -> 4f
            PetBodyPart.TAIL -> 7f
            PetBodyPart.BELLY -> -5f
            else -> 3f
        }

        _state.update { cur ->
            cur.copy(
                motionPhase = PetMotionPhase.PART_REACTION,
                activeActionId = hit.reactionActionId,
                activeBodyPart = hit.part,
                expressionId = if (causesBlush) "blush" else "smile",
                blushActive = causesBlush || cur.blushActive,
                rotationDeg = tilt,
                squashX = 1.04f,
                squashY = 0.96f,
                reactionWhisper = "${hit.label} · ${hit.part.reactionHint}"
            )
        }
        return hit
    }

    fun finishReactionOrAction() {
        val phase = _state.value.motionPhase
        if (phase != PetMotionPhase.PART_REACTION && phase != PetMotionPhase.REPLY_ACTION) return
        returnToIdleOrPlayQueued()
    }

    fun clearReactionWhisper() {
        _state.update { it.copy(reactionWhisper = null) }
    }

    fun applyReplyExpression(mood: String, blush: Boolean) {
        val expr = assetProvider.resolveExpressionId(mood, blush)
        _state.update { cur ->
            cur.copy(
                expressionId = expr,
                blushActive = blush || expr == "blush"
            )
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

        val mergedQueue = cur.pendingReplyActions + clean
        _state.update {
            it.copy(
                pendingReplyActions = mergedQueue,
                lastProcessedTurnId = turnId ?: it.lastProcessedTurnId
            )
        }
        if (cur.motionPhase == PetMotionPhase.IDLE) {
            playNextQueuedAction()
        }
    }

    fun resetPosition() {
        _state.update { cur ->
            cur.copy(
                motionPhase = PetMotionPhase.IDLE,
                activeActionId = null,
                activeBodyPart = null,
                offsetX = defaultRestX,
                offsetY = defaultRestY,
                velocityX = 0f,
                velocityY = 0f,
                rotationDeg = 0f,
                squashX = 1f,
                squashY = 1f,
                hasCustomPosition = false,
                reactionWhisper = null
            )
        }
    }

    private fun returnToIdleOrPlayQueued() {
        val queued = _state.value.pendingReplyActions
        if (queued.isNotEmpty()) {
            playNextQueuedAction()
        } else {
            _state.update { cur ->
                cur.copy(
                    motionPhase = PetMotionPhase.IDLE,
                    activeActionId = null,
                    activeBodyPart = null,
                    rotationDeg = 0f,
                    squashX = 1f,
                    squashY = 1f
                )
            }
        }
    }

    private fun playNextQueuedAction() {
        val queue = _state.value.pendingReplyActions
        if (queue.isEmpty()) {
            _state.update {
                it.copy(
                    motionPhase = PetMotionPhase.IDLE,
                    activeActionId = null,
                    rotationDeg = 0f,
                    squashX = 1f,
                    squashY = 1f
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
                activeBodyPart = null,
                pendingReplyActions = remaining,
                rotationDeg = 3.5f,
                squashX = 1.03f,
                squashY = 0.97f
            )
        }
    }

    companion object {
        const val ACTION_PICKUP = "pickup"
        const val ACTION_AIRBORNE_LOOP = "airborne_loop"
        const val ACTION_LANDING = "landing"
        const val ACTION_IDLE_BLINK = "idle_blink"

        const val THROW_VELOCITY_THRESHOLD = 550f
        const val MAX_THROW_SPEED = 2600f
        const val GRAVITY_PX_PER_SEC2 = 2400f
        const val AIR_DRAG = 0.992f
        const val WALL_RESTITUTION = 0.56f
        const val FLOOR_RESTITUTION = 0.32f
        const val BOUNCE_STOP_VELOCITY = 240f
    }
}
