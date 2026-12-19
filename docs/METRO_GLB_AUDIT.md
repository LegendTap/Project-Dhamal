# METRO.GLB — READ-ONLY ASSET AUDIT (PHASE 5A.5)

> **File**: `app/src/main/assets/models/Metro.glb` (capital `M` — **UNMODIFIED**; do not edit or rename)  
> **Companion Hero Asset**: `app/src/main/assets/models/subway_car.glb` (**UNMODIFIED**)  
> **Status**: `ACTIVE` in `app/src/main/assets/ASSET_ALLOWLIST.json` (selective prop-kit consumption via `MetroKit` only; full station shell is **not** spawned).  
> **Target Runtime**: Filament `1.82.0` (`gltfio`, `UbershaderProvider`).  
> **Runtime Verification Caveat**: Compatibility checks below reflect static GLB inspection and symbol presence in the bundled Filament library. **No on-device Vulkan or GLES 3.2 runtime render pass has been executed in this container**; any transmission/specular shading behavior must be confirmed on phone.

---

## 1. File Metadata & Binary Container

| Field | Value |
| --- | --- |
| Path | `app/src/main/assets/models/Metro.glb` |
| Exact Byte Size | `4,196,504` B (`4.00 MiB`) |
| SHA-256 | `2d81135fc1b26aeee5ccb96087df1e01d68ce764027fb834fb2376a7b3b28072` |
| GLB Magic / Version | `0x46546c67` (`glTF`), container v`2` |
| JSON Chunk Length | `118,584` B |
| BIN Chunk Length | `4,077,892` B |
| glTF Asset Version | `2.0` |
| Generator | `Khronos glTF Blender I/O v4.1.63` |
| External URIs | **None** (100% embedded textures & buffers) |
| `extensionsUsed` | `KHR_materials_specular`, `KHR_materials_transmission`, `KHR_materials_emissive_strength` |
| `extensionsRequired` | **None** |
| Skins / Animations / Morph Targets / Cameras | `0` / `0` / `0` / `0` |

## 2. Scene Graph & Geometry Summary

| Metric | Value |
| --- | --- |
| Nodes | `79` |
| Meshes | `79` (no shared mesh instances; 1:1 node-to-mesh) |
| Primitives | `139` |
| Total Triangles | `17,342` |
| Total Vertices | `25,956` |
| Accessors / BufferViews | `475` / `501` |
| Materials / Textures / Images | `26` / `26` / `26` |
| Overall Bounding Box (scene units = meters, Y-up) | min `(-18.233, 0.065, -20.868)` m, max `(25.087, 12.681, 82.118)` m |
| Overall Span | `(43.320, 12.615, 102.986)` m |
| Up Axis / Units | `+Y` up, `1.0` unit = `1.0` m (consistent with Blender glTF export) |

### Hygiene Flags

- **Orphan nodes**: None (`[]`)
- **Duplicate shared mesh references**: None (`{}`)
- **Unused meshes / materials / textures**: None (`[]` / `[]` / `[]`)
- **External URIs**: None
- **Negative-scale nodes (`25` total)**: `St_01`, `seats`, `seats.001`, `seats.002`, `seats.003`, `Railing_V.004`, `Railing_V.005`, `Railing_V.006`, `Railing_V.007`, `Door.001`, `Door.003`, `Door.005`, `Door.007`, `Door.009`, `Door.011`, `Door.012`, `Door.013`, `Column`, `St`, `Estruc`, `St_03`, `Stairs`, `Stairs_01`, `St_02`, `Estruc.001`. All 26 materials set `doubleSided: true`, so negative-scale nodes remain visible, **but inverted winding/normal orientation is a known mobile lighting artifact**. Every `USE NOW` prop selected for `MetroKit` has `neg = false`.
- **Single-mesh outlier**: `subway_car` (`3,106` tris, `17.9%` of file) and `Railing` (`1,984` tris, `11.4%` of file). Both are `SKIP`.
- **Non-centered pivots to account for in `MetroKit`**:
  - `ticket_machine`: local center Y = `+0.22` m (bottom is NOT at `0`).
  - `Vending_machine`: local center Y = `-0.08` m.
  - `Chair`: local center `(0.0, -0.05, -0.08)` m.
  - `trash_can`: local center `(0.01, +0.03, 0.0)` m.
  - `automatic_ticket_gate` (parent) + `automatic_ticket_gate_D` (child flap): parent center `(0.01, -0.02, 0.0)` m.
  - `Door_A` / `Door_A_01` (USE LATER): hinge-edge pivot, center X = `+0.57` m.

