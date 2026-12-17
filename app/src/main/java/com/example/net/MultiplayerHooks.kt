package com.example.net

import com.example.graphics.MaterialFactory
import com.example.world.GeneratedMesh
import com.example.world.MeshGenerator
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.cos
import kotlin.math.sin

enum class CoordinateFrame {
    WORLD,
    TRAIN
}

data class WorldProgressionState(
    val completedTransits: Int = 0,
    val visitedChunkCount: Int = 0,
    val unlockedAccessTiers: Set<String> = emptySet()
)

data class PlayerTransformPacket(
    val playerId: String,
    val frame: CoordinateFrame = CoordinateFrame.WORLD,
    val worldX: Double,
    val worldY: Double,
    val worldZ: Double,
    val trainLocalX: Float = 0f,
    val trainLocalY: Float = 0f,
    val trainLocalZ: Float = 0f,
    val trainLocalYawRad: Float = 0f,
    val yawRad: Float,
    val pitchRad: Float,
    val flashlightOn: Boolean,
    val timestampMs: Long
)

data class WorldSeedSync(
    val expeditionSeed: Long,
    val progressionRevision: Long,
    val isTransitActive: Boolean,
    val sequenceId: Long
)

interface MultiplayerTransport {
    val maxPlayers: Int
    val remotePlayers: Flow<List<PlayerTransformPacket>>
    val worldSeedSync: Flow<WorldSeedSync?>
    suspend fun sendLocalTransform(packet: PlayerTransformPacket)
    suspend fun sendWorldSeedSync(sync: WorldSeedSync)
    fun disconnect()
}

/**
 * Phase-1 offline stub implementing the Phase-2 Ktor WebSocket contract (scalable 2..20 players)
 * so multiplayer networking can drop in cleanly without refactoring the Filament renderer.
 */
class OfflineMultiplayerHook(override val maxPlayers: Int = 20) : MultiplayerTransport {
    private val _remotePlayers = MutableStateFlow<List<PlayerTransformPacket>>(emptyList())
    override val remotePlayers: Flow<List<PlayerTransformPacket>> = _remotePlayers.asStateFlow()

    private val _worldSeedSync = MutableStateFlow<WorldSeedSync?>(null)
    override val worldSeedSync: Flow<WorldSeedSync?> = _worldSeedSync.asStateFlow()

    override suspend fun sendLocalTransform(packet: PlayerTransformPacket) {
        // Phase 2: serialize PlayerTransformPacket (with WORLD/TRAIN frame + trainLocal offset) over Ktor WebSocket
    }

    override suspend fun sendWorldSeedSync(sync: WorldSeedSync) {
        _worldSeedSync.value = sync
    }

    override fun disconnect() {
        _remotePlayers.value = emptyList()
    }
}

/**
 * Batched procedural silhouette pool rendering up to 20 remote players using a single shared
 * VertexBuffer/IndexBuffer and camera-relative Double->Float transforms.
 */
class RemotePlayerRenderer(
    private val engine: Engine,
    private val scene: Scene,
    private val materials: MaterialFactory,
    private val maxRemotePlayers: Int = 20
) {
    private val sharedSilhouetteMesh: GeneratedMesh = MeshGenerator.buildPlayerSilhouetteMesh(engine)
    private val pooledEntities = IntArray(maxRemotePlayers)
    private val isAttached = BooleanArray(maxRemotePlayers)
    private val matrixBuffer = FloatArray(16)

    init {
        for (i in 0 until maxRemotePlayers) {
            val entity = EntityManager.get().create()
            RenderableManager.Builder(1)
                .boundingBox(sharedSilhouetteMesh.boundingBox)
                .geometry(
                    0,
                    RenderableManager.PrimitiveType.TRIANGLES,
                    sharedSilhouetteMesh.vertexBuffer,
                    sharedSilhouetteMesh.indexBuffer,
                    0,
                    sharedSilhouetteMesh.indexCount
                )
                .material(0, materials.silhouetteInstance)
                .castShadows(true)
                .receiveShadows(true)
                .build(engine, entity)
            pooledEntities[i] = entity
        }
    }

    fun updateRemotePlayers(
        packets: List<PlayerTransformPacket>,
        localCamX: Double,
        localCamY: Double,
        localCamZ: Double,
        anomalyProximity: Float
    ) {
        materials.silhouetteInstance.setParameter("anomalyGlow", (0.12f + anomalyProximity * 0.85f).coerceIn(0f, 1f))

        val tm = engine.transformManager
        val activeCount = packets.size.coerceAtMost(maxRemotePlayers)

        for (i in 0 until maxRemotePlayers) {
            val entity = pooledEntities[i]
            if (i < activeCount) {
                if (!isAttached[i]) {
                    scene.addEntity(entity)
                    isAttached[i] = true
                }
                val p = packets[i]
                val inst = tm.getInstance(entity)
                if (inst != 0) {
                    val relX = (p.worldX - localCamX).toFloat()
                    val relY = (p.worldY - localCamY).toFloat()
                    val relZ = (p.worldZ - localCamZ).toFloat()
                    setYawTranslationMatrix(matrixBuffer, relX, relY, relZ, p.yawRad)
                    tm.setTransform(inst, matrixBuffer)
                }
            } else if (isAttached[i]) {
                scene.remove(entity)
                isAttached[i] = false
            }
        }
    }

    private fun setYawTranslationMatrix(out: FloatArray, x: Float, y: Float, z: Float, yawRad: Float) {
        val c = cos(yawRad)
        val s = sin(yawRad)
        out[0] = c; out[1] = 0f; out[2] = -s; out[3] = 0f
        out[4] = 0f; out[5] = 1f; out[6] = 0f; out[7] = 0f
        out[8] = s; out[9] = 0f; out[10] = c; out[11] = 0f
        out[12] = x; out[13] = y; out[14] = z; out[15] = 1f
    }

    fun destroy() {
        for (i in 0 until maxRemotePlayers) {
            val entity = pooledEntities[i]
            if (isAttached[i]) {
                scene.remove(entity)
                isAttached[i] = false
            }
            engine.destroyEntity(entity)
            EntityManager.get().destroy(entity)
        }
        sharedSilhouetteMesh.destroy(engine)
    }
}
