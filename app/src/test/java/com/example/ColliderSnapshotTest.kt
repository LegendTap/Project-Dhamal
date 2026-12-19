package com.example

import com.example.world.AabbCollider
import com.example.world.ColliderSnapshotCache
import com.example.world.WorldChunkManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class ColliderSnapshotTest {

    @Test
    fun testSameInstanceWhenCleanAndNewUnmodifiableInstanceAfterInvalidation() {
        val cache = ColliderSnapshotCache()
        var source = listOf(AabbCollider(0.0, 1.0, 0.0, 1.0, "wall"))

        val first = cache.getOrBuild { source }
        val second = cache.getOrBuild { source }
        assertSame("Clean cache must return exact same snapshot instance", first, second)
        assertEquals(1L, cache.rebuildCount)
        assertEquals(1L, cache.version)

        // Mutating external source + invalidating must build a new snapshot without mutating the old one
        source = listOf(
            AabbCollider(0.0, 1.0, 0.0, 1.0, "wall"),
            AabbCollider(2.0, 3.0, 2.0, 3.0, "door_1")
        )
        cache.invalidate()
        val third = cache.getOrBuild { source }
        assertNotSame(first, third)
        assertEquals("Previously held snapshot must remain untouched", 1, first.size)
        assertEquals(2, third.size)
        assertEquals(2L, cache.rebuildCount)
    }

    @Test(expected = UnsupportedOperationException::class)
    fun testSnapshotIsUnmodifiable() {
        val cache = ColliderSnapshotCache()
        val snap = cache.getOrBuild { listOf(AabbCollider(0.0, 1.0, 0.0, 1.0, "wall")) }
        @Suppress("UNCHECKED_CAST")
        (snap as MutableList<AabbCollider>).add(AabbCollider(9.0, 10.0, 9.0, 10.0, "bad"))
    }

    @Test
    fun testTrainDimensionAndDoorwayBayConstantsMatchMeasuredSpec() {
        assertEquals(-3.90, WorldChunkManager.TRAIN_ORIGIN_X, 1e-6)
        assertEquals(-0.56, WorldChunkManager.TRAIN_ORIGIN_Y, 1e-6)
        assertEquals(0.5483, WorldChunkManager.CAR_FLOOR_OFFSET_Y, 1e-6)
        assertEquals(39.405, WorldChunkManager.TRAIN_HALF_LENGTH_Z * 2.0, 1e-3)

        val bays = WorldChunkManager.DOORWAY_BAYS_Z
        assertEquals(4, bays.size)
        assertEquals(1.80, bays[0].second - bays[0].first, 1e-2) // outer north (-16.83..-15.03)
        assertEquals(1.79, bays[1].second - bays[1].first, 1e-2) // inner north (-4.86..-3.07)
        assertEquals(1.79, bays[2].second - bays[2].first, 1e-2) // inner south (3.07..4.86)
        assertEquals(1.80, bays[3].second - bays[3].first, 1e-2) // outer south (15.03..16.83)
    }
}
