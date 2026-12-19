package com.example

import com.example.game.SaveStateCodec
import com.example.game.SavedExpeditionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Characterisation test pinning SaveGameRepository / SaveStateCodec public behavior
 * BEFORE refactoring SaveGameRepository to delegate to WorldStateStore.
 */
@RunWith(RobolectricTestRunner::class)
class SaveGameRepositoryCharacterizationTest {

    @Test
    fun testSaveStateCodecRoundTripAndNullHandling() {
        assertNull(SaveStateCodec.decode(null))
        assertNull(SaveStateCodec.decode(""))
        assertNull(SaveStateCodec.decode("   "))
        assertNull(SaveStateCodec.decode("{invalid json"))

        val original = SavedExpeditionState(
            worldSeed = 0x12345678L,
            completedTransits = 3,
            bestSector = 4,
            totalBreakersRestored = 9,
            totalExtractions = 2,
            totalDeaths = 1,
            discoveredChunks = linkedSetOf("0,0", "-1,0", "1,0"),
            restoredBreakerIds = linkedSetOf("brk_0_0_0", "brk_0_-1_1"),
            lockedDoorStates = linkedMapOf("door_a" to false, "door_b" to true)
        )
        val encoded = SaveStateCodec.encode(original)
        val decoded = SaveStateCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(original, decoded)
    }
}
