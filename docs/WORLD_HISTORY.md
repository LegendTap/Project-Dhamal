# PROJECT: UNKNOWN — Underground World History (`eraStack`)

> **Design Rule:** Zero lore-dump text walls. Every historical event is legible directly through overlapping architecture, masonry cuts, waterline stains, buckled rails, and sealed blast doors.

---

## 1. Six Grounded Construction Eras

```json:history
{
  "eras": [
    { "id": "ERA_0_PREHISTORY", "label": "Geological Prehistory", "yearBand": "Pre-1890", "signature": "Raw karst limestone, paleoriver gravel, basalt monoliths, tectonic fault breccia" },
    { "id": "ERA_1_MINING_SURVEY", "label": "Early Mining & Survey", "yearBand": "1890–1924", "signature": "Timber-lagged ore drifts, hand-laid brick vaults, riveted cast-iron stanchions, iron shale seams" },
    { "id": "ERA_2_METRO_CIVIC", "label": "Main Metro & Civic Expansion", "yearBand": "1925–1958", "signature": "Cut-and-cover concrete boxes, glazed grime tile, terrazzo islands, twin steel rail beds" },
    { "id": "ERA_3_INDUSTRIAL_WORKS", "label": "Heavy Industrial & Reservoir Works", "yearBand": "1959–1981", "signature": "I-beam crane gantries, boiler drums, octagonal cistern rings, separated freight corridors" },
    { "id": "ERA_4_BUNKER_SETTLEMENT", "label": "Buried Settlement & Deep Isolation", "yearBand": "1982–2004", "signature": "Monolithic poured blast rings, civic concrete domes, emergency power buses, heavy vertical lifts" },
    { "id": "ERA_5_FRACTURE_ABANDON", "label": "Shear Fracture, Flood & Abandonment", "yearBand": "2005–Present", "signature": "Buckled girders, silt tide marks, rubble blockades, manual breaker lockouts, flickering ballasts" }
  ]
}
```

---

## 2. How History Reads Directly in 3D Geometry

| Event | Era | Regions / Landmarks Hit | Physical Evidence Visible to Player |
|---|---|---|---|
| **Paleocavern Formation** | `ERA_0` | `UNDERGROUND_CITADEL`, `KARST_CATHEDRAL_CHAMBER`, `RESERVOIR_COMPLEX` | Stepped natural limestone arches dwarfing poured-concrete floors beneath them |
| **Ore Drift Discovery** | `ERA_1` | `GRAND_INDUSTRIAL_HALL`, `WEST_RAIL_MARSHALLING_YARD` | Narrow brick-lined adits cut cleanly by later widened I-beam steel freight portals |
| **Central Metro Construction** | `ERA_2` | `CENTRAL_METRO_CORE`, `ABANDONED_METRO`, `NORTH_JUNCTION` | Uniform glazed tile (`grimeTiles`), 10-pillar island halls, `1.80 / 1.79 m` platform door spacing |
| **Hydraulic Basin & Cargo Split** | `ERA_3` | `FREIGHT_CATHEDRAL`, `RESERVOIR_COMPLEX`, `AQUIFER_DAM_SPILLWAY`, `TURBINE_POWER_COMPLEX` | Separate overhead cargo bypasses bypassing passenger platforms; giant concrete sluice collars |
| **Continuity Vault Excavation** | `ERA_4` | `DEEP_BUNKER`, `BUNKER_CORE`, `TRANSIT_SPIRE`, `DEEP_CONTAINMENT_LAB`, `BURIED_CIVIC_ARCHIVE` | Octagonal poured concrete blast rings driven directly through older `ERA_1/2` tile stubs inside dense basalt |
| **The Paleoriver Breach** | `ERA_5` | `DROWNED_INTERCHANGE`, `SUNKEN_WATER_CONTROL`, `SUBMERGED_FREIGHT_PORT` | Floodwater tide marks 1.4–2.8 m up tiled station walls; submerged rail tracks beneath rusted temporary catwalks |
| **West-Central Shear Slip** | `ERA_5` | `COLLAPSED_TRI_JUNCTION`, `GEO_SHALE_SHEAR_BELT`, South shutter seal | Sheared concrete box girders, angled floor slabs, rubble choking upper bypass (leaving lower detour intact) |
| **South Portal Quarantine** | `ERA_5` | `CENTRAL_METRO_STATION` South wall (`z=36.0, x∈[17,23]`) | Bolted steel blast shutter with painted stencil arrow (`BURIED CITY — SEALED`) |

---

## 3. Canonical `eraStack` Layering Rules (Blueprint Formula)

Every chunk and landmark stores an ordered bottom-to-top `eraStack` list indicating which eras visibly overlap:
- **`CENTRAL_METRO_CORE`:** `[ERA_2_METRO_CIVIC, ERA_5_FRACTURE_ABANDON]` (hub remained maintained longest; South shutter sealed in `ERA_5`).
- **`INDUSTRIAL_NETWORK`:** `[ERA_1_MINING_SURVEY, ERA_3_INDUSTRIAL_WORKS, ERA_5_FRACTURE_ABANDON]`.
- **`FLOODED_INFRASTRUCTURE`:** `[ERA_0_PREHISTORY, ERA_2_METRO_CIVIC, ERA_3_INDUSTRIAL_WORKS, ERA_5_FRACTURE_ABANDON]`.
- **`ABANDONED_METRO`:** `[ERA_1_MINING_SURVEY, ERA_2_METRO_CIVIC, ERA_5_FRACTURE_ABANDON]`.
- **`DEEP_BUNKER`:** `[ERA_0_PREHISTORY, ERA_4_BUNKER_SETTLEMENT, ERA_5_FRACTURE_ABANDON]`.
- **`BURIED_CITY`:** `[ERA_0_PREHISTORY, ERA_2_METRO_CIVIC, ERA_4_BUNKER_SETTLEMENT, ERA_5_FRACTURE_ABANDON]`.

Where an `ERA_4` bunker wall intersects an `ERA_2` tiled tunnel, the border transition generator emits a thick concrete pouring collar + mismatched steel bulkhead frame rather than simply swapping surface shaders.
