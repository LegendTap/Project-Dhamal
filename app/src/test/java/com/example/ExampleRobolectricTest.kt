package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.game.SaveGameRepository
import com.example.game.SavedExpeditionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `save game repository round trips full expedition state`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo = SaveGameRepository(context)
    repo.clear()
    assertNull(repo.load())

    val expected = SavedExpeditionState(
      worldSeed = 0x1A2B3C4D5E6FL,
      completedTransits = 3,
      bestSector = 4,
      totalBreakersRestored = 9,
      totalExtractions = 3,
      totalDeaths = 1,
      discoveredChunks = setOf("0,0", "1,0", "0,-1"),
      restoredBreakerIds = setOf("brk_0_0_0", "brk_1_0_1"),
      lockedDoorStates = mapOf("door_0_0_1_2_EW" to false, "door_1_0_2_1_NS" to true)
    )
    repo.save(expected)

    val loaded = repo.load()
    assertEquals(expected, loaded)

    repo.clear()
    assertNull(repo.load())
  }
}
