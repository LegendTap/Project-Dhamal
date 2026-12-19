# PROJECT: UNKNOWN — Master Landmark Registry (21 Landmarks)

> **Coverage:** **9 `TIER_1_HERO`** (6 core + 3 outer anchors from UNI 2v) + **12 `TIER_2_MAJOR`** regional landmarks = **21 total** spaced cleanly across `16.777216 km²`.  
> **Verification Rule:** All footprints strictly lie inside `X ∈ [-2005.5, +2090.5]`, `Z ∈ [-2088.0, +2008.0]` with **0 unintended horizontal overlaps**. `CENTRAL_METRO_STATION` preserves exact repo coordinates (`x∈[-1.5,42.5], z∈[-36.0,36.0]`).

---

## 1. Summary Table

| ID | Tier | Region | `chunkRange` `[x0,x1,z0,z1]` | Size (m) | `geologicalDepthM` | `physicalY` (Tier) | Power Bus | Era |
|---|---|---|---|---:|---:|---|---|---|
| `CENTRAL_METRO_STATION` | `TIER_1_HERO` | `CENTRAL_METRO_CORE` | `[-1, 0, -1, 1]` | `44×72` (+pit) | `180–210` | `0.0` (`T1`) | `BUS_HUB_CORE` | `ERA_2/5` |
| `GRAND_INDUSTRIAL_HALL` | `TIER_1_HERO` | `INDUSTRIAL_NETWORK` | `[-22, -20, -22, -21]` | `192×128` | `210–520` | `0.0` (`T1–T2`) | `BUS_IND_WEST` | `ERA_1/3/5` |
| `FREIGHT_CATHEDRAL` | `TIER_1_HERO` | `INDUSTRIAL_NETWORK` | `[-13, -11, -14, -14]` | `192×64` | `190–250` | `0.0` (`T1`) | `BUS_IND_CARGO` | `ERA_3/5` |
| `RESERVOIR_COMPLEX` | `TIER_1_HERO` | `FLOODED_INFRASTRUCTURE` | `[15, 16, -23, -21]` | `128×192` | `320–780` | `-12.0` (`T1–T2`) | `BUS_FLOOD_NORTH` | `ERA_0/3/5` |
| `DROWNED_INTERCHANGE` | `TIER_1_HERO` | `FLOODED_INFRASTRUCTURE` | `[4, 5, -10, -9]` | `128×128` | `240–580` | `0.0` (`T1–T2`) | `BUS_FLOOD_WEST` | `ERA_2/5` |
| `TRANSIT_SPIRE` | `TIER_1_HERO` | `DEEP_BUNKER` *(border)* | `[15, 16, -1, 0]` | `128×128` | `200–1,950` | `0..-36` (`T1–T4`) | `BUS_SPIRE_SPINE` | `ERA_4/5` |
| `BUNKER_CORE` | `TIER_1_HERO` | `DEEP_BUNKER` | `[21, 23, 12, 14]` | `192×192` | `1,350–1,980` | `-36.0` (`T3–T4`) | `BUS_BUNKER_MAIN` | `ERA_0/4` |
| `FAULTLINE_CAVERN` | `TIER_1_HERO` | `DEEP_BUNKER` *(border)* | `[12, 13, 15, 16]` | `128×128` | `780–1,420` | `-24.0` (`T2–T3`) | `BUS_BUNKER_RIFT` | `ERA_0/4/5` |
| `UNDERGROUND_CITADEL` | `TIER_1_HERO` | `BURIED_CITY` | `[-6, -4, 18, 20]` | `192×192` | `260–760` | `0.0` (`T1–T2`) | `BUS_CITY_CORE` | `ERA_0/2/4` |
| `TURBINE_POWER_COMPLEX` | `TIER_2_MAJOR` | `INDUSTRIAL_NETWORK` | `[-28, -27, -28, -27]` | `128×128` | `260–610` | `-12.0` (`T1–T2`) | `BUS_IND_GEN` | `ERA_3/5` |
| `VENT_MEGA_CHIMNEY` | `TIER_2_MAJOR` | `INDUSTRIAL_NETWORK` | `[-4, -4, -27, -27]` | `64×64` | `30–1,180` | `+12..-24` (`T0–T3`) | `BUS_IND_VENT` | `ERA_3/4` |
| `WEST_RAIL_MARSHALLING_YARD` | `TIER_2_MAJOR` | `ABANDONED_METRO` | `[-28, -26, 2, 2]` | `192×64` | `220–290` | `0.0` (`T1`) | `BUS_ABN_WEST` | `ERA_1/2/5` |
| `COLLAPSED_TRI_JUNCTION` | `TIER_2_MAJOR` | `ABANDONED_METRO` | `[-12, -11, -1, 0]` | `128×128` | `230–540` | `0.0` (`T1–T2`) | `BUS_ABN_CORE` | `ERA_2/5` |
| `SUB_PLATFORM_DEPOT` | `TIER_2_MAJOR` | `ABANDONED_METRO` | `[-19, -18, 10, 10]` | `128×64` | `280–460` | `-6.0` (`T1–T2`) | `BUS_ABN_SOUTH` | `ERA_2/5` |
| `ACOUSTIC_LISTENING_GALLERY` | `TIER_2_MAJOR` | `ABANDONED_METRO` | `[-27, -27, 22, 23]` | `64×128` | `980–1,360` | `-24.0` (`T2–T3`) | `BUS_ABN_DEEP` | `ERA_4/5` |
| `AQUIFER_DAM_SPILLWAY` | `TIER_2_MAJOR` | `FLOODED_INFRASTRUCTURE` | `[24, 25, -26, -26]` | `128×64` | `490–860` | `-12.0` (`T2`) | `BUS_FLOOD_DAM` | `ERA_3/5` |
| `SUNKEN_WATER_CONTROL` | `TIER_2_MAJOR` | `FLOODED_INFRASTRUCTURE` | `[23, 24, -14, -14]` | `128×64` | `360–720` | `-12.0` (`T1–T2`) | `BUS_FLOOD_EAST` | `ERA_3/5` |
| `SUBMERGED_FREIGHT_PORT` | `TIER_2_MAJOR` | `FLOODED_INFRASTRUCTURE` | `[19, 20, -10, -9]` | `128×128` | `510–820` | `-12.0` (`T2`) | `BUS_FLOOD_PORT` | `ERA_3/5` |
| `DEEP_CONTAINMENT_LAB` | `TIER_2_MAJOR` | `DEEP_BUNKER` | `[24, 25, 24, 25]` | `128×128` | `1,320–1,860` | `-36.0` (`T3–T4`) | `BUS_BUNKER_LAB` | `ERA_4/5` |
| `BURIED_CIVIC_ARCHIVE` | `TIER_2_MAJOR` | `BURIED_CITY` | `[-12, -11, 24, 25]` | `128×128` | `290–640` | `0.0` (`T1–T2`) | `BUS_CITY_WEST` | `ERA_2/4/5` |
| `KARST_CATHEDRAL_CHAMBER` | `TIER_2_MAJOR` | `BURIED_CITY` | `[3, 4, 24, 25]` | `128×128` | `480–890` | `-12.0` (`T2`) | `BUS_CITY_EAST` | `ERA_0/4/5` |

