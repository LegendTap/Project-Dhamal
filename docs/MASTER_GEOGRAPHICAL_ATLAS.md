# PROJECT: UNKNOWN — Master Geographical Atlas (4,096 × 4,096 m)

> **Total Surface Footprint:** `4.096 km × 4.096 km =` **`16.777216 km²`** (`64 × 64 = 4,096` chunks per tier).  
> **Exact Coordinates:** `CHUNK_SIZE = 64.0 m`, `TUNNEL_ORIGIN = (42.5, -40.0)`, `X ∈ [-2005.5, +2090.5]`, `Z ∈ [-2088.0, +2008.0]`.  
> **Map Transform:** `+X = East`, `-Z = North (4.096 km top)`, `+Z = South (0.000 km bottom)`. Central Metro `(20.5, 0.0)` → **`(2.026, 2.008) km`**.

---

## 1. Canonical Irregular Region Polygons (Validator Input)

All polygons use integer chunk-boundary coordinates in `[-32, +32]` (exact Q16.16: `v × 65,536`), share vertex-identical seams, and tile all **4,096 chunks with 0 gaps and 0 overlaps**.

```json:regions
[
  {
    "id": "CENTRAL_METRO_CORE",
    "expectedChunks": 6,
    "areaKm2": 0.024576,
    "districts": ["DIST_HUB_CONCOURSE", "DIST_HUB_TRACK_CAVE", "DIST_HUB_NORTH_ANNEX"],
    "depthRangeM": [150, 260],
    "polygonChunks": [[-1, -1], [1, -1], [1, 2], [-1, 2]]
  },
  {
    "id": "INDUSTRIAL_NETWORK",
    "expectedChunks": 895,
    "areaKm2": 3.665920,
    "districts": ["DIST_IND_FOUNDRY", "DIST_IND_POWER_RIDGE", "DIST_IND_FREIGHT_SPINE", "DIST_IND_VENT_SHAFT"],
    "depthRangeM": [30, 1180],
    "polygonChunks": [[-32, -32], [2, -32], [2, -26], [4, -26], [4, -19], [0, -19], [0, -12], [3, -12], [3, -6], [1, -6], [1, -1], [-1, -1], [-1, -3], [-7, -3], [-7, -8], [-13, -8], [-13, -5], [-20, -5], [-20, -9], [-26, -9], [-26, -6], [-32, -6]]
  },
  {
    "id": "FLOODED_INFRASTRUCTURE",
    "expectedChunks": 865,
    "areaKm2": 3.543040,
    "districts": ["DIST_FLOOD_RESERVOIR", "DIST_FLOOD_DROWNED_LINE", "DIST_FLOOD_DAM_WEIR", "DIST_FLOOD_BARGE_PORT"],
    "depthRangeM": [220, 920],
    "polygonChunks": [[1, -1], [1, -6], [3, -6], [3, -12], [0, -12], [0, -19], [4, -19], [4, -26], [2, -26], [2, -32], [32, -32], [32, -1], [28, -1], [28, -3], [23, -3], [23, -6], [17, -6], [17, -2], [11, -2], [11, -4], [5, -4], [5, -1]]
  },
  {
    "id": "DEEP_BUNKER",
    "expectedChunks": 790,
    "areaKm2": 3.235840,
    "districts": ["DIST_BNK_EAST_ENTRY", "DIST_BNK_BLAST_RING", "DIST_BNK_MONOLITH_CORE", "DIST_BNK_CONTAINMENT"],
    "depthRangeM": [200, 2000],
    "polygonChunks": [[1, -1], [5, -1], [5, -4], [11, -4], [11, -2], [17, -2], [17, -6], [23, -6], [23, -3], [28, -3], [28, -1], [32, -1], [32, 32], [14, 32], [14, 25], [11, 25], [11, 19], [13, 19], [13, 13], [10, 13], [10, 7], [5, 7], [5, 2], [1, 2]]
  },
  {
    "id": "BURIED_CITY",
    "expectedChunks": 770,
    "areaKm2": 3.153920,
    "districts": ["DIST_CITY_CIVIC_DOME", "DIST_CITY_ARCHIVE_ROW", "DIST_CITY_KARST_RIM", "DIST_CITY_SOUTH_LOCK"],
    "depthRangeM": [180, 920],
    "polygonChunks": [[1, 2], [5, 2], [5, 7], [10, 7], [10, 13], [13, 13], [13, 19], [11, 19], [11, 25], [14, 25], [14, 32], [-17, 32], [-17, 24], [-19, 24], [-19, 17], [-15, 17], [-15, 11], [-12, 11], [-12, 6], [-6, 6], [-6, 2], [-1, 2]]
  },
  {
    "id": "ABANDONED_METRO",
    "expectedChunks": 770,
    "areaKm2": 3.153920,
    "districts": ["DIST_ABN_OLD_CUTCOVER", "DIST_ABN_SHEAR_FAULT", "DIST_ABN_MARSHALL_YARD", "DIST_ABN_DEEP_ACOUSTIC"],
    "depthRangeM": [200, 1360],
    "polygonChunks": [[-32, -6], [-26, -6], [-26, -9], [-20, -9], [-20, -5], [-13, -5], [-13, -8], [-7, -8], [-7, -3], [-1, -3], [-1, -1], [-1, 2], [-6, 2], [-6, 6], [-12, 6], [-12, 11], [-15, 11], [-15, 17], [-19, 17], [-19, 24], [-17, 24], [-17, 32], [-32, 32]]
  }
]
```

