# PROJECT: UNKNOWN — UNI 3v Definitive Master Architecture & UNI 4v Handoff Spec

> **Status:** **UNI 3v Docs-Only Architecture Gate** complete and mathematically verified by `python3 tools/validate_atlas.py` (`VALIDATION_ERRORS=0`, `STATUS=PASS`).  
> **Gate:** Waiting for explicit **`APPROVE ATLAS FOR UNI 4v`** before editing any file under `app/src/main/**`.  
> **Companion Documents:**  
> - `docs/MASTER_GEOGRAPHICAL_ATLAS.md` — 6 exact Q16.16 irregular regions (`4,096` chunks, `16.777216 km²`), `A1..H8` sheet grid, infrastructure bus overlay, regional profiles, verified `32×32` ASCII overview.  
> - `docs/GEOLOGY_AND_DEPTH.md` — 8 overlapping `GeologicalVolume` formations, hydrology/fault rules, `physicalY` vs `geologicalDepthM` vs `narrativeDepthM`, 5 overlapping `RenderTier` envelopes (`T0..T4`), E–W / N–S cross-sections.  
> - `docs/LANDMARK_REGISTRY.md` — **21 landmarks** (`9 TIER_1_HERO` + `12 TIER_2_MAJOR`), exact bounds, silhouettes, power buses, zero horizontal overlaps.  
> - `docs/RAILWAY_NETWORK.md` — `38` nodes, `39` horizontal routes (`39.087 km`), `7` vertical links (`6` active), `4` barriers, `6` `≥48 m` major station docks.  
> - `docs/WORLD_HISTORY.md` — 6 construction eras (`ERA_0..ERA_5`) and `eraStack` layering evidence.

---

## 1. Immutable Repository Constraints & Baselines

- **Asset Purity:** `app/src/main/assets/models/subway_car.glb` (`19,878,656` B, SHA-256 `1379dff304236bbb73691238414e76e742a566ca61f94cd29fabc142d14d15d1`) is the ONLY external mesh. Zero external image textures, zero bundled `.filamat`.
- **Bytecode & Portability:** `app/build.gradle.kts:59-60` keeps `JavaVersion.VERSION_11` (`minSdk = 26`). Planned pure-Kotlin packages (`world/{blueprint,state,infra,query,topology}/`) have ZERO `android.*` and ZERO `com.google.android.filament.*` imports.
- **Historical Golden Hashes (NEVER alter):**
  - `GOLDEN_CONSTANTS_SHA256 = 3fe2d172981610ecedfb9616cea6b98a2fca21ba5dd9ebc3064b90aef4661a48`
  - `GOLDEN_PORTAL_CHUNKS_SHA256 = f0f140d3188ca2c7aeddbda26951e767416eaa9b9a29298af08020b2f9890447`
  - `GOLDEN_NEIGHBORHOOD_9X9_SHA256 = 43cbccc3e0f922d869c972c8d37e93ef17db06898b1fa1cbbc1cd12335ff2de7`
- **No `.git` Repo:** Tracked via File Manifest + SHA-256 checksums of all 9 protected files.
- **Authoritative World Constants:** `CHUNK_SIZE=64.0`, `GRID_DIM=4`, `CELL_SIZE=16.0`, `cx,cz ∈ [-32,+31]`, `TUNNEL_ORIGIN=(42.5,-40.0)`, `X∈[-2005.5,+2090.5]`, `Z∈[-2088.0,+2008.0]` (`16.777216 km²`), Central Metro `(20.5, 0.0) → (2.026, 2.008) km`, pin `cx∈[-1,0], cz∈[-1,1]` (`ChunkLayoutGenerator.kt:311`), Train HQ `(-3.90, -0.56)`, floor offset `0.5483` (`carFloorY=-0.0117`), `4.25×39.405 m`, gap `27.5 cm`, lip `1.2 cm`, outer bays `1.80 m` / inner bays `1.79 m` (`WorldChunkManager.kt:1122-1127`), west track-pit strip **`6.475 m`** (`x∈[-12.50,-6.025]`), west underpass `y=-6.0 m` (`5.22 m` clearance below `-0.78 m` rail bed), South sealed shutter `(z=36.0, x∈[17.0,23.0])`.

---

## 2. Verbatim Mathematical Validation Output (`tools/validate_atlas.py`)