> **Border Landmarks:** `TRANSIT_SPIRE` sits directly across the `FLOODED`/`DEEP_BUNKER` seam (`cx 15..16, cz -1..0`) and `FAULTLINE_CAVERN` straddles the tectonic contact between `DEEP_BUNKER` and `BURIED_CITY` (`cx 12..13, cz 15..16`).

---

## 2. Architectural Silhouettes, Approaches & Historical Purpose

- **`CENTRAL_METRO_STATION`** (`TIER_1_HERO`): Existing 44×72×9.2 m concourse, 10 concrete pillars, 2 islands, Track Cave `(-12.5..-1.5, -76..76)`, Train HQ `39.405 m`, North/East open portals, South sealed shutter, West `y=-6.0 m` underpass. Approachable from all 4 cardinal axes.
- **`GRAND_INDUSTRIAL_HALL`** (`TIER_1_HERO`): Twin 28 m-tall steel crane gantries spanning a riveted turbine vault; visible down the NW cargo line and upper catwalk mezzanine (`≥ 3` approaches).
- **`FREIGHT_CATHEDRAL`** (`TIER_1_HERO`): Long 192 m vaulted classification yard with suspended signal bridges and rusted hopper sidings; separates industrial cargo from Central Metro passenger traffic.
- **`RESERVOIR_COMPLEX`** (`TIER_1_HERO`): Octagonal concrete cistern wells flanking a flooded central pump tower illuminated by cool sodium-cyan ring lights (`≥ 3` approaches).
- **`DROWNED_INTERCHANGE`** (`TIER_1_HERO`): Half-submerged cross-platform metro junction where the Paleoriver breached the tiled concourse; temporary yellow steel catwalks arch over dark flooded tracks.
- **`TRANSIT_SPIRE`** (`TIER_1_HERO`): Vertical `128×128 m` megashaft piercing `T1..T4` (`1,750 m` narrative drop) with helical inspection galleries and a heavy-lift freight cage suspended on four steel cables.
- **`BUNKER_CORE`** (`TIER_1_HERO`): Three concentric octagonal poured-concrete blast rings around a dry granite monolith vault; accessed via `DEEP_BUNKER` tramway or the hidden flooded siphon from `RESERVOIR_COMPLEX`.
- **`FAULTLINE_CAVERN`** (`TIER_1_HERO`): Raw jagged basalt rift spanning `38 m` vertically, wedging a cantilevered concrete relay control room between shearing rock walls.
- **`UNDERGROUND_CITADEL`** (`TIER_1_HERO`): Sunken brutalist civic plaza constructed inside a colossal natural limestone cavern dome (`GEO_LIMESTONE_DOME_S`); stepped concrete balconies and a fractured roof plug admit vertical haze.
- **`TURBINE_POWER_COMPLEX`** (`TIER_2_MAJOR`): Primary hydroelectric/geothermal substation generating power for `BUS_IND_GEN` & feeding North Junction; giant vertical stator drums.
- **`VENT_MEGA_CHIMNEY`** (`TIER_2_MAJOR`): Full-height intake/exhaust stack (`T0..T3`) with roaring updraft blades and spiral exterior service stairs.
- **`WEST_RAIL_MARSHALLING_YARD`** (`TIER_2_MAJOR`): Multi-track abandoned switching yard holding derelict steel flatcars and manual semaphore towers.
- **`COLLAPSED_TRI_JUNCTION`** (`TIER_2_MAJOR`): Three-level junction buckled by the `GEO_SHALE_SHEAR_BELT`; upper tunnel choked with rubble while lower maintenance bypass stays open.
- **`SUB_PLATFORM_DEPOT`** (`TIER_2_MAJOR`): Deep maintenance pit accessed along the `y=-6.0 m` West Underpass trunk; houses inspection cranes and spare rail bogies.
- **`ACOUSTIC_LISTENING_GALLERY`** (`TIER_2_MAJOR`): Curved parabolic concrete chamber carved deep into SW rock for low-frequency seismic/transit monitoring.
- **`AQUIFER_DAM_SPILLWAY`** (`TIER_2_MAJOR`): Massive curved arch dam restraining `GEO_DEEP_AQUIFER_E` pressurized head; catwalk gantry crosses the thunderous spillway weir.
- **`SUNKEN_WATER_CONTROL`** (`TIER_2_MAJOR`): Floodgate manifold station operating the siphon locks between `FLOODED_INFRASTRUCTURE` and `DEEP_BUNKER`.
- **`SUBMERGED_FREIGHT_PORT`** (`TIER_2_MAJOR`): Flooded underground barge-to-rail transfer dock with tilted cranes emerging from calm black water.
- **`DEEP_CONTAINMENT_LAB`** (`TIER_2_MAJOR`): High-security concrete observation wing attached to `BUNKER_CORE` via pressurized airlock tramway (`T3–T4`).
- **`BURIED_CIVIC_ARCHIVE`** (`TIER_2_MAJOR`): Brutalist tiered library/records ossuary under `BURIED_CITY`; tall shelf stacks echo the cavern pillars.
- **`KARST_CATHEDRAL_CHAMBER`** (`TIER_2_MAJOR`): Mostly unexcavated natural limestone cathedral pierced by stalactite ribs and a solitary concrete survey bridge.