---

## 2. Coordinate-Consistent Sector Sheet Index (`A1..H8`, `512 × 512 m` / sheet)

Each sheet matches one `WorldStateStore` sparse cell-fog sector (`8 × 8` chunks = `32 × 32` 16 m cells = **`128 bytes` when visited**):

| Row (`cz` / `kmY`) | `A` (`-32..-25`) | `B` (`-24..-17`) | `C` (`-16..-9`) | `D` (`-8..-1`) | `E` (`0..7`) | `F` (`8..15`) | `G` (`16..23`) | `H` (`24..31`) |
|---|---|---|---|---|---|---|---|---|
| **1** (`-32..-25`, `4.10–3.58`) | `IND` (`TURBINE`) | `IND` | `IND` | `IND` (`VENT`) | `FLOOD` (`PORT_N`) | `FLOOD` | `FLOOD` (`RESERV`) | `FLOOD` (`DAM`) |
| **2** (`-24..-17`, `3.58–3.07`) | `IND` | `IND` (`GRD_HALL`) | `IND` | `IND` | `FLOOD` | `FLOOD` | `FLOOD` (`RES_TRM`) | `FLOOD` |
| **3** (`-16..-9`, `3.07–2.56`) | `IND` | `IND` | `IND` (`FREIGHT`) | `IND` | `FLOOD` (`DROWNED`) | `FLOOD` | `FLOOD` (`PORT/WTR`) | `FLOOD` |
| **4** (`-8..-1`, `2.56–2.05`) | `ABN/IND` | `ABN/IND` | `ABN` (`TRI_JCT`) | `ABN/HUB` | **`HUB/BNK`** (`E-INT`) | `BNK/FLO` (`SPIRE`) | `BNK/FLO` | `BNK` (`PORT_E`) |
| **5** (`0..7`, `2.05–1.54`) | `ABN` (`YARD`) | `ABN` | `ABN` | `ABN/HUB` | **`HUB/CITY`** | `BNK` | `BNK` | `BNK` |
| **6** (`8..15`, `1.54–1.02`) | `ABN` | `ABN` (`SUB_DEP`) | `ABN` | `CITY/ABN` | `CITY` | `BNK` (`FAULT`) | `BNK` (`CORE`) | `BNK` |
| **7** (`16..23`, `1.02–0.51`) | `ABN` (`ACOUSTIC`) | `ABN` | `CITY/ABN` | `CITY` (`CITADEL`) | `CITY` | `CITY/BNK` | `BNK` | `BNK` |
| **8** (`24..31`, `0.51–0.00`) | `ABN` | `ABN` | `CITY` (`ARCHIVE`) | `CITY` (`PORT_S`) | `CITY` (`KARST`) | `CITY/BNK` | `BNK` | `BNK` (`LAB`) |

---

## 3. Infrastructure & Power Bus Topology Overlay

- **`BUS_HUB_CORE`** (Emergency diesel + grid tap): `CENTRAL_METRO_STATION`, `NORTH_JUNCTION`, `PORTAL_NORTH`, `R_MAIN_N/E/W_HUB`.
- **`BUS_IND_GEN`** (`TURBINE_POWER_COMPLEX`): feeds `BUS_IND_WEST`, `BUS_IND_CARGO`, `BUS_IND_VENT`, and backs up `BUS_FLOOD_NORTH`.
- **`BUS_FLOOD_NORTH` / `BUS_FLOOD_EAST` / `BUS_FLOOD_DAM`**: controls Reservoir pump rings, Dam weir gates, and the **hidden siphon bulkhead (`BAR_SIPHON_LOCK`)**.
- **`BUS_SPIRE_SPINE`**: heavy-lift traction bus for `TRANSIT_SPIRE` (`VL_SPIRE_HOIST`, `T1..T4` — elevator offline when `DARK`).
- **`BUS_BUNKER_MAIN` / `BUS_BUNKER_LAB` / `BUS_BUNKER_RIFT`**: isolated continuity reactor bus keeping `BUNKER_CORE` dry & sealed.
- **`BUS_ABN_SOUTH` / `BUS_CITY_CORE`**: feeds West Underpass (`y=-6.0 m`), `SUB_PLATFORM_DEPOT`, `UNDERGROUND_CITADEL`, and South blast shutter interlock (`BAR_SOUTH_SHUTTER`).

---

## 4. Regional Architectural Profiles & Transition Gates

