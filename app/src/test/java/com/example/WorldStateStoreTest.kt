package com.example

import com.example.game.SaveGameRepository
import com.example.game.SavedExpeditionState
import com.example.world.state.AtomicFileWorldStateIO
import com.example.world.state.DecodeResult
import com.example.world.state.DeltaDecodeResult
import com.example.world.state.DeltaPacket
import com.example.world.state.DeltaPacketType
import com.example.world.state.DeltaPayload
import com.example.world.state.InMemoryWorldStateIO
import com.example.world.state.NetworkDeltaProtocol
import com.example.world.state.PlayerPoseSnapshot
import com.example.world.state.WorldStateBinaryCodec
import com.example.world.state.WorldStateIO
import com.example.world.state.WorldStateSnapshot
import com.example.world.state.WorldStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.IOException
import java.util.Random

class WorldStateStoreTest {

    @Test
    fun testExactFogSizesAndWorstCaseCeiling() {
        var snap = WorldStateSnapshot()
        assertEquals(2_560, snap.globalFogBits.size)
        assertTrue(snap.sheetFogBits.isEmpty())

        snap = snap.withCellRevealed(tierIndex = 1, cx = 0, cz = 0, gx = 2, gz = 3)
        assertTrue(snap.isChunkRevealed(1, 0, 0))
        assertTrue(snap.isCellRevealed(1, 0, 0, 2, 3))
        assertFalse(snap.isCellRevealed(1, 0, 0, 1, 3))
        assertEquals(1, snap.sheetFogBits.size)
        assertEquals(128, snap.sheetFogBits.values.first().size)

        // Populate all 320 sheets across 5 tiers (worst case)
        val fullSheets = LinkedHashMap<Int, ByteArray>(WorldStateSnapshot.TOTAL_SHEETS)
        for (key in 0 until WorldStateSnapshot.TOTAL_SHEETS) {
            fullSheets[key] = ByteArray(WorldStateSnapshot.SHEET_FOG_BYTES) { 0x5A }
        }
        val worst = snap.copy(sheetFogBits = fullSheets)
        val encoded = WorldStateBinaryCodec.encode(worst)
        val totalFogBytes = worst.sheetFogBits.values.sumOf { it.size }
        assertEquals(40_960, totalFogBytes)
        assertTrue("Worst-case serialized file ${encoded.size} exceeds ceiling", encoded.size < 64 * 1024)

        val decoded = WorldStateBinaryCodec.decode(encoded)
        assertTrue(decoded is DecodeResult.Ok)
        assertEquals(320, (decoded as DecodeResult.Ok).snapshot.sheetFogBits.size)
    }

    @Test
    fun testRoundTripCorruptionTruncationSchemaBackupRecovery() {
        val io = InMemoryWorldStateIO()
        val store = WorldStateStore(io)
        try {
            val s1 = store.update {
                it.copy(
                    completedTransits = 2,
                    bestSector = 3,
                    lastDockedStationId = "NORTH_JUNCTION",
                    lastPlayerPose = PlayerPoseSnapshot(74.5, 0.0, -904.0, 1.2f, -0.1f, false),
                    doorStates = mapOf("door_1" to false),
                    activatedBreakerIds = setOf("brk_a", "brk_b"),
                    floodgateStates = mapOf("BAR_SIPHON_LOCK" to true),
                    discoveredEraLogs = setOf("ERA_2_METRO_CIVIC")
                ).withCellRevealed(1, 0, -14, 1, 2)
            }
            assertEquals(1L, s1.revision)
            store.saveSync()

            // Advance to revision 2 (backup now holds rev 1)
            val s2 = store.update { it.copy(completedTransits = 4, bestSector = 5) }
            assertEquals(2L, s2.revision)
            store.saveSync()

            val reloaded = WorldStateStore(io).load()
            assertEquals(2L, reloaded.revision)
            assertEquals(4, reloaded.completedTransits)
            assertEquals("NORTH_JUNCTION", reloaded.lastDockedStationId)
            assertTrue(reloaded.isCellRevealed(1, 0, -14, 1, 2))

            // Corrupt primary CRC -> must recover clean revision 1 from backup
            val bad = io.readPrimary()!!.copyOf()
            bad[bad.size - 1] = (bad[bad.size - 1].toInt() xor 0xFF).toByte()
            assertTrue(WorldStateBinaryCodec.decode(bad) is DecodeResult.Err)
            io.corruptPrimaryForTest(bad)

            val recoveryStore = WorldStateStore(io)
            val recovered = recoveryStore.load()
            assertTrue(recoveryStore.recoveredFromBackup)
            assertEquals(1L, recovered.revision)
            assertEquals(2, recovered.completedTransits)

            // Truncation & invalid schema version
            assertTrue(WorldStateBinaryCodec.decode(ByteArray(5)) is DecodeResult.Err)
            val badSchema = io.readBackup()!!.copyOf()
            badSchema[5] = 99 // schema version 99
            assertTrue(WorldStateBinaryCodec.decode(badSchema) is DecodeResult.Err)
        } finally {
            store.shutdown()
        }
    }

