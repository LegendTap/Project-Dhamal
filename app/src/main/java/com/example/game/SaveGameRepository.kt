package com.example.game

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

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

class SaveGameRepository(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): SavedExpeditionState? =
        SaveStateCodec.decode(prefs.getString(KEY_EXPEDITION_JSON, null))

    fun save(state: SavedExpeditionState) {
        prefs.edit().putString(KEY_EXPEDITION_JSON, SaveStateCodec.encode(state)).apply()
    }

    fun clear() {
        prefs.edit().remove(KEY_EXPEDITION_JSON).apply()
    }

    companion object {
        private const val PREFS_NAME = "project_unknown_save_v1"
        private const val KEY_EXPEDITION_JSON = "expedition_state_json"
    }
}
