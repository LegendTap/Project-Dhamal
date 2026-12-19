package com.example.world

import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.RouteGraph
import com.example.world.blueprint.RouteType
import com.example.world.blueprint.StratumSystem
import com.example.world.blueprint.VerticalLinkState
import com.example.world.infra.InfrastructureGraph
import com.example.world.infra.PowerState
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * Single authoritative transit state machine (UNI 4v 4D).
 *
 * State transitions:
 *   IDLE -> VALIDATING -> DEPARTING -> CRUISE -> STAGING -> ARRIVING -> COMMITTED -> IDLE
 *   ABORTED is reachable from any state before COMMITTED (staging error, power loss, invalid dest).
 *
 * Guarantees:
 * - persistentWorldSeed NEVER mutates across transits (no System.nanoTime() scrambling).
 * - Persistent door state is never wiped on transit.
 * - Train nose & tail stay strictly inside z in (-75.70, +75.70) (clamped using measured dimensions).
 * - Non-reversing forward-only (Northward deltaZ <= 0) cave-loop motion: depart 0 -> -32 m, hold
 *   steady during STAGING, wrap once inside the dark enclosed tunnel to +32 m on entering ARRIVING,
 *   then decelerate forward +32 -> 0 m to the exact docked pose.
 * - Exactly one idempotent onTransitCommitted callback fires per committed transit.
 * - Injectable clock (clockMs) enables deterministic JVM unit testing with fake time & fault injection.
 */
enum class TransitState {
    IDLE,
    VALIDATING,
    DEPARTING,
    CRUISE,
    STAGING,
    ARRIVING,
    COMMITTED,
    ABORTED
}

enum class TransitFailureReason {
    NONE,
    ALREADY_IN_TRANSIT,
    UNKNOWN_STATION,
    STATION_LOCKED,
    ELEVATOR_POWER_LOSS,
    STAGING_FAILED,
    VALIDATION_FAILED
}

data class TransitRequest(
    val destinationStationId: String,
    val targetTier: RenderTier,
    val unlockedStations: Set<String> = RouteGraph.majorStations.map { it.id }.toSet(),
    val offlineBuses: Set<String> = emptySet(),
    val openBreakers: Set<String> = emptySet(),
    val floodedBuses: Set<String> = emptySet()
)

data class TransitCommitEvent(
    val stationId: String,
    val tier: RenderTier,
    val persistentSeed: Long,
    val expeditionSeed: Long,
    val completedTransits: Int,
    val commitToken: Long
)

data class TrainClearanceSnapshot(
    val clearanceXWest: Double,
    val clearanceXEast: Double,
    val clearanceYTop: Double,
    val clearanceZNorth: Double,
    val clearanceZSouth: Double,
    val platformLipGapDocked: Double
) {
    val minTransitX: Double get() = min(clearanceXWest, clearanceXEast)
    val minTransitZ: Double get() = min(clearanceZNorth, clearanceZSouth)

    fun toDebugLine(): String =
        "CLR X=%.2f Y=%.2f Z=%.1f".format(
            java.util.Locale.ROOT,
            minTransitX,
            clearanceYTop,
            minTransitZ
        )
}

data class TransitFrameOutput(
    val state: TransitState,
    val isActive: Boolean,
    val doorsLocked: Boolean,
    val doorClosedFraction: Float,
    val trainOffsetZ: Double,
    val swayOffsetX: Float,
    val swayRollRad: Float,
    val progress: Float,
    val failureReason: TransitFailureReason,
    val pendingExpeditionSeed: Long,
    val activeStationId: String,
    val activeTier: RenderTier,
    val wrappedToArrivalThisFrame: Boolean = false,
    val hideStationForCruise: Boolean = false,
    val caveScrollOffsetM: Double = 0.0
)