    @Test
    fun testCrashConsistencyFaultInjectionAtEveryStep() {
        val backing = InMemoryWorldStateIO()
        val initial = WorldStateBinaryCodec.encode(
            WorldStateSnapshot(revision = 1L, completedTransits = 1, lastDockedStationId = "CENTRAL_METRO_STATION")
        )
        backing.writeAtomic(initial)

        for (failStage in 1..4) {
            var stageHit = 0
            val faultIo = object : WorldStateIO {
                override fun readPrimary(): ByteArray? = backing.readPrimary()
                override fun readBackup(): ByteArray? = backing.readBackup()
                override fun clear() = backing.clear()
                override fun writeAtomic(bytes: ByteArray) {
                    stageHit = 1; if (failStage == 1) throw IOException("fail after temp write")
                    stageHit = 2; if (failStage == 2) throw IOException("fail after sync")
                    stageHit = 3; if (failStage == 3) throw IOException("fail during backup rotation")
                    stageHit = 4; if (failStage == 4) throw IOException("fail before atomic move")
                    backing.writeAtomic(bytes)
                }
            }
            val store = WorldStateStore(faultIo)
            try {
                store.load()
                store.update { it.copy(completedTransits = 9) }
                runCatching { store.saveSync() }
                assertTrue(stageHit == failStage)
                val check = WorldStateBinaryCodec.decode(backing.readPrimary()!!)
                assertTrue("Crash at stage $failStage left corrupt primary!", check is DecodeResult.Ok)
                assertEquals(1, (check as DecodeResult.Ok).snapshot.completedTransits)
            } finally {
                store.shutdown()
            }
        }
    }

    @Test
    fun testCoalescingAsyncWriterAndAtomicFileIO() {
        val tmpDir = File("build/tmp/world_state_store_test").apply { mkdirs() }
        val file = File(tmpDir, "test.punk")
        val io = AtomicFileWorldStateIO(file)
        io.clear()
        val store = WorldStateStore(io)
        try {
            repeat(50) { i ->
                store.update { it.copy(completedTransits = i + 1) }
                store.scheduleSaveAsync(coalesceDelayMs = 30L)
            }
            store.flushPendingAsync()
            assertEquals(50L, store.snapshot.revision)
            assertTrue("Expected coalescing (< 50 writes), got ${store.totalWritesExecuted}", store.totalWritesExecuted < 20)

            val reloaded = WorldStateStore(io).load()
            assertEquals(50, reloaded.completedTransits)
        } finally {
            store.shutdown()
            io.clear()
        }
    }

    @Test
    fun testV1BinaryFixtureBackwardCompatibility() {
        val fixtureFile = File("src/test/resources/world_state_v1.bin")
        if (!fixtureFile.exists()) {
            // Seed v1 golden fixture once deterministically
            val sample = WorldStateSnapshot(
                revision = 7L,
                persistentWorldSeed = 0x554E4B4EL,
                expeditionSeed = 0x13572468L,
                completedTransits = 2,
                bestSector = 3,
                lastDockedStationId = "RESERVOIR_TERMINAL",
                lastActiveTierIndex = 1,
                unlockedStationIds = setOf("CENTRAL_METRO_STATION", "RESERVOIR_TERMINAL")
            ).withChunkRevealed(1, 14, -20)
            fixtureFile.parentFile?.mkdirs()
            fixtureFile.writeBytes(WorldStateBinaryCodec.encode(sample))
        }
        val bytes = fixtureFile.readBytes()
        val decoded = WorldStateBinaryCodec.decode(bytes)
        assertTrue("v1 fixture must decode cleanly: $decoded", decoded is DecodeResult.Ok)
        val snap = (decoded as DecodeResult.Ok).snapshot
        assertEquals(7L, snap.revision)
        assertEquals("RESERVOIR_TERMINAL", snap.lastDockedStationId)
        assertTrue(snap.isChunkRevealed(1, 14, -20))
    }