## 3. Materials (`26` total — all `OPAQUE`, `doubleSided: true`)

| Idx | Name | Alpha Mode | Double-Sided | BaseColor Tex | Extensions | Filament 1.82.0 Status |
| ---: | --- | --- | --- | ---: | --- | --- |
| 0 | `Tiles` | OPAQUE | true | 0 | `KHR_materials_specular` | Supported (ubershader) |
| 1 | `TactilePaving` | OPAQUE | true | 1 | `KHR_materials_specular` | Supported |
| 2 | `road_rails` | OPAQUE | true | 2 | `KHR_materials_specular` | Supported |
| 3 | `tile_tile` | OPAQUE | true | 3 | `KHR_materials_specular` | Supported |
| 4 | `metal_02` | OPAQUE | true | 4 | `KHR_materials_specular` | Supported |
| 5 | `ConcreteBare` | OPAQUE | true | 5 | `KHR_materials_specular` | Supported |
| 6 | `metal` | OPAQUE | true | 6 | `KHR_materials_specular` | Supported |
| 7 | `metal_01` | OPAQUE | true | 7 | `KHR_materials_specular` | Supported |
| 8 | `metal_03` | OPAQUE | true | 8 | `KHR_materials_specular` | Supported |
| 9 | `Floor` | OPAQUE | true | 9 | `KHR_materials_specular` | Supported |
| 10 | `metal_04` | OPAQUE | true | 10 | `KHR_materials_specular` | Supported |
| 11 | `Trains_01` | OPAQUE | true | 11 | `KHR_materials_specular` | Supported |
| 12 | `Trains` | OPAQUE | true | 12 | `KHR_materials_specular` | Supported |
| 13 | `seats` | OPAQUE | true | 13 | `KHR_materials_specular` | Supported |
| 14 | `metal_05` | OPAQUE | true | 14 | `KHR_materials_specular` | Supported (heavy texture — see §4) |
| 15 | `Door` | OPAQUE | true | 15 | `KHR_materials_specular` | Supported |
| 16 | `Glass` | OPAQUE | true | none | `KHR_materials_transmission` | **UNVERIFIED AT RUNTIME** (symbol present in `libgltfio-jni.so`, skipped in `MetroKit`) |
| 17 | `light` | OPAQUE | true | 17 | `KHR_materials_emissive_strength`, `KHR_materials_specular` | Supported |
| 18 | `ticket_machine` | OPAQUE | true | 18 | `KHR_materials_specular` | Supported |
| 19 | `trash_can` | OPAQUE | true | 19 | `KHR_materials_specular` | Supported |
| 20 | `Chair` | OPAQUE | true | 20 | `KHR_materials_specular` | Supported |
| 21 | `Vending_machine` | OPAQUE | true | 21 | `KHR_materials_specular` | Supported |
| 22 | `Door_01` | OPAQUE | true | 22 | *(none)* | Supported |
| 23 | `metro_map` | OPAQUE | true | 23 | `KHR_materials_specular` | Supported |
| 24 | `automatic_ticket_gate` | OPAQUE | true | 24 | `KHR_materials_specular` | Supported |
| 25 | `Posters` | OPAQUE | true | 25 | `KHR_materials_specular` | Supported (large PNG — see §4) |

## 4. Embedded Textures & GPU Memory Estimate

Formula: `decoded_gpu_bytes = width × height × 4 (RGBA8) × 1.3333 (mip chain)`.

