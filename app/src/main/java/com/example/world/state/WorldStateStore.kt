package com.example.world.state

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32

/**
 * Authoritative pure-Kotlin binary persistent world state store (zero android.* / Filament imports).
 *
 * Binary Envelope Format (big-endian):
 *   [0..3]   Magic bytes: 'P','U','N','K' (0x50554E4B)
 *   [4..5]   Schema version (uint16, currently 1)
 *   [6..13]  Monotonic revision (int64)
 *   [14..17] Payload byte length (int32)
 *   [18..21] CRC32 checksum over header[4..17] + payload (uint32 stored as int32)
 *   [22..]   Versioned payload bytes
 *
 * Fog-of-War Exact Sizes:
 *   - Global chunk fog bitset: 2,560 bytes (5 tiers x 64 x 64 = 20,480 bits).
 *   - Sparse A1..H8 sheet fog: 128 bytes per visited sheet (8x8 chunks x 4x4 cells = 1,024 bits).
 *   - Worst case across all 5 tiers: 320 sheets x 128 B = 40,960 bytes.
 */
data class PlayerPoseSnapshot(
    val worldX: Double = 0.0,
    val worldY: Double = 0.0,
    val worldZ: Double = 0.0,
    val yawRad: Float = 0f,
    val pitchRad: Float = 0f,
    val inTrainFrame: Boolean = true
)

