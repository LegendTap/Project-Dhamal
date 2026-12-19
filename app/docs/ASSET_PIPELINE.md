# ASSET PIPELINE — PROJECT: UNKNOWN (UNI 5v Phase 5A)

## 1. Bundled Renderer & glTF Loader Audit (Verified from Disk)

- **Filament Version**: `1.82.0` (`filamat-android`, `filament-android`, `filament-utils-android`, `gltfio-android`)
- **Source Inspected**: `lib/arm64-v8a/libgltfio-jni.so` inside `gltfio-android-1.82.0.aar`
- **APK Native ABIs**: `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`

### Symbol Scan Results (`libgltfio-jni.so`)

| Feature / Extension | Raw String Hits | Status |
|---|---:|---|
| `KHR_materials_emissive_strength` | 1 | Verified present (used by `subway_car.glb`) |
| `KHR_materials_specular` | 1 | Verified present (used by `subway_car.glb`) |
| `KHR_materials_transmission` | 1 | Symbol present — **unverified at runtime** |
| `KHR_materials_clearcoat` | 1 | Symbol present — **unverified at runtime** |
| `KHR_materials_ior` | 1 | Symbol present — **unverified at runtime** |
| `KHR_materials_unlit` | 1 | Symbol present — **unverified at runtime** |
| `KHR_lights_punctual` | 1 | Symbol present — **unverified at runtime** |
| `KHR_texture_basisu` / `basisu` | 1 / 2 | Symbol present — **unverified at runtime** |
| `EXT_meshopt` / `meshopt` | 1 / 10 | Symbol present — **unverified at runtime** |
| `skinning` | 1 | Symbol present — **unverified at runtime** |
| `draco` (lowercase only) | 1 | Lowercase hit only (`DRACO` = 0) — **do not rely on Draco without runtime test** |
| `KHR_mesh_quantization` | 0 | **Not found** — export unquantized floats until verified |
| `ktx2` / `KTX2` | 0 | **Not found** — stick to PNG/JPEG embedded in GLB until tested |
| `morphTarget` / `SKIN` | 0 | **Not found** — do not export morph targets |

### Runtime `MaterialInstance` API Verified (`filament-android-1.82.0.aar`)
- `setMaskThreshold(float)` / `getMaskThreshold()`
- `setPolygonOffset(float, float)`
- `setDoubleSided(boolean)` / `isDoubleSided()`
- `setTransparencyMode(Material.TransparencyMode)`
- `setCullingMode(CullingMode)`
- `setDepthWrite(boolean)` / `setDepthCulling(boolean)`

## 2. Active Asset Baseline (`models/subway_car.glb`)

- **Path**: `app/src/main/assets/models/subway_car.glb`
- **Status**: `ACTIVE` (protected, byte-identical)
- **Exact Bytes**: `19,878,656` B (budget: `22,000,000` B)
- **SHA-256**: `1379dff304236bbb73691238414e76e742a566ca61f94cd29fabc142d14d15d1`
- **glTF Extensions Used**: `KHR_materials_emissive_strength`, `KHR_materials_specular`
- **glTF Extensions Required**: none
- **Materials**: 8 total; notably:
  - `SubwayCar_Internal_2` (nodes `Object_10`/`Object_11`): `alphaMode: MASK`, `alphaCutoff: 0.78`, `doubleSided: true`
  - `SubwayCar_Door_Main` (nodes `Object_6`/`Object_7`, detached by name at load time): `alphaMode: MASK`, `alphaCutoff: 0.78`, `doubleSided: true`
- **Window Glass Material Tuning (no GLB edits)**:
  - Decoded `SubwayCar_Internal_2` `baseColorTexture` (image 14, `1024×1024 RGBA`) alpha histogram:
    - `< 0.40`: `0.00%` (`0` px)
    - `[0.40, 0.78)`: `7.83%` (`82,124` px, avg RGB `29.9, 24.9, 22.4`) — **window glass panes**
    - `[0.78, 0.86)`: `1.15%` (`11,987` px, avg RGB `31..41, 24..35, 21..33`) — dark grime border
    - `[0.86, 0.95)`: `7.74%` (`81,112` px, avg RGB `31.3, 23.3, 19.4`) — rubber gasket
    - `>= 0.95`: `83.29%` (`873,353` px, avg RGB `140.1, 141.1, 138.7`) — solid interior walls/frames
  - Lowering `maskThreshold` from `0.78f` to `0.42f` caused all `82,124` dark glass pixels to draw solid opaque, closing the windows.
  - **Chosen values**: Restored exact GLB `mi.setMaskThreshold(0.78f)` (`GLB_WINDOW_MASK_THRESHOLD`) and `mi.setPolygonOffset(0f, 0f)` on `Object_10` / `Object_11`. MSAA is off (`FXAA`/`NONE` in `GraphicsSettings.kt`), so alpha-to-coverage is inactive; switching the shared material to `TRANSPARENT` + `depthWrite=false` would break depth sorting on the `83.3%` solid interior wall geometry.
  - **Device QA Required**: Visually verify on device that windows are see-through and scrolling cave ribs/red emergency lights are visible through them during `CRUISE`.

## 3. Caching & Memory Policy

- `SubwayCarAssetCache` caches **raw GLB bytes in a direct `ByteBuffer` off the Java heap** — never caches `FilamentAsset` instances across `Engine` destruction or backend switches.
- Every disk read verifies exact byte length (`19,878,656` B) and SHA-256, logging verification duration (`lastShaVerifyMs`).
- `onTrimMemory(level, isBackgrounded)` evicts ONLY when `isBackgrounded == true` and `level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND` (deprecated `TRIM_MEMORY_RUNNING_CRITICAL` removed in Phase 5A).
- `WorldChunkManager.loadTrainGlbModel()` logs `gltfio` parse duration (`gltfioParseMs`) and tuned glass primitive count.

## 4. Asset Allowlist Governance (`ASSET_ALLOWLIST.json`)

- Source of truth: `app/src/main/assets/ASSET_ALLOWLIST.json`
- Automated gate: `AssetAllowlistTest.kt`
  - Fails on unlisted files anywhere under `app/src/main/assets/` (except `ASSET_ALLOWLIST.json`).
  - Fails on duplicate, absolute, backslash, or `..` paths.
  - `ACTIVE` entries must exist, match exact bytes and SHA-256, and fit `budgetBytes`.
  - `PENDING` entries (`ghost_creature.glb`, `player_character.glb`) must keep `expectedBytes = null`, `expectedSha256 = null`, and remain absent on disk until promoted to `ACTIVE` with verified hashes.
  - Total `ACTIVE` bytes must stay `<= maxTotalActiveBytes` (`36,000,000` B).
- Pure-Kotlin world packages (`world/{blueprint,state,infra,query,topology,streaming}/`) are locked by `PortabilityGateTest.kt` against referencing `assets/`, `.glb`, `SubwayCarAssetCache`, or `ASSET_ALLOWLIST`.

## 5. Planned Asset Intake Checklist (for `ghost_creature.glb`, `player_character.glb`)

1. Export glTF 2.0 binary (`.glb`) using standard PBR metallic-roughness + PNG/JPEG textures (avoid unverified Draco/KTX2/quantization/morph targets).
2. Confirm polygon count, draw-call count, and byte size fit provisional budget (`8 MB` creature, `6 MB` player).
3. Test runtime `gltfio` loading (and skinning/animation clips if rigged) on a physical Android device before finalizing.
4. Compute exact byte count and SHA-256, flip status in `ASSET_ALLOWLIST.json` from `PENDING` to `ACTIVE`, and pass `AssetAllowlistTest`.
