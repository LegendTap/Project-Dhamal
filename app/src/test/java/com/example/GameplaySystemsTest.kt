package com.example

import com.example.game.GameSessionManager
import com.example.game.SessionPhase
import com.example.game.StalkerEntity
import com.example.game.StalkerSoundEvent
import com.example.game.StalkerState
import com.example.world.ChunkLayoutGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameplaySystemsTest {

    @Test
    fun testStalkerSpawnsOutsideSanctuaryAndReactsToNoise() {
        val stalker = StalkerEntity(0x554E4B4EL)
        stalker.resetForSeed(0x554E4B4EL, difficulty = 0)
        val (sx, sz) = stalker.getWorldPosition()
        assertFalse("Stalker must spawn outside Train HQ sanctuary", StalkerEntity.isInsideSanctuary(sx, sz))
        assertEquals(StalkerState.PATROL, stalker.state)

        // Loud breaker sound nearby switches PATROL -> INVESTIGATE
        stalker.notifySound(
            StalkerSoundEvent(
                worldX = sx + 12.0,
                worldZ = sz,
                loudnessMeters = 40.0,
                urgent = true
            )
        )
        assertEquals(StalkerState.INVESTIGATE, stalker.state)
    }

    @Test
    fun testStalkerChaseRetreatAndSanctuaryProtection() {
        val stalker = StalkerEntity(0x554E4B4EL)
        stalker.setWorldPositionForTest(68.0, 8.0, StalkerState.PATROL)

        // Direct close line-of-sight triggers CHASE + screech
        val chaseTick = stalker.update(
            dt = 0.05f,
            playerWorldX = 71.0,
            playerWorldZ = 8.0,
            playerInTrainFrame = false,
            playerFlashlightOn = true,
            playerSprinting = false,
            isTransitMode = false,
            lockedDoorStates = emptyMap()
        )
        assertEquals(StalkerState.CHASE, chaseTick.currentState)
        assertTrue("First chase transition should emit screech alert", chaseTick.emittedScreech)

        // Entering Train HQ sanctuary forces Stalker to retreat
        val retreatTick = stalker.update(
            dt = 0.05f,
            playerWorldX = 2.0,
            playerWorldZ = 4.0,
            playerInTrainFrame = true,
            playerFlashlightOn = true,
            playerSprinting = false,
            isTransitMode = false,
            lockedDoorStates = emptyMap()
        )
        assertEquals(StalkerState.RETREAT, retreatTick.currentState)
        assertFalse(retreatTick.hitPlayer)
    }

    @Test
    fun testStalkerMeleeHitAndCooldown() {
        val stalker = StalkerEntity(0x554E4B4EL)
        stalker.setWorldPositionForTest(70.0, 8.0, StalkerState.CHASE)

        val hitTick = stalker.update(
            dt = 0.05f,
            playerWorldX = 70.8,
            playerWorldZ = 8.0,
            playerInTrainFrame = false,
            playerFlashlightOn = true,
            playerSprinting = false,
            isTransitMode = false,
            lockedDoorStates = emptyMap()
        )
        assertTrue("Close CHASE contact should register hit", hitTick.hitPlayer)
        assertEquals(StalkerState.RETREAT, hitTick.currentState)

        // Immediately checking again respects attack cooldown
        val secondTick = stalker.update(
            dt = 0.05f,
            playerWorldX = 70.8,
            playerWorldZ = 8.0,
            playerInTrainFrame = false,
            playerFlashlightOn = true,
            playerSprinting = false,
            isTransitMode = false,
            lockedDoorStates = emptyMap()
        )
        assertFalse("Cooldown must prevent instant double-hit", secondTick.hitPlayer)
    }

    @Test
    fun testSessionObjectivesExtractionAndStamina() {
        val session = GameSessionManager(0x554E4B4EL)
        assertEquals(3, session.breakers.size)
        for (b in session.breakers) {
            assertFalse("Breakers must sit outside Train HQ sanctuary", StalkerEntity.isInsideSanctuary(b.worldX, b.worldZ))
        }

        // Cannot clear sector before restoring all 3 breakers
        assertFalse(session.onPlayerExtracted())
        assertEquals(SessionPhase.ACTIVE, session.phase)

        // Restore all 3 via interaction prompts
        for (b in session.breakers.toList()) {
            val prompt = session.findNearestPrompt(
                playerWorldX = b.worldX,
                playerWorldZ = b.worldZ,
                inCar1Console = false,
                isTransitMode = false,
                nearbyDoors = emptyList(),
                lockedDoorStates = emptyMap()
            )
            assertNotNull("Expected breaker interaction prompt at ${b.label}", prompt)
            assertNotNull(session.restoreBreaker(b.id))
        }
        assertTrue(session.powerReady)
        assertTrue(session.onPlayerExtracted())
        assertEquals(SessionPhase.SECTOR_CLEARED, session.phase)
        assertEquals(1, session.totalExtractions)

        // Verify stamina drain -> exhaustion -> recovery
        session.startNewSector(0x13572468L, completedTransits = 1)
        var canSprint = true
        repeat(120) {
            canSprint = session.update(
                dt = 0.05f,
                playerWorldX = 65.0,
                playerWorldZ = 8.0,
                isMoving = true,
                wantsSprint = true,
                isTransitMode = false
            )
        }
        assertFalse("Sustained sprint must exhaust stamina", canSprint)
        assertTrue(session.exhausted)

        repeat(60) {
            session.update(
                dt = 0.05f,
                playerWorldX = 65.0,
                playerWorldZ = 8.0,
                isMoving = false,
                wantsSprint = false,
                isTransitMode = false
            )
        }
        assertFalse("Resting must clear exhaustion", session.exhausted)
    }

    @Test
    fun testSessionDamageDeathAndRedeploy() {
        val session = GameSessionManager(0x554E4B4EL)
        assertTrue(session.applyStalkerHit(38f))
        assertEquals(SessionPhase.ACTIVE, session.phase)
        assertEquals(62f, session.integrity, 0.01f)

        // Invulnerability window blocks immediate follow-up hit
        assertFalse(session.applyStalkerHit(38f))

        // Advance past invuln window twice to trigger SIGNAL_LOST
        repeat(50) { session.update(0.05f, 65.0, 8.0, false, false, false) }
        assertTrue(session.applyStalkerHit(38f))
        repeat(50) { session.update(0.05f, 65.0, 8.0, false, false, false) }
        assertTrue(session.applyStalkerHit(38f))
        assertEquals(SessionPhase.SIGNAL_LOST, session.phase)
        assertEquals(1, session.totalDeaths)

        session.onRedeployAfterDeath(0x554E4B4EL)
        assertEquals(SessionPhase.ACTIVE, session.phase)
        assertEquals(100f, session.integrity, 0.01f)
    }
}