data class WorldStateSnapshot(
    val revision: Long = 0L,
    val persistentWorldSeed: Long = 0x554E4B4EL,
    val expeditionSeed: Long = 0x554E4B4EL,
    val completedTransits: Int = 0,
    val bestSector: Int = 1,
    val totalBreakersRestored: Int = 0,
    val totalExtractions: Int = 0,
    val totalDeaths: Int = 0,
    val lastDockedStationId: String = "CENTRAL_METRO_STATION",
    val lastActiveTierIndex: Int = 1,
    val lastPlayerPose: PlayerPoseSnapshot = PlayerPoseSnapshot(),
    val doorStates: Map<String, Boolean> = emptyMap(),
    val activatedBreakerIds: Set<String> = emptySet(),
    val floodgateStates: Map<String, Boolean> = emptyMap(),
    val unlockedStationIds: Set<String> = setOf("CENTRAL_METRO_STATION"),
    val discoveredLandmarkIds: Set<String> = setOf("CENTRAL_METRO_STATION"),
    val unlockedPortalIds: Set<String> = setOf("PORTAL_NORTH", "PORTAL_EAST"),
    val unlockedBarrierIds: Set<String> = emptySet(),
    val discoveredEraLogs: Set<String> = emptySet(),
    val discoveredLegacyChunkKeys: Set<String> = emptySet(),
    val globalFogBits: ByteArray = ByteArray(GLOBAL_FOG_BYTES),
    val sheetFogBits: Map<Int, ByteArray> = emptyMap() // key = tierIndex * 64 + sheetIndex (0..319)
) {
    init {
        require(globalFogBits.size == GLOBAL_FOG_BYTES) {
            "globalFogBits must be exactly $GLOBAL_FOG_BYTES bytes, got ${globalFogBits.size}"
        }
        for ((k, v) in sheetFogBits) {
            require(k in 0 until TOTAL_SHEETS) { "Invalid sheet fog key: $k" }
            require(v.size == SHEET_FOG_BYTES) {
                "Sheet fog entry $k must be exactly $SHEET_FOG_BYTES bytes, got ${v.size}"
            }
        }
    }

    fun isChunkRevealed(tierIndex: Int, cx: Int, cz: Int): Boolean {
        val bitIdx = chunkBitIndex(tierIndex, cx, cz)
        return ((globalFogBits[bitIdx ushr 3].toInt() ushr (bitIdx and 7)) and 1) != 0
    }

    fun withChunkRevealed(tierIndex: Int, cx: Int, cz: Int): WorldStateSnapshot {
        val copy = globalFogBits.copyOf()
        val bitIdx = chunkBitIndex(tierIndex, cx, cz)
        copy[bitIdx ushr 3] = (copy[bitIdx ushr 3].toInt() or (1 shl (bitIdx and 7))).toByte()
        return copy(globalFogBits = copy)
    }

    fun withCellRevealed(tierIndex: Int, cx: Int, cz: Int, gx: Int, gz: Int): WorldStateSnapshot {
        val ccx = cx.coerceIn(-32, 31)
        val ccz = cz.coerceIn(-32, 31)
        val sheetCol = (ccx + 32) / 8
        val sheetRow = (ccz + 32) / 8
        val sheetKey = tierIndex * SHEETS_PER_TIER + sheetRow * 8 + sheetCol
        val localCx = (ccx + 32) % 8
        val localCz = (ccz + 32) % 8
        val cellBit = ((localCz * 8 + localCx) * 16) + (gz.coerceIn(0, 3) * 4) + gx.coerceIn(0, 3)

        val nextSheets = LinkedHashMap<Int, ByteArray>(sheetFogBits.size + 1)
        for ((k, v) in sheetFogBits) nextSheets[k] = v.copyOf()
        val sheetArr = nextSheets.getOrPut(sheetKey) { ByteArray(SHEET_FOG_BYTES) }
        sheetArr[cellBit ushr 3] = (sheetArr[cellBit ushr 3].toInt() or (1 shl (cellBit and 7))).toByte()
        return withChunkRevealed(tierIndex, ccx, ccz).copy(sheetFogBits = nextSheets)
    }

    fun isCellRevealed(tierIndex: Int, cx: Int, cz: Int, gx: Int, gz: Int): Boolean {
        val ccx = cx.coerceIn(-32, 31)
        val ccz = cz.coerceIn(-32, 31)
        val sheetCol = (ccx + 32) / 8
        val sheetRow = (ccz + 32) / 8
        val sheetKey = tierIndex * SHEETS_PER_TIER + sheetRow * 8 + sheetCol
        val sheetArr = sheetFogBits[sheetKey] ?: return false
        val localCx = (ccx + 32) % 8
        val localCz = (ccz + 32) % 8
        val cellBit = ((localCz * 8 + localCx) * 16) + (gz.coerceIn(0, 3) * 4) + gx.coerceIn(0, 3)
        return ((sheetArr[cellBit ushr 3].toInt() ushr (cellBit and 7)) and 1) != 0
    }

    fun deepCopy(newRevision: Long = revision): WorldStateSnapshot {
        val copiedSheets = LinkedHashMap<Int, ByteArray>(sheetFogBits.size)
        for ((k, v) in sheetFogBits.toSortedMap()) copiedSheets[k] = v.copyOf()
        return copy(
            revision = newRevision,
            doorStates = LinkedHashMap(doorStates.toSortedMap()),
            activatedBreakerIds = LinkedHashSet(activatedBreakerIds.sorted()),
            floodgateStates = LinkedHashMap(floodgateStates.toSortedMap()),
            unlockedStationIds = LinkedHashSet(unlockedStationIds.sorted()),
            discoveredLandmarkIds = LinkedHashSet(discoveredLandmarkIds.sorted()),
            unlockedPortalIds = LinkedHashSet(unlockedPortalIds.sorted()),
            unlockedBarrierIds = LinkedHashSet(unlockedBarrierIds.sorted()),
            discoveredEraLogs = LinkedHashSet(discoveredEraLogs.sorted()),
            discoveredLegacyChunkKeys = LinkedHashSet(discoveredLegacyChunkKeys.sorted()),
            globalFogBits = globalFogBits.copyOf(),
            sheetFogBits = copiedSheets
        )
    }

    companion object {
        const val GLOBAL_FOG_BYTES = 2_560 // 5 * 64 * 64 / 8
        const val SHEET_FOG_BYTES = 128    // 8 * 8 * 4 * 4 / 8
        const val SHEETS_PER_TIER = 64
        const val TOTAL_SHEETS = 5 * SHEETS_PER_TIER // 320
        const val MAX_SHEET_FOG_BYTES = TOTAL_SHEETS * SHEET_FOG_BYTES // 40,960
        const val MAX_SERIALIZED_BYTES = 256 * 1024 // Generous hard ceiling for corrupt/oversized defense

        fun chunkBitIndex(tierIndex: Int, cx: Int, cz: Int): Int {
            val t = tierIndex.coerceIn(0, 4)
            val ccx = cx.coerceIn(-32, 31)
            val ccz = cz.coerceIn(-32, 31)
            return t * 4096 + (ccz + 32) * 64 + (ccx + 32)
        }
    }
}

