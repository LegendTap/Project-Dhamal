# UNI 5v PROGRESS — METRO.GLB REMOVAL & PRE-5B HARDENING GATE

> **Status**: `PART 0 COMPLETE + PART 1 HARDENING COMPLETE — READY FOR CONTINUE PHASE 5B BUILDERS`

## Part 0 — `Metro.glb` Removal Complete
- Removed `app/src/main/assets/models/Metro.glb` (`4,196,504` B, SHA-256 `2d81135fc1b26aeee5ccb96087df1e01d68ce764027fb834fb2376a7b3b28072`).
- Removed `MetroAssetCache.kt`, `MetroKit.kt`, `MetroKitRenderer.kt`, `MetroKitTest.kt`, `MetroAssetCacheTest.kt`.
- Removed `Metro.glb` from `ASSET_ALLOWLIST.json` and reduced `maxTotalActiveBytes` from `36,000,000` B to `30,000,000` B (remaining `ACTIVE` = `20,965,024` B).
- Removed `MetroKitRenderer` / `MK=` from `WorldChunkManager.kt` and `MetroAssetCache.onTrimMemory` from `MainActivity.kt`.
- Documented exact floating-prop root cause (baked Blender node transforms not cleared on attached child entities) in `docs/METRO_REMOVAL_NOTE.md`.
- Added `GroundContactGuardTest.kt` (`0.01 m` vertical contact tolerance + permanent `Metro.glb`/`MetroKit`/`MK=` removal guard).

## Part 1 — Pre-5B Hardening Gate
- **Canonical Modular Scale Locked**: `TestModularLayout.CANONICAL_SCALE = 1.0667f` (default in `POS DBG`; wide station/platform decks only; `3 × 5.3335 m = 16.0005 m`; `1.0x`/`0.8x` kept for comparison). `12 × 1024 px` JPEGs labeled `64MB GPU est.` (`512 px` ≈ `16 MiB` est.).
- **`POS DBG` Split**: Compact `MIN / FULL` toggle keeps `MOD ON/OFF` and scale selector buttons always visible while hiding verbose text lines by default.
- **`StreamingPlanner` L2→L0 Recovery Fixed**: `WorldChunkStreamer.tick()` now calls `planner.recordFrameUploadBudget(false)` on calm ticks with `heavyUploadsThisFrame == 0 && planner.degradeLevel > 0`, preventing permanent stall at `L2` / `R1=0`.
- **Transit Staging Safety & Telemetry**: Added `stagingGeneration` stale-job cancellation guard in `WorldChunkManager.kt`; enriched `POS DBG` line with `T=<phase> z=<offset> <H|V> ops=<n>`; verified occlusion shroud across `CRUISE`, `STAGING`, wrap frame, and early `ARRIVING`.
- **Honest East-Wall Clearance Audit**: Corrected `Phase5A5ReadinessTest.kt` to actual `FirstPersonController.PLAYER_RADIUS = 0.24 m` (`0.515 m` docked gap vs `0.48 m` diameter; `0.502 m` peak-sway east / `4.562 m` west; `station_north_w`/`station_south` seal `z < -36` and `z > 36`).
- **Power Bus FK Audit**: All `12` modeled buses & all `6` active vertical links have `0` dangling FKs; `atlas_parity.json` still lists `25` refs to `9` unmodeled sub-bus IDs (`BUS_ABN_CORE`, `BUS_ABN_DEEP`, `BUS_ABN_WEST`, `BUS_CITY_EAST`, `BUS_CITY_WEST`, `BUS_FLOOD_PORT`, `BUS_FLOOD_WEST`, `BUS_IND_CARGO`, `BUS_IND_WEST`) — logged explicitly for Phase 5B/5C wiring.
- **Landmark Spacing**: `LandmarkCatalog.edgeDistanceMeters()` uses exact integer AABB edge-to-edge distance (`SUNKEN_WATER_CONTROL <-> SUBMERGED_FREIGHT_PORT` = `230.755 m` edge gap, closest same-tier pair of all `21` landmarks).
- **Train Windows**: `WorldChunkManager.GLB_WINDOW_MASK_THRESHOLD = 0.78f` with `setPolygonOffset(0f, 0f)` on `Object_10`/`Object_11` (requires on-phone visual check).
- **Next Step**: Stop cleanly at the Part 1 gate. Exact next command: `CONTINUE PHASE 5B BUILDERS`.
