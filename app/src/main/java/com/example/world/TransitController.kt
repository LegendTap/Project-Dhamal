package com.example.world

import com.example.world.blueprint.RailwayNodeType
import com.example.world.blueprint.RenderTier
import com.example.world.blueprint.RouteGraph
import com.example.world.blueprint.RouteStatus
import com.example.world.blueprint.RouteType
import com.example.world.blueprint.StratumSystem
import com.example.world.blueprint.VerticalConnection
import com.example.world.blueprint.VerticalLinkKind
import com.example.world.blueprint.VerticalLinkState
import com.example.world.infra.InfrastructureGraph
import com.example.world.infra.PowerState
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sin

/**
 * Single authoritative transit state machine (UNI 4v 4D / UNI 5v corrective pass).
 *
 * State transitions:
 *   IDLE -> VALIDATING -> DEPARTING -> CRUISE -> STAGING -> ARRIVING -> COMMITTED -> IDLE
 *   ABORTED is reachable from any state before COMMITTED (staging error, power loss, invalid dest).
 *
 * Guarantees:
 * - persistentWorldSeed NEVER mutates across transits (no System.nanoTime() scrambling).
 * - Persistent door state is never wiped on transit.
 * - Vertical tier shifts resolve destination station/node and actual RouteGraph route FIRST,
 *   then select the exact VerticalConnection associated with that destination — never silently
 *   picking the first connection matching a tier pair.
 * - Train nose & tail stay strictly inside z in (-75.70, +75.70) (clamped using measured dimensions).
 * - Non-reversing forward-only (Northward deltaZ <= 0) cave-loop motion: depart 0 -> -30 m, hold
 *   steady during STAGING, wrap once (+60 m = 5 x 12 m) inside the dark enclosed tunnel to +30 m
 *   on entering ARRIVING, then decelerate forward +30 -> 0 m to the exact docked pose.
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
    VALIDATION_FAILED,
    ROUTE_CONNECTION_MISMATCH,
    CONNECTION_COLLAPSED
}

data class TransitRequest(
    val destinationStationId: String,
    val targetTier: RenderTier,
    val unlockedStations: Set<String> = RouteGraph.majorStations.map { it.id }.toSet(),
    val offlineBuses: Set<String> = emptySet(),
    val openBreakers: Set<String> = emptySet(),
    val floodedBuses: Set<String> = emptySet(),
    val destinationNodeId: String? = null,
    val verticalConnectionId: String? = null,
    val allowEmergencyOperation: Boolean = true,
    val allowRestrictedRoutes: Boolean = false
)

data class VerticalConnectionResolution(
    val connection: VerticalConnection?,
    val routePath: List<String>?,
    val failureReason: TransitFailureReason,
    val detail: String
)

data class TransitCommitEvent(
    val stationId: String,
    val tier: RenderTier,
    val persistentSeed: Long,
    val expeditionSeed: Long,
    val completedTransits: Int,
    val commitToken: Long,
    val verticalConnectionId: String? = null,
    val destinationNodeId: String? = null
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
    val caveScrollOffsetM: Double = 0.0,
    val frameIndex: Long = 0L,
    val audioTransitIntensity: Float = 0f,
    val activeVerticalConnectionId: String? = null,
    val finalDockErrorM: Double = 0.0
)

class TransitController(
    val persistentWorldSeed: Long,
    initialStationId: String = "CENTRAL_METRO_STATION",
    initialTier: RenderTier = RenderTier.T1,
    initialCompletedTransits: Int = 0,
    private val infrastructureGraph: InfrastructureGraph = InfrastructureGraph(),
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val transitDurationSec: Float = DEFAULT_TRANSIT_DURATION_SEC,
    private val verticalConnectionsProvider: () -> List<VerticalConnection> = { StratumSystem.verticalConnections },
    private val onTransitCommitted: ((TransitCommitEvent) -> Unit)? = null
) {
    var state: TransitState = TransitState.IDLE
        private set

    var lastFailureReason: TransitFailureReason = TransitFailureReason.NONE
        private set

    var lastResolutionDetail: String = ""
        private set

    var currentStationId: String = initialStationId
        private set

    var currentTier: RenderTier = initialTier
        private set

    fun debugSetTierForInspection(tier: RenderTier) {
        currentTier = tier
        pendingTier = tier
    }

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

    var lastResolvedVerticalConnectionId: String? = null
        private set

    var lastResolvedRoutePath: List<String>? = null
        private set

    var frameCounter: Long = 0L
        private set

    var lastWrapFrameIndex: Long = -1L
        private set

    var lastCommitDurationMs: Float = 0f
        private set

    var finalDockErrorM: Double = 0.0
        private set

    private var elapsedSec: Float = 0f
    private var lastClockMs: Long = 0L
    private var pendingStationId: String = initialStationId
    private var pendingTier: RenderTier = initialTier
    private var pendingDestinationNodeId: String? = null
    private var pendingVerticalConnectionId: String? = null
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

    val isStagingComplete: Boolean
        get() = stagingSucceeded

    val audioTransitIntensity: Float
        get() = if (isTransitActive) 1.0f else 0.0f

    val pendingDestinationStationId: String get() = pendingStationId
    val pendingTargetTier: RenderTier get() = pendingTier
    val pendingSeedForStaging: Long get() = pendingExpeditionSeed
    val pendingConnectionId: String? get() = pendingVerticalConnectionId

    /**
     * Resolves the exact VerticalConnection associated with the requested destination station/node
     * and RouteGraph route. Never selects an arbitrary first match for a tier pair.
     */
    fun resolveVerticalConnection(request: TransitRequest): VerticalConnectionResolution {
        val connections = verticalConnectionsProvider()
        val destStation = RouteGraph.majorStations.firstOrNull { it.id == request.destinationStationId }
            ?: return VerticalConnectionResolution(
                null, null, TransitFailureReason.UNKNOWN_STATION, "Unknown station: ${request.destinationStationId}"
            )

        // Check route from current station to destination station on horizontal/full graph first
        val stationRoute = RouteGraph.findRoutePath(
            fromNodeId = currentStationId,
            toNodeId = destStation.id,
            allowRestricted = request.allowRestrictedRoutes
        ) ?: return VerticalConnectionResolution(
            null, null, TransitFailureReason.VALIDATION_FAILED,
            "No route from $currentStationId to ${destStation.id}"
        )

        // Same-tier transit: reject if caller attached an incompatible verticalConnectionId
        if (request.targetTier == currentTier) {
            if (request.verticalConnectionId != null) {
                val vc = connections.firstOrNull { it.id == request.verticalConnectionId }
                    ?: return VerticalConnectionResolution(
                        null, null, TransitFailureReason.ROUTE_CONNECTION_MISMATCH,
                        "Unknown vertical connection: ${request.verticalConnectionId}"
                    )
                if (vc.state != VerticalLinkState.ACTIVE) {
                    return VerticalConnectionResolution(
                        vc, null, TransitFailureReason.CONNECTION_COLLAPSED,
                        "Vertical connection ${vc.id} is ${vc.state}"
                    )
                }
                return VerticalConnectionResolution(
                    vc, null, TransitFailureReason.ROUTE_CONNECTION_MISMATCH,
                    "Connection ${vc.id} (${vc.fromTier}->${vc.toTier}) does not match same-tier request ${currentTier}->${request.targetTier}"
                )
            }
            if (request.destinationNodeId != null) {
                val targetNode = RouteGraph.getNode(request.destinationNodeId)
                    ?: return VerticalConnectionResolution(
                        null, null, TransitFailureReason.ROUTE_CONNECTION_MISMATCH,
                        "Unknown destination node: ${request.destinationNodeId}"
                    )
                if (targetNode.tier != request.targetTier) {
                    return VerticalConnectionResolution(
                        null, null, TransitFailureReason.ROUTE_CONNECTION_MISMATCH,
                        "Node ${targetNode.id} tier ${targetNode.tier} mismatches targetTier ${request.targetTier}"
                    )
                }
            }
            return VerticalConnectionResolution(null, stationRoute, TransitFailureReason.NONE, "Horizontal metro transit")
        }

        // Cross-tier transit: validate explicit destinationNodeId if supplied
        if (request.destinationNodeId != null) {
            val destNode = RouteGraph.getNode(request.destinationNodeId)
                ?: return VerticalConnectionResolution(
                    null, null, TransitFailureReason.ROUTE_CONNECTION_MISMATCH,
                    "Unknown destination node: ${request.destinationNodeId}"
                )
            if (destNode.tier != request.targetTier) {
                return VerticalConnectionResolution(
                    null, null, TransitFailureReason.ROUTE_CONNECTION_MISMATCH,
                    "Destination node ${destNode.id} is on tier ${destNode.tier}, not ${request.targetTier}"
                )
            }
        }

        // Case A: Explicit verticalConnectionId requested — validate it strictly
        if (request.verticalConnectionId != null) {
            val vc = connections.firstOrNull { it.id == request.verticalConnectionId }
                ?: return VerticalConnectionResolution(
                    null, null, TransitFailureReason.VALIDATION_FAILED,
                    "Unknown vertical connection: ${request.verticalConnectionId}"
                )
            if (vc.state != VerticalLinkState.ACTIVE) {
                return VerticalConnectionResolution(
                    vc, null, TransitFailureReason.CONNECTION_COLLAPSED,
                    "Vertical connection ${vc.id} is ${vc.state}"
                )
            }
            val matchesTiers = (vc.fromTier == currentTier && vc.toTier == request.targetTier) ||
                (vc.toTier == currentTier && vc.fromTier == request.targetTier)
            if (!matchesTiers) {
                return VerticalConnectionResolution(
                    vc, null, TransitFailureReason.ROUTE_CONNECTION_MISMATCH,
                    "Connection ${vc.id} (${vc.fromTier}<->${vc.toTier}) does not match $currentTier->${request.targetTier}"
                )
            }
            val entryNode = if (vc.fromTier == currentTier) vc.fromNode else vc.toNode
            val exitNode = if (vc.fromTier == currentTier) vc.toNode else vc.fromNode
            if (request.destinationNodeId != null && request.destinationNodeId != exitNode) {
                return VerticalConnectionResolution(
                    vc, null, TransitFailureReason.ROUTE_CONNECTION_MISMATCH,
                    "Connection ${vc.id} exits at $exitNode, not requested destinationNodeId ${request.destinationNodeId}"
                )
            }
            val stationToEntry = findStationServedPath(
                stationId = destStation.id,
                targetNodeId = entryNode,
                allowRestricted = request.allowRestrictedRoutes
            ) ?: return VerticalConnectionResolution(
                vc, null, TransitFailureReason.ROUTE_CONNECTION_MISMATCH,
                "Station ${destStation.id} does not serve connection ${vc.id} endpoint $entryNode without crossing another major station"
            )
            return checkConnectionPower(
                vc = vc,
                routePath = stationRoute + stationToEntry.drop(1) + exitNode,
                request = request
            )
        }

        // Case B: Explicit destinationNodeId without verticalConnectionId — find the connection attached to it
        if (request.destinationNodeId != null) {
            val matching = connections
                .filter { vc ->
                    val matchesTiers = (vc.fromTier == currentTier && vc.toTier == request.targetTier) ||
                        (vc.toTier == currentTier && vc.fromTier == request.targetTier)
                    val exitNode = if (vc.fromTier == currentTier) vc.toNode else vc.fromNode
                    matchesTiers && exitNode == request.destinationNodeId
                }
                .sortedBy { it.id }
            if (matching.isEmpty()) {
                return VerticalConnectionResolution(
                    null, null, TransitFailureReason.ROUTE_CONNECTION_MISMATCH,
                    "No vertical connection from $currentTier to destinationNodeId ${request.destinationNodeId}"
                )
            }
            val active = matching.filter { it.state == VerticalLinkState.ACTIVE }
            if (active.isEmpty()) {
                return VerticalConnectionResolution(
                    matching.first(), null, TransitFailureReason.CONNECTION_COLLAPSED,
                    "All vertical connections to ${request.destinationNodeId} are collapsed"
                )
            }
            val served = active.mapNotNull { vc ->
                val entryNode = if (vc.fromTier == currentTier) vc.fromNode else vc.toNode
                val exitNode = if (vc.fromTier == currentTier) vc.toNode else vc.fromNode
                val p = findStationServedPath(destStation.id, entryNode, request.allowRestrictedRoutes)
                p?.let { Triple(vc, it + exitNode, it.size) }
            }.sortedWith(compareBy({ it.third }, { it.first.id }))

            val chosen = served.firstOrNull() ?: return VerticalConnectionResolution(
                active.first(), null, TransitFailureReason.ROUTE_CONNECTION_MISMATCH,
                "Station ${destStation.id} does not serve destination node ${request.destinationNodeId}"
            )
            return checkConnectionPower(
                vc = chosen.first,
                routePath = stationRoute + chosen.second.drop(1),
                request = request
            )
        }

        // Case C: Destination station + targetTier only — resolve strictly through station's own served connections
        val candidatesForTierPair = connections.filter { vc ->
            (vc.fromTier == currentTier && vc.toTier == request.targetTier) ||
                (vc.toTier == currentTier && vc.fromTier == request.targetTier)
        }
        if (candidatesForTierPair.isEmpty()) {
            return VerticalConnectionResolution(
                null, null, TransitFailureReason.VALIDATION_FAILED,
                "No vertical connection exists for tier pair $currentTier->$request.targetTier"
            )
        }

        val servedAll = candidatesForTierPair.mapNotNull { vc ->
            val entryNode = if (vc.fromTier == currentTier) vc.fromNode else vc.toNode
            val exitNode = if (vc.fromTier == currentTier) vc.toNode else vc.fromNode
            val pathFromStation = findStationServedPath(destStation.id, entryNode, request.allowRestrictedRoutes)
            pathFromStation?.let { Triple(vc, it + exitNode, it.size) }
        }
        if (servedAll.isEmpty()) {
            return VerticalConnectionResolution(
                null, null, TransitFailureReason.ROUTE_CONNECTION_MISMATCH,
                "Ambiguous or unserved tier shift $currentTier->${request.targetTier} for station ${destStation.id}; specify verticalConnectionId or destinationNodeId"
            )
        }

        val servedActive = servedAll
            .filter { it.first.state == VerticalLinkState.ACTIVE }
            .sortedWith(compareBy({ it.third }, { it.first.id }))
        if (servedActive.isEmpty()) {
            return VerticalConnectionResolution(
                servedAll.first().first, null, TransitFailureReason.CONNECTION_COLLAPSED,
                "All vertical connections served by ${destStation.id} for $currentTier->${request.targetTier} are collapsed"
            )
        }

        // If more than one distinct active connection shares the same station & tier pair without disambiguation, reject ambiguity
        if (servedActive.size > 1 && servedActive[0].third == servedActive[1].third) {
            return VerticalConnectionResolution(
                null, null, TransitFailureReason.ROUTE_CONNECTION_MISMATCH,
                "Multiple equally valid vertical connections (${servedActive.joinToString { it.first.id }}) serve ${destStation.id}; specify verticalConnectionId"
            )
        }

        val best = servedActive.first()
        return checkConnectionPower(
            vc = best.first,
            routePath = stationRoute + best.second.drop(1),
            request = request
        )
    }

    private fun checkConnectionPower(
        vc: VerticalConnection,
        routePath: List<String>,
        request: TransitRequest
    ): VerticalConnectionResolution {
        val solved = infrastructureGraph.solve(
            offlineBuses = request.offlineBuses,
            openBreakers = request.openBreakers,
            floodedBuses = request.floodedBuses
        )
        val busState = solved.busStates[vc.powerBus]
        val poweredOk = when (busState) {
            PowerState.POWERED -> true
            PowerState.EMERGENCY -> request.allowEmergencyOperation
            else -> false
        }
        if (!poweredOk) {
            return VerticalConnectionResolution(
                vc, routePath, TransitFailureReason.ELEVATOR_POWER_LOSS,
                "Connection ${vc.id} bus ${vc.powerBus} state=${busState ?: "UNMODELED"}"
            )
        }
        if (vc.kind == VerticalLinkKind.FREIGHT_ELEVATOR || vc.kind == VerticalLinkKind.PASSENGER_ELEVATOR) {
            val driveNode = infrastructureGraph.nodes.firstOrNull {
                it.busId == vc.powerBus && it.type == com.example.world.infra.InfraNodeType.ELEVATOR_DRIVE
            }
            if (driveNode != null) {
                val driveState = solved.nodeStates[driveNode.id]
                val driveOk = when (driveState) {
                    PowerState.POWERED -> true
                    PowerState.EMERGENCY -> request.allowEmergencyOperation
                    else -> false
                }
                if (!driveOk) {
                    return VerticalConnectionResolution(
                        vc, routePath, TransitFailureReason.ELEVATOR_POWER_LOSS,
                        "Connection ${vc.id} drive ${driveNode.id} state=${driveState ?: "MISSING"}"
                    )
                }
            }
        }
        return VerticalConnectionResolution(
            vc, routePath, TransitFailureReason.NONE,
            "Resolved ${vc.id} (${vc.fromNode}->${vc.toNode}, bus=${vc.powerBus}, state=$busState)"
        )
    }

    /**
     * Validates a transit request against real unlocked MAJOR_STATION destinations along METRO_MAIN,
     * destination-specific vertical connection resolution, and InfrastructureGraph power gating.
     */
    fun validate(request: TransitRequest): TransitFailureReason {
        if (isTransitActive) return TransitFailureReason.ALREADY_IN_TRANSIT
        val station = RouteGraph.majorStations.firstOrNull { it.id == request.destinationStationId }
            ?: return TransitFailureReason.UNKNOWN_STATION
        if (station.id !in request.unlockedStations) {
            return TransitFailureReason.STATION_LOCKED
        }
        val onMetroMain = station.id == "CENTRAL_METRO_STATION" ||
            RouteGraph.routes.any { r ->
                r.type == RouteType.METRO_MAIN &&
                    (r.fromNode == station.id || r.toNode == station.id)
            }
        if (!onMetroMain) return TransitFailureReason.VALIDATION_FAILED

        val resolution = resolveVerticalConnection(request)
        lastResolutionDetail = resolution.detail
        lastResolvedVerticalConnectionId = resolution.connection?.id
        lastResolvedRoutePath = resolution.routePath
        return resolution.failureReason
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
        val resolution = resolveVerticalConnection(request)
        lastFailureReason = TransitFailureReason.NONE
        lastResolutionDetail = resolution.detail
        pendingStationId = request.destinationStationId
        pendingTier = request.targetTier
        pendingVerticalConnectionId = resolution.connection?.id
        pendingDestinationNodeId = request.destinationNodeId
            ?: resolution.connection?.let { if (it.fromTier == currentTier) it.toNode else it.fromNode }
        lastResolvedVerticalConnectionId = pendingVerticalConnectionId
        lastResolvedRoutePath = resolution.routePath
        pendingExpeditionSeed = deriveExpeditionSeed(persistentWorldSeed, completedTransits + 1, pendingStationId)
        elapsedSec = 0f
        lastClockMs = clockMs()
        stagingRequested = false
        stagingSucceeded = false
        wrappedForArrival = false
        arrivalStartProgress = CRUISE_END_PROGRESS
        caveScrollOffsetM = 0.0
        finalDockErrorM = 0.0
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
     * Guarantees exact return to docked pose with zero residual displacement or sway.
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
        pendingDestinationNodeId = null
        pendingVerticalConnectionId = null
        pendingExpeditionSeed = currentExpeditionSeed
        finalDockErrorM = abs(trainOffsetZ)
    }

    /**
     * Advances the state machine by dt (seconds). If dtOverrideSec is null, derives elapsed delta from clockMs.
     */
    fun update(dtOverrideSec: Float? = null): TransitFrameOutput {
        val now = clockMs()
        val dt = (dtOverrideSec ?: ((now - lastClockMs).coerceAtLeast(0L) / 1000f)).coerceIn(0f, 0.25f)
        lastClockMs = now
        frameCounter++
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
                finalDockErrorM = abs(trainOffsetZ)
            }

            TransitState.VALIDATING -> Unit

            TransitState.DEPARTING, TransitState.CRUISE, TransitState.STAGING, TransitState.ARRIVING -> {
                elapsedSec += dt
                val progress = (elapsedSec / transitDurationSec).coerceIn(0f, 1f)
                doorClosedFraction = (elapsedSec / DOOR_ANIM_SEC).coerceIn(0f, 1f)

                val safeMaxNorthDisp = safeMaxNorthDisplacement()
                val safeMaxSouthDisp = safeMaxSouthDisplacement()

                val enteringArrival = progress >= CRUISE_END_PROGRESS && stagingSucceeded
                val speedFactor: Float

                if (!enteringArrival) {
                    val u = (progress / CRUISE_END_PROGRESS).coerceIn(0f, 1f)
                    val eased = u * u * (3f - 2f * u)
                    trainOffsetZ = -(eased.toDouble() * safeMaxNorthDisp)
                    val ramp = (progress / DEPART_END_PROGRESS).coerceIn(0f, 1f)
                    speedFactor = ramp * ramp * (3f - 2f * ramp)
                } else {
                    if (!wrappedForArrival) {
                        wrappedForArrival = true
                        wrappedThisFrame = true
                        lastWrapFrameIndex = frameCounter
                        arrivalStartProgress = progress.coerceAtMost(0.95f)
                    }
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
            caveScrollOffsetM = caveScrollOffsetM,
            frameIndex = frameCounter,
            audioTransitIntensity = audioTransitIntensity,
            activeVerticalConnectionId = pendingVerticalConnectionId ?: lastResolvedVerticalConnectionId,
            finalDockErrorM = finalDockErrorM
        )
    }

    /**
     * Explicit idempotent commit helper — safe to call multiple times; callback fires at most once per token.
     */
    fun commitAtomic(): TransitState {
        if (activeCommitToken in committedTokens) {
            return TransitState.COMMITTED
        }
        if (!stagingSucceeded) {
            abort(TransitFailureReason.STAGING_FAILED)
            return TransitState.ABORTED
        }
        val t0 = clockMs()
        committedTokens.add(activeCommitToken)
        currentStationId = pendingStationId
        currentTier = pendingTier
        currentExpeditionSeed = pendingExpeditionSeed
        val committedConnId = pendingVerticalConnectionId
        val committedNodeId = pendingDestinationNodeId
        completedTransits++
        trainOffsetZ = 0.0
        swayOffsetX = 0f
        swayRollRad = 0f
        wrappedForArrival = false
        arrivalStartProgress = CRUISE_END_PROGRESS
        stagingSucceeded = false
        stagingRequested = false
        pendingVerticalConnectionId = null
        pendingDestinationNodeId = null
        finalDockErrorM = abs(trainOffsetZ)
        state = TransitState.COMMITTED

        onTransitCommitted?.invoke(
            TransitCommitEvent(
                stationId = currentStationId,
                tier = currentTier,
                persistentSeed = persistentWorldSeed,
                expeditionSeed = currentExpeditionSeed,
                completedTransits = completedTransits,
                commitToken = activeCommitToken,
                verticalConnectionId = committedConnId,
                destinationNodeId = committedNodeId
            )
        )
        lastCommitDurationMs = (clockMs() - t0).coerceAtLeast(0L).toFloat()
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
        const val DOOR_ANIM_SEC = 0.90f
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

        const val TRAIN_ORIGIN_X = MetroTrainGeometrySpec.ORIGIN_X
        const val TRAIN_HALF_WIDTH_X = MetroTrainGeometrySpec.HALF_WIDTH_X
        const val TRAIN_TOP_Y = MetroTrainGeometrySpec.ROOF_TOP_Y
        const val TRAIN_HALF_LENGTH_Z = MetroTrainGeometrySpec.HALF_LENGTH_Z

        const val TRACK_CAVE_WEST_INNER_X = MetroTrainGeometrySpec.TRACK_CAVE_WEST_INNER_X
        const val TRACK_CAVE_EAST_INNER_X = MetroTrainGeometrySpec.TRACK_CAVE_EAST_INNER_X
        const val TRACK_CAVE_BEAM_BOTTOM_Y = MetroTrainGeometrySpec.TRACK_CAVE_BEAM_BOTTOM_Y
        const val TRACK_CAVE_NORTH_INNER_Z = MetroTrainGeometrySpec.TRACK_CAVE_NORTH_INNER_Z
        const val TRACK_CAVE_SOUTH_INNER_Z = MetroTrainGeometrySpec.TRACK_CAVE_SOUTH_INNER_Z
        const val PLATFORM_OVERHANG_INNER_X = MetroTrainGeometrySpec.PLATFORM_OVERHANG_INNER_X

        const val TRANSIT_NOSE_SAFETY_MARGIN = MetroTrainGeometrySpec.TRANSIT_NOSE_SAFETY_MARGIN
        // Half of exact 60.0 m wrap (5 * 12.0 m): train travels 0 -> -30 m, wraps +60 m -> +30 m, arrives +30 -> 0 m.
        const val MAX_TRANSIT_NORTH_DISPLACEMENT = WRAP_DISTANCE_M * 0.5
        const val MAX_TRANSIT_SOUTH_DISPLACEMENT = WRAP_DISTANCE_M * 0.5

        /**
         * Deterministic BFS over horizontal non-collapsed RouteGraph edges that does NOT pass through
         * any other MAJOR_STATION. Guarantees a vertical connection is resolved only for the station
         * that genuinely serves it.
         */
        fun findStationServedPath(
            stationId: String,
            targetNodeId: String,
            allowRestricted: Boolean = false
        ): List<String>? {
            if (stationId == targetNodeId) return listOf(stationId)
            val startNode = RouteGraph.getNode(stationId) ?: return null
            val targetNode = RouteGraph.getNode(targetNodeId) ?: return null
            if (startNode.tier != targetNode.tier) return null

            val majorIds = RouteGraph.majorStations.map { it.id }.toSet()
            val adj = LinkedHashMap<String, MutableList<Pair<String, String>>>()
            for (n in RouteGraph.nodes) adj[n.id] = ArrayList()
            for (r in RouteGraph.routes) {
                if (r.status == RouteStatus.COLLAPSED) continue
                if (!allowRestricted && r.type == RouteType.RESTRICTED_ACCESS) continue
                adj.getValue(r.fromNode).add(r.toNode to r.routeId)
                adj.getValue(r.toNode).add(r.fromNode to r.routeId)
            }
            for (list in adj.values) list.sortWith(compareBy({ it.first }, { it.second }))

            val queue = ArrayDeque<String>()
            val parent = LinkedHashMap<String, String?>()
            queue.addLast(stationId)
            parent[stationId] = null
            while (queue.isNotEmpty()) {
                val cur = queue.removeFirst()
                if (cur == targetNodeId) {
                    val path = ArrayList<String>()
                    var step: String? = cur
                    while (step != null) {
                        path.add(step)
                        step = parent[step]
                    }
                    path.reverse()
                    return path
                }
                for ((nb, _) in adj.getValue(cur)) {
                    if (nb in parent) continue
                    // Do not cross through a DIFFERENT major station to claim another station's vertical link
                    if (nb != targetNodeId && nb != stationId && nb in majorIds) continue
                    parent[nb] = cur
                    queue.addLast(nb)
                }
            }
            return null
        }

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

        fun overlapsTrainSweptVolume(collider: AabbCollider): Boolean =
            MetroTrainGeometrySpec.overlapsTrainSweptVolume(
                collider = collider,
                maxNorthDisplacement = safeMaxNorthDisplacement(),
                maxSouthDisplacement = safeMaxSouthDisplacement()
            )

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
