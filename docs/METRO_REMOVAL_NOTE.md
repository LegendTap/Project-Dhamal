# `Metro.glb` Removal & Floating-Prop Root Cause Note

- **Removed Asset**: `app/src/main/assets/models/Metro.glb`
  - **Size**: `4,196,504` bytes
  - **SHA-256**: `2d81135fc1b26aeee5ccb96087df1e01d68ce764027fb834fb2376a7b3b28072`
- **Removed Source & Tests**:
  - `app/src/main/java/com/example/world/render/MetroAssetCache.kt`
  - `app/src/main/java/com/example/world/render/MetroKit.kt`
  - `app/src/main/java/com/example/world/render/MetroKitRenderer.kt`
  - `app/src/test/java/com/example/MetroKitTest.kt`
  - `app/src/test/java/com/example/MetroAssetCacheTest.kt`

## Confirmed Root Cause of Floating / Misaligned Props

Inspection of `Metro.glb`'s glTF JSON node table (`79` nodes) prior to deletion confirmed that every `USE NOW` prop retained a baked Blender scene-space `translation`, `rotation`, and `scale`:

| Node | Name | Translation (m) | Rotation (quat) | Scale |
|---|---|---|---|---|
| 49 | `light` | `[-6.24, 5.00, -12.22]` | identity | `1.0` |
| 50 | `ticket_machine` | `[-5.80, 2.54, -13.15]` | identity | `0.475` |
| 51 | `trash_can` | `[-1.71, 2.31, -13.16]` | identity | `0.878` |
| 52 | `Chair` | `[-3.63, 2.19, -13.38]` | identity | `1.139` |
| 53 | `Vending_machine` | `[-7.36, 2.91, -12.92]` | identity | `1.132` |
| 55 | `Door_A` | `[16.97, 2.73, -17.74]` | identity | `0.573` |
| 63 | `metro_map` | `[-4.27, 3.66, -13.03]` | identity | `0.645` |
| 65 | `automatic_ticket_gate_D` | `[0.12, 0.28, -0.004]` | `[0, 0, -0.920, 0.393]` | `1.0` |
| 66 | `automatic_ticket_gate` | `[-0.51, 2.27, -13.19]` | identity | `1.0` |
| 67 | `Door_A_01` | `[12.92, 6.91, 68.13]` | `[0, 0.707, 0, 0.707]` | `0.573` |
| 71 | `Poster_01` | `[-0.51, 4.42, -11.33]` | `[0, -1, 0, 0]` | `1.013` |

`MetroKitRenderer.kt` called `AssetLoader.createInstancedAsset()` and applied `tm.setTransform(rootInst, m)` **only** to `slot.instance.root` with small local `pivotOffset`s (`-0.08..+0.22 m`), without clearing or cancelling each attached child node's baked Blender transform (`+2.19 m` to `+5.00 m` Y, `-11.33 m` to `-17.74 m` Z, and non-unit scales `0.475..1.139`). As a result, props rendered elevated above the station floor and displaced horizontally from their intended concourse coordinates and colliders.

## Why `test_modular.glb` Does Not Share This Bug

All 5 modular pieces in `test_modular.glb` are direct root nodes (`depth=0`) whose full glTF world bounding-box `centerX`, `centerZ`, and `refY` are explicitly subtracted in `TestModularLayout.kt` before rotating `+90°` around Y and scaling.

## Guardrail Added

- `GroundContactGuardTest.kt` enforces a `0.01 m` vertical contact tolerance on floor-seated props/modules (`TestModularModule.FLOOR`, `TRACK_BED`, `TRACK_TUNNEL`, `WALL`, `CEILING` stacking, and `StationGeometryBuilder` floor reference) and verifies that `Metro.glb`, `MetroKit`, `MetroAssetCache`, and `MK=` remain absent from production code and `ASSET_ALLOWLIST.json`.
