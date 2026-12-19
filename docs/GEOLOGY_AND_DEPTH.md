# PROJECT: UNKNOWN — Geology, Hydrology & Continuous Vertical World

> **Document Role:** Authoritative natural-earth foundation (UNI 3v). Human excavation follows geology — Voronoi diagrams never pretend to be rock.  
> **Coordinate Anchor:** `CHUNK_SIZE = 64.0 m`, `TUNNEL_ORIGIN = (42.5, -40.0)`, `cx, cz ∈ [-32, +31]`, `X ∈ [-2005.5, +2090.5]`, `Z ∈ [-2088.0, +2008.0]` (`16.777216 km²`).

---

## 1. Three Distinct Vertical Quantities (Never Blurred)

Every structure, corridor, shaft, and landmark tracks three separate quantities:

| Quantity | Meaning | Units | Anchor Rule |
|---|---|---|---|
| `physicalY` | Engine local Y coordinate inside the active `RenderTier` | meters | `CENTRAL_METRO` platform = `0.0 m`, rail bed top = `-0.78 m`, train car floor = `-0.0117 m`, west underpass = `-6.0 m` |
| `geologicalDepthM` | True vertical depth below the surface datum | meters (`0..2,100 m`) | Strictly monotonic deeper down (`+depth`) |
| `narrativeDepthM` | Diegetic stencil/HUD depth reading | meters | Matches `geologicalDepthM` on normal strata; permitted to diverge later in anomalous zones |

### 1.1 Overlapping `RenderTier` Streaming Envelopes (No 3D Cube Streaming)

Mobile rendering never streams a 3D `(cx, cy, cz)` voxel grid. Instead, continuous geology maps onto **5 overlapping 2D `RenderTier` envelopes** used only for culling, fog occlusion, and streaming handoff:

| Tier | `geologicalDepthM` Envelope | Overlap Margin | `physicalY` Datum | Primary Content |
|---|---|---:|---:|---|
| `T0` | `0 – 160 m` | `40 m` w/ `T1` | `+12.0 m` (local range `0..+28 m`) | Shallow utility caps, `VENT_MEGA_CHIMNEY` upper shaft, `BURIED_CITY` cavern rim galleries |
| `T1` | `120 – 520 m` | `40 m` w/ `T0`, `70 m` w/ `T2` | **`0.0 m`** (default; range `-18..+14 m`) | **Main Metro plane**: Central Metro, Train HQ, West Underpass (`-6.0 m`), Industrial & Freight halls, upper Citadel |
| `T2` | `450 – 1,020 m` | `70 m` w/ `T1`, `70 m` w/ `T3` | `-12.0 m` (range `-30..+6 m`) | Reservoir cisterns, drowned rail causeways, deep turbine sub-floors, `FAULTLINE_CAVERN` upper vault, aquifer dam |
| `T3` | `950 – 1,540 m` | `70 m` w/ `T2`, `90 m` w/ `T4` | `-24.0 m` (range `-42..-6 m`) | Outer bunker blast rings, `FAULTLINE_CAVERN` rift relay, `DEEP_CONTAINMENT_LAB` upper wing, acoustic gallery |
| `T4` | `1,450 – 2,100 m` | `90 m` w/ `T3` | `-36.0 m` (range `-54..-18 m`) | `BUNKER_CORE` granite monolith, `TRANSIT_SPIRE` deep terminus, sealed continuity vaults |

**Vertical Transition Rule:** When moving between overlapping tiers, a shaft/slope/airlock transitions inside a fog-occluded vertical collar (minimum `8.0 m` visual break or blast door airlock) before swapping the active `RenderTier` chunk table. `physicalY` shifts by `±12.0 m` per tier step without reloading `subway_car.glb`.

---

## 2. Eight Major Overlapping `GeologicalVolume` Formations