| Idx | Name | MIME | Resolution | NPOT | Disk (B) | Est. GPU (B) | Notes |
| ---: | --- | --- | --- | --- | ---: | ---: | --- |
| 0 | `Tiles` | image/png | 256×256 | no | 93,988 | 349,525 | — |
| 1 | `TactilePaving` | image/png | 256×256 | no | 114,007 | 349,525 | — |
| 2 | `road_rails` | image/jpeg | 335×256 | **YES** | 40,960 | 457,386 | NPOT |
| 3 | `tile_tile` | image/jpeg | 341×256 | **YES** | 25,104 | 465,578 | NPOT |
| 4 | `metal_02` | image/png | 256×256 | no | 79,884 | 349,525 | — |
| 5 | `ConcreteBare` | image/png | 256×256 | no | 96,194 | 349,525 | — |
| 6 | `metal` | image/jpeg | 256×256 | no | 19,908 | 349,525 | — |
| 7 | `metal_01` | image/jpeg | 256×256 | no | 17,010 | 349,525 | — |
| 8 | `metal_03` | image/jpeg | 256×256 | no | 17,234 | 349,525 | — |
| 9 | `Floor` | image/png | 256×256 | no | 80,711 | 349,525 | — |
| 10 | `metal_04` | image/png | 256×232 | **YES** | 50,094 | 316,757 | NPOT |
| 11 | `Trains_01` | image/jpeg | 512×95 | **YES** | 8,336 | 259,413 | NPOT |
| 12 | `Trains` | image/png | 1059×75 | **YES** | 113,526 | 423,600 | NPOT |
| 13 | `seats` | image/png | 256×256 | no | 121,971 | 349,525 | — |
| 14 | `metal_05` | image/jpeg | **1152×1152** | **YES** | **1,035,557** | **7,077,888** | **OUTLIER (38.7% of total GPU mem; 6.75 MiB — used only by `Railing_V*`)** |
| 15 | `Door` | image/png | 256×256 | no | 61,616 | 349,525 | — |
| 16 | `light_Emissor` | image/png | 256×256 | no | 4,485 | 349,525 | — |
| 17 | `light` | image/png | 256×256 | no | 82,417 | 349,525 | `USE NOW` |
| 18 | `ticket_machine` | image/png | 256×256 | no | 85,422 | 349,525 | `USE NOW` |
| 19 | `trash_can` | image/png | 256×256 | no | 71,198 | 349,525 | `USE NOW` |
| 20 | `Chair` | image/png | 256×256 | no | 71,577 | 349,525 | `USE NOW` |
| 21 | `Vending_machine` | image/png | 256×256 | no | 55,775 | 349,525 | `USE NOW` |
| 22 | `Door_01` | image/jpeg | 256×608 | **YES** | 16,087 | 830,122 | NPOT (`USE LATER`) |
| 23 | `metro_map` | image/png | 209×256 | **YES** | 53,394 | 285,354 | NPOT (`USE NOW`) |
| 24 | `automatic_ticket_gate` | image/png | 256×256 | no | 84,871 | 349,525 | `USE NOW` |
| 25 | `Posters` | image/png | **545×770** | **YES** | **684,118** | **2,238,133** | **OUTLIER (2.13 MiB GPU; `USE LATER` signage)** |

- **Total Embedded Image Disk Size**: `3,185,444` B (`3.04 MiB`)
- **Total Estimated Decoded GPU Memory (RGBA8 + mips)**: `18,295,672` B (`17.45 MiB`) — note Filament's `ResourceLoader` uploads **all** embedded textures when loading a `FilamentAsset` unless stripped offline.
- **Total GPU Memory of the 7 `USE NOW` prop textures alone**: `2,382,504` B (`2.27 MiB`) — only `13.0%` of the full GLB.

### Offline Optimization Recommendations (NOT applied — file stays untouched)

1. Strip unused station shell, `subway_car`, `Railing*`, `Door*`, `Glass*`, and `seats*` into a dedicated `metro_props.glb` (drops APK size from `4.00 MiB` → `~0.6–0.9 MiB` and decoded GPU memory from `17.45 MiB` → `~2.3 MiB`, or `~4.4 MiB` with `Posters`).
2. Resize `metal_05` (`1152×1152` → `256×256` POT) if railings are ever used (saves `6.4 MiB` GPU and `~1.0 MiB` disk).
3. Round NPOT textures (`metro_map` `209×256` → `256×256`, `Posters` `545×770` → `512×512` or `512×768` KTX2/ETC2/ASTC) for mobile mipmap/compression efficiency.
4. Apply scale in Blender so zero nodes carry negative scales (fixes normal/winding risk without relying on `doubleSided`).

---

## 5. Complete Node & Reusable Part Inventory (`79` nodes)

