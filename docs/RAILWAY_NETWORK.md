# PROJECT: UNKNOWN — Master Railway & Vertical Transit Network

> **Backbone:** `METRO_MAIN` links **6 dockable `MAJOR_STATION`s** (`dockClearLengthM ≥ 48.0 m` accommodating the `39.405 m` Train HQ + `27.5 cm` platform gap + buffer), separated from `CARGO_ROUTE` freight traffic and backed by service, pedestrian, evacuation, and restricted/collapsed branches.  
> **Formula Standard:** Undirected Betti-1 cycle rank **`μ = E - V + P`** (never McCabe's `E - V + 2P`).

---

## 1. Network Schematic (S1–S4 Interconnections)

```
     [TURBINE_POWER] ~~R_CARGO_IND~~ [GRAND_IND_HALL] ~~~ [FREIGHT_CATHEDRAL]
                                            |                      |
                                     [IND_DEPOT] ==NW== [NORTH_JCT] ===NE=== [RES_TERM]──[RESERVOIR]──[AQUIFER_DAM]
                                            |            |    |    \             |            : (T2)
                                            |      [VENT_STACK] [DROWNED]        |        [SIPHON] (RESTRICTED)
                                            |                     |              |            :
  [WEST_EXP]--[WEST_YARD]==[INT_WEST] ==W== [CENTRAL_METRO] ==E== [INT_EAST] == [TRANSIT_SPIRE] (T1..T4)
                 |         (collapsed)         |  (S-shutter)       |      \          :
                 |          [TRI_JCT]    (y=-6m)                    |   [PORTAL_E]  [BUNKER_GATE]
           [SUB_DEPOT]                     |                        |                 |
                 |                  [BURIED_CITY_PLAZA] ==CITY_BNK==+            [BUNKER_CORE] (T3/T4)
           [ACOUSTIC_GAL]              |      |      \                                |
                                [CITADEL] [ARCHIVE] [FAULTLINE_CAVERN]         [DEEP_CONT_LAB]
                                    |         |
                              [PORTAL_S]  [KARST_CATH]
```

---

## 2. Canonical Railway & Vertical Data (Validator Input)

```json:railway
{
  "nodes": [
    { "id": "CENTRAL_METRO_STATION", "type": "MAJOR_STATION", "worldXZ": [20.5, 0.0], "metroDock": true, "dockClearLengthM": 72.0, "tier": "T1" },
    { "id": "NORTH_JUNCTION", "type": "MAJOR_STATION", "worldXZ": [74.5, -904.0], "metroDock": true, "dockClearLengthM": 64.0, "tier": "T1" },
    { "id": "INDUSTRIAL_DEPOT", "type": "MAJOR_STATION", "worldXZ": [-1077.5, -1288.0], "metroDock": true, "dockClearLengthM": 64.0, "tier": "T1" },
    { "id": "RESERVOIR_TERMINAL", "type": "MAJOR_STATION", "worldXZ": [970.5, -1288.0], "metroDock": true, "dockClearLengthM": 64.0, "tier": "T1" },
    { "id": "BUNKER_GATE", "type": "MAJOR_STATION", "worldXZ": [1226.5, 504.0], "metroDock": true, "dockClearLengthM": 64.0, "tier": "T1" },
    { "id": "BURIED_CITY_PLAZA", "type": "MAJOR_STATION", "worldXZ": [-181.5, 1016.0], "metroDock": true, "dockClearLengthM": 64.0, "tier": "T1" },
    { "id": "INT_EAST", "type": "INTERCHANGE", "worldXZ": [586.5, -8.0], "tier": "T1" },
    { "id": "INT_WEST", "type": "INTERCHANGE", "worldXZ": [-437.5, -8.0], "tier": "T1" },
    { "id": "PORTAL_NORTH", "type": "PORTAL_EXISTING", "worldXZ": [74.5, -1928.0], "tier": "T1" },
    { "id": "PORTAL_EAST", "type": "PORTAL_EXISTING", "worldXZ": [1994.5, -72.0], "tier": "T1" },
    { "id": "PORTAL_SOUTH_FUTURE", "type": "PORTAL_FUTURE", "worldXZ": [10.5, 1912.0], "tier": "T1" },
    { "id": "PORTAL_WEST_EXPANSION", "type": "PORTAL_FUTURE", "worldXZ": [-1845.5, -8.0], "tier": "T1" },
    { "id": "GRAND_INDUSTRIAL_HALL", "type": "LANDMARK", "worldXZ": [-1269.5, -1352.0], "tier": "T1" },
    { "id": "FREIGHT_CATHEDRAL", "type": "KEY_FACILITY", "worldXZ": [-693.5, -904.0], "tier": "T1" },
    { "id": "TURBINE_POWER_COMPLEX", "type": "KEY_FACILITY", "worldXZ": [-1653.5, -1736.0], "tier": "T1" },
    { "id": "VENT_MEGA_CHIMNEY", "type": "KEY_FACILITY", "worldXZ": [-181.5, -1736.0], "tier": "T1" },
    { "id": "VENT_MEGA_CHIMNEY_T3", "type": "KEY_FACILITY", "worldXZ": [-181.5, -1736.0], "tier": "T3" },
    { "id": "RESERVOIR_COMPLEX", "type": "LANDMARK", "worldXZ": [1034.5, -1416.0], "tier": "T1" },
    { "id": "RESERVOIR_T2", "type": "KEY_FACILITY", "worldXZ": [1098.5, -1416.0], "tier": "T2" },
    { "id": "DROWNED_INTERCHANGE", "type": "INTERCHANGE", "worldXZ": [330.5, -648.0], "tier": "T1" },
    { "id": "AQUIFER_DAM_SPILLWAY", "type": "KEY_FACILITY", "worldXZ": [1610.5, -1672.0], "tier": "T2" },
    { "id": "SUNKEN_WATER_CONTROL", "type": "KEY_FACILITY", "worldXZ": [1546.5, -904.0], "tier": "T2" },
    { "id": "SUBMERGED_FREIGHT_PORT", "type": "DEPOT", "worldXZ": [1290.5, -584.0], "tier": "T2" },
    { "id": "TRANSIT_SPIRE", "type": "INTERCHANGE", "worldXZ": [1034.5, -8.0], "tier": "T1" },
    { "id": "TRANSIT_SPIRE_T4", "type": "INTERCHANGE", "worldXZ": [1034.5, -8.0], "tier": "T4" },
    { "id": "BUNKER_CORE", "type": "LANDMARK", "worldXZ": [1482.5, 760.0], "tier": "T3" },
    { "id": "BUNKER_CORE_T4", "type": "LANDMARK", "worldXZ": [1482.5, 824.0], "tier": "T4" },
    { "id": "FAULTLINE_CAVERN", "type": "LANDMARK", "worldXZ": [842.5, 1016.0], "tier": "T2" },
    { "id": "FAULTLINE_CAVERN_T3", "type": "LANDMARK", "worldXZ": [842.5, 1016.0], "tier": "T3" },
    { "id": "DEEP_CONTAINMENT_LAB", "type": "KEY_FACILITY", "worldXZ": [1610.5, 1528.0], "tier": "T4" },
    { "id": "UNDERGROUND_CITADEL", "type": "LANDMARK", "worldXZ": [-245.5, 1208.0], "tier": "T1" },
    { "id": "UNDERGROUND_CITADEL_T2", "type": "LANDMARK", "worldXZ": [-245.5, 1208.0], "tier": "T2" },
    { "id": "BURIED_CIVIC_ARCHIVE", "type": "LANDMARK", "worldXZ": [-629.5, 1528.0], "tier": "T1" },
    { "id": "KARST_CATHEDRAL_CHAMBER", "type": "LANDMARK", "worldXZ": [266.5, 1528.0], "tier": "T2" },
    { "id": "WEST_RAIL_MARSHALLING_YARD", "type": "DEPOT", "worldXZ": [-1653.5, 120.0], "tier": "T1" },
    { "id": "COLLAPSED_TRI_JUNCTION", "type": "INTERCHANGE", "worldXZ": [-629.5, -8.0], "tier": "T1" },
    { "id": "SUB_PLATFORM_DEPOT", "type": "DEPOT", "worldXZ": [-1077.5, 632.0], "tier": "T1" },
    { "id": "ACOUSTIC_LISTENING_GALLERY", "type": "KEY_FACILITY", "worldXZ": [-1653.5, 1400.0], "tier": "T3" }
  ],
  "routes": [
    { "routeId": "R_MAIN_N", "type": "METRO_MAIN", "from": "CENTRAL_METRO_STATION", "to": "NORTH_JUNCTION", "waypointsChunk": [[0,-1],[0,-14]], "lengthM": 832.0, "maxGradePct": 0.0, "powerBus": "BUS_HUB_CORE", "status": "ACTIVE" },
    { "routeId": "R_MAIN_E", "type": "METRO_MAIN", "from": "CENTRAL_METRO_STATION", "to": "INT_EAST", "waypointsChunk": [[0,0],[8,0]], "lengthM": 512.0, "maxGradePct": 0.0, "powerBus": "BUS_HUB_CORE", "status": "ACTIVE" },
    { "routeId": "R_MAIN_NE", "type": "METRO_MAIN", "from": "NORTH_JUNCTION", "to": "RESERVOIR_TERMINAL", "waypointsChunk": [[0,-14],[6,-14],[6,-20],[14,-20]], "lengthM": 1280.0, "maxGradePct": 0.5, "powerBus": "BUS_FLOOD_NORTH", "status": "ACTIVE" },
    { "routeId": "R_MAIN_NW", "type": "METRO_MAIN", "from": "NORTH_JUNCTION", "to": "INDUSTRIAL_DEPOT", "waypointsChunk": [[0,-14],[-10,-14],[-10,-20],[-18,-20]], "lengthM": 1536.0, "maxGradePct": 0.4, "powerBus": "BUS_IND_WEST", "status": "ACTIVE" },
    { "routeId": "R_MAIN_EB", "type": "METRO_MAIN", "from": "INT_EAST", "to": "BUNKER_GATE", "waypointsChunk": [[8,0],[12,0],[12,8],[18,8]], "lengthM": 1152.0, "maxGradePct": 0.8, "powerBus": "BUS_BUNKER_MAIN", "status": "ACTIVE" },
    { "routeId": "R_MAIN_SW_LOOP", "type": "METRO_MAIN", "from": "CENTRAL_METRO_STATION", "to": "BURIED_CITY_PLAZA", "waypointsChunk": [[-1,1],[-4,1],[-4,16]], "lengthM": 1152.0, "maxGradePct": 0.3, "powerBus": "BUS_CITY_CORE", "status": "ACTIVE" },
    { "routeId": "R_MAIN_IND_SW", "type": "METRO_MAIN", "from": "INDUSTRIAL_DEPOT", "to": "INT_WEST", "waypointsChunk": [[-18,-20],[-18,-6],[-8,-6],[-8,0]], "lengthM": 1920.0, "maxGradePct": 0.6, "powerBus": "BUS_ABN_CORE", "status": "ACTIVE" },
    { "routeId": "R_MAIN_W_HUB", "type": "METRO_MAIN", "from": "CENTRAL_METRO_STATION", "to": "INT_WEST", "waypointsChunk": [[-1,0],[-8,0]], "lengthM": 448.0, "maxGradePct": 0.2, "powerBus": "BUS_HUB_CORE", "status": "ACTIVE" },
    { "routeId": "R_MAIN_CITY_BNK", "type": "METRO_MAIN", "from": "BURIED_CITY_PLAZA", "to": "BUNKER_GATE", "waypointsChunk": [[-4,16],[8,16],[8,12],[18,12],[18,8]], "lengthM": 1920.0, "maxGradePct": 0.7, "powerBus": "BUS_CITY_CORE", "status": "ACTIVE" },
    { "routeId": "R_MAIN_RES_EAST", "type": "METRO_MAIN", "from": "RESERVOIR_TERMINAL", "to": "INT_EAST", "waypointsChunk": [[14,-20],[14,-8],[8,-8],[8,0]], "lengthM": 1664.0, "maxGradePct": 0.6, "powerBus": "BUS_FLOOD_WEST", "status": "ACTIVE" },
    { "routeId": "R_MAIN_SPIRE", "type": "METRO_MAIN", "from": "INT_EAST", "to": "TRANSIT_SPIRE", "waypointsChunk": [[8,0],[15,0]], "lengthM": 448.0, "maxGradePct": 0.0, "powerBus": "BUS_SPIRE_SPINE", "status": "ACTIVE" },
    { "routeId": "R_CARGO_IND", "type": "CARGO_ROUTE", "from": "TURBINE_POWER_COMPLEX", "to": "GRAND_INDUSTRIAL_HALL", "waypointsChunk": [[-27,-27],[-21,-27],[-21,-21]], "lengthM": 768.0, "maxGradePct": 1.2, "powerBus": "BUS_IND_GEN", "status": "ACTIVE" },
    { "routeId": "R_CARGO_YARD", "type": "CARGO_ROUTE", "from": "GRAND_INDUSTRIAL_HALL", "to": "FREIGHT_CATHEDRAL", "waypointsChunk": [[-21,-21],[-12,-21],[-12,-14]], "lengthM": 1024.0, "maxGradePct": 0.8, "powerBus": "BUS_IND_CARGO", "status": "ACTIVE" },
    { "routeId": "R_CARGO_SPIRE", "type": "CARGO_ROUTE", "from": "FREIGHT_CATHEDRAL", "to": "TRANSIT_SPIRE", "waypointsChunk": [[-12,-14],[1,-14],[1,-3],[15,-3],[15,-1]], "lengthM": 2560.0, "maxGradePct": 0.5, "powerBus": "BUS_IND_CARGO", "status": "ACTIVE" },
    { "routeId": "R_CARGO_PORT", "type": "CARGO_ROUTE", "from": "TRANSIT_SPIRE", "to": "SUBMERGED_FREIGHT_PORT", "waypointsChunk": [[15,-1],[19,-1],[19,-9]], "lengthM": 768.0, "maxGradePct": 1.8, "powerBus": "BUS_FLOOD_PORT", "status": "ACTIVE" },
    { "routeId": "R_SEC_N_PORTAL", "type": "RAIL_SECONDARY", "from": "NORTH_JUNCTION", "to": "PORTAL_NORTH", "waypointsChunk": [[0,-14],[0,-30]], "lengthM": 1024.0, "maxGradePct": 0.0, "powerBus": "BUS_HUB_CORE", "status": "ACTIVE" },
    { "routeId": "R_SEC_E_PORTAL", "type": "RAIL_SECONDARY", "from": "INT_EAST", "to": "PORTAL_EAST", "waypointsChunk": [[8,0],[15,0],[15,-1],[30,-1]], "lengthM": 1472.0, "maxGradePct": 0.0, "powerBus": "BUS_SPIRE_SPINE", "status": "ACTIVE" },
    { "routeId": "R_SEC_DROWNED", "type": "RAIL_SECONDARY", "from": "NORTH_JUNCTION", "to": "DROWNED_INTERCHANGE", "waypointsChunk": [[0,-14],[4,-14],[4,-10]], "lengthM": 512.0, "maxGradePct": 1.4, "powerBus": "BUS_FLOOD_WEST", "status": "ACTIVE" },
    { "routeId": "R_SEC_DROWNED_E", "type": "RAIL_SECONDARY", "from": "DROWNED_INTERCHANGE", "to": "INT_EAST", "waypointsChunk": [[4,-10],[8,-10],[8,0]], "lengthM": 896.0, "maxGradePct": 1.4, "powerBus": "BUS_FLOOD_WEST", "status": "ACTIVE" },
    { "routeId": "R_SEC_WEST_YARD", "type": "RAIL_SECONDARY", "from": "INT_WEST", "to": "WEST_RAIL_MARSHALLING_YARD", "waypointsChunk": [[-8,0],[-14,0],[-14,2],[-27,2]], "lengthM": 1344.0, "maxGradePct": 0.4, "powerBus": "BUS_ABN_WEST", "status": "ACTIVE" },
    { "routeId": "R_SEC_WEST_EXP", "type": "SERVICE_TUNNEL", "from": "WEST_RAIL_MARSHALLING_YARD", "to": "PORTAL_WEST_EXPANSION", "waypointsChunk": [[-27,2],[-30,2],[-30,0]], "lengthM": 320.0, "maxGradePct": 0.2, "powerBus": "BUS_ABN_WEST", "status": "ACTIVE" },
    { "routeId": "R_SVC_UNDERPASS", "type": "SERVICE_TUNNEL", "from": "CENTRAL_METRO_STATION", "to": "SUB_PLATFORM_DEPOT", "waypointsChunk": [[-1,0],[-4,0],[-4,10],[-18,10]], "lengthM": 1728.0, "maxGradePct": 2.2, "powerBus": "BUS_ABN_SOUTH", "status": "ACTIVE" },
    { "routeId": "R_SVC_DEPOT_YARD", "type": "SERVICE_TUNNEL", "from": "SUB_PLATFORM_DEPOT", "to": "WEST_RAIL_MARSHALLING_YARD", "waypointsChunk": [[-18,10],[-27,10],[-27,2]], "lengthM": 1088.0, "maxGradePct": 1.5, "powerBus": "BUS_ABN_SOUTH", "status": "ACTIVE" },
    { "routeId": "R_SVC_VENT", "type": "SERVICE_TUNNEL", "from": "NORTH_JUNCTION", "to": "VENT_MEGA_CHIMNEY", "waypointsChunk": [[0,-14],[-4,-14],[-4,-27]], "lengthM": 1088.0, "maxGradePct": 0.3, "powerBus": "BUS_IND_VENT", "status": "ACTIVE" },
    { "routeId": "R_SVC_DAM", "type": "SERVICE_TUNNEL", "from": "RESERVOIR_COMPLEX", "to": "AQUIFER_DAM_SPILLWAY", "waypointsChunk": [[16,-22],[24,-22],[24,-26]], "lengthM": 768.0, "maxGradePct": 1.6, "powerBus": "BUS_FLOOD_DAM", "status": "ACTIVE" },
    { "routeId": "R_SVC_WATER", "type": "SERVICE_TUNNEL", "from": "SUBMERGED_FREIGHT_PORT", "to": "SUNKEN_WATER_CONTROL", "waypointsChunk": [[19,-9],[23,-9],[23,-14]], "lengthM": 576.0, "maxGradePct": 1.0, "powerBus": "BUS_FLOOD_EAST", "status": "ACTIVE" },
    { "routeId": "R_SVC_RES_LINK", "type": "SERVICE_TUNNEL", "from": "RESERVOIR_TERMINAL", "to": "RESERVOIR_COMPLEX", "waypointsChunk": [[14,-20],[15,-22]], "lengthM": 143.1, "maxGradePct": 0.6, "powerBus": "BUS_FLOOD_NORTH", "status": "ACTIVE" },
    { "routeId": "R_SVC_IND_HALL", "type": "SERVICE_TUNNEL", "from": "INDUSTRIAL_DEPOT", "to": "GRAND_INDUSTRIAL_HALL", "waypointsChunk": [[-18,-20],[-21,-21]], "lengthM": 202.4, "maxGradePct": 0.3, "powerBus": "BUS_IND_WEST", "status": "ACTIVE" },
    { "routeId": "R_SVC_CITY_CIT", "type": "PEDESTRIAN_LINK", "from": "BURIED_CITY_PLAZA", "to": "UNDERGROUND_CITADEL", "waypointsChunk": [[-4,16],[-5,19]], "lengthM": 202.4, "maxGradePct": 0.8, "powerBus": "BUS_CITY_CORE", "status": "ACTIVE" },
    { "routeId": "R_SVC_ARCHIVE", "type": "PEDESTRIAN_LINK", "from": "UNDERGROUND_CITADEL", "to": "BURIED_CIVIC_ARCHIVE", "waypointsChunk": [[-5,19],[-11,19],[-11,24]], "lengthM": 704.0, "maxGradePct": 1.1, "powerBus": "BUS_CITY_WEST", "status": "ACTIVE" },
    { "routeId": "R_SVC_KARST", "type": "PEDESTRIAN_LINK", "from": "UNDERGROUND_CITADEL", "to": "KARST_CATHEDRAL_CHAMBER", "waypointsChunk": [[-5,19],[3,19],[3,24]], "lengthM": 832.0, "maxGradePct": 2.1, "powerBus": "BUS_CITY_EAST", "status": "ACTIVE" },
    { "routeId": "R_SVC_FAULT", "type": "SERVICE_TUNNEL", "from": "BURIED_CITY_PLAZA", "to": "FAULTLINE_CAVERN", "waypointsChunk": [[-4,16],[12,16]], "lengthM": 1024.0, "maxGradePct": 3.2, "powerBus": "BUS_BUNKER_RIFT", "status": "ACTIVE" },
    { "routeId": "R_SVC_FAULT_BNK", "type": "SERVICE_TUNNEL", "from": "FAULTLINE_CAVERN", "to": "BUNKER_GATE", "waypointsChunk": [[12,16],[18,16],[18,8]], "lengthM": 896.0, "maxGradePct": 2.8, "powerBus": "BUS_BUNKER_RIFT", "status": "ACTIVE" },
    { "routeId": "R_SVC_ACOUSTIC", "type": "SERVICE_TUNNEL", "from": "SUB_PLATFORM_DEPOT", "to": "ACOUSTIC_LISTENING_GALLERY", "waypointsChunk": [[-18,10],[-27,10],[-27,22]], "lengthM": 1344.0, "maxGradePct": 3.6, "powerBus": "BUS_ABN_DEEP", "status": "ACTIVE" },
    { "routeId": "R_EVAC_S_PORTAL", "type": "EVACUATION_ROUTE", "from": "UNDERGROUND_CITADEL", "to": "PORTAL_SOUTH_FUTURE", "waypointsChunk": [[-5,19],[-1,19],[-1,30]], "lengthM": 960.0, "maxGradePct": 0.4, "powerBus": "BUS_CITY_CORE", "status": "ACTIVE" },
    { "routeId": "R_EVAC_TRI_COLLAPSE", "type": "RESTRICTED_ACCESS", "from": "INT_WEST", "to": "COLLAPSED_TRI_JUNCTION", "waypointsChunk": [[-8,0],[-11,0]], "lengthM": 192.0, "maxGradePct": 0.0, "powerBus": "BUS_ABN_CORE", "status": "COLLAPSED" },
    { "routeId": "R_REST_SIPHON", "type": "RESTRICTED_ACCESS", "from": "RESERVOIR_T2", "to": "BUNKER_CORE_T4", "waypointsChunk": [[16,-22],[22,-22],[22,12]], "lengthM": 2560.0, "maxGradePct": 0.0, "powerBus": "BUS_FLOOD_EAST", "status": "RESTRICTED" },
    { "routeId": "R_REST_BUNKER_LAB", "type": "RESTRICTED_ACCESS", "from": "BUNKER_CORE_T4", "to": "DEEP_CONTAINMENT_LAB", "waypointsChunk": [[22,13],[24,24]], "lengthM": 715.5, "maxGradePct": 0.9, "powerBus": "BUS_BUNKER_LAB", "status": "ACTIVE" },
    { "routeId": "R_SVC_GATE_CORE", "type": "SERVICE_TUNNEL", "from": "BUNKER_GATE", "to": "BUNKER_CORE", "waypointsChunk": [[18,8],[22,8],[22,12]], "lengthM": 512.0, "maxGradePct": 3.9, "powerBus": "BUS_BUNKER_MAIN", "status": "ACTIVE" }
  ],
  "verticalLinks": [
    { "id": "VL_SPIRE_HOIST", "kind": "FREIGHT_ELEVATOR", "fromNode": "TRANSIT_SPIRE", "toNode": "TRANSIT_SPIRE_T4", "fromDepthM": 200, "toDepthM": 1950, "powerBus": "BUS_SPIRE_SPINE", "state": "ACTIVE" },
    { "id": "VL_RESERVOIR_STAIRS", "kind": "SPIRAL_STAIRCASE", "fromNode": "RESERVOIR_COMPLEX", "toNode": "RESERVOIR_T2", "fromDepthM": 320, "toDepthM": 720, "powerBus": "BUS_FLOOD_NORTH", "state": "ACTIVE" },
    { "id": "VL_BUNKER_LIFT", "kind": "PASSENGER_ELEVATOR", "fromNode": "BUNKER_CORE", "toNode": "BUNKER_CORE_T4", "fromDepthM": 1350, "toDepthM": 1820, "powerBus": "BUS_BUNKER_MAIN", "state": "ACTIVE" },
    { "id": "VL_VENT_STAIRS", "kind": "SERVICE_LADDER", "fromNode": "VENT_MEGA_CHIMNEY", "toNode": "VENT_MEGA_CHIMNEY_T3", "fromDepthM": 120, "toDepthM": 1150, "powerBus": "BUS_IND_VENT", "state": "ACTIVE" },
    { "id": "VL_FAULT_DROP", "kind": "VERTICAL_SHAFT", "fromNode": "FAULTLINE_CAVERN", "toNode": "FAULTLINE_CAVERN_T3", "fromDepthM": 820, "toDepthM": 1380, "powerBus": "BUS_BUNKER_RIFT", "state": "ACTIVE" },
    { "id": "VL_CITADEL_RAMPS", "kind": "SPIRAL_STAIRCASE", "fromNode": "UNDERGROUND_CITADEL", "toNode": "UNDERGROUND_CITADEL_T2", "fromDepthM": 280, "toDepthM": 680, "powerBus": "BUS_CITY_CORE", "state": "ACTIVE" },
    { "id": "VL_STAGE2_COLLAPSED_STUB", "kind": "COLLAPSED_DROP", "fromNode": "INT_WEST", "toNode": "COLLAPSED_TRI_JUNCTION", "fromDepthM": 230, "toDepthM": 510, "powerBus": "BUS_ABN_CORE", "state": "COLLAPSED" }
  ],
  "barriers": [
    { "id": "BAR_SOUTH_SHUTTER", "kind": "SEALED_BLAST_SHUTTER", "worldXZ": [20.0, 36.0], "stateFlag": "portal_south_unlocked" },
    { "id": "BAR_SIPHON_LOCK", "kind": "FLOODGATE_BULKHEAD", "worldXZ": [1450.0, -760.0], "stateFlag": "siphon_floodgate_open" },
    { "id": "BAR_SHEAR_RUBBLE", "kind": "COLLAPSED_RUBBLE", "worldXZ": [-580.0, -8.0], "stateFlag": "tri_junction_upper_blocked" },
    { "id": "BAR_WEST_UNDERPASS_GATE", "kind": "SERVICE_AIRLOCK", "worldXZ": [-12.5, 0.0], "stateFlag": "west_underpass_open" }
  ]
}
```

> **Reconciling Stage 2 `STAIRWELL_STUB`:** Existing procedural stubs bind to valid `VerticalConnection` records when aligned inside a landmark/shaft chunk; otherwise they remain visually sealed/collapsed rubble drops (`VL_STAGE2_COLLAPSED_STUB` convention) so players never encounter a misleading fake exit.
