# `test_modular.glb` AUDIT (DEBUG-ONLY PREVIEW)

> **Usage**: Strictly debug-only preview gated behind `POS DBG`. **NOT used in normal gameplay.**  
> **Source**: Modified modular extract from *"FREE // Subway Station & R46 Subway"* by **Alex Murias - Unikosplay** (`https://sketchfab.com/Xlay3D`), licensed under **CC-BY-4.0** (`http://creativecommons.org/licenses/by/4.0/`), source: `https://sketchfab.com/3d-models/free-subway-station-r46-subway-ae5aadde1c6f48a19b32b309417a669b`.

---

## 1. Binary & Metadata
| Field | Value |
| --- | --- |
| Path | `app/src/main/assets/models/test_modular.glb` |
| Exact Bytes | `1,086,368` B (`1.04 MiB`) |
| SHA-256 | `0fb5ef51ca033864b8a7d44c3b136bff2f908a2eb1511c7705f0e58403fb1876` |
| glTF Version | `2.0` (`JSON` `7,396` B, `BIN` `1,078,944` B) |
| Generator | `glTF-Transform v4.5.1` |
| Scenes / Nodes / Meshes / Prims | `1` / `5` / `5` / `5` |
| Vertices / Triangles | `250` / `164` (`UNSIGNED_SHORT` indices, `POSITION`, `NORMAL`, `TANGENT`, `TEXCOORD_0`) |
| Materials | `4` (all `OPAQUE`, `doubleSided = false`) |
| Textures / Images | `12` / `12` embedded `1024×1024` RGB `JPEG` (`1.02 MiB` compressed) |
| Estimated GPU Texture Memory | **`48.00 MiB` decoded RGBA8 / `64.00 MiB` with mipmaps** |
| Animations / Skins / Cameras | `0` / `0` / `0` |

### ⚠️ Memory Warning (for future gameplay adoption)
Although disk size is only `1.04 MiB`, **12 embedded `1024×1024` JPEG maps decode to ~`64.00 MiB` RGBA8+mips on the GPU** (compared with `17.45 MiB` for all of `Metro.glb`). Before using in normal gameplay, resize textures to `512×512` (saves `4×` GPU RAM → `~16 MiB`!) or pack into shared atlases / KTX2 after on-device testing.

---

## 2. Extensions Check vs. Filament `1.82.0` Audit
| Extension | Declared | Actually Used in `test_modular.glb` | Filament `1.82.0` Status |
| --- | --- | --- | --- |
| `KHR_materials_emissive_strength` | `extensionsUsed` | **No** (all 4 materials have `emissiveTexture = null`, `emissiveFactor = null`; leftover declaration from export) | **SUPPORTED** (string present in `libgltfio-jni.so`, handled by `UbershaderProvider`, active in `subway_car.glb`) |
| `KHR_materials_specular` | `extensionsUsed` | **Yes** (`[1] SueloVias` `specularFactor = 0.607`, `[3] Techos_Modulares` `specularFactor = 0.583`) | **SUPPORTED** (string present in `libgltfio-jni.so`, handled by `UbershaderProvider`, active in `subway_car.glb`) |
| `extensionsRequired` | None | — | Safe — no required extensions can fail asset validation |

No WebP, Draco, meshopt, KTX2, or `KHR_mesh_quantization` extensions are present.

---

## 3. Nodes, Corner Pivots & World-Space Bounds (`R = [0.5, 0.5, 0.5, -0.5]`)
| Node | Mesh Name | Tris | Verts | Material | glTF World Size (X, Y, Z m) | glTF World Center (X, Y, Z m) | glTF Y Range |
| ---: | --- | ---: | ---: | --- | --- | --- | --- |
| 0 | `SueloModularModular_LP_SueloModular_0` | 20 | 40 | `SueloModular` | `4.9996 × 0.1941 × 19.1552` | `(-2.5002, -0.0971, -5.5776)` | `-0.1942 .. -0.0001` |
| 1 | `SueloVias_LP_SueloVias_0` | 28 | 56 | `SueloVias` | `4.9997 × 1.4364 × 11.8076` | `(-2.5002, 0.7182, -3.3476)` | `0.0000 .. 1.4364` |
| 2 | `SueloViasTunel_LP.010_SueloVias_0` | 20 | 40 | `SueloVias` | `5.0004 × 0.2769 × 12.6363` | `(-2.4998, 0.1385, -3.3476)` | `0.0000 .. 0.2769` |
| 3 | `ParedModular_LP_ParedesModulares_0` | 4 | 8 | `ParedesModulares` | `4.9996 × 3.0049 × 19.1552` | `(-2.5002, 1.5024, -9.5776)` | `0.0000 .. 3.0049` |
| 4 | `TechoModularVias_LP_Techos Modulares_0` | 92 | 106 | `Techos_Modulares` | `4.9996 × 1.9538 × 19.1552` | `(-2.5002, 0.5250, -7.1167)` | `-0.4519 .. 1.5019` |

- Note on `ParedModular`: contains two opposing `5.0 × 3.005 m` wall panels (`4` tris total) at `z = 0.0` and `z = -19.1552`.
- All 5 modules have corner pivots (`x ∈ [-5.0, 0.0]`, varied `z` offsets). The render-layer loader (`TestModularLayout.kt` + `TestModularPreviewRenderer.kt`) recenters each module pivot to its bounding-box center, rotates **`+90°` about Y** so the `5.0 m` repeat axis runs along **`Z` (the train axis)**, and tiles `3` modules end-to-end at step `5.0 × scale` m.

---

## 4. Debug Preview Screen (Strictly Hidden Unless `POS DBG`)
- Located inside `MainActivity.kt`'s `if (showDebugCoords)` block (default `false`).
- Lazy-loads `test_modular.glb` only when toggled ON inside `POS DBG` — **normal gameplay incurs 0 B GPU RAM, 0 ms parse time, and 0 draw calls**.
- Supports live scale switching (`1.0`, `1.0667`, `0.8`) showing all 5 tiled pieces right beside `subway_car.glb`, plus `OK/FAILED`, load ms, disk/GPU memory, and triangle counts.