```text
=== PROJECT: UNKNOWN | UNI 3v ATLAS VALIDATION REPORT ===
WORLD_BOUNDS_X=[-2005.5, 2090.5] SPAN=4096.0m
WORLD_BOUNDS_Z=[-2088.0, 2008.0] SPAN=4096.0m
TOTAL_SURFACE_AREA_KM2=16.777216
CENTRAL_METRO_MAP_KM=(2.026, 2.008)
Q16_MAX_COORD=2097152 (SAFE_LIMIT=9223372036854775807)
Q32_MAX_DISTSQ_WITH_WARP=39719857553408 (HEADROOM_FACTOR=232210x)
--- REGION PARTITION ---
  CENTRAL_METRO_CORE      :    6 chunks (0.024576 km2)
  INDUSTRIAL_NETWORK      :  895 chunks (3.665920 km2)
  FLOODED_INFRASTRUCTURE  :  865 chunks (3.543040 km2)
  DEEP_BUNKER             :  790 chunks (3.235840 km2)
  BURIED_CITY             :  770 chunks (3.153920 km2)
  ABANDONED_METRO         :  770 chunks (3.153920 km2)
CHUNK_SUM=4096 GAPS=0 OVERLAPS=0
--- LANDMARKS ---
LANDMARK_COUNT=21 TIER_1_HERO=9 TIER_2_MAJOR=12
HORIZONTAL_OVERLAPS=0 INTENTIONAL_VERTICAL_OVERLAPS=0
MIN_SEPARATION_M=230.8 PAIR=SUNKEN_WATER_CONTROL <-> SUBMERGED_FREIGHT_PORT MAX_NN_SEPARATION_M=858.7
--- GEOLOGY ---
GEOLOGY_VOLUMES=8 ALL_SIMPLE=OK
--- RAILWAY GRAPH ---
HORIZONTAL_ONLY: V=38 E=39 P=6 BETTI_1_MU=7
FULL_MULTITIER : V=38 E=45 P=1 BETTI_1_MU=8
TOTAL_ROUTE_KM=39.087 METRO_MAIN_KM=12.864 MAX_GRADE_PCT=3.90
MAJOR_STATION_DOCK_FAILURES=0
NO_RESTRICTED_OR_COLLAPSED_COMPONENTS=3 ISOLATED_MAJOR_STATIONS=[]
VERTICAL_LINKS=7 ACTIVE_VERT_EDGES=6
--- HUB & COORDINATE CHECKS ---
WEST_TRACK_PIT_STRIP_M=6.475 (x=[-12.500, -6.025])
WEST_UNDERPASS_CLEARANCE_M=5.22 (railBed=-0.78, underpass=-6.0)
ROUND_TRIP_MAX_ERR_M=2.274e-13
UNIQUE_IDS_CHECKED=152
VALIDATION_ERRORS=0
STATUS=PASS
```

> **Note on `NO_RESTRICTED_OR_COLLAPSED_COMPONENTS=3`:** Removing all `RESTRICTED_ACCESS` and `COLLAPSED` routes intentionally isolates only `COLLAPSED_TRI_JUNCTION` and `DEEP_CONTAINMENT_LAB`, while **`ISOLATED_MAJOR_STATIONS=[]`** proves all 6 `MAJOR_STATION`s remain connected.

---

## 3. Pure-Kotlin Data Models & `UNI 4v` Handoff Contract (`Java 11`, Zero Android/Filament)