| Node | Name | Tris | Verts | Scaled Size (X, Y, Z m) | Local Ctr (X, Y, Z m) | Neg Scale | Mats | Status | Reason |
| ---: | --- | ---: | ---: | --- | --- | --- | --- | --- | --- |
| 0 | `St_01` | 240 | 382 | (-12.52, -6.66, -13.23) | (0.00, 0.40, 0.30) | YES | 0..5 | `SKIP` | Source station shell |
| 1 | `subway_car` | 3,106 | 4,391 | (23.39, 5.33, 3.83) | (0.00, -0.17, 0.00) | no | 4,6..12 | `SKIP` | Hero `subway_car.glb` already protected |
| 2–3,6,8,10–11,14,16 | `seats`..`seats.007` (8) | 138–414 ea | 187–561 ea | ±(0.62, 1.01, 1.55–4.65) | (±0.10, ±0.02, 0.00) | 4 YES | 13 | `SKIP` | Train-interior seats; hero GLB has own seats |
| 4–5,7,9,12–13,15,17–19 | `Railing_V`..`.009` (10) | 268–421 ea | 398–514 ea | ±(0.45–0.71, 2.61–3.13, 1.67–6.38) | varies | 4 YES | 14 | `SKIP` | Bound to `6.75 MiB` `metal_05` |
| 20,22–34,42–43 | `Door`..`Door.015` (16) | 176 ea | 268 ea | ±(0.87, 2.48, 0.13) | (±0.38, ±0.04, 0.00) | 8 YES | 4,15,16 | `SKIP` | Platform screen doors referencing unverified `Glass` |
| 21,35–41,44–47,58,70 | `Glass`, `Glass.001`..`.012`, `Glass_01` (14) | 12–56 ea | 24–96 ea | thin sheets | varies | no | 16 | `SKIP` | `KHR_materials_transmission` unverified at runtime |
| 48 | `Column` | 48 | 76 | (-0.93, -4.85, -0.87) | (0.00, 0.05, 0.00) | YES | 3,5 | `USE LATER` | Phase 5B concourse structural pillar (needs winding flip) |
| 49 | `light` | 76 | 134 | (0.37, 0.19, 2.04) | (0.00, -0.01, 0.00) | no | 17 | **`USE NOW`** | Ceiling fluorescent fixture matching `CEILING_SIGN` / station bays |
| 50 | `ticket_machine` | 22 | 44 | (0.97, 2.24, 0.41) | (0.00, 0.22, 0.00) | no | 18 | **`USE NOW`** | Low-poly station-mouth ticketing kiosk |
| 51 | `trash_can` | 694 | 834 | (0.99, 1.25, 0.99) | (0.01, 0.03, 0.00) | no | 19 | **`USE NOW`** | Station/chamber waste bin (capped at HIGH/MEDIUM; skipped on LOW) |
| 52 | `Chair` | 352 | 512 | (2.27, 0.95, 0.54) | (0.00, -0.05, -0.08) | no | 20 | **`USE NOW`** | Maps directly to `PropType.BENCH` |
| 53 | `Vending_machine` | 68 | 128 | (1.50, 2.38, 0.68) | (0.00, -0.08, 0.00) | no | 21 | **`USE NOW`** | Concourse/chamber utility unit (very low poly) |
| 54 | `St` | 342 | 512 | (-16.68, -6.66, -13.28) | (0.58, 1.06, 1.00) | YES | 0..5 | `SKIP` | Source station shell |
| 55 | `Door_A` | 48 | 72 | (1.15, 2.70, 0.24) | (0.57, 0.00, 0.00) | no | 22 | `USE LATER` | Phase 5B service/maintenance doorway (hinge-edge pivot) |
| 56 | `Estruc` | 32 | 40 | (-4.22, -4.71, -6.89) | (-0.42, 0.00, 0.91) | YES | 3 | `SKIP` | Source station shell structure |
| 57 | `Frame_01` | 68 | 112 | (0.33, 2.73, 5.58) | (0.00, -0.41, -0.32) | no | 4 | `SKIP` | Source station glazing frame |
| 59 | `St_03` | 444 | 608 | (-37.83, -11.57, -22.79) | (12.66, -2.06, 5.08) | YES | 0..5 | `SKIP` | Source station shell |
| 60 | `Stairs` | 126 | 248 | (-23.61, -4.19, -8.35) | (11.73, -1.98, -1.73) | YES | 0 | `SKIP` | Source station stairs (negative scale) |
| 61 | `Stairs_01` | 166 | 332 | (-10.39, -5.73, -4.89) | (0.16, 0.16, 0.00) | YES | 0 | `SKIP` | Source station stairs (negative scale) |
| 62 | `Railing` | 1,984 | 3,968 | (5.14, 1.14, 9.89) | (0.00, -0.01, 0.93) | no | 7 | `SKIP` | Over-tessellated (`1,984` tris) stair rail |
| 63 | `metro_map` | 12 | 24 | (1.29, 1.58, 0.08) | (0.00, 0.00, 0.00) | no | 23 | **`USE NOW`** | Wall-mounted metro route map (`12` tris) |
| 64 | `St_02` | 336 | 443 | (-17.64, -6.70, -13.23) | (2.56, 0.37, 0.30) | YES | 0..5 | `SKIP` | Source station shell |
| 65 | `automatic_ticket_gate_D` | 86 | 160 | (0.83, 0.49, 0.89) | (-0.10, 0.22, -0.03) | no | 24 | **`USE NOW`** | Child flap of node `66` (maps with parent to `TURNSTILE`) |
| 66 | `automatic_ticket_gate` | 156 | 200 | (0.39, 1.09, 1.42) | (0.01, -0.02, 0.00) | no | 24 | **`USE NOW`** | Maps directly to `InfraPropKind.TURNSTILE` (parent of `65`) |
| 67 | `Door_A_01` | 48 | 72 | (1.15, 2.70, 0.24) | (0.57, 0.00, 0.00) | no | 22 | `USE LATER` | Duplicate of `Door_A` for Phase 5B service doors |
| 68 | `Estruc.001` | 28 | 32 | (-3.56, -4.71, -6.89) | (-0.09, 0.00, 0.91) | YES | 3 | `SKIP` | Source station shell structure |
| 69 | `Frame` | 116 | 208 | (0.33, 2.73, 5.58) | (0.00, -0.42, -0.05) | no | 4 | `SKIP` | Source station glazing frame |
| 71–78 | `Poster_01`..`Poster_08` (8) | 12–20 ea | 24–32 ea | (0.95, 1.37, 0.05) | (0.00, 0.00, 0.00) | no | 25 | `USE LATER` | Phase 5B regional signage/storytelling (`2.13 MiB` `Posters` sheet) |