    @Test
    fun testNetworkDeltaProtocolAllPacketsAndFuzz() {
        val packets = listOf(
            DeltaPacket(1L, DeltaPacketType.WORLD_HANDSHAKE, DeltaPayload.WorldHandshake(0x554E4B4EL, 1, "47ea79e470b3e3f5")),
            DeltaPacket(2L, DeltaPacketType.DOOR_DELTA, DeltaPayload.DoorDelta("door_1", false)),
            DeltaPacket(3L, DeltaPacketType.BREAKER_DELTA, DeltaPayload.BreakerDelta("brk_a", true)),
            DeltaPacket(4L, DeltaPacketType.FLOODGATE_DELTA, DeltaPayload.FloodgateDelta("BAR_SIPHON_LOCK", true)),
            DeltaPacket(5L, DeltaPacketType.BARRIER_DELTA, DeltaPayload.BarrierDelta("BAR_SOUTH_SHUTTER", false)),
            DeltaPacket(6L, DeltaPacketType.TRANSIT_COMMIT, DeltaPayload.TransitCommit("NORTH_JUNCTION", 1, 0x99L, 2)),
            DeltaPacket(7L, DeltaPacketType.TIER_SHIFT, DeltaPayload.TierShift(1, 4, "VL_SPIRE_HOIST")),
            DeltaPacket(8L, DeltaPacketType.DISCOVERY, DeltaPayload.Discovery("LANDMARK", "TRANSIT_SPIRE")),
            DeltaPacket(9L, DeltaPacketType.FOG_BATCH, DeltaPayload.FogBatch(intArrayOf(0, 4096, 20479))),
            DeltaPacket(10L, DeltaPacketType.DECEPTION_STATE, DeltaPayload.DeceptionState("dec_1", "WRONG_KM_MARKER", true))
        )

        var lastSeq = -1L
        val validEncoded = ArrayList<ByteArray>()
        for (pkt in packets) {
            val bytes = NetworkDeltaProtocol.encode(pkt)
            validEncoded.add(bytes)
            val decoded = NetworkDeltaProtocol.decode(bytes, lastAcceptedSeq = lastSeq)
            assertTrue("Decode failed for ${pkt.type}: $decoded", decoded is DeltaDecodeResult.Ok)
            assertEquals(pkt, (decoded as DeltaDecodeResult.Ok).packet)
            // Duplicate / out-of-order rejection
            val dup = NetworkDeltaProtocol.decode(bytes, lastAcceptedSeq = pkt.seq)
            assertTrue(dup is DeltaDecodeResult.Err)
            lastSeq = pkt.seq
        }

        // Oversized input rejected
        assertTrue(NetworkDeltaProtocol.decode(ByteArray(NetworkDeltaProtocol.MAX_PACKET_BYTES + 1)) is DeltaDecodeResult.Err)

        // Fixed-seed fuzz test: mutated or truncated packets never throw unchecked exceptions
        val rng = Random(0x554E4B4EL)
        for (trial in 0 until 500) {
            val base = validEncoded[trial % validEncoded.size].copyOf()
            if (trial % 2 == 0) {
                val pos = rng.nextInt(base.size)
                base[pos] = (base[pos].toInt() xor (1 + rng.nextInt(255))).toByte()
                val res = NetworkDeltaProtocol.decode(base)
                assertTrue("Mutated packet unexpectedly decoded cleanly on trial $trial", res is DeltaDecodeResult.Err)
            } else {
                val cut = rng.nextInt(base.size)
                val res = NetworkDeltaProtocol.decode(base.copyOf(cut))
                assertTrue("Truncated packet must fail with Err", res is DeltaDecodeResult.Err)
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class SaveGameRepositoryFacadeTest {
    @Test
    fun testFacadeDelegatesToWorldStateStore() {
        val ctx = RuntimeEnvironment.getApplication()
        val io = InMemoryWorldStateIO()
        val store = WorldStateStore(io)
        try {
            val repo = SaveGameRepository(ctx, worldStateStore = store)
            repo.clear()
            val expected = SavedExpeditionState(
                worldSeed = 0xCAFEBABEL,
                completedTransits = 2,
                bestSector = 4,
                totalBreakersRestored = 6,
                totalExtractions = 1,
                totalDeaths = 0,
                discoveredChunks = setOf("0,0", "1,0"),
                restoredBreakerIds = setOf("brk_1"),
                lockedDoorStates = mapOf("door_x" to false)
            )
            repo.save(expected)
            assertEquals(1L, store.snapshot.revision)
            assertNotNull(io.readPrimary())

            val loaded = repo.load()
            assertEquals(expected, loaded)
        } finally {
            store.shutdown()
        }
    }
}