sealed class DecodeResult {
    data class Ok(val snapshot: WorldStateSnapshot) : DecodeResult()
    data class Err(val reason: String) : DecodeResult()
}

object WorldStateBinaryCodec {
    val MAGIC = byteArrayOf('P'.code.toByte(), 'U'.code.toByte(), 'N'.code.toByte(), 'K'.code.toByte())
    const val SCHEMA_VERSION: Int = 1
    const val HEADER_BYTES: Int = 22

    fun encode(state: WorldStateSnapshot): ByteArray {
        val payloadOut = ByteArrayOutputStream(4096)
        DataOutputStream(payloadOut).use { dos ->
            dos.writeLong(state.persistentWorldSeed)
            dos.writeLong(state.expeditionSeed)
            dos.writeInt(state.completedTransits)
            dos.writeInt(state.bestSector)
            dos.writeInt(state.totalBreakersRestored)
            dos.writeInt(state.totalExtractions)
            dos.writeInt(state.totalDeaths)
            dos.writeUTF(state.lastDockedStationId)
            dos.writeInt(state.lastActiveTierIndex)

            dos.writeDouble(state.lastPlayerPose.worldX)
            dos.writeDouble(state.lastPlayerPose.worldY)
            dos.writeDouble(state.lastPlayerPose.worldZ)
            dos.writeFloat(state.lastPlayerPose.yawRad)
            dos.writeFloat(state.lastPlayerPose.pitchRad)
            dos.writeBoolean(state.lastPlayerPose.inTrainFrame)

            writeStringBoolMap(dos, state.doorStates)
            writeStringSet(dos, state.activatedBreakerIds)
            writeStringBoolMap(dos, state.floodgateStates)
            writeStringSet(dos, state.unlockedStationIds)
            writeStringSet(dos, state.discoveredLandmarkIds)
            writeStringSet(dos, state.unlockedPortalIds)
            writeStringSet(dos, state.unlockedBarrierIds)
            writeStringSet(dos, state.discoveredEraLogs)
            writeStringSet(dos, state.discoveredLegacyChunkKeys)

            dos.write(state.globalFogBits)
            val sortedSheets = state.sheetFogBits.toSortedMap()
            dos.writeInt(sortedSheets.size)
            for ((key, bits) in sortedSheets) {
                dos.writeShort(key)
                dos.write(bits)
            }
        }
        val payload = payloadOut.toByteArray()

        val headerFieldsOut = ByteArrayOutputStream(14)
        DataOutputStream(headerFieldsOut).use { dos ->
            dos.writeShort(SCHEMA_VERSION)
            dos.writeLong(state.revision)
            dos.writeInt(payload.size)
        }
        val headerFields = headerFieldsOut.toByteArray()

        val crc = CRC32()
        crc.update(headerFields)
        crc.update(payload)
        val checksum = crc.value.toInt()

        val envelope = ByteArrayOutputStream(HEADER_BYTES + payload.size)
        DataOutputStream(envelope).use { dos ->
            dos.write(MAGIC)
            dos.write(headerFields)
            dos.writeInt(checksum)
            dos.write(payload)
        }
        return envelope.toByteArray()
    }