---

## 6. `USE NOW` Kit Summary (`MetroKit` — Render Layer Only)

`MetroKit` lives strictly under `app/src/main/java/com/example/world/render/` (pure-Kotlin packages never reference `Metro.glb`, `MetroAssetCache`, or `MetroKit`).

| Kit ID | GLB Node(s) | Total Tris | Dimensions (X, Y, Z m) | Maps To | LOW Quality Behavior |
| --- | --- | ---: | --- | --- | --- |
| `BENCH_CHAIR` | `Chair` (`52`) | 352 | `2.27 × 0.95 × 0.54` | `PropType.BENCH` | Kept (capped) |
| `TRASH_CAN` | `trash_can` (`51`) | 694 | `0.99 × 1.25 × 0.99` | Chamber/station accent | **Omitted on `LOW`** (highest tri cost) |
| `TICKET_MACHINE` | `ticket_machine` (`50`) | 22 | `0.97 × 2.24 × 0.41` | Station concourse kiosk | Kept |
| `VENDING_MACHINE` | `Vending_machine` (`53`) | 68 | `1.50 × 2.38 × 0.68` | Station/chamber unit | **Omitted on `LOW`** |
| `TICKET_GATE` | `automatic_ticket_gate` (`66`) + `automatic_ticket_gate_D` (`65`) | 242 | `0.39 × 1.09 × 1.42` | `InfraPropKind.TURNSTILE` | Kept (functional landmark gate) |
| `CEILING_LIGHT` | `light` (`49`) | 76 | `0.37 × 0.19 × 2.04` | `PropType.CEILING_SIGN` anchor | Kept (capped) |
| `METRO_MAP` | `metro_map` (`63`) | 12 | `1.29 × 1.58 × 0.08` | `InfraPropKind.KM_MARKER` / station wall | Kept |

- **Total `USE NOW` triangles**: `1,466` tris (`8.45%` of `Metro.glb`).
- **Instancing / Resource Sharing**: Raw GLB bytes are cached once per process via `MetroAssetCache` (direct `ByteBuffer`, verified `4,196,504` B + SHA-256). One shared template `FilamentAsset` is parsed once per `Engine` lifetime via `MetroKitRenderer` and **rebuilt cleanly** on Engine recreation/backend switch. Individual prop placements use Filament's `RenderableManager.Builder` sharing the template's `VertexBuffer`, `IndexBuffer`, and `MaterialInstance` handles (never one `FilamentAsset` parse per prop).
- **Determinism & Clearance**: All placements derive strictly from existing `EnvironmentalPass` outputs (`ChunkPropPlacement` / `BlueprintPropPlacement`) + `CanonicalEdgeResolver.mixTuple`, enforce a strict per-chunk prop budget (`LOW=4`, `MEDIUM=8`, `HIGH=12`), and never overlap reserved corridor centerlines or the train swept volume.