---

## 3. Canonical Landmark Data (Validator Input)

*(World bounds computed strictly from `cx0*64+42.5 .. (cx1+1)*64+42.5`, `cz0*64-40.0 .. (cz1+1)*64-40.0`, except `CENTRAL_METRO_STATION` which uses exact repo bounds.)*

```json:landmarks
[
  { "id": "CENTRAL_METRO_STATION", "tier": "TIER_1_HERO", "region": "CENTRAL_METRO_CORE", "chunkRange": [-1, 0, -1, 1], "worldBounds": [-12.5, 42.5, -76.0, 76.0], "geologicalDepthM": [180, 210], "renderTiers": ["T1"], "powerBus": "BUS_HUB_CORE" },
  { "id": "GRAND_INDUSTRIAL_HALL", "tier": "TIER_1_HERO", "region": "INDUSTRIAL_NETWORK", "chunkRange": [-22, -20, -22, -21], "worldBounds": [-1365.5, -1173.5, -1448.0, -1320.0], "geologicalDepthM": [210, 520], "renderTiers": ["T1", "T2"], "powerBus": "BUS_IND_WEST" },
  { "id": "FREIGHT_CATHEDRAL", "tier": "TIER_1_HERO", "region": "INDUSTRIAL_NETWORK", "chunkRange": [-13, -11, -14, -14], "worldBounds": [-789.5, -597.5, -936.0, -872.0], "geologicalDepthM": [190, 250], "renderTiers": ["T1"], "powerBus": "BUS_IND_CARGO" },
  { "id": "RESERVOIR_COMPLEX", "tier": "TIER_1_HERO", "region": "FLOODED_INFRASTRUCTURE", "chunkRange": [15, 16, -23, -21], "worldBounds": [1002.5, 1130.5, -1512.0, -1320.0], "geologicalDepthM": [320, 780], "renderTiers": ["T1", "T2"], "powerBus": "BUS_FLOOD_NORTH" },
  { "id": "DROWNED_INTERCHANGE", "tier": "TIER_1_HERO", "region": "FLOODED_INFRASTRUCTURE", "chunkRange": [4, 5, -10, -9], "worldBounds": [298.5, 426.5, -680.0, -552.0], "geologicalDepthM": [240, 580], "renderTiers": ["T1", "T2"], "powerBus": "BUS_FLOOD_WEST" },
  { "id": "TRANSIT_SPIRE", "tier": "TIER_1_HERO", "region": "DEEP_BUNKER", "borderLandmark": true, "chunkRange": [15, 16, -1, 0], "worldBounds": [1002.5, 1130.5, -104.0, 24.0], "geologicalDepthM": [200, 1950], "renderTiers": ["T1", "T2", "T3", "T4"], "powerBus": "BUS_SPIRE_SPINE" },
  { "id": "BUNKER_CORE", "tier": "TIER_1_HERO", "region": "DEEP_BUNKER", "chunkRange": [21, 23, 12, 14], "worldBounds": [1386.5, 1578.5, 728.0, 920.0], "geologicalDepthM": [1350, 1980], "renderTiers": ["T3", "T4"], "powerBus": "BUS_BUNKER_MAIN" },
  { "id": "FAULTLINE_CAVERN", "tier": "TIER_1_HERO", "region": "DEEP_BUNKER", "borderLandmark": true, "chunkRange": [12, 13, 15, 16], "worldBounds": [810.5, 938.5, 920.0, 1048.0], "geologicalDepthM": [780, 1420], "renderTiers": ["T2", "T3"], "powerBus": "BUS_BUNKER_RIFT" },
  { "id": "UNDERGROUND_CITADEL", "tier": "TIER_1_HERO", "region": "BURIED_CITY", "chunkRange": [-6, -4, 18, 20], "worldBounds": [-341.5, -149.5, 1112.0, 1304.0], "geologicalDepthM": [260, 760], "renderTiers": ["T1", "T2"], "powerBus": "BUS_CITY_CORE" },
  { "id": "TURBINE_POWER_COMPLEX", "tier": "TIER_2_MAJOR", "region": "INDUSTRIAL_NETWORK", "chunkRange": [-28, -27, -28, -27], "worldBounds": [-1749.5, -1621.5, -1832.0, -1704.0], "geologicalDepthM": [260, 610], "renderTiers": ["T1", "T2"], "powerBus": "BUS_IND_GEN" },
  { "id": "VENT_MEGA_CHIMNEY", "tier": "TIER_2_MAJOR", "region": "INDUSTRIAL_NETWORK", "chunkRange": [-4, -4, -27, -27], "worldBounds": [-213.5, -149.5, -1768.0, -1704.0], "geologicalDepthM": [30, 1180], "renderTiers": ["T0", "T1", "T2", "T3"], "powerBus": "BUS_IND_VENT" },
  { "id": "WEST_RAIL_MARSHALLING_YARD", "tier": "TIER_2_MAJOR", "region": "ABANDONED_METRO", "chunkRange": [-28, -26, 2, 2], "worldBounds": [-1749.5, -1557.5, 88.0, 152.0], "geologicalDepthM": [220, 290], "renderTiers": ["T1"], "powerBus": "BUS_ABN_WEST" },
  { "id": "COLLAPSED_TRI_JUNCTION", "tier": "TIER_2_MAJOR", "region": "ABANDONED_METRO", "chunkRange": [-12, -11, -1, 0], "worldBounds": [-725.5, -597.5, -104.0, 24.0], "geologicalDepthM": [230, 540], "renderTiers": ["T1", "T2"], "powerBus": "BUS_ABN_CORE" },
  { "id": "SUB_PLATFORM_DEPOT", "tier": "TIER_2_MAJOR", "region": "ABANDONED_METRO", "chunkRange": [-19, -18, 10, 10], "worldBounds": [-1173.5, -1045.5, 600.0, 664.0], "geologicalDepthM": [280, 460], "renderTiers": ["T1", "T2"], "powerBus": "BUS_ABN_SOUTH" },
  { "id": "ACOUSTIC_LISTENING_GALLERY", "tier": "TIER_2_MAJOR", "region": "ABANDONED_METRO", "chunkRange": [-27, -27, 22, 23], "worldBounds": [-1685.5, -1621.5, 1368.0, 1496.0], "geologicalDepthM": [980, 1360], "renderTiers": ["T2", "T3"], "powerBus": "BUS_ABN_DEEP" },
  { "id": "AQUIFER_DAM_SPILLWAY", "tier": "TIER_2_MAJOR", "region": "FLOODED_INFRASTRUCTURE", "chunkRange": [24, 25, -26, -26], "worldBounds": [1578.5, 1706.5, -1704.0, -1640.0], "geologicalDepthM": [490, 860], "renderTiers": ["T2"], "powerBus": "BUS_FLOOD_DAM" },
  { "id": "SUNKEN_WATER_CONTROL", "tier": "TIER_2_MAJOR", "region": "FLOODED_INFRASTRUCTURE", "chunkRange": [23, 24, -14, -14], "worldBounds": [1514.5, 1642.5, -936.0, -872.0], "geologicalDepthM": [360, 720], "renderTiers": ["T1", "T2"], "powerBus": "BUS_FLOOD_EAST" },
  { "id": "SUBMERGED_FREIGHT_PORT", "tier": "TIER_2_MAJOR", "region": "FLOODED_INFRASTRUCTURE", "chunkRange": [19, 20, -10, -9], "worldBounds": [1258.5, 1386.5, -680.0, -552.0], "geologicalDepthM": [510, 820], "renderTiers": ["T2"], "powerBus": "BUS_FLOOD_PORT" },
  { "id": "DEEP_CONTAINMENT_LAB", "tier": "TIER_2_MAJOR", "region": "DEEP_BUNKER", "chunkRange": [24, 25, 24, 25], "worldBounds": [1578.5, 1706.5, 1496.0, 1624.0], "geologicalDepthM": [1320, 1860], "renderTiers": ["T3", "T4"], "powerBus": "BUS_BUNKER_LAB" },
  { "id": "BURIED_CIVIC_ARCHIVE", "tier": "TIER_2_MAJOR", "region": "BURIED_CITY", "chunkRange": [-12, -11, 24, 25], "worldBounds": [-725.5, -597.5, 1496.0, 1624.0], "geologicalDepthM": [290, 640], "renderTiers": ["T1", "T2"], "powerBus": "BUS_CITY_WEST" },
  { "id": "KARST_CATHEDRAL_CHAMBER", "tier": "TIER_2_MAJOR", "region": "BURIED_CITY", "chunkRange": [3, 4, 24, 25], "worldBounds": [234.5, 362.5, 1496.0, 1624.0], "geologicalDepthM": [480, 890], "renderTiers": ["T2"], "powerBus": "BUS_CITY_EAST" }
]
```
