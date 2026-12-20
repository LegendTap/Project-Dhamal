# ASSET PIPELINE — PROJECT: UNKNOWN (UNI 5v Phase 5A)

## 1. Bundled Renderer & glTF Loader Audit (Verified from Disk)

- **Filament Version**: `1.82.0` (`filamat-android`, `filament-android`, `filament-utils-android`, `gltfio-android`)
- **Source Inspected**: `lib/arm64-v8a/libgltfio-jni.so` inside `gltfio-android-1.82.0.aar`
- **APK Native ABIs**: `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`

### Extension & Compression Support Matrix (Verified from `gltfio-android-1.82.0.aar`)

Verified directly from `ResourceLoader.class` bytecode and all 4 ABIs (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`) of `libgltfio-jni.so` (plus `libfilament-jni.so` and `libfilament-utils-jni.so` on `arm64-v8a`). Both `WorldChunkManager.kt` and `TestModularPreviewRenderer.kt` use the default `ResourceLoader(engine)` constructor.

| Feature / Extension | Status | Evidence from Filament `1.82.0` Binaries |
|---|---|---|
| PNG / JPEG (`image/png`, `image/jpeg`) | **SUPPORTED** | `ResourceLoader(Engine)` bytecode always creates `StbProvider` (`nCreateStbProvider`) and registers `"image/jpeg"` and `"image/png"`. Verified active with `subway_car.glb` and `test_modular.glb`. |
| `EXT_texture_webp` | **UNSUPPORTED (disabled at compile time)** | String appears once in cgltf extension parsing, **but** in all 4 ABIs `isWebpSupported()` and `createWebpProvider(Engine*)` are compiled stubs returning `0` (`false` / `nullptr`): `arm64-v8a` `mov w0, wzr; ret` (`e0031f2ac0035fd6`) / `mov x0, xzr; ret` (`e0031faac0035fd6`); `armeabi-v7a` `movs r0, #0; bx lr` (`00207047`); `x86_64` `xor eax, eax; ret` (`31c0c3`); `x86` `xor eax, eax; ... ret` (`5589e583e4fc31c089ec5dc3`). `ResourceLoader(Engine)` checks `if (nIsWebpSupported())` before registering `"image/webp"`, so WebP textures are never registered. `0` hits for `WebPDecode`/`libwebp`; `DT_NEEDED` = `['libfilament-jni.so', 'liblog.so', 'libm.so', 'libdl.so', 'libc.so']`. |
| `KHR_texture_basisu` (KTX2) | **UNVERIFIED AT RUNTIME** (compiled in & registered) | `ResourceLoader(Engine)` bytecode always calls `nCreateKtx2Provider` and registers `"image/ktx2"`. `createKtx2Provider` is implemented (72 B `arm64-v8a`, 66 B `x86_64`) with BasisU transcoder & `ETC2_EAC_RGBA8` / `ETC2_EAC_SRGBA8` / `RGBA_ASTC_4x4` / `SRGB8_ALPHA8_ASTC_4x4` strings. *(Corrects prior audit note that `"ktx2"` had 0 raw hits.)* Not yet tested on a physical Android device. |
| `EXT_meshopt_compression` | **UNVERIFIED AT RUNTIME** (compiled in) | `EXT_meshopt_compression` + 9 `gltfio: meshopt decompression ...` error paths + `OCTAHEDRAL` / `QUATERNION` / `EXPONENTIAL` filter strings present in all 4 ABIs. Not yet tested on a physical Android device. |
| `KHR_draco_mesh_compression` | **UNVERIFIED AT RUNTIME** (compiled in) | Full decoder strings present: `KHR_draco_mesh_compression`, `"Cannot decompress mesh, Draco decoding error."`, `"Failed to parse Draco header."`, `"Failed cgltf validation after decoding Draco/Meshopt meshes."`, `"Cannot find matching accessor for Draco id "`, `"Unexpected component type for Draco indices."`/`"vertices."`, `"Unknown Draco point attribute."`, `"\"Not a Draco fil"`. *(Corrects prior audit that dismissed lowercase `"draco"`.)* Not yet tested on a physical Android device. |
| `KHR_mesh_quantization` | **UNSUPPORTED / NOT FOUND** | `0` hits for `KHR_mesh_quantization` and `0` hits for `quantiz` across all 4 ABIs of `libgltfio-jni.so` and `arm64-v8a` `libfilament-jni.so` / `libfilament-utils-jni.so`. Assets listing it in `extensionsRequired` risk failing validation; export unquantized `FLOAT` attributes. |
| `KHR_materials_emissive_strength` | **SUPPORTED** (used in active assets) | Present in `libgltfio-jni.so` and used by `subway_car.glb`. |
| `KHR_materials_specular` | **SUPPORTED** (used in active assets) | Present in `libgltfio-jni.so` and used by `subway_car.glb`. |
| `KHR_materials_transmission` / `clearcoat` / `ior` / `unlit` / `KHR_lights_punctual` | **UNVERIFIED AT RUNTIME** | Present as strings in `libgltfio-jni.so`; not yet tested on device in this project. |
| `morphTarget` / `SKIN` | **NOT FOUND** | `0` raw hits in `libgltfio-jni.so` (`skinning` string present, unverified at runtime). Do not export morph targets. |

### Kit Pipeline Export Format Recommendation
- **Safe default**: Export **glTF 2.0 binary (`.glb`)** with **embedded PNG or JPEG textures at `512–1024 px`**, unquantized `FLOAT` vertex attributes, and no mesh compression.
- **Avoid**: `EXT_texture_webp` (hard-disabled in `libgltfio-jni.so` — will not load) and `KHR_mesh_quantization` (not present in `libgltfio-jni.so`).
- **Optional (only after a single-asset on-device test)**: `KHR_texture_basisu` (KTX2) to cut GPU RAM, and `EXT_meshopt_compression` to cut GLB file size. Do not switch production exports to Draco, meshopt, or KTX2 until verified on a target Android device.

### JVM / Robolectric Test Limitation
- `gltfio-android-1.82.0.aar` ships **only** Android Bionic `.so` libraries (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`) and **no** host/desktop JVM native library.
- Therefore, **tiny sample GLB load tests for `AssetLoader`/`ResourceLoader` cannot execute in JVM or Robolectric unit tests** (native `libgltfio-jni.so` cannot load on host glibc Linux). Runtime verification of `KHR_texture_basisu`, `EXT_meshopt_compression`, and `KHR_draco_mesh_compression` requires a physical Android device or Android emulator.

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
  - Total `ACTIVE` bytes must stay `<= maxTotalActiveBytes` (`30,000,000` B, reduced from `36,000,000` B after `Metro.glb` removal; see `docs/METRO_REMOVAL_NOTE.md`).
- Pure-Kotlin world packages (`world/{blueprint,state,infra,query,topology,streaming}/`) are locked by `PortabilityGateTest.kt` against referencing `assets/`, `.glb`, `SubwayCarAssetCache`, or `ASSET_ALLOWLIST`.

## 5. Planned Asset Intake Checklist (for `ghost_creature.glb`, `player_character.glb`)

1. Export glTF 2.0 binary (`.glb`) using standard PBR metallic-roughness + PNG/JPEG textures (avoid unverified Draco/KTX2/quantization/morph targets).
2. Confirm polygon count, draw-call count, and byte size fit provisional budget (`8 MB` creature, `6 MB` player).
3. Test runtime `gltfio` loading (and skinning/animation clips if rigged) on a physical Android device before finalizing.
4. Compute exact byte count and SHA-256, flip status in `ASSET_ALLOWLIST.json` from `PENDING` to `ACTIVE`, and pass `AssetAllowlistTest`.