class TransitController(
    val persistentWorldSeed: Long,
    initialStationId: String = "CENTRAL_METRO_STATION",
    initialTier: RenderTier = RenderTier.T1,
    initialCompletedTransits: Int = 0,
    private val infrastructureGraph: InfrastructureGraph = InfrastructureGraph(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val transitDurationSec: Float = DEFAULT_TRANSIT_DURATION_SEC,
    private val onTransitCommitted: ((TransitCommitEvent) -> Unit)? = null
) {
    var state: TransitState = TransitState.IDLE
        private set

    var lastFailureReason: TransitFailureReason = TransitFailureReason.NONE
        private set

    var currentStationId: String = initialStationId
        private set

    var currentTier: RenderTier = initialTier
        private set

    var currentExpeditionSeed: Long = initialExpeditionSeed(persistentWorldSeed, initialCompletedTransits)
        private set

    var completedTransits: Int = initialCompletedTransits
        private set

    var doorClosedFraction: Float = 0f
        private set

    var trainOffsetZ: Double = 0.0
        private set

    var swayOffsetX: Float = 0f
        private set

    var swayRollRad: Float = 0f
        private set

    private var elapsedSec: Float = 0f
    private var lastClockMs: Long = 0L
    private var pendingStationId: String = initialStationId
    private var pendingTier: RenderTier = initialTier
    private var pendingExpeditionSeed: Long = currentExpeditionSeed
    private var stagingRequested: Boolean = false
    private var stagingSucceeded: Boolean = false
    private var wrappedForArrival: Boolean = false
    private var arrivalStartProgress: Float = CRUISE_END_PROGRESS
    private var caveScrollOffsetM: Double = 0.0
    private var commitTokenCounter: Long = 0L
    private var activeCommitToken: Long = 0L
    private val committedTokens = LinkedHashSet<Long>()

    val isTransitActive: Boolean
        get() = state == TransitState.VALIDATING ||
            state == TransitState.DEPARTING ||
            state == TransitState.CRUISE ||
            state == TransitState.STAGING ||
            state == TransitState.ARRIVING

    val doorsLocked: Boolean
        get() = isTransitActive

    val pendingDestinationStationId: String get() = pendingStationId
    val pendingTargetTier: RenderTier get() = pendingTier
    val pendingSeedForStaging: Long get() = pendingExpeditionSeed

    /**
     * Validates a transit request against real unlocked MAJOR_STATION destinations along METRO_MAIN
     * and InfrastructureGraph power gating for vertical tier shifts.
     */
    fun validate(request: TransitRequest): TransitFailureReason {
        if (isTransitActive) return TransitFailureReason.ALREADY_IN_TRANSIT
        val station = RouteGraph.majorStations.firstOrNull { it.id == request.destinationStationId }
            ?: return TransitFailureReason.UNKNOWN_STATION
        if (station.id !in request.unlockedStations) {
            return TransitFailureReason.STATION_LOCKED
        }
        // Confirm station belongs to a METRO_MAIN route or is the hub
        val onMetroMain = station.id == "CENTRAL_METRO_STATION" ||
            RouteGraph.routes.any { r ->
                r.type == RouteType.METRO_MAIN &&
                    (r.fromNode == station.id || r.toNode == station.id)
            }
        if (!onMetroMain) return TransitFailureReason.VALIDATION_FAILED

        if (request.targetTier != currentTier) {
            val link = StratumSystem.verticalConnections.firstOrNull { vc ->
                vc.state == VerticalLinkState.ACTIVE &&
                    ((vc.fromTier == currentTier && vc.toTier == request.targetTier) ||
                        (vc.toTier == currentTier && vc.fromTier == request.targetTier))
            } ?: return TransitFailureReason.VALIDATION_FAILED
            val solved = infrastructureGraph.solve(
                offlineBuses = request.offlineBuses,
                openBreakers = request.openBreakers,
                floodedBuses = request.floodedBuses
            )
            val busState = solved.busStates[link.powerBus]
            if (busState != PowerState.POWERED && busState != PowerState.EMERGENCY) {
                return TransitFailureReason.ELEVATOR_POWER_LOSS
            }
        }
        return TransitFailureReason.NONE
    }

    /**
     * Starts an authorized transit loop. Returns NONE on launch or typed failure reason on abort.
     */
    fun startTransit(request: TransitRequest): TransitFailureReason {
        val reason = validate(request)
        if (reason != TransitFailureReason.NONE) {
            lastFailureReason = reason
            state = TransitState.ABORTED
            return reason
        }
        lastFailureReason = TransitFailureReason.NONE
        pendingStationId = request.destinationStationId
        pendingTier = request.targetTier
        // Deterministic expedition seed rooted in persistentWorldSeed + transit index (never System.nanoTime)
        pendingExpeditionSeed = deriveExpeditionSeed(persistentWorldSeed, completedTransits + 1, pendingStationId)
        elapsedSec = 0f
        lastClockMs = clockMs()
        stagingRequested = false
        stagingSucceeded = false
        wrappedForArrival = false
        arrivalStartProgress = CRUISE_END_PROGRESS
        caveScrollOffsetM = 0.0
        activeCommitToken = ++commitTokenCounter
        state = TransitState.DEPARTING
        return TransitFailureReason.NONE
    }

    /**
     * Marks off-frame staging complete (or failed). Failure immediately aborts and keeps train docked.
     */
    fun reportStagingResult(success: Boolean): Boolean {
        if (!isTransitActive) return false
        if (!success) {
            abort(TransitFailureReason.STAGING_FAILED)
            return false
        }
        stagingSucceeded = true
        return true
    }

    /**
     * Aborts transit from any pre-COMMITTED state. Safe to invoke on staging error or power loss.
     */
    fun abort(reason: TransitFailureReason) {
        if (state == TransitState.COMMITTED) return
        lastFailureReason = reason
        state = TransitState.ABORTED
        trainOffsetZ = 0.0
        swayOffsetX = 0f
        swayRollRad = 0f
        stagingRequested = false
        stagingSucceeded = false
        wrappedForArrival = false
        arrivalStartProgress = CRUISE_END_PROGRESS
        caveScrollOffsetM = 0.0
        pendingStationId = currentStationId
        pendingTier = currentTier
        pendingExpeditionSeed = currentExpeditionSeed
    }

    /**
     * Advances the state machine by dt (seconds). If dtOverrideSec is null, derives elapsed delta from clockMs.
     */
    fun update(dtOverrideSec: Float? = null): TransitFrameOutput {
        val now = clockMs()
        val dt = (dtOverrideSec ?: ((now - lastClockMs).coerceAtLeast(0L) / 1000f)).coerceIn(0f, 0.25f)
        lastClockMs = now
        var wrappedThisFrame = false

        when (state) {
            TransitState.IDLE, TransitState.ABORTED, TransitState.COMMITTED -> {
                if (doorClosedFraction > 0f) {
                    doorClosedFraction = (doorClosedFraction - dt / DOOR_ANIM_SEC).coerceIn(0f, 1f)
                }
                if (state == TransitState.COMMITTED) {
                    state = TransitState.IDLE
                }
                trainOffsetZ = 0.0
                swayOffsetX = 0f
                swayRollRad = 0f
            }

            TransitState.VALIDATING -> {
                // Transient; startTransit transitions immediately to DEPARTING or ABORTED.
            }

            TransitState.DEPARTING, TransitState.CRUISE, TransitState.STAGING, TransitState.ARRIVING -> {
                elapsedSec += dt
                val progress = (elapsedSec / transitDurationSec).coerceIn(0f, 1f)
                doorClosedFraction = (elapsedSec / DOOR_ANIM_SEC).coerceIn(0f, 1f)

                val safeMaxNorthDisp = safeMaxNorthDisplacement()
                val safeMaxSouthDisp = safeMaxSouthDisplacement()

                val enteringArrival = progress >= CRUISE_END_PROGRESS && stagingSucceeded
                val speedFactor: Float

                if (!enteringArrival) {
                    // Forward-only departure & cruise into the North enclosed cave (deltaZ <= 0).
                    // During STAGING, train holds steady at -safeMaxNorthDisp (deltaZ == 0).
                    val u = (progress / CRUISE_END_PROGRESS).coerceIn(0f, 1f)
                    val eased = u * u * (3f - 2f * u)
                    trainOffsetZ = -(eased.toDouble() * safeMaxNorthDisp)
                    val ramp = (progress / DEPART_END_PROGRESS).coerceIn(0f, 1f)
                    speedFactor = ramp * ramp * (3f - 2f * ramp)
                } else {
                    if (!wrappedForArrival) {
                        wrappedForArrival = true
                        wrappedThisFrame = true
                        arrivalStartProgress = progress.coerceAtMost(0.95f)
                    }
                    // Single seamless cave-loop wrap to destination South cave (+safeMaxSouthDisp),
                    // then forward-only deceleration (Northward, deltaZ <= 0) into the docked pose.
                    val span = (1f - arrivalStartProgress).coerceAtLeast(1e-4f)
                    val v = ((progress - arrivalStartProgress) / span).coerceIn(0f, 1f)
                    val easedArrive = 1f - (1f - v) * (1f - v)
                    trainOffsetZ = (1.0 - easedArrive.toDouble()) * safeMaxSouthDisp
                    speedFactor = (1f - v).coerceIn(0f, 1f)
                }

                swayOffsetX = sin(elapsedSec * 10.5f) * (MAX_SWAY_DYNAMIC_X * speedFactor + MAX_SWAY_BASE_X)
                swayRollRad = sin(elapsedSec * 4.4f) * (0.009f * speedFactor)
                caveScrollOffsetM = (caveScrollOffsetM + dt * (CAVE_CRUISE_SPEED_MPS * speedFactor)) % CAVE_STRUCTURE_PERIOD_M

                state = when {
                    progress < DEPART_END_PROGRESS -> TransitState.DEPARTING
                    progress < CRUISE_END_PROGRESS -> TransitState.CRUISE
                    !stagingSucceeded -> {
                        stagingRequested = true
                        TransitState.STAGING
                    }
                    progress < 1.0f -> TransitState.ARRIVING
                    else -> commitAtomic()
                }
            }
        }

        val progress = if (isTransitActive) (elapsedSec / transitDurationSec).coerceIn(0f, 1f) else 0f
        val hideStation = state == TransitState.CRUISE ||
            state == TransitState.STAGING ||
            (state == TransitState.ARRIVING && progress < ARRIVE_REVEAL_PROGRESS)
        return TransitFrameOutput(
            state = state,
            isActive = isTransitActive,
            doorsLocked = doorsLocked,
            doorClosedFraction = doorClosedFraction,
            trainOffsetZ = trainOffsetZ,
            swayOffsetX = swayOffsetX,
            swayRollRad = swayRollRad,
            progress = progress,
            failureReason = lastFailureReason,
            pendingExpeditionSeed = pendingExpeditionSeed,
            activeStationId = currentStationId,
            activeTier = currentTier,
            wrappedToArrivalThisFrame = wrappedThisFrame,
            hideStationForCruise = hideStation,
            caveScrollOffsetM = caveScrollOffsetM
        )
    }

    /**
     * Explicit idempotent commit helper — safe to call multiple times; callback fires at most once per token.
     */
    fun commitAtomic(): TransitState {
        if (!stagingSucceeded) {
            abort(TransitFailureReason.STAGING_FAILED)
            return TransitState.ABORTED
        }
        if (activeCommitToken in committedTokens) {
            return TransitState.COMMITTED
        }
        committedTokens.add(activeCommitToken)
        currentStationId = pendingStationId
        currentTier = pendingTier
        currentExpeditionSeed = pendingExpeditionSeed
        completedTransits++
        trainOffsetZ = 0.0
        swayOffsetX = 0f
        swayRollRad = 0f
        wrappedForArrival = false
        arrivalStartProgress = CRUISE_END_PROGRESS
        state = TransitState.COMMITTED

        onTransitCommitted?.invoke(
            TransitCommitEvent(
                stationId = currentStationId,
                tier = currentTier,
                persistentSeed = persistentWorldSeed,
                expeditionSeed = currentExpeditionSeed,
                completedTransits = completedTransits,
                commitToken = activeCommitToken
            )
        )
        return TransitState.COMMITTED
    }

    fun shouldPrepareStaging(): Boolean =
        !stagingSucceeded && (
            state == TransitState.DEPARTING ||
                state == TransitState.CRUISE ||
                state == TransitState.STAGING
            )

    fun shouldStageNow(): Boolean = stagingRequested && !stagingSucceeded && isTransitActive

    fun computeWallClearance(
        swayX: Float = swayOffsetX,
        offsetZ: Double = trainOffsetZ
    ): TrainClearanceSnapshot = computeWallClearanceForPose(swayX, offsetZ)

    companion object {
        const val DEFAULT_TRANSIT_DURATION_SEC = 5.6f
        const val DOOR_ANIM_SEC = 0.65f
        const val DEPART_END_PROGRESS = 0.14f
        const val CRUISE_END_PROGRESS = 0.45f
        const val ARRIVE_REVEAL_PROGRESS = 0.86f
        const val MAX_SWAY_DYNAMIC_X = 0.011f
        const val MAX_SWAY_BASE_X = 0.002f
        const val MAX_SWAY_PEAK_X = MAX_SWAY_DYNAMIC_X + MAX_SWAY_BASE_X

        // Repeating track cave geometry period: LCM(ties=2m, ribs=6m, emergencyLights=12m) = 12.0 m.
        const val CAVE_STRUCTURE_PERIOD_M = 12.0
        const val WRAP_PERIOD_MULTIPLIER = 5
        const val WRAP_DISTANCE_M = CAVE_STRUCTURE_PERIOD_M * WRAP_PERIOD_MULTIPLIER // 60.0 m exact
        const val CAVE_CRUISE_SPEED_MPS = 30.0

        const val TRAIN_ORIGIN_X = -3.90
        const val TRAIN_HALF_WIDTH_X = 2.125
        const val TRAIN_TOP_Y = 3.24
        const val TRAIN_HALF_LENGTH_Z = 19.7025

        const val TRACK_CAVE_WEST_INNER_X = -10.60
        const val TRACK_CAVE_EAST_INNER_X = -1.26
        const val TRACK_CAVE_BEAM_BOTTOM_Y = 6.175
        const val TRACK_CAVE_NORTH_INNER_Z = -75.70
        const val TRACK_CAVE_SOUTH_INNER_Z = 75.70
        const val PLATFORM_OVERHANG_INNER_X = -1.74

        const val TRANSIT_NOSE_SAFETY_MARGIN = 2.0
        // Half of exact 60.0 m wrap (5 * 12.0 m): train travels 0 -> -30 m, wraps +60 m -> +30 m, arrives +30 -> 0 m.
        const val MAX_TRANSIT_NORTH_DISPLACEMENT = WRAP_DISTANCE_M * 0.5
        const val MAX_TRANSIT_SOUTH_DISPLACEMENT = WRAP_DISTANCE_M * 0.5

        fun safeMaxNorthDisplacement(): Double = min(
            MAX_TRANSIT_NORTH_DISPLACEMENT,
            (-TRACK_CAVE_NORTH_INNER_Z) - TRAIN_HALF_LENGTH_Z - TRANSIT_NOSE_SAFETY_MARGIN
        ).coerceAtLeast(0.0)

        fun safeMaxSouthDisplacement(): Double = min(
            MAX_TRANSIT_SOUTH_DISPLACEMENT,
            TRACK_CAVE_SOUTH_INNER_Z - TRAIN_HALF_LENGTH_Z - TRANSIT_NOSE_SAFETY_MARGIN
        ).coerceAtLeast(0.0)

        fun computeWallClearanceForPose(swayX: Float, offsetZ: Double): TrainClearanceSnapshot {
            val trainMinX = TRAIN_ORIGIN_X - TRAIN_HALF_WIDTH_X + swayX
            val trainMaxX = TRAIN_ORIGIN_X + TRAIN_HALF_WIDTH_X + swayX
            val trainMinZ = offsetZ - TRAIN_HALF_LENGTH_Z
            val trainMaxZ = offsetZ + TRAIN_HALF_LENGTH_Z
            return TrainClearanceSnapshot(
                clearanceXWest = trainMinX - TRACK_CAVE_WEST_INNER_X,
                clearanceXEast = TRACK_CAVE_EAST_INNER_X - trainMaxX,
                clearanceYTop = TRACK_CAVE_BEAM_BOTTOM_Y - TRAIN_TOP_Y,
                clearanceZNorth = trainMinZ - TRACK_CAVE_NORTH_INNER_Z,
                clearanceZSouth = TRACK_CAVE_SOUTH_INNER_Z - trainMaxZ,
                platformLipGapDocked = PLATFORM_OVERHANG_INNER_X - (TRAIN_ORIGIN_X + TRAIN_HALF_WIDTH_X)
            )
        }

        fun overlapsTrainSweptVolume(collider: AabbCollider): Boolean {
            val sweptMinX = TRAIN_ORIGIN_X - TRAIN_HALF_WIDTH_X - MAX_SWAY_PEAK_X
            val sweptMaxX = TRAIN_ORIGIN_X + TRAIN_HALF_WIDTH_X + MAX_SWAY_PEAK_X
            val sweptMinZ = -safeMaxNorthDisplacement() - TRAIN_HALF_LENGTH_Z
            val sweptMaxZ = safeMaxSouthDisplacement() + TRAIN_HALF_LENGTH_Z
            return collider.maxX > sweptMinX &&
                collider.minX < sweptMaxX &&
                collider.maxZ > sweptMinZ &&
                collider.minZ < sweptMaxZ
        }

        fun initialExpeditionSeed(persistentWorldSeed: Long, completedTransits: Int): Long =
            if (completedTransits <= 0) {
                persistentWorldSeed
            } else {
                CanonicalEdgeResolver.mixTuple(
                    persistentWorldSeed, 0x54524E53L, completedTransits.toLong(), 0L, 1L
                )
            }

        fun deriveExpeditionSeed(persistentWorldSeed: Long, nextTransitIndex: Int, stationId: String): Long {
            var nameHash = -3750763034362895579L // FNV-1a 64-bit offset basis
            for (ch in stationId) {
                nameHash = (nameHash xor ch.code.toLong()) * 1099511628211L
            }
            return CanonicalEdgeResolver.mixTuple(
                persistentWorldSeed, 0x54524E53L, nextTransitIndex.toLong(), nameHash, 7L
            )
        }
    }
}