```kotlin
// world/blueprint/BlueprintModels.kt (SPEC ONLY — implemented in UNI 4v)
@JvmInline value class ChunkQ16(val raw: Long) // 1 chunk = 65_536L; safe |chunk| <= 1024
@JvmInline value class DistSqQ32(val raw: Long) // Q32.32 squared distance; 232,210x headroom @ 4km

enum class EraTag { ERA_0_PREHISTORY, ERA_1_MINING_SURVEY, ERA_2_METRO_CIVIC, ERA_3_INDUSTRIAL_WORKS, ERA_4_BUNKER_SETTLEMENT, ERA_5_FRACTURE_ABANDON }
enum class RenderTier(val physicalY: Double, val minDepthM: Int, val maxDepthM: Int) {
    T0(12.0, 0, 160), T1(0.0, 120, 520), T2(-12.0, 450, 1020), T3(-24.0, 950, 1540), T4(-36.0, 1450, 2100)
}
enum class WorldGenerationVersion(val code: Int) { LEGACY_STAGE2(0), UNI4V_BLUEPRINT_V1(1) }

data class WorldBounds(val minX: Double, val maxX: Double, val minZ: Double, val maxZ: Double, val minCx: Int, val maxCx: Int, val minCz: Int, val maxCz: Int)
data class RegionPolygon(val id: String, val verticesQ16: List<Pair<ChunkQ16, ChunkQ16>>, val expectedChunks: Int, val districts: List<String>, val eraStack: List<EraTag>)
data class GeologicalVolume(val geoId: String, val lithology: String, val minDepthM: Int, val maxDepthM: Int, val waterTableQ16: Int, val faultStressQ16: Int, val stability: String, val polygonQ16: List<Pair<ChunkQ16, ChunkQ16>>)
data class DistrictFootprint(val id: String, val regionId: String, val subMood: String, val corridorProfile: String)
data class LandmarkFootprint(val id: String, val tier: String, val regionId: String, val borderLandmark: Boolean, val minCx: Int, val maxCx: Int, val minCz: Int, val maxCz: Int, val minDepthM: Int, val maxDepthM: Int, val renderTiers: List<RenderTier>, val powerBus: String)
data class StationDefinition(val id: String, val dockClearLengthM: Double, val platformGapM: Double, val worldX: Double, val worldZ: Double, val tier: RenderTier)
data class RailwayNode(val id: String, val type: String, val worldX: Double, val worldZ: Double, val tier: RenderTier)
data class RailwayEdge(val routeId: String, val type: String, val fromNode: String, val toNode: String, val waypointsChunk: List<Pair<Int, Int>>, val lengthM: Double, val maxGradePct: Double, val powerBus: String, val status: String)
data class VerticalConnection(val id: String, val kind: String, val fromNode: String, val toNode: String, val fromDepthM: Int, val toDepthM: Int, val powerBus: String, val state: String)
data class GeographicBarrier(val id: String, val kind: String, val worldX: Double, val worldZ: Double, val stateFlag: String)
data class RenderTierEnvelope(val tier: RenderTier, val overlapPrevM: Int, val overlapNextM: Int)

data class WorldBlueprint(
    val persistentWorldSeed: Long,
    val version: WorldGenerationVersion,
    val bounds: WorldBounds,
    val regions: List<RegionPolygon>,
    val geology: List<GeologicalVolume>,
    val districts: List<DistrictFootprint>,
    val landmarks: List<LandmarkFootprint>,
    val stations: List<StationDefinition>,
    val nodes: List<RailwayNode>,
    val edges: List<RailwayEdge>,
    val verticalLinks: List<VerticalConnection>,
    val barriers: List<GeographicBarrier>,
    val fingerprintSha256: String
)
```

---

## 4. `UNI 2v` Technical Amendments Carried Into `UNI 4v`

1. **`SubwayCarAssetCache` (Raw Bytes Only):** Cache raw `19,878,656`-byte `ByteBuffer`/array process-lifetime singleton — **NEVER** cache `FilamentAsset` across Vulkan ↔ GLES `recreate()` (`MainActivity.kt:435`).
2. **`WorldStateStore` + `SaveGameRepository` Delegation:** Binary `"PUNK"` header, schema version byte, CRC32, atomic temp+rename with `.bak` recovery; **`2,560 B` global chunk fog bitset** + sparse **`128 B`/visited-sector 16 m cell fog** matching the `A1..H8` sheet grid. `SaveGameRepository` delegates to `WorldStateStore` (zero split-brain).
3. **`NetworkDeltaProtocol`:** Compact big-endian `ByteArray` framing (handshake, door, breaker, floodgate, transit commit, stratum shift, discovery, fog batch, deception state) with monotonic `seq: Long` and zero JSON library dependency.
4. **Transit Race Fix (`onTransitCommitted`):** Resolve the verified 3-point race (`MainActivity.kt:441-446`, `WorldChunkManager.kt:385-404`, `MainActivity.kt:622-634`) via `TransitController` emitting exactly one `onTransitCommitted(stationId, tier, expeditionSeed, completedTransits)` after atomic swap; decouple `persistentWorldSeed` from `expeditionSeed` and `activeStationId`.
5. **Dual-Scale Map Prep:** Upgrade existing `SectorMapOverlay.kt` (476 lines) via read-models behind `hud_map` — do NOT write a rival overlay.
6. **Deferred Runtime / Memory Debt Queue (`UNI 4v/5v`):**
   - `WorldChunkManager.kt:185` — dirty-flagged cached collider snapshot (fixes 2×/frame allocation at `MainActivity.kt:598,672`).
   - `LightingRig.kt:234` — cache region/district on chunk load.
   - `LightingRig.kt:241-294` — reserve `≥2` non-train light slots on `LOW`.
   - `LightingRig.kt:396-406` — throttle/cache `ColorGrading` during anomaly oscillations.
   - `MaterialFactory.kt:450` — test `Optimization.PERFORMANCE` + `cacheDir` runtime shader cache with logged fallback counter.
   - `ChunkGeometryBuilder.kt:172,369,468,486,786,817` — curb-contained water offset / opaque `LOW` wet fallback.
   - `WorldQueryService` adapter interface for `StalkerEntity.kt` (no new AI behaviour).