    fun decode(bytes: ByteArray): DecodeResult {
        if (bytes.size < HEADER_BYTES) return DecodeResult.Err("TRUNCATED_HEADER")
        if (bytes.size > WorldStateSnapshot.MAX_SERIALIZED_BYTES) return DecodeResult.Err("OVERSIZED_FILE")
        for (i in 0 until 4) {
            if (bytes[i] != MAGIC[i]) return DecodeResult.Err("BAD_MAGIC")
        }
        return try {
            val dis = DataInputStream(ByteArrayInputStream(bytes))
            dis.skipBytes(4)
            val version = dis.readUnsignedShort()
            if (version != SCHEMA_VERSION) return DecodeResult.Err("UNSUPPORTED_SCHEMA:$version")
            val revision = dis.readLong()
            val payloadLen = dis.readInt()
            if (payloadLen < 0 || HEADER_BYTES + payloadLen != bytes.size) {
                return DecodeResult.Err("LENGTH_MISMATCH")
            }
            val expectedCrc = dis.readInt()
            val crc = CRC32()
            crc.update(bytes, 4, 14)
            crc.update(bytes, HEADER_BYTES, payloadLen)
            if (crc.value.toInt() != expectedCrc) return DecodeResult.Err("CRC_MISMATCH")

            val p = DataInputStream(ByteArrayInputStream(bytes, HEADER_BYTES, payloadLen))
            val persistentSeed = p.readLong()
            val expeditionSeed = p.readLong()
            val completedTransits = p.readInt().coerceAtLeast(0)
            val bestSector = p.readInt().coerceAtLeast(1)
            val totalBreakers = p.readInt().coerceAtLeast(0)
            val totalExtractions = p.readInt().coerceAtLeast(0)
            val totalDeaths = p.readInt().coerceAtLeast(0)
            val lastStation = p.readUTF()
            val lastTier = p.readInt().coerceIn(0, 4)

            val pose = PlayerPoseSnapshot(
                worldX = p.readDouble(),
                worldY = p.readDouble(),
                worldZ = p.readDouble(),
                yawRad = p.readFloat(),
                pitchRad = p.readFloat(),
                inTrainFrame = p.readBoolean()
            )

            val doors = readStringBoolMap(p)
            val breakers = readStringSet(p)
            val floodgates = readStringBoolMap(p)
            val unlockedStations = readStringSet(p)
            val landmarks = readStringSet(p)
            val portals = readStringSet(p)
            val barriers = readStringSet(p)
            val eraLogs = readStringSet(p)
            val legacyChunks = readStringSet(p)

            val globalFog = ByteArray(WorldStateSnapshot.GLOBAL_FOG_BYTES)
            p.readFully(globalFog)
            val sheetCount = p.readInt()
            if (sheetCount < 0 || sheetCount > WorldStateSnapshot.TOTAL_SHEETS) {
                return DecodeResult.Err("INVALID_SHEET_COUNT:$sheetCount")
            }
            val sheets = LinkedHashMap<Int, ByteArray>(sheetCount)
            for (i in 0 until sheetCount) {
                val key = p.readUnsignedShort()
                if (key !in 0 until WorldStateSnapshot.TOTAL_SHEETS) {
                    return DecodeResult.Err("INVALID_SHEET_KEY:$key")
                }
                val bits = ByteArray(WorldStateSnapshot.SHEET_FOG_BYTES)
                p.readFully(bits)
                sheets[key] = bits
            }
            if (p.available() != 0) return DecodeResult.Err("TRAILING_BYTES")

            DecodeResult.Ok(
                WorldStateSnapshot(
                    revision = revision,
                    persistentWorldSeed = persistentSeed,
                    expeditionSeed = expeditionSeed,
                    completedTransits = completedTransits,
                    bestSector = bestSector,
                    totalBreakersRestored = totalBreakers,
                    totalExtractions = totalExtractions,
                    totalDeaths = totalDeaths,
                    lastDockedStationId = lastStation,
                    lastActiveTierIndex = lastTier,
                    lastPlayerPose = pose,
                    doorStates = doors,
                    activatedBreakerIds = breakers,
                    floodgateStates = floodgates,
                    unlockedStationIds = unlockedStations,
                    discoveredLandmarkIds = landmarks,
                    unlockedPortalIds = portals,
                    unlockedBarrierIds = barriers,
                    discoveredEraLogs = eraLogs,
                    discoveredLegacyChunkKeys = legacyChunks,
                    globalFogBits = globalFog,
                    sheetFogBits = sheets
                )
            )
        } catch (ex: Exception) {
            DecodeResult.Err("DECODE_FAILURE:${ex.javaClass.simpleName}")
        }
    }