| Region | Corridor Cross-Section | Acoustics (`AudioEngine` Plan) | Lighting Palette | Border Gate Type |
|---|---|---|---|---|
| `CENTRAL_METRO_CORE` | 4.4×3.6 m tiled portal → 44×72×9.2 m concourse | Wide tiled reverb + 60 Hz hum | Cool neutral fluorescent | Bulkhead collar + steel frame |
| `INDUSTRIAL_NETWORK` | 5.2×4.8 m steel I-beam truss w/ crane rail | Metallic drone + distant hammer | Warm sodium amber | Rolling cargo shutter + gantry |
| `FLOODED_INFRASTRUCTURE` | 4.8×4.0 m ribbed concrete w/ drainage curb & `≥20 mm` water | Drip echo + slosh footsteps | Cool cyan-slate sodium | Floodgate sluice + tide line |
| `DEEP_BUNKER` | 4.0×3.4 m octagonal poured monolith | Tight low-Q dead air + vent hum | Amber-red blast strip | Pressurized blast airlock |
| `BURIED_CITY` | 6.0×5.6 m stepped civic gallery w/ columns | Hollow cavern wind + stone slap | Pale limestone mist | Masonry arch cut by concrete |
| `ABANDONED_METRO` | 4.4×3.6 m cracked cut-and-cover tile + rubble | Hollow tube groan + gravel crunch | Flickering cold green-white | Buckled beam + shear bulkhead |

---

## 5. Generated `32 × 32` Full-World Overview (`128 m`/char)

```text
     cx:-32     -24     -16      -8       0       8      16      24     +31
    kmX:0.0     0.5     1.0     1.5     2.0     2.5     3.0     3.5     4.1
       +---------------------------------------------------------------+
4.03 -32|I I I I I I I I I I I I I I I I I F F F F F F F F F F F F F F F|
3.90    |I I I I I I I I I I I I I I I I - F F F F F F F F F F F F F F F|
3.78    |I I o ~ ~ ~ I I I I I I I I o I - F F F F F F F F F F F F F F F|
3.65    |I I I I I ~ I I I I I I I I - I - I F F F F F F F F F F o F F F|
3.52 -24|I I I I I ~ I I I I I I I I - I - I F F F F F F F F F F - F F F|
3.39    |I I I I I * - ~ ~ ~ ~ I I I - I - I F F F F F - * - - - - F F F|
3.26    |I I I I I I I - = = ~ = I I - I - I F = = = = - F F F F F F F F|
3.14    |I I I I I I I = I I ~ = I I - I - F F = F F F = F F F F F F F F|
3.01 -16|I I I I I I I = I I ~ = I I - I - F F = F F F = F F F F F F F F|
2.88    |I I I I I I I = I I * ~ ~ ~ - - - - - = F F F = F F F - o F F F|
2.75    |I I I I I I I = I I I I I I I I ~ I - F F F F = F F F - F F F F|
2.62    |I I I I I I I = I I I I I I I I ~ I * - - F F = F - o - F F F F|
2.50  -8|I I I A A A I = I I A A I I I I ~ I F F - = = = F ~ F F F F F F|
2.37    |A A A A A A I = = = = = = I I I ~ F F F - F F F B ~ B B F F F F|
2.24    |A A A A A A A A A A A A = I I I ~ ~ ~ ~ - ~ ~ ~ B ~ B B B B F F|
2.11    |A A A A A A A A A A A A = A A H H B B B - B B - - - - - - - - -|
1.98  +0|A - A A A A A A A - o - - = - H H = = = - - - - * B B B B B B B|
1.86    |A - o - - - - - - - A A A C - C C C B B B B = B B B B B B B B B|
1.73    |A A - A A A A A A A A A A C - C C C B B B B = B B B B B B B B B|
1.60    |A A - A A A A A A A C C C C - C C C C B B B = B B B B B B B B B|
1.47  +8|A A - A A A A A A A C C C C - C C C C C C B = = = - - - B B B B|
1.34    |A A - - - - - o - - - - - - - C C C C C C B B B B - B - B B B B|
1.22    |A A - A A A A A C C C C C C = C C C C C = = = = = - B * B B B B|
1.09    |A A - A A A A A C C C C C C = C C C C C = C B B B - B B B B B B|
0.96 +16|A A - A A A A C C C C C C C - - - - - - - - * - - - B B B B B B|
0.83    |A A - A A A C C C C C C C * C C C C C C C C B B B B B B B B B B|
0.70    |A A - A A A C C C C C C C C C C C C C C C B B B B B B B B B B B|
0.58    |A A o A A A C C C C C C C C C C C C C C C B B B B B B B B B B B|
0.45 +24|A A A A A A A C C C o C C C C C C C o C C C B B B B B B o B B B|
0.32    |A A A A A A A C C C C C C C C C C C C C C C C B B B B B B B B B|
0.19    |A A A A A A A C C C C C C C C C C C C C C C C B B B B B B B B B|
0.06 +30|A A A A A A A C C C C C C C C C C C C C C C C B B B B B B B B B|
       +---------------------------------------------------------------+
Legend: H=CENTRAL_METRO_CORE  I=INDUSTRIAL  F=FLOODED  A=ABANDONED  B=BUNKER  C=BURIED_CITY
        ==METRO_MAIN  ~~CARGO_ROUTE  --RAIL_SECONDARY/SERVICE  *=TIER_1_HERO  o=TIER_2_MAJOR
```