---

## 5. Theoretical Mobile Memory Footprint (UNPROFILED ESTIMATES — Not Measured on Device)

| Layer | Status | Theoretical Estimate | Notes |
|---|---|---:|---|
| Global `WorldBlueprint` metadata | Unprofiled estimate | `~45 KB` | 6 polygons, 8 geo volumes, 21 landmarks, 38 nodes, 39 edges, 7 vertical links |
| Regional `ReservationRaster` (5 tiers) | Unprofiled estimate | `~80–160 KB` | Compact byte/bit arrays for `64×64` chunks × 5 tiers |
| Active District / `eraStack` lookup | Unprofiled estimate | `~16 KB` | Cached per loaded chunk |
| Ring 0 (`3×3`, full + colliders) | Unprofiled estimate | `~6–12 MB` | Procedural meshes + vertex/index buffers |
| Ring 1 (`5×5` outer shells; **OFF on `LOW`**) | Unprofiled estimate | `~2–5 MB` | Simplified shells, zero collision |
| Loaded `subway_car.glb` raw singleton | Measured file size | `19.88 MB` raw | Single process-lifetime byte buffer (plus per-`Engine` GPU upload) |
| Persistent `WorldStateStore` | Exact math | `2,560 B` + `128 B × visited sectors` | Max `43.5 KB` even at 100% 5-tier exploration |

---

## 6. Kotlin Validation Pseudocode (Port Directly to `WorldBlueprintTest.kt` in `UNI 4v`)

```kotlin
fun verifyWorldBlueprint(bp: WorldBlueprint) {
    val counts = mutableMapOf<String, Int>()
    for (cx in bp.bounds.minCx..bp.bounds.maxCx) {
        for (cz in bp.bounds.minCz..bp.bounds.maxCz) {
            val hits = bp.regions.filter { pointInPolygonQ16(cx, cz, it.verticesQ16) }
            check(hits.size == 1) { "Gap or overlap at ($cx,$cz): $hits" }
            counts[hits.first().id] = (counts[hits.first().id] ?: 0) + 1
        }
    }
    check(counts.values.sum() == 4096)
    bp.landmarks.forEachIndexed { i, a ->
        for (j in i + 1 until bp.landmarks.size) {
            val b = bp.landmarks[j]
            if (rectsOverlap(a, b)) check(!depthsOverlap(a, b)) { "Horizontal overlap: ${a.id} vs ${b.id}" }
        }
    }
    bp.stations.forEach { check(it.dockClearLengthM >= 48.0) }
    val pAll = connectedComponents(bp.nodes, bp.edges + bp.verticalLinks)
    check(pAll == 1)
    val muFull = (bp.edges.size + bp.verticalLinks.count { it.state != "COLLAPSED" }) - bp.nodes.size + pAll
    check(muFull >= 6)
    val activeMain = bfsReachable("CENTRAL_METRO_STATION", bp.edges.filter { it.type != "RESTRICTED_ACCESS" && it.status != "COLLAPSED" } + bp.verticalLinks.filter { it.state != "COLLAPSED" })
    check(bp.stations.all { it.id in activeMain })
}
```