    private fun writeStringSet(dos: DataOutputStream, values: Set<String>) {
        val sorted = values.sorted()
        dos.writeInt(sorted.size)
        for (s in sorted) dos.writeUTF(s)
    }

    private fun readStringSet(dis: DataInputStream): Set<String> {
        val count = dis.readInt()
        if (count < 0 || count > 8192) throw IOException("Invalid set size: $count")
        val out = LinkedHashSet<String>(count)
        for (i in 0 until count) out.add(dis.readUTF())
        return out
    }

    private fun writeStringBoolMap(dos: DataOutputStream, values: Map<String, Boolean>) {
        val sorted = values.toSortedMap()
        dos.writeInt(sorted.size)
        for ((k, v) in sorted) {
            dos.writeUTF(k)
            dos.writeBoolean(v)
        }
    }

    private fun readStringBoolMap(dis: DataInputStream): Map<String, Boolean> {
        val count = dis.readInt()
        if (count < 0 || count > 8192) throw IOException("Invalid map size: $count")
        val out = LinkedHashMap<String, Boolean>(count)
        for (i in 0 until count) {
            out[dis.readUTF()] = dis.readBoolean()
        }
        return out
    }
}

interface WorldStateIO {
    fun readPrimary(): ByteArray?
    fun readBackup(): ByteArray?
    fun writeAtomic(bytes: ByteArray)
    fun clear()
}

class InMemoryWorldStateIO : WorldStateIO {
    @Volatile private var primary: ByteArray? = null
    @Volatile private var backup: ByteArray? = null

    override fun readPrimary(): ByteArray? = primary?.copyOf()
    override fun readBackup(): ByteArray? = backup?.copyOf()

    @Synchronized
    override fun writeAtomic(bytes: ByteArray) {
        val current = primary
        if (current != null) backup = current.copyOf()
        primary = bytes.copyOf()
    }

    @Synchronized
    override fun clear() {
        primary = null
        backup = null
    }

    fun corruptPrimaryForTest(bytes: ByteArray) {
        primary = bytes.copyOf()
    }
}

/**
 * Atomic JVM file IO using temp-file write + explicit flush + FD sync + backup rotation + atomic move.
 */
