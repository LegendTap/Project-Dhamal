# RAILWAY REPLACEMENT FEASIBILITY STUDY (READ-ONLY)

> **Status**: **BLOCKED ON PART 1 / EXACT PART 3 & 4 MEASUREMENTS — TARGET GLB NOT FOUND IN PROJECT**  
> **Scope**: Read-only study. Zero code changes, zero file moves, zero edits to protected files or golden hashes.  
> **Asset Requested**: ~171 MB GLB (*"FREE // Subway Station & R46 Subway"* by Alex Murias, CC Attribution; listing claims ~1.1M tris / ~602k verts).  
> **Evidence Rule**: Zero numbers are invented for the missing GLB. Where exact data requires reading the binary file, sections are marked **`BLOCKED — FILE NOT PRESENT`**. Listing figures and screenshot observations are explicitly labeled as such.

---

## 0. Asset Location Check (STOP CONDITION TRIGGERED)

Checked `app/src/main/assets/models/`, `app/src/main/assets/`, and the full workspace tree (excluding `.gradle/` and `app/build/`):

| Path Found | Exact Bytes | SHA-256 | Notes |
| --- | ---: | --- | --- |
| `app/src/main/assets/models/subway_car.glb` | `19,878,656` B (`18.96 MiB`) | `1379dff304236bbb73691238414e76e742a566ca61f94cd29fabc142d14d15d1` | Current Train HQ (protected) |
| `app/src/main/assets/models/Metro.glb` | `4,196,504` B (`4.00 MiB`) | `2d81135fc1b26aeee5ccb96087df1e01d68ce764027fb834fb2376a7b3b28072` | Phase 5A.5 prop kit (protected) |
| `.build-outputs/app-debug.apk` | `98,038,658` B (`93.50 MiB`) | *(build artifact)* | Current debug APK |

