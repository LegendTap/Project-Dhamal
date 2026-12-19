package com.example.game

import android.content.Context
import com.example.world.state.AtomicFileWorldStateIO
import com.example.world.state.PlayerPoseSnapshot
import com.example.world.state.WorldStateSnapshot
import com.example.world.state.WorldStateStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class SavedExpeditionState(
    val worldSeed: Long = 0x554E4B4EL,
    val completedTransits: Int = 0,
    val bestSector: Int = 1,
    val totalBreakersRestored: Int = 0,
    val totalExtractions: Int = 0,
    val totalDeaths: Int = 0,
    val discoveredChunks: Set<String> = emptySet(),
    val restoredBreakerIds: Set<String> = emptySet(),
    val lockedDoorStates: Map<String, Boolean> = emptyMap()
)

object SaveStateCodec {
    fun encode(state: SavedExpeditionState): String {
        val root = JSONObject()
        root.put("worldSeed", state.worldSeed)
        root.put("completedTransits", state.completedTransits)
        root.put("bestSector", state.bestSector)
        root.put("totalBreakersRestored", state.totalBreakersRestored)
        root.put("totalExtractions", state.totalExtractions)
        root.put("totalDeaths", state.totalDeaths)

        val chunksArr = JSONArray()
        state.discoveredChunks.forEach { chunksArr.put(it) }
        root.put("discoveredChunks", chunksArr)

        val breakersArr = JSONArray()
        state.restoredBreakerIds.forEach { breakersArr.put(it) }
        root.put("restoredBreakerIds", breakersArr)

        val doorsObj = JSONObject()
        state.lockedDoorStates.forEach { (k, v) -> doorsObj.put(k, v) }
        root.put("lockedDoorStates", doorsObj)
        return root.toString()
    }

    fun decode(rawJson: String?): SavedExpeditionState? {
        if (rawJson.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(rawJson)
            val discovered = LinkedHashSet<String>()
            root.optJSONArray("discoveredChunks")?.let { arr ->
                for (i in 0 until arr.length()) {
                    discovered.add(arr.getString(i))
                }
            }
            val breakers = LinkedHashSet<String>()
            root.optJSONArray("restoredBreakerIds")?.let { arr ->
                for (i in 0 until arr.length()) {
                    breakers.add(arr.getString(i))
                }
            }
            val doors = LinkedHashMap<String, Boolean>()
            root.optJSONObject("lockedDoorStates")?.let { obj ->
                val iter = obj.keys()
                while (iter.hasNext()) {
                    val key = iter.next()
                    doors[key] = obj.optBoolean(key, true)
                }
            }
            SavedExpeditionState(
                worldSeed = root.optLong("worldSeed", 0x554E4B4EL),
                completedTransits = root.optInt("completedTransits", 0).coerceAtLeast(0),
                bestSector = root.optInt("bestSector", 1).coerceAtLeast(1),
                totalBreakersRestored = root.optInt("totalBreakersRestored", 0).coerceAtLeast(0),
                totalExtractions = root.optInt("totalExtractions", 0).coerceAtLeast(0),
                totalDeaths = root.optInt("totalDeaths", 0).coerceAtLeast(0),
                discoveredChunks = discovered,
                restoredBreakerIds = breakers,
                lockedDoorStates = doors
            )
        }.getOrNull()
    }
}

/**
 * Thin compatibility facade delegating all authoritative persistence to [WorldStateStore].
 * Migrates any pre-existing SharedPreferences JSON save once on first load.
 */
class SaveGameRepository(
    context: Context,
    val worldStateStore: WorldStateStore = WorldStateStore(
        AtomicFileWorldStateIO(File(context.filesDir, STORE_FILENAME))
    )
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): SavedExpeditionState? {
        val loaded = worldStateStore.load()
        if (loaded.revision > 0L) {
            return loaded.toLegacyExpeditionState()
        }
        // One-time migration from legacy JSON SharedPreferences if present
        val legacy = SaveStateCodec.decode(prefs.getString(KEY_EXPEDITION_JSON, null))
        if (legacy != null) {
            save(legacy)
            return legacy
        }
        return null
    }

    fun save(state: SavedExpeditionState) {
        worldStateStore.update { cur ->
            cur.copy(
                persistentWorldSeed = state.worldSeed,
                expeditionSeed = state.worldSeed,
                completedTransits = state.completedTransits,
                bestSector = state.bestSector,
                totalBreakersRestored = state.totalBreakersRestored,
                totalExtractions = state.totalExtractions,
                totalDeaths = state.totalDeaths,
                discoveredLegacyChunkKeys = LinkedHashSet(state.discoveredChunks),
                activatedBreakerIds = LinkedHashSet(state.restoredBreakerIds),
                doorStates = LinkedHashMap(state.lockedDoorStates)
            )
        }
        worldStateStore.saveSync()
    }

    fun saveTransitCommit(
        stationId: String,
        tierIndex: Int,
        persistentSeed: Long,
        expeditionSeed: Long,
        completedTransits: Int,
        pose: PlayerPoseSnapshot? = null
    ) {
        worldStateStore.update { cur ->
            cur.copy(
                persistentWorldSeed = persistentSeed,
                expeditionSeed = expeditionSeed,
                completedTransits = completedTransits,
                lastDockedStationId = stationId,
                lastActiveTierIndex = tierIndex,
                lastPlayerPose = pose ?: cur.lastPlayerPose,
                unlockedStationIds = cur.unlockedStationIds + stationId
            )
        }
        worldStateStore.scheduleSaveAsync()
    }

    fun clear() {
        prefs.edit().remove(KEY_EXPEDITION_JSON).apply()
        worldStateStore.clear()
    }

    private fun WorldStateSnapshot.toLegacyExpeditionState(): SavedExpeditionState =
        SavedExpeditionState(
            worldSeed = persistentWorldSeed,
            completedTransits = completedTransits,
            bestSector = bestSector,
            totalBreakersRestored = totalBreakersRestored,
            totalExtractions = totalExtractions,
            totalDeaths = totalDeaths,
            discoveredChunks = LinkedHashSet(discoveredLegacyChunkKeys),
            restoredBreakerIds = LinkedHashSet(activatedBreakerIds),
            lockedDoorStates = LinkedHashMap(doorStates)
        )

    companion object {
        private const val PREFS_NAME = "project_unknown_save_v1"
        private const val KEY_EXPEDITION_JSON = "expedition_state_json"
        private const val STORE_FILENAME = "world_state_v1.punk"
    }
}