class AtomicFileWorldStateIO(
    private val primaryFile: File
) : WorldStateIO {
    private val backupFile = File(primaryFile.parentFile, "${primaryFile.name}.bak")
    private val tempFile = File(primaryFile.parentFile, "${primaryFile.name}.tmp")

    override fun readPrimary(): ByteArray? =
        if (primaryFile.exists() && primaryFile.isFile) runCatching { primaryFile.readBytes() }.getOrNull() else null

    override fun readBackup(): ByteArray? =
        if (backupFile.exists() && backupFile.isFile) runCatching { backupFile.readBytes() }.getOrNull() else null

    @Synchronized
    override fun writeAtomic(bytes: ByteArray) {
        primaryFile.parentFile?.mkdirs()
        FileOutputStream(tempFile).use { fos ->
            fos.write(bytes)
            fos.flush()
            fos.fd.sync()
        }
        if (primaryFile.exists()) {
            val prevBytes = runCatching { primaryFile.readBytes() }.getOrNull()
            if (prevBytes != null && WorldStateBinaryCodec.decode(prevBytes) is DecodeResult.Ok) {
                Files.copy(primaryFile.toPath(), backupFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        }
        try {
            Files.move(
                tempFile.toPath(),
                primaryFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                tempFile.toPath(),
                primaryFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    @Synchronized
    override fun clear() {
        runCatching { primaryFile.delete() }
        runCatching { backupFile.delete() }
        runCatching { tempFile.delete() }
    }
}

/**
 * Single authoritative persistent world-state store with monotonic revisioning, backup recovery,
 * and optional off-thread coalescing single-writer persistence.
 */
class WorldStateStore(
    private val io: WorldStateIO,
    defaultSeed: Long = 0x554E4B4EL
) {
    private val lock = Any()
    private var current: WorldStateSnapshot = WorldStateSnapshot(persistentWorldSeed = defaultSeed, expeditionSeed = defaultSeed)
    private var loadedFromBackup: Boolean = false
    private val pendingWrite = AtomicReference<WorldStateSnapshot?>(null)
    private val writeScheduled = AtomicBoolean(false)
    @Volatile var totalWritesExecuted: Int = 0
        private set

    private val writerExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "WorldStateStoreWriter").apply { isDaemon = true }
    }

    val snapshot: WorldStateSnapshot
        get() = synchronized(lock) { current }

    val recoveredFromBackup: Boolean
        get() = synchronized(lock) { loadedFromBackup }

    fun load(): WorldStateSnapshot {
        synchronized(lock) {
            loadedFromBackup = false
            val primaryBytes = io.readPrimary()
            if (primaryBytes != null) {
                when (val res = WorldStateBinaryCodec.decode(primaryBytes)) {
                    is DecodeResult.Ok -> {
                        current = res.snapshot
                        return current
                    }
                    is DecodeResult.Err -> Unit // Fall through to backup recovery
                }
            }
            val backupBytes = io.readBackup()
            if (backupBytes != null) {
                when (val res = WorldStateBinaryCodec.decode(backupBytes)) {
                    is DecodeResult.Ok -> {
                        current = res.snapshot
                        loadedFromBackup = true
                        return current
                    }
                    is DecodeResult.Err -> Unit
                }
            }
            return current
        }
    }

    fun update(mutator: (WorldStateSnapshot) -> WorldStateSnapshot): WorldStateSnapshot {
        synchronized(lock) {
            val nextRev = current.revision + 1L
            current = mutator(current).deepCopy(newRevision = nextRev)
            return current
        }
    }

    fun saveSync(): WorldStateSnapshot {
        val snap = synchronized(lock) { current }
        io.writeAtomic(WorldStateBinaryCodec.encode(snap))
        synchronized(lock) { totalWritesExecuted++ }
        return snap
    }

    /**
     * Off-thread coalescing write: multiple rapid mutations coalesce into a single write of the latest snapshot.
     */
    fun scheduleSaveAsync(coalesceDelayMs: Long = 20L) {
        val snap = synchronized(lock) { current }
        pendingWrite.set(snap)
        if (writeScheduled.compareAndSet(false, true)) {
            writerExecutor.schedule({
                try {
                    val toWrite = pendingWrite.getAndSet(null)
                    if (toWrite != null) {
                        io.writeAtomic(WorldStateBinaryCodec.encode(toWrite))
                        synchronized(lock) { totalWritesExecuted++ }
                    }
                } finally {
                    writeScheduled.set(false)
                    if (pendingWrite.get() != null) {
                        scheduleSaveAsync(0L)
                    }
                }
            }, coalesceDelayMs, TimeUnit.MILLISECONDS)
        }
    }

    fun flushPendingAsync(timeoutMs: Long = 2000L) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while ((pendingWrite.get() != null || writeScheduled.get()) && System.currentTimeMillis() < deadline) {
            Thread.sleep(5L)
        }
        val leftover = pendingWrite.getAndSet(null)
        if (leftover != null) {
            io.writeAtomic(WorldStateBinaryCodec.encode(leftover))
            synchronized(lock) { totalWritesExecuted++ }
        }
    }

    fun clear(defaultSeed: Long = 0x554E4B4EL) {
        synchronized(lock) {
            pendingWrite.set(null)
            io.clear()
            current = WorldStateSnapshot(
                revision = 0L,
                persistentWorldSeed = defaultSeed,
                expeditionSeed = defaultSeed
            )
            loadedFromBackup = false
        }
    }

    fun shutdown() {
        flushPendingAsync()
        writerExecutor.shutdown()
        writerExecutor.awaitTermination(1L, TimeUnit.SECONDS)
    }
}