Fixed-point fields are computed in chunk-unit Q16.16 (`1 chunk = 65,536`): `waterTableQ16` (hydraulic head relative to tier datum, `+` = pressurized above floor) and `faultStressQ16` (`0..65536`, `> 42000` triggers shear fracturing).

| `geoId` | Lithology | Depth Envelope (m) | Water Table (Q16) | Fault Stress (Q16) | Stability Class | Engineering Consequence |
|---|---|---:|---:|---:|---|---|
| `GEO_KARST_BASIN_NE` | Limestone Karst | `80 – 1,150` | `+49152` (flooded) | `24000` | `CLASS_C_FRACTURED` | Natural sinkholes & porous cistern cavities — why `RESERVOIR_COMPLEX` & `AQUIFER_DAM_SPILLWAY` were excavated here |
| `GEO_BASALT_BATHOLITH_SE` | Dense Basalt / Granite | `700 – 2,100` | `-16384` (dry) | `12000` | `CLASS_A_MONOLITH` | Extreme compressive strength, minimal seepage — chosen for `BUNKER_CORE` & `DEEP_CONTAINMENT_LAB` |
| `GEO_SHALE_SHEAR_BELT` | Fractured Shale | `150 – 1,050` | `+8192` (seepage) | `54000` | `CLASS_D_UNSTABLE` | Active fault displacement running NNW–SSE through the west-central flank — caused `COLLAPSED_TRI_JUNCTION` & restricted west branches |
| `GEO_LIMESTONE_DOME_S` | Massive Limestone | `40 – 920` | `+12288` (damp) | `28000` | `CLASS_B_COMPETENT` | Houses a colossal hollow paleocavern dome — enabled `UNDERGROUND_CITADEL` & `KARST_CATHEDRAL_CHAMBER` |
| `GEO_DEEP_AQUIFER_E` | Sandstone / Karst Aquifer | `420 – 1,280` | `+57344` (pressurized) | `31000` | `CLASS_C_FRACTURED` | Sub-horizontal artesian sheet crossing beneath `FLOODED_INFRASTRUCTURE` & clipping `DEEP_BUNKER`'s north edge (hidden siphon link) |
| `GEO_PALEORIVER_CHANNEL` | Alluvial Gravel / Scoured Rock | `220 – 840` | `+40960` (flowing) | `36000` | `CLASS_C_FRACTURED` | Ancient subterranean river channel cutting NE → SW underneath live rail corridors — creates `DROWNED_INTERCHANGE` breach |
| `GEO_IRON_SHALE_NW` | Iron-Rich Shale / Ore Seam | `60 – 780` | `-4096` (damp) | `21000` | `CLASS_B_COMPETENT` | Early mining seams & heavy foundation bearing — gave rise to `GRAND_INDUSTRIAL_HALL`, `TURBINE_POWER_COMPLEX` & `FREIGHT_CATHEDRAL` |
| `GEO_RIFT_FAULTLINE_S` | Basalt-Limestone Contact Fault | `520 – 1,620` | `+16384` (weeping) | `59000` | `CLASS_D_UNSTABLE` | Sharp tectonic step between limestone south & basalt east — hosts `FAULTLINE_CAVERN` relay station poured directly inside the rift |

### 2.1 Overlap & Precedence Rules

When multiple `GeologicalVolume` polygons overlap at `(cx, cz, geologicalDepthM)`:
1. **Stability Precedence:** `CLASS_D_UNSTABLE` (shear/fault belts) overrides `CLASS_A/B/C` stability locally — reducing vault span and forcing heavy steel ribs/bracing.
2. **Hydrology Precedence:** `waterTableQ16` takes the **maximum** across overlapping water-bearing units (`GEO_DEEP_AQUIFER_E`, `GEO_PALEORIVER_CHANNEL`, `GEO_KARST_BASIN_NE`) unless explicitly sealed by a concrete grout curtain (`GEO_BASALT_BATHOLITH_SE` contact dam).
3. **Contact Transition Zones:** Wherever two contrasting lithologies meet (e.g., `LIMESTONE` ↔ `BASALT`), a 1-chunk (`64 m`) **fracture transition collar** emits stepped raw-rock ribbing, weeping seepage decals, and mismatched masonry-to-monolith bulkheads.
4. **Lithostatic Pressure Floor:** Below `geologicalDepthM > 1,350 m`, all open excavation spans drop to `≤ 18 m` unless reinforced with octagonal `BUNKER` blast rings or situated inside `GEO_BASALT_BATHOLITH_SE`.