- **Any ~171 MB `.glb` / `.gltf` / `.fbx` / `.obj` / `.blend` / `.zip` matching "Subway Station & R46 Subway"**: **NOT FOUND** anywhere in the repository or `public/assets/aistudio/` (which contains only screenshots/attachments).
- **Per task rule** (*"If it is not inside the project, say so and stop"*): binary GLB inspection (Part 1) and exact GLB-derived fit/budget calculations (Parts 3–4) are **STOPPED** until the file is placed in the workspace (e.g., outside `app/src/main/assets/` first so it doesn't break `AssetAllowlistTest` or balloon the APK, or in a staging folder such as `tmp_assets/`).
- The sections below record **verified repository facts** (Part 2), **screenshot-only visual observations** (Parts 1/3/5), **current mobile budget baseline** (Part 4), and a **provisional A/B/C decision frame** (Part 6).

---

## PART 1 — Audit of the New GLB (`BLOCKED — FILE NOT PRESENT`)

Cannot be measured without the binary file:
- glTF version, `extensionsUsed` / `extensionsRequired` (Draco, meshopt, KTX2/basisu, `KHR_materials_*`, quantization)
- Node tree, node names, mesh/primitive counts, exact per-node & total triangles/vertices
- Material count, alpha modes, `doubleSided`, embedded vs external textures, texture resolutions/formats, decoded GPU memory (`w × h × 4 × 1.3333`)
- Skins, animations, morph targets, pivots, units, scale, up axis, overall & per-node bounding boxes
- Duplicate/overlapping meshes, hidden interior draw cost, Filament `1.82.0` `gltfio` compatibility checks

### Visual Observations Only (from the 6 attached screenshots — NOT GLB measurements)
1. **`IMG_20261219_211018`** (tunnel approach): Arched concrete tunnel mouth, caged yellow wall lamps, dual wall cable racks/brackets, R46 front face with blue **`(7)`** bullet, twin headlights, center storm door, yellow tactile platform edge, green pillar with sign & red box.
2. **`IMG_20261219_211029`** (cutaway exterior): Tiled station walls, concrete slab roof, **unfinished cutaway back/side faces** and open stairwell shaft, yellow tactile strip, green pillar, yellow wet-floor cone, red alarm cabinet, black domed trash can, train side sliding doors & cab window.
3. **`Screenshot_...20-31-54`** (empty tunnel): Arched concrete bore looking straight down a single track, left & right yellow tactile platform edges, overhead cable tray, CCTV camera on tiled wall, center track trough with rails/sleepers.
4. **`Screenshot_...20-28-53`** (R46 interior): **Transverse 2+2 blue seat banks** (significantly narrower center aisle than our current perimeter-bench `subway_car.glb`!), vertical grab poles, translucent door windscreens, ceiling fluorescent strip, **real-world ad posters** visible inside (`iPhone`-style ad on left wall; **`"STEP INTO RED TRIANGLE"`** beer/bottle ad on right windscreen).
5. **`IMG_20261219_211040`** (platform hero): Green steel pillar explicitly labeled **`74 Street`**, **`(7)`** bullet on train front, slatted bench, black domed trash can, red fire box, wet-floor cone, CCTV camera, **arched cross-track opening** to a second track/platform.
6. **`Screenshot_...20-32-32`** (driver's cab): Angled console with levers/gauges/red digital `0`, burgundy operator seat, framed cab window, side breaker panel with glowing amber indicators.

---

## PART 2 — Verified Dependency Map (Current Train & Railway)

Everything below is verified directly against the current repository:

### A. Train Dimensions, Coordinate Frame, Console, Doors & Gap
| Constant / Feature | Exact File & Line(s) | Current Value / Behavior | If Train Replaced (Option A) |
| --- | --- | --- | --- |
| `TRAIN_ORIGIN_X` | `WorldChunkManager.kt:865`, `TransitController.kt:440` | `-3.90` m | Rework / re-derive |
| `TRAIN_ORIGIN_Y` | `WorldChunkManager.kt:866` | `-0.56` m | Rework / re-derive |
| `CAR_FLOOR_OFFSET_Y` | `WorldChunkManager.kt:867`, `WorldChunkManager.kt:390` | `0.5483` m (`carFloorY ≈ -0.0117` m) | Must match R46 floor & eye height |
| `TRAIN_TARGET_WIDTH` | `WorldChunkManager.kt:864`, `704` | `4.25f` m (`TRAIN_HALF_WIDTH_X = 2.125`, `TransitController.kt:441`) | Scale/re-measure (risks distorting interior) |
| `TRAIN_HALF_LENGTH_Z` | `WorldChunkManager.kt:868`, `TransitController.kt:443` | `19.7025` m (total `39.405` m, 2-car) | Rework dock rule, swept volume, cave ends |
| Two-car layout & gangway | `WorldChunkManager.kt:764–765` | `train_gangway_w/e` colliders at `z ∈ [-1.10, 1.10]`, `x ∈ [-1.80..-0.96, 0.96..1.80]` | **Breaks** if R46 is 1 car or has different gangway |
| Console at `z = -18.0` | `WorldChunkManager.kt:741–756`, `408` | Procedural box console + screen at `(0, 1.08, -18.0)`; Car 1 range `z <= -5.2` (aboard) or `lx ∈ [1.60..2.55], lz ∈ [-17.0..-14.8]` (platform) | Rework trigger + colliders to R46 cab |
| Animated pocket doors (4) + off-side doors (4) | `WorldChunkManager.kt:654–661`, `725–736`, `875`; `StationGeometryBuilder.kt:13, 188–197` | Detaches `Object_7` (merged closed doors) & `Object_6` (sill) from `subway_car.glb`; spawns **procedural box doors** at 4 measured bays (`-16.83..-15.03`, `-4.86..-3.07`, `3.07..4.86`, `15.03..16.83` = `1.80 / 1.79 m`) animated along `+Z` by `1.92 m` | **Unknown until GLB audited** — depends on whether R46 doors are separate nodes |
| Platform gap & lip | `WorldQueryService.kt:389`, `TransitController.kt:76, 478`, `StationGeometryBuilder.kt:61, 189–197` | `platformGapMeters = 0.275` m (`27.5 cm`); `PLATFORM_OVERHANG_INNER_X = -1.74`; platform edge `x ∈ [-1.82, -1.48]` | Tightly coupled to `TRAIN_ORIGIN_X` + `TRAIN_HALF_WIDTH_X` |
| Seat & wall colliders | `WorldChunkManager.kt:750–766` | Hardcoded perimeter benches (`|x| ∈ [1.08..1.76]`, `z ∈ [5.2..14.7]`) leaving wide center aisle | **Breaks** with R46 transverse 2+2 seating seen in Screenshot 4 |
| `WORLD` / `TRAIN` frame physics | `FirstPersonController.kt:19, 46, 194, 260, 269, 359`; `WorldChunkManager.kt:383–391` | `BASE_EYE_HEIGHT = 1.44f`; disembarks at `+X` doorway bays; `sampleFloorHeight` uses hardcoded bounds | Rework bounds, doorway bays, initial yaw (`2.95f`) |

### B. Phase 0 Fixes, Clearances, Wrap & Window Shader
- **Clearances & cave walls**: `TransitController.kt:438–449` (`TRACK_CAVE_WEST_INNER_X = -10.60`, `EAST_INNER_X = -1.26`, `BEAM_BOTTOM_Y = 6.175`, `NORTH/SOUTH_INNER_Z = ±75.70`, `TRANSIT_NOSE_SAFETY_MARGIN = 2.0`), `StationGeometryBuilder.kt:64–86, 204–209` (`cave_east_wall_n/s`, `cave_west_wall`, `cave_north/south_end`).
- **Wrap & hidden cave sleeve**: `TransitController.kt:428–431, 447–448` — **note**: current wrap is **`60.0 m = 5 × 12.0 m`** (updated from `64 m` in the pre-5B fix!). `StationGeometryBuilder.kt:222–269` builds the repeating 12 m cave sleeve that hides station & MetroKit during `CRUISE`/`STAGING`/early `ARRIVING`.
- **Window mask handling**: `WorldChunkManager.kt:675–686, 872` — restores `GLB_WINDOW_MASK_THRESHOLD = 0.78f` + `setPolygonOffset(0f, 0f)` specifically on `subway_car.glb` nodes `Object_10` / `Object_11` (`tex 14`). R46 uses different node names and likely different glass/material handling (must inspect GLB).

### C. Asset Cache, Governance & Pure-Kotlin Isolation
- **`SubwayCarAssetCache.kt:18–21`**: hardcodes `models/subway_car.glb`, `19_878_656` B, SHA-256 `1379dff3...14d15d1`; direct `ByteBuffer` off Java heap; background severe `onTrimMemory` eviction wired in `MainActivity.kt:544`.
- **`app/src/main/assets/ASSET_ALLOWLIST.json`**: `maxTotalActiveBytes = 36,000,000` B (`34.33 MiB`). Current `ACTIVE` sum: `19,878,656 + 4,196,504 = 24,075,160` B (`22.96 MiB`). **A raw ~171 MB GLB exceeds `maxTotalActiveBytes` by ~4.75×.**
- **`AssetAllowlistTest.kt` & `PortabilityGateTest.kt`**: enforce allowlist presence/SHA/budgets and forbid `assets/`, `.glb`, `SubwayCarAssetCache`, `MetroAssetCache`, `MetroKit`, and `world.render` inside pure-Kotlin packages.

### D. Station, Grid, Docking Rule & Protected/Golden Tests
- **Station & grid constants**: `ChunkLayoutGenerator.kt:36–50` (`STATION: x ∈ [-1.5, 42.5], z ∈ [-36.0, 36.0]` = `44 × 72 m`; `TRACK_CAVE: x ∈ [-12.5, -1.5], z ∈ [-76.0, 76.0]` = `11 × 152 m`; `NORTH_ANNEX: x ∈ [17.0, 42.5], z ∈ [-51.0, -36.0]`; `16 m` cell, `64 m` chunk).
- **Docking rule**: `RouteGraph.kt:43, 108, 117–122` (`MIN_METRO_DOCK_M = 48.0 m`; `CENTRAL_METRO_STATION` = `72.0 m`, 5 other `MAJOR_STATION`s = `64.0 m`).
- **Protected files & hashes impacted**:
  - **Option A (Full Replacement)**: Would force changes to **`subway_car.glb`** (removed), **`GoldenMasterBaselineTest.kt`** (if `STATION`/`TRACK_CAVE` bounds change), **`ColliderSnapshotTest.kt:47–52`** (explicitly asserts `-3.90`, `-0.56`, `0.5483`, `39.405`, `DOORWAY_BAYS_Z`), **`SubwayCarAssetCacheTest.kt`**, **`AssetAllowlistTest.kt`** / `ASSET_ALLOWLIST.json`, **`TransitControllerTest.kt`** (swept volume, clearances, wrap), **`Phase5A5ReadinessTest.kt`** (cave gap width), **`WorldBlueprintTest.kt:123`** (if `dockClearLengthM` changes), and **`strings.xml`** (only if adding attribution UI text — protected file!).
  - **Option B (Hybrid)** & **Option C (Dressing Only)**: Keep **`subway_car.glb`**, **`GoldenMasterBaselineTest.kt`**, **`ColliderSnapshotTest.kt`**, **`SubwayCarAssetCacheTest.kt`**, **`TransitControllerTest.kt`**, and **`Phase5A5ReadinessTest.kt`** **100% untouched**. Only `ASSET_ALLOWLIST.json` (for a trimmed kit GLB) + render-layer loader/tests change (plus attribution note outside protected `strings.xml` if preferred, or with user approval for `strings.xml`).

---

## PART 3 — Fit & Scale Questions

- **Exact R46 dimensions (length, width, height, floor height, door width/count)**: **`BLOCKED — FILE NOT PRESENT`**.
- **Interior ergonomics risk (from Screenshot 4)**: The R46 shows transverse 2+2 seating, which leaves a far narrower center aisle than our current `subway_car.glb` perimeter benches (`~2.16 m` open aisle). Combined with our `0.34 m` player capsule radius (`0.68 m` diameter), navigating past a stalker or other players inside an R46 car could feel cramped or cause blocking if scaled down to fit our `4.25 m` envelope.
- **Grid alignment (`16 m` cell / `64 m` chunk / `4.4 × 3.6 m` corridor / `11 m` cave / `y = -0.78 m` rail bed)**: **`BLOCKED — FILE NOT PRESENT`** (cannot verify module widths/lengths/pivots without reading the mesh bounds).
- **Baked lighting**: The listing states textures are **baked**. Baked shadows/AO are tied to the author's original light setup; when pieces are tiled, rotated, or lit by our dynamic light pool (`LightingRig`), mismatched dark shadows or flat brightness seams are a common artifact. Needs runtime verification on device after trimming.
- **Regional style consistency**: The NYC-style glazed tiles, green steel I-beams, yellow tactile edges, and arched concrete bores fit **`CENTRAL_METRO_CORE`** and **`ABANDONED_METRO`** very well, and partially fit `FLOODED_INFRASTRUCTURE` (wet variants). They **do not** fit `DEEP_BUNKER` (monolithic blast concrete/containment) or `INDUSTRIAL_NETWORK` (turbine steel/catwalks) without separate materials/palette overrides.

---

## PART 4 — Mobile Budgets (Measured Baseline vs. Listing Estimates)

| Metric | Current `subway_car.glb` (measured) | Current `Metro.glb` (measured) | Current `app-debug.apk` (measured) | New R46 Scene (user listing — **NOT measured**) |
| --- | ---: | ---: | ---: | ---: |
| Disk / GLB Size | `19,878,656` B (`18.96 MiB`) | `4,196,504` B (`4.00 MiB`) | `98,038,658` B (`93.50 MiB`) | `~171 MB` (~`8.6×` `subway_car.glb`; **would blow APK to `~265+ MB` uncompressed**) |
| Triangles | *(not re-measured here)* | `17,342` | — | `~1.1M` (**~`63×` `Metro.glb`**) |
| Vertices | *(not re-measured here)* | `25,956` | — | `~602k` |
| `ASSET_ALLOWLIST.json` cap | `22 MB` budget | `6 MB` budget | `36 MB` total active cap | Exceeds total active cap by **~`4.75×`** |
| SHA-256 verify time (JVM) | `58 ms` | `12 ms` | — | **`BLOCKED`** (linearly ~`500 ms` est. on JVM, longer on low-end ARM!) |
| Decoded GPU Texture Mem | *(separate audit)* | `17.45 MiB` (26 tex) | — | **`BLOCKED`** (cannot measure without reading embedded images) |

### Honest Assessment for a Low-End 4 GB Android Phone
- **Raw `~171 MB` / `~1.1M` tris**: **NO** — completely unsafe as a bundled asset. Cold-start read + direct `ByteBuffer` (`~171 MB`) + parse peak + decoded textures + Filament engine + Android OS overhead risks **OOM crashes**, multi-second freezes, and Play Store delivery/APK size issues (`> 150–200 MB` base limit).
- **What a trimmed offline kit would have to target (estimates, to verify after auditing the GLB)**:
  - **Prop & architectural kit (Option B/C)**: split out standalone props & modular arch/tile pieces, decimate dense rails/cables/interior, resize baked textures to `256–512` (max `1024` only for hero atlas, ideally KTX2/ETC2/ASTC), target **`5k–25k` tris** per abandoned train shell (interior removed!), **`< 2k` tris** per modular tunnel/platform/prop piece, and **`8–15 MB` total kit GLB** so total `ACTIVE` assets stay under `36 MB`.
  - **LOD & `LOW` preset**: render high-detail interior only within short range (or omit completely on `LOW` / abandoned wreck trains); cap per-chunk instanced props just like `MetroKit` (`LOW=4 / MEDIUM=8 / HIGH=12`).
- **On-device validation**: **Nothing can be claimed for FPS, memory, or GPU stability without running on a real target 4 GB phone.**

---

## PART 5 — Legal & Branding Notes

- **License**: **CC Attribution (CC BY)** — requires clear attribution whenever redistributed:
  - Suggested credit text:  
    `"Subway Station & R46 Subway" by Alex Murias, licensed under CC Attribution (CC BY). Modified/trimmed for mobile.`  
    *(Confirm exact CC BY version, e.g. 4.0, and Sketchfab source URL before release.)*
  - Where it should appear: In-app **Credits / Legal** panel accessible from the existing Settings drawer (keeping the HUD minimalist and avoiding unapproved edits to protected `strings.xml` until confirmed).
- **Real-world branding / third-party marks visible in attached screenshots (remove or replace offline)**:
  1. **`(7)`** NYC Subway purple/blue bullet logo on train front (`IMG_20261219_211018`, `211040`).
  2. **`74 Street`** real NYC station name on green pillar (`IMG_20261219_211040`).
  3. **`"STEP INTO RED TRIANGLE"`** beer/bottle ad poster inside car (`Screenshot_...20-28-53`).
  4. **`iPhone`-style** smartphone ad poster on interior wall (`Screenshot_...20-28-53`).
  5. Any additional MTA-style signage, rollsigns, route maps, or copyrighted ads inside the cab/station (full list **`BLOCKED — FILE NOT PRESENT`** until textures are inspected).

---

## PART 6 — Provisional Decision Report (A vs. B vs. C)

> **Provisional Notice**: Recommendations below are grounded in verified repo constraints and the asset's listing specs. Confirm exact numbers once the GLB is provided for Part 1.

| Option | Feasible? | What Is Gained | What Breaks / Cost | Protected Files / Hashes Impacted | Risk | Effort *(estimate)* |
| --- | --- | --- | --- | --- | --- | --- |
| **A. Full Replacement** (R46 replaces `subway_car.glb` everywhere; all stations/tunnels from kit) | **NO as-is** (`~171 MB` / `1.1M` tris); **PARTLY** only after major offline rebuild & Phase 0 redo | Unified hero-quality NYC metro visual identity + driver's cab | Breaks `TRAIN_*`, `DOORWAY_BAYS_Z`, 2-car gangway, perimeter-aisle colliders, `SubwayCarAssetCache`, window mask rules, `MIN_METRO_DOCK_M` / clearances if length differs, and baked lighting under dynamic lights | **High**: `subway_car.glb`, `ColliderSnapshotTest.kt`, `SubwayCarAssetCacheTest.kt`, `Phase5A5ReadinessTest.kt`, `TransitControllerTest.kt`, possibly `GoldenMasterBaselineTest.kt` & `strings.xml` | **HIGH** | **3–5 weeks** *(offline Blender split/re-brand/decimate + full train/station re-integration + device perf tuning)* |
| **B. Hybrid** (keep `subway_car.glb` as Train HQ; trimmed R46/station parts for abandoned trains, arches, tiles, tracks, props) | **YES (recommended after offline trim)** | Dramatic atmosphere upgrade in `ABANDONED_METRO` / `CENTRAL_METRO_CORE` (abandoned R46 wrecks, arched tunnel mouths, pillars, cables, signals, yellow edges) with zero gameplay regression | Cannot ship raw `171 MB`; requires offline extraction/decimation/re-branding into a small kit GLB (`~8–15 MB` target) + new render-layer kit loader | **None** (`subway_car.glb`, golden hashes, Phase 0 clearances, colliders, `WorldQueryService` all stay identical) | **MEDIUM** | **1–2 weeks** *(offline extraction + render-layer loader + Phase 5B/5C dressing)* |
| **C. Dressing Only** (keep everything, extract only small props: bins, cones, signals, lamps, CCTV, fire box) | **YES (lowest risk)** | Immediate grit/realism on platforms & chambers without touching architecture or trains | Does not give arched tunnel mouths or abandoned train wrecks | **None** | **LOW** | **2–4 days** *(offline prop extraction + plug into existing `MetroKit`)* |

### Recommendation
**Choose Option B (Hybrid), executed as an offline-trimmed kit alongside Phase 5B — starting with Option C's small prop subset if you want fast visual wins first.**
- **Why NOT Option A**: `subway_car.glb` already works, is `19 MB`, has verified Phase 0 clearances, 4 animated pocket doors, wide playable interior aisle, transparent windows (`0.78f`), and locked test coverage. Replacing it with a `~171 MB` / `~1.1M`-tri baked NYC scene with narrow 2+2 seating and unverified doors/glass adds weeks of rework, breaks golden/collider contracts, and creates severe mobile OOM/branding risk.
- **Why Option B**: Preserves 100% of Train HQ stability, golden hashes, and Phase 5B progress while unlocking the best visual signature of Alex Murias's scene (arched tunnel mouths, abandoned R46 exterior shells, caged lamps, cable racks, signals, wet-floor cones, CCTV, fire cabinets).

### Order of Work (Non-Disruptive to Phase 5B)
1. **Place the ~171 MB GLB in a non-asset staging folder** (e.g., outside `app/src/main/assets/`) so this audit's Part 1, exact fit checks (Part 3), and exact GPU memory breakdown (Part 4) can be completed.
2. **Proceed with Phase 5B in parallel** (landmarks, regions, procedural corridors — zero dependency on the GLB).
3. **Offline Blender pass (user)**: remove real-world branding (`7`, `74 Street`, ads), drop interior/cutaway backs on wrecked shells, decimate & resize textures to target `~8–15 MB` kit GLB (or separate `r46_wreck_shell.glb` + `metro_tunnel_kit.glb`).
4. **Integrate kit via render layer** (`world/render/`, extending `MetroKit` / `ASSET_ALLOWLIST.json`), add CC Attribution credit, verify on a real 4 GB phone.

### Questions for the User
1. Can you upload/place the ~171 MB `.glb` file into a staging folder (outside `app/src/main/assets/` so it doesn't bloat the APK) so we can complete Part 1's exact binary audit?
2. Which option do you want to commit to after reading this baseline: **A** (Full Replacement), **B** (Hybrid — recommended), or **C** (Dressing Only)?
3. Do you have Blender available to perform offline decimation, node splitting, texture resizing, and branding removal (`7` logo, `74 Street`, interior ads)?
4. Where do you want the CC Attribution credit displayed (e.g., Settings → Credits modal, avoiding HUD clutter)?

**AWAITING USER DECISION**
