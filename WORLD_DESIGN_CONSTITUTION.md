# WORLD DESIGN CONSTITUTION — PROJECT: UNKNOWN

> Binding world-architecture and engineering rules for all **Phase 5E+** work.
> Rooted in the authoritative `4096×4096 m` (`64×64` chunks, `T0–T4`) blueprint in `app/src/main/java/com/example/world/blueprint/`.

---

## 1. Core World Vision

The underground of **PROJECT: UNKNOWN** is an abandoned, flooded, expanded, repurposed, and partially geology-swallowed civilization where overlapping historical layers are visibly legible inside the same space:

1. **Natural world** — ancient caverns, faultlines, strata, underground rivers, and enormous subterranean voids.
2. **Original civilization** — early tunnels, civic masonry, settlements, transport spines, industry, and drainage works.
3. **Expansion** — newer districts, deeper excavation tiers, connecting railways, containment rings, and megaprojects.
4. **Collapse** — flooding, shear buckling, structural failure, abandonment, rubble, and severed links.
5. **Present** — geology, standing water, seepage, and surviving infrastructure coexisting in uneasy stasis.

**Central Metro Station is the *beginning* of the world, never its definition.** The rest of the underground must not read as re-tinted copies of the hub station.

---

## 2. Mandatory Top-Down Dependency Chain

Every world-building change must flow strictly in this direction:

```text
Macro geography
  (regions, geological volumes, faultlines, water tables, basins,
   RenderTier elevations & depth envelopes, major subterranean voids)
        │
        ▼
World infrastructure
  (railway corridors, stations, settlements, drainage & power buses,
   vertical links, physical barriers, authored landmark anchors)
        │
        ▼
Local spaces
  (chambers, breached tunnels, service passages, platforms,
   structural bracing, props, surface materials, lighting & acoustics)
```

**Never invert this chain** by generating uniform local corridors and decorating them afterward with biome skins, tint shifts, or random props.

> A landmark is not merely a location placed inside the world. It is a geographical consequence of the world around it.

---

## 3. Five Binding Rules (Pass/Fail Gates for Every Phase 5E+ Commit)

Every Phase 5E+ commit must pass all five rules before merging to `main`:

1. **No station-name illusion** — Distinct named locations must differ in silhouette, spatial scale, geological constraint, and infrastructure role — not merely in name, HUD label, or material palette.
2. **No corridor-dominated world** — Corridors exist strictly as connectors between meaningful spaces, landmarks, and infrastructure junctions; corridors are never the primary authored content.
3. **No artificial endlessness** — World geometry and navigation must respect the authored `4096×4096 m` bounds (`cx/cz ∈ [-32, 31]`), `ReservationRaster`, physical dead-ends, and authored barriers (`BAR_SOUTH_SHUTTER`, `BAR_SIPHON_LOCK`, `BAR_SHEAR_RUBBLE`, `BAR_WEST_UNDERPASS_GATE`).
4. **No disconnected landmarks** — Every landmark must explicitly tie back to macro geology (`GeologyCatalog`), elevation tier(s) (`StratumSystem.RenderTier`), power bus ownership, and infrastructure routes/vertical links (`RouteGraph` / `StratumSystem`).
5. **No sacrificing world identity for procedural generation** — Authored blueprint structure overrides procedural fill. Procedural systems may enrich transitions, wear, and secondary passages inside unreserved space, but never overwrite or flatten authored geography, reservations, or landmark geometry.

---

## 4. Architecture & Refactor Restraint

- **Do not split files purely for line count** (including `ChunkGeometryBuilder.kt`).
- Map actual responsibilities, data inputs, outputs, and runtime coupling first.
- Refactor or extract modules **only** where the split reflects a real domain boundary (e.g., macro void/landmark generation vs. local connector geometry vs. geology adaptation) and materially improves clarity or correctness.
- Preserve existing pure-Kotlin isolation in `com.example.world.blueprint` and pure logic/math files (no `android.*`, `androidx.*`, or `com.google.android.filament.*` imports).
- Preserve all project locks: the 11 locked binary/test/config files, the 3 Golden Master hashes, `HOSTILE_ENTITIES_ENABLED = false`, deferred 4-car consist, Hotfix-3 `DESTROY_*` ordering / `EngineTeardownGuard`, and `RuntimeMaterialCache.CACHE_SCHEMA_VERSION` bumps whenever shader/material source changes.

---

## 5. Active Phase 5E Proof-of-Concept Benchmark

The required Phase 5E benchmark is **`FAULTLINE_CAVERN`** along **`GEO_RIFT_FAULTLINE_S`** (a **`T2–T3` railway breach** inside the Deep Bunker / Buried City border zone) — **NOT** another flooded corridor.

### Three Mandatory Acceptance Conditions (`5E-1`)

1. **Geography controls the architecture** — The railway viaduct/trackway, structural bracing, cantilevered relay structures, and lining profiles visibly adapt to the faultline strike, shear zone, and `CLASS_D_UNSTABLE` / `LITHOSTATIC_DEPTH = 1,350 m` constraints.
2. **Genuinely large multi-chunk scale with `150–250 m` macro sightlines** — Evaluated across four separate axes rather than one unconditional render target:
   - **Geometric extent:** Authored void/landmark structures genuinely span multiple chunks and vertical strata so local rooms never mimic macro scale.
   - **Visibility:** Camera frustum/far clip, streaming rings, and far-shell proxies keep distant silhouettes resident without forcing full Ring-0 detail everywhere.
   - **Rendering cost:** Macro silhouettes use low-poly proxies / bounded draw calls within mobile GPU frame budgets on OPPO Find X9 (never brute-force huge full-detail chunk radii).
   - **Atmospheric visibility:** Fog density, `cutOffDistance`, and localized lighting/falloff are tuned per space so distant silhouettes stay legible in macro voids without washing out tight corridor tension.
3. **Historical layers visible together** — Natural fractured fault geology, earlier civic/survey construction, railway expansion crossing the breach, and post-collapse shear damage/vertical drop all read coherently in the same frame.

### Execution Sequence

1. **`5E-0`** — Ratify this `WORLD_DESIGN_CONSTITUTION.md` on `main`.
2. **`5E-0.1`** — Complete strictly read-only producer→consumer, `FAULTLINE_CAVERN` site dossier, and rendering/sightline audit.
3. **`5E-1`** — Implement the `FAULTLINE_CAVERN` proof of concept directly against authored blueprint coordinates, reservations, and geology.
4. **`5E-1` validation** — Verify on-device (OPPO Find X9) against all 3 acceptance conditions and the 5 binding rules before expanding Phase 5E to other landmarks or regions.