### 2.2 Rock Stability → Architectural Expression

| Stability Class | Lining Thickness | Vault Cross-Section | Seepage / Floor | Bracing Density |
|---|---:|---|---|---|
| `CLASS_A_MONOLITH` | `0.20 m` shotcrete / raw dressed rock | Octagonal / flat slab bunker | Dry dust, zero standing water | Minimal (every `16 m`) |
| `CLASS_B_COMPETENT` | `0.35 m` tiled / brick-vault | Barrel arch or tall flat concourse | Damp puddles, rare drip | Standard (every `12 m`) |
| `CLASS_C_FRACTURED` | `0.60 m` heavy concrete + grout | Ribbed horseshoe + side drains | Standing water film (`≥ 20 mm`), silt curbs | Heavy (every `6 m`) |
| `CLASS_D_UNSTABLE` | `0.90 m` double steel I-beam lag | Narrowed trapezoidal / buckled arch | Weeping cracks, gravel talus, rubble barricades | Continuous (`3 m` rib bays) |

---

## 3. Canonical Geological Volume Definitions (Validator Input)

```json:geology
[
  {
    "geoId": "GEO_KARST_BASIN_NE",
    "lithology": "LIMESTONE_KARST",
    "depthM": [80, 1150],
    "waterTableQ16": 49152,
    "faultStressQ16": 24000,
    "stability": "CLASS_C_FRACTURED",
    "polygonChunks": [[2, -32], [32, -32], [32, -4], [20, -4], [14, -8], [4, -10], [2, -20]]
  },
  {
    "geoId": "GEO_BASALT_BATHOLITH_SE",
    "lithology": "DENSE_BASALT_GRANITE",
    "depthM": [700, 2100],
    "waterTableQ16": -16384,
    "faultStressQ16": 12000,
    "stability": "CLASS_A_MONOLITH",
    "polygonChunks": [[10, -2], [32, -2], [32, 32], [12, 32], [10, 18], [8, 8]]
  },
  {
    "geoId": "GEO_SHALE_SHEAR_BELT",
    "lithology": "FRACTURED_SHALE",
    "depthM": [150, 1050],
    "waterTableQ16": 8192,
    "faultStressQ16": 54000,
    "stability": "CLASS_D_UNSTABLE",
    "polygonChunks": [[-22, -24], [-14, -24], [-8, -6], [-4, 14], [-10, 16], [-16, -2], [-22, -14]]
  },
  {
    "geoId": "GEO_LIMESTONE_DOME_S",
    "lithology": "MASSIVE_LIMESTONE",
    "depthM": [40, 920],
    "waterTableQ16": 12288,
    "faultStressQ16": 28000,
    "stability": "CLASS_B_COMPETENT",
    "polygonChunks": [[-16, 4], [10, 4], [12, 28], [4, 32], [-14, 32], [-18, 20]]
  },
  {
    "geoId": "GEO_DEEP_AQUIFER_E",
    "lithology": "SANDSTONE_AQUIFER",
    "depthM": [420, 1280],
    "waterTableQ16": 57344,
    "faultStressQ16": 31000,
    "stability": "CLASS_C_FRACTURED",
    "polygonChunks": [[0, -26], [30, -26], [30, 4], [18, 6], [10, 2], [0, -10]]
  },
  {
    "geoId": "GEO_PALEORIVER_CHANNEL",
    "lithology": "ALLUVIAL_GRAVEL",
    "depthM": [220, 840],
    "waterTableQ16": 40960,
    "faultStressQ16": 36000,
    "stability": "CLASS_C_FRACTURED",
    "polygonChunks": [[18, -32], [24, -32], [12, -12], [2, -6], [-6, -2], [-10, 4], [-14, 2], [-4, -8], [8, -16]]
  },
  {
    "geoId": "GEO_IRON_SHALE_NW",
    "lithology": "IRON_SHALE_ORE",
    "depthM": [60, 780],
    "waterTableQ16": -4096,
    "faultStressQ16": 21000,
    "stability": "CLASS_B_COMPETENT",
    "polygonChunks": [[-32, -32], [0, -32], [0, -12], [-8, -6], [-24, -6], [-32, -10]]
  },
  {
    "geoId": "GEO_RIFT_FAULTLINE_S",
    "lithology": "CONTACT_FAULT_BRECCIA",
    "depthM": [520, 1620],
    "waterTableQ16": 16384,
    "faultStressQ16": 59000,
    "stability": "CLASS_D_UNSTABLE",
    "polygonChunks": [[4, 8], [14, 8], [16, 26], [12, 32], [6, 32], [6, 20]]
  }
]
```

---

## 4. Vertical Cross-Sections (Overlapping Depths — Not Flat Pancakes)

### 4.1 West ↔ East Section (along `cz ≈ 0`, `kmY ≈ 2.01 km`)

```
Depth(m)  kmX: 0.0        0.8           1.6        2.03       2.6           3.2        4.0
    0 +-----------------------------------------------------------------------------------+
  150 |  [T0/T1 Alluvium & Iron Shale]              │ [Central Metro: y=0m, 44x72x9.2m]   |
  280 |      ◄── WEST_RAIL_YARD ──══(cut&cover)══╗  │   Train HQ (-3.90m)  ◄── East ──═══ |
  340 |  [Fault Shear: COLLAPSED]   [SUB-DEPOT]  ╚══╧═══[y=-6.0m underpass]   [E-INT]     |
  480 |      │  Silt & Shale     \  (wet floor)       \                   ╔═══★ SPIRE     |
  650 |  [T2 Shale / Aquifer]     \____(pump line)_____\__[Paleoriver]____║ (S1..S4 shaft)|
  950 |  [T3 Basalt transition]                                           ║   [BASALT]    |
 1250 |         ★ ACOUSTIC GALLERY (far SW)             [FAULTLINE]       ║     │         |
 1600 |  [T4 Deep Granite]                                                ╚═══★ BUNKER    |
 2000 +-------------------------------------------------------------------------CORE------+
```

### 4.2 North ↔ South Section (along `cx ≈ 0..+4`, `kmX ≈ 2.03..2.30 km`)

```
Depth(m)  kmY: 4.1 (N)     3.3           2.6         2.01        1.3          0.6     0.0(S)
    0 +---------▲-------------------------------------------------------------------------+
  100 |   ★ VENT_STACK    [Iron Shale]   [Karst]      │   [Limestone Dome Rim]            |
  240 |      │ (T0-T3)     ═══NORTH_JCT══╗            │ [CENTRAL METRO y=0]               |
  380 |      │               ║           ╚═★ DROWNED  ╞══(S shutter z=36)══╗              |
  540 |      │           [Aquifer Head]    INTERCHNG  │                    ║  [LIMESTONE  |
  760 |      │           ~≈~≈~≈~≈~≈~≈~≈    (flooded)  │                    ╠═★ CITADEL    |
 1020 |      │          [T2/T3 Siphon]───────────────►├──[Deep Rift]       ║  (cavern dome|
 1480 |      │                                        │  ★ FAULTLINE CAV   ╚═★ ARCHIVE    |
 2000 +-----------------------------------------------------------------------------------+
```
