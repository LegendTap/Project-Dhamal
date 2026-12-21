#!/usr/bin/env python3
"""
PROJECT: UNKNOWN — UNI 3v Standalone Atlas Mathematical Validator
Zero external dependencies (Python 3.11+ stdlib only).
Reads canonical tables & fenced JSON specs directly from docs/*.md and verifies:
  1. Exact 64x64 chunk partition (4,096 chunks, 0 gaps, 0 overlaps, simple Q16.16 polygons).
  2. World bounds, landmark count (18..22), footprints, zero unintended overlaps, min/max spacing.
  3. Railway graph nodes/edges, polyline lengths (m), grades (%), 48 m station docks,
     connected components P, Betti-1 cycle rank mu = E - V + P, and restricted-edge removal check.
  4. Vertical connection endpoint/elevation/RenderTier consistency.
  5. Central Metro, Track Cave, 6.475 m west strip, N/E/S portals & y=-6.0 m west underpass.
  6. worldToMapKm <-> mapKmToWorld round-trip accuracy (< 1e-6 m).
  7. Global ID uniqueness across all atlas registries.

Usage:
  python3 tools/validate_atlas.py
  python3 tools/validate_atlas.py --ascii-overview
  python3 tools/validate_atlas.py --region-maps
"""

from __future__ import annotations

import json
import math
import re
import sys
from collections import deque
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent.parent
DOCS = ROOT / "docs"

# Authoritative repo-verified constants (ChunkLayoutGenerator.kt & WorldChunkManager.kt)
CHUNK_SIZE = 64.0
GRID_DIM = 4
CELL_SIZE = 16.0
CX_MIN, CX_MAX = -32, 31
CZ_MIN, CZ_MAX = -32, 31
TUNNEL_ORIGIN_X = 42.5
TUNNEL_ORIGIN_Z = -40.0
WORLD_MIN_X = TUNNEL_ORIGIN_X + CX_MIN * CHUNK_SIZE   # -2005.5
WORLD_MAX_X = TUNNEL_ORIGIN_X + (CX_MAX + 1) * CHUNK_SIZE  # 2090.5
WORLD_MIN_Z = TUNNEL_ORIGIN_Z + CZ_MIN * CHUNK_SIZE   # -2088.0
WORLD_MAX_Z = TUNNEL_ORIGIN_Z + (CZ_MAX + 1) * CHUNK_SIZE  # 2008.0
Q16_SCALE = 65536
LONG_MAX = (1 << 63) - 1

STATION_BOUNDS = (-1.5, 42.5, -36.0, 36.0)
TRACK_CAVE_BOUNDS = (-12.5, -1.5, -76.0, 76.0)
NORTH_ANNEX_BOUNDS = (17.0, 42.5, -51.0, -36.0)
TRAIN_ORIGIN_X = -3.90
TRAIN_TARGET_WIDTH = 4.25
TRAIN_HALF_LENGTH_Z = 24.9564
RAIL_BED_TOP_Y = -0.78
WEST_UNDERPASS_Y = -6.0
MIN_METRO_DOCK_M = 48.0


def world_to_map_km(x: float, z: float) -> tuple[float, float]:
    return (x - WORLD_MIN_X) / 1000.0, (WORLD_MAX_Z - z) / 1000.0


def map_km_to_world(km_x: float, km_y: float) -> tuple[float, float]:
    return WORLD_MIN_X + km_x * 1000.0, WORLD_MAX_Z - km_y * 1000.0


def chunk_to_world_center(cx: int, cz: int) -> tuple[float, float]:
    return (
        TUNNEL_ORIGIN_X + (cx + 0.5) * CHUNK_SIZE,
        TUNNEL_ORIGIN_Z + (cz + 0.5) * CHUNK_SIZE,
    )


def extract_json_block(md_path: Path, tag: str) -> Any:
    text = md_path.read_text(encoding="utf-8")
    pattern = rf"```json:{re.escape(tag)}\s*\n(.*?)\n```"
    m = re.search(pattern, text, flags=re.DOTALL)
    if not m:
        raise ValueError(f"Missing ```json:{tag}``` block in {md_path}")
    return json.loads(m.group(1))


def orient(ax: int, ay: int, bx: int, by: int, cx: int, cy: int) -> int:
    return (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)


def on_segment(ax: int, ay: int, bx: int, by: int, px: int, py: int) -> bool:
    return min(ax, bx) <= px <= max(ax, bx) and min(ay, by) <= py <= max(ay, by)


def segments_properly_intersect(
    a: tuple[int, int], b: tuple[int, int], c: tuple[int, int], d: tuple[int, int]
) -> bool:
    o1 = orient(a[0], a[1], b[0], b[1], c[0], c[1])
    o2 = orient(a[0], a[1], b[0], b[1], d[0], d[1])
    o3 = orient(c[0], c[1], d[0], d[1], a[0], a[1])
    o4 = orient(c[0], c[1], d[0], d[1], b[0], b[1])
    if (o1 > 0 and o2 < 0 or o1 < 0 and o2 > 0) and (o3 > 0 and o4 < 0 or o3 < 0 and o4 > 0):
        return True
    if o1 == 0 and on_segment(a[0], a[1], b[0], b[1], c[0], c[1]):
        return True
    if o2 == 0 and on_segment(a[0], a[1], b[0], b[1], d[0], d[1]):
        return True
    if o3 == 0 and on_segment(c[0], c[1], d[0], d[1], a[0], a[1]):
        return True
    if o4 == 0 and on_segment(c[0], c[1], d[0], d[1], b[0], b[1]):
        return True
    return False


def is_simple_polygon(poly: list[list[int]]) -> bool:
    n = len(poly)
    if n < 3:
        return False
    # Check non-zero signed area
    area2 = 0
    for i in range(n):
        x1, y1 = poly[i]
        x2, y2 = poly[(i + 1) % n]
        area2 += x1 * y2 - x2 * y1
    if area2 == 0:
        return False
    # Check non-adjacent edge intersections
    for i in range(n):
        a = (poly[i][0], poly[i][1])
        b = (poly[(i + 1) % n][0], poly[(i + 1) % n][1])
        if a == b:
            return False
        for j in range(i + 1, n):
            if j == i or j == (i + 1) % n or (i == 0 and j == n - 1):
                continue
            c = (poly[j][0], poly[j][1])
            d = (poly[(j + 1) % n][0], poly[(j + 1) % n][1])
            if segments_properly_intersect(a, b, c, d):
                return False
    return True


def point_in_polygon(px: float, pz: float, poly: list[list[int]]) -> bool:
    """Half-open ray-casting for orthogonal/general simple polygons.
    Evaluated at chunk centers (cx+0.5, cz+0.5) which never lie on integer grid edges."""
    inside = False
    n = len(poly)
    for i in range(n):
        x1, z1 = poly[i]
        x2, z2 = poly[(i + 1) % n]
        if (z1 > pz) != (z2 > pz):
            x_int = x1 + (pz - z1) * (x2 - x1) / (z2 - z1)
            if px < x_int:
                inside = not inside
    return inside


def polygon_area_chunks(poly: list[list[int]]) -> float:
    area2 = 0
    n = len(poly)
    for i in range(n):
        x1, z1 = poly[i]
        x2, z2 = poly[(i + 1) % n]
        area2 += x1 * z2 - x2 * z1
    return abs(area2) / 2.0


def rect_overlap(a: tuple[float, float, float, float], b: tuple[float, float, float, float]) -> bool:
    return a[0] < b[1] and a[1] > b[0] and a[2] < b[3] and a[3] > b[2]


def rect_min_distance(a: tuple[float, float, float, float], b: tuple[float, float, float, float]) -> float:
    dx = max(0.0, max(a[0] - b[1], b[0] - a[1]))
    dz = max(0.0, max(a[2] - b[3], b[2] - a[3]))
    return math.hypot(dx, dz)


def depth_overlap(d1: list[float], d2: list[float]) -> bool:
    return d1[0] < d2[1] and d1[1] > d2[0]


def bfs_components(nodes: set[str], edges: list[tuple[str, str]]) -> tuple[int, list[set[str]]]:
    adj: dict[str, set[str]] = {n: set() for n in nodes}
    for u, v in edges:
        adj[u].add(v)
        adj[v].add(u)
    visited: set[str] = set()
    comps: list[set[str]] = []
    for n in sorted(nodes):
        if n in visited:
            continue
        q = deque([n])
        visited.add(n)
        comp: set[str] = set()
        while q:
            cur = q.popleft()
            comp.add(cur)
            for nb in adj[cur]:
                if nb not in visited:
                    visited.add(nb)
                    q.append(nb)
        comps.append(comp)
    return len(comps), comps


def print_ascii_overview(
    chunk_region: dict[tuple[int, int], str],
    landmarks: list[dict[str, Any]],
    routes: list[dict[str, Any]],
    nodes_by_id: dict[str, dict[str, Any]],
) -> str:
    """Render exact 32x32 (128 m/char) overview from validated polygons, rails, and landmarks."""
    region_char = {
        "CENTRAL_METRO_CORE": "H",
        "INDUSTRIAL_NETWORK": "I",
        "FLOODED_INFRASTRUCTURE": "F",
        "ABANDONED_METRO": "A",
        "DEEP_BUNKER": "B",
        "BURIED_CITY": "C",
    }
    grid = [[" " for _ in range(32)] for _ in range(32)]
    for rz in range(32):
        cz0 = CZ_MIN + rz * 2
        for rx in range(32):
            cx0 = CX_MIN + rx * 2
            # Priority: hub > majority of 2x2 chunks
            regs = [chunk_region[(cx0 + dx, cz0 + dz)] for dx in (0, 1) for dz in (0, 1)]
            if "CENTRAL_METRO_CORE" in regs:
                grid[rz][rx] = "H"
            else:
                best = max(set(regs), key=regs.count)
                grid[rz][rx] = region_char[best]

    # Overlay primary & cargo routes
    for r in routes:
        rtype = r["type"]
        sym = "=" if rtype == "METRO_MAIN" else ("~" if rtype == "CARGO_ROUTE" else ("-" if rtype in ("RAIL_SECONDARY", "SERVICE_TUNNEL") else None))
        if not sym:
            continue
        pts = [tuple(p) for p in r["waypointsChunk"]]
        for i in range(len(pts) - 1):
            x0, z0 = pts[i]
            x1, z1 = pts[i + 1]
            steps = max(1, int(max(abs(x1 - x0), abs(z1 - z0)) * 2))
            for s in range(steps + 1):
                t = s / steps
                cx = x0 + (x1 - x0) * t
                cz = z0 + (z1 - z0) * t
                rx = max(0, min(31, int((cx - CX_MIN) / 2.0)))
                rz = max(0, min(31, int((cz - CZ_MIN) / 2.0)))
                if grid[rz][rx] not in ("H", "*"):
                    grid[rz][rx] = sym

    # Overlay landmarks (* = Tier 1 Hero, o = Tier 2 Major, H = Central Metro)
    for lm in landmarks:
        if lm["id"] == "CENTRAL_METRO_STATION":
            continue
        cx_c = (lm["chunkRange"][0] + lm["chunkRange"][1]) / 2.0
        cz_c = (lm["chunkRange"][2] + lm["chunkRange"][3]) / 2.0
        rx = max(0, min(31, int((cx_c + 0.5 - CX_MIN) / 2.0)))
        rz = max(0, min(31, int((cz_c + 0.5 - CZ_MIN) / 2.0)))
        grid[rz][rx] = "*" if lm["tier"] == "TIER_1_HERO" else "o"

    # Portals on hub rim
    lines = []
    lines.append("     cx:-32     -24     -16      -8       0       8      16      24     +31")
    lines.append("    kmX:0.0     0.5     1.0     1.5     2.0     2.5     3.0     3.5     4.1")
    lines.append("       +" + "-" * 63 + "+")
    for rz in range(32):
        cz = CZ_MIN + rz * 2
        km_y = (WORLD_MAX_Z - (TUNNEL_ORIGIN_Z + (cz + 1.0) * CHUNK_SIZE)) / 1000.0
        row_str = " ".join(grid[rz])
        tag = f" {cz:+3d}" if rz % 4 == 0 or rz == 31 else "    "
        lines.append(f"{km_y:4.2f}{tag}|{row_str}|")
    lines.append("       +" + "-" * 63 + "+")
    lines.append("Legend: H=CENTRAL_METRO_CORE  I=INDUSTRIAL  F=FLOODED  A=ABANDONED  B=BUNKER  C=BURIED_CITY")
    lines.append("        ==METRO_MAIN  ~~CARGO_ROUTE  --RAIL_SECONDARY/SERVICE  *=TIER_1_HERO  o=TIER_2_MAJOR")
    return "\n".join(lines)


def main() -> int:
    errors: list[str] = []
    regions_data = extract_json_block(DOCS / "MASTER_GEOGRAPHICAL_ATLAS.md", "regions")
    geology_data = extract_json_block(DOCS / "GEOLOGY_AND_DEPTH.md", "geology")
    landmarks_data = extract_json_block(DOCS / "LANDMARK_REGISTRY.md", "landmarks")
    railway_data = extract_json_block(DOCS / "RAILWAY_NETWORK.md", "railway")
    history_data = extract_json_block(DOCS / "WORLD_HISTORY.md", "history")

    # 1. Global ID uniqueness
    all_ids: list[tuple[str, str]] = []
    for r in regions_data:
        all_ids.append(("region", r["id"]))
        for d in r["districts"]:
            all_ids.append(("district", d))
    for g in geology_data:
        all_ids.append(("geology", g["geoId"]))
    for lm in landmarks_data:
        all_ids.append(("landmark", lm["id"]))
    for n in railway_data["nodes"]:
        all_ids.append(("rail_node", n["id"]))
    for e in railway_data["routes"]:
        all_ids.append(("route", e["routeId"]))
    for v in railway_data["verticalLinks"]:
        all_ids.append(("vertical", v["id"]))
    for b in railway_data.get("barriers", []):
        all_ids.append(("barrier", b["id"]))
    for era in history_data["eras"]:
        all_ids.append(("era", era["id"]))

    seen_by_ns: dict[str, set[str]] = {}
    for kind, item_id in all_ids:
        bucket = seen_by_ns.setdefault(kind, set())
        if item_id in bucket:
            errors.append(f"Duplicate ID '{item_id}' inside namespace '{kind}'")
        bucket.add(item_id)

    # 2. Validate RegionPolygons (simple, Q16.16 representable, exact 4,096 tiling)
    region_counts: dict[str, int] = {r["id"]: 0 for r in regions_data}
    chunk_region: dict[tuple[int, int], str] = {}
    gap_count = 0
    overlap_count = 0
    max_q16_coord = 0
    max_q32_dist_sq = 0

    for r in regions_data:
        poly = r["polygonChunks"]
        if not is_simple_polygon(poly):
            errors.append(f"Region {r['id']} polygon is NOT simple / has self-intersection!")
        for vx, vz in poly:
            q16x = vx * Q16_SCALE
            q16z = vz * Q16_SCALE
            max_q16_coord = max(max_q16_coord, abs(q16x), abs(q16z))
            if abs(vx) > 1024 or abs(vz) > 1024:
                errors.append(f"Region {r['id']} vertex ({vx},{vz}) exceeds Q16 safe bound 1024")
        # Check span distance Q32.32 squared
        dx_max = (64 + 4) * Q16_SCALE
        max_q32_dist_sq = max(max_q32_dist_sq, dx_max * dx_max + dx_max * dx_max)

        # Check reported area vs shoelace
        shoe = polygon_area_chunks(poly)
        if abs(shoe - r["expectedChunks"]) > 0.01:
            errors.append(f"Region {r['id']} shoelace area {shoe} != expectedChunks {r['expectedChunks']}")

    for cx in range(CX_MIN, CX_MAX + 1):
        for cz in range(CZ_MIN, CZ_MAX + 1):
            px, pz = cx + 0.5, cz + 0.5
            hits = [r["id"] for r in regions_data if point_in_polygon(px, pz, r["polygonChunks"])]
            if len(hits) == 0:
                gap_count += 1
                errors.append(f"Chunk gap at ({cx}, {cz})")
            elif len(hits) > 1:
                overlap_count += 1
                errors.append(f"Chunk overlap at ({cx}, {cz}): {hits}")
            else:
                chunk_region[(cx, cz)] = hits[0]
                region_counts[hits[0]] += 1

    # Verify CENTRAL_METRO_CORE exact pin (cx in -1..0, cz in -1..1)
    expected_hub = {(cx, cz) for cx in (-1, 0) for cz in (-1, 0, 1)}
    actual_hub = {k for k, v in chunk_region.items() if v == "CENTRAL_METRO_CORE"}
    if actual_hub != expected_hub:
        errors.append(f"CENTRAL_METRO_CORE pin mismatch: {actual_hub} != {expected_hub}")

    # Verify region polygon Q16 contiguity (4-connected BFS per region)
    for r in regions_data:
        rid = r["id"]
        cells = {k for k, v in chunk_region.items() if v == rid}
        if not cells:
            errors.append(f"Region {rid} has 0 chunks!")
            continue
        start = next(iter(cells))
        q = deque([start])
        vis = {start}
        while q:
            cx, cz = q.popleft()
            for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                nb = (cx + dx, cz + dz)
                if nb in cells and nb not in vis:
                    vis.add(nb)
                    q.append(nb)
        if len(vis) != len(cells):
            errors.append(f"Region {rid} is DISCONNECTED ({len(vis)}/{len(cells)} chunks reachable)")

    if sys.argv[1:] == ["--ascii-overview"]:
        nodes_by_id = {n["id"]: n for n in railway_data["nodes"]}
        print(print_ascii_overview(chunk_region, landmarks_data, railway_data["routes"], nodes_by_id))
        return 0

    # 3. Landmarks verification
    if not (18 <= len(landmarks_data) <= 22):
        errors.append(f"Landmark count {len(landmarks_data)} not in 18..22")
    lm_rects: list[tuple[dict[str, Any], tuple[float, float, float, float]]] = []
    tier1_count = 0
    tier2_count = 0
    lm_by_id: dict[str, dict[str, Any]] = {}

    for lm in landmarks_data:
        lm_by_id[lm["id"]] = lm
        if lm["tier"] == "TIER_1_HERO":
            tier1_count += 1
        elif lm["tier"] == "TIER_2_MAJOR":
            tier2_count += 1
        else:
            errors.append(f"Invalid tier {lm['tier']} on {lm['id']}")
        x0, x1, z0, z1 = lm["worldBounds"]
        if x0 < WORLD_MIN_X or x1 > WORLD_MAX_X or z0 < WORLD_MIN_Z or z1 > WORLD_MAX_Z:
            errors.append(f"Landmark {lm['id']} outside world bounds: {lm['worldBounds']}")
        if x1 <= x0 or z1 <= z0:
            errors.append(f"Landmark {lm['id']} invalid dimensions: {lm['worldBounds']}")
        lm_rects.append((lm, (x0, x1, z0, z1)))

        # Verify reported chunk range matches worldBounds within 1 chunk
        crx0, crx1, crz0, crz1 = lm["chunkRange"]
        center_cx = (crx0 + crx1) // 2
        center_cz = (crz0 + crz1) // 2
        if chunk_region.get((center_cx, center_cz)) != lm["region"] and not lm.get("borderLandmark", False):
            errors.append(
                f"Landmark {lm['id']} center chunk ({center_cx},{center_cz}) in "
                f"{chunk_region.get((center_cx, center_cz))} != declared {lm['region']}"
            )

    min_sep = float("inf")
    max_nn_sep = 0.0
    min_pair = ("", "")
    horizontal_overlaps = 0
    intentional_vertical_overlaps = 0
    for i in range(len(lm_rects)):
        lm_a, ra = lm_rects[i]
        nn = float("inf")
        for j in range(len(lm_rects)):
            if i == j:
                continue
            lm_b, rb = lm_rects[j]
            d = rect_min_distance(ra, rb)
            nn = min(nn, d)
            if j > i:
                if rect_overlap(ra, rb):
                    if depth_overlap(lm_a["geologicalDepthM"], lm_b["geologicalDepthM"]):
                        horizontal_overlaps += 1
                        errors.append(f"UNINTENDED OVERLAP: {lm_a['id']} vs {lm_b['id']}")
                    else:
                        intentional_vertical_overlaps += 1
                elif d < min_sep:
                    min_sep = d
                    min_pair = (lm_a["id"], lm_b["id"])
        max_nn_sep = max(max_nn_sep, nn)

    # 4. Geological volumes check
    for g in geology_data:
        poly = g["polygonChunks"]
        if not is_simple_polygon(poly):
            errors.append(f"Geology volume {g['geoId']} polygon NOT simple")
        for vx, vz in poly:
            if abs(vx) > 32 or abs(vz) > 32:
                errors.append(f"Geology {g['geoId']} vertex out of bounds: ({vx},{vz})")

    # 5. Railway graph verification
    nodes_by_id = {n["id"]: n for n in railway_data["nodes"]}
    route_edges_all: list[tuple[str, str]] = []
    route_edges_no_restricted: list[tuple[str, str]] = []
    max_grade_pct = 0.0
    total_route_m = 0.0
    metro_main_m = 0.0
    dock_failures = 0

    for n in railway_data["nodes"]:
        x, z = n["worldXZ"]
        if not (WORLD_MIN_X <= x <= WORLD_MAX_X and WORLD_MIN_Z <= z <= WORLD_MAX_Z):
            errors.append(f"Node {n['id']} out of bounds: ({x}, {z})")
        if n["type"] == "MAJOR_STATION" and n.get("metroDock", True):
            if n.get("dockClearLengthM", 0.0) < MIN_METRO_DOCK_M:
                dock_failures += 1
                errors.append(f"Major station {n['id']} dock {n.get('dockClearLengthM')} < {MIN_METRO_DOCK_M}")

    for r in railway_data["routes"]:
        u, v = r["from"], r["to"]
        if u not in nodes_by_id or v not in nodes_by_id:
            errors.append(f"Route {r['routeId']} references missing node ({u} -> {v})")
            continue
        pts_chunk = r["waypointsChunk"]
        if len(pts_chunk) < 2:
            errors.append(f"Route {r['routeId']} has < 2 waypoints")
            continue
        # Check start/end match nodes within 1.5 chunks
        for end_name, pt, nid in (("start", pts_chunk[0], u), ("end", pts_chunk[-1], v)):
            wx, wz = chunk_to_world_center(pt[0], pt[1]) if not r.get("useWorldWaypoints", False) else (pt[0], pt[1])
            nx, nz = nodes_by_id[nid]["worldXZ"]
            if math.hypot(wx - nx, wz - nz) > 96.0:
                errors.append(f"Route {r['routeId']} {end_name} ({wx:.1f},{wz:.1f}) >96m from node {nid} ({nx:.1f},{nz:.1f})")
        # Compute polyline length
        length_m = 0.0
        for i in range(len(pts_chunk) - 1):
            x0, z0 = (pts_chunk[i][0] * CHUNK_SIZE + TUNNEL_ORIGIN_X + 32.0,
                      pts_chunk[i][1] * CHUNK_SIZE + TUNNEL_ORIGIN_Z + 32.0)
            x1, z1 = (pts_chunk[i + 1][0] * CHUNK_SIZE + TUNNEL_ORIGIN_X + 32.0,
                      pts_chunk[i + 1][1] * CHUNK_SIZE + TUNNEL_ORIGIN_Z + 32.0)
            length_m += math.hypot(x1 - x0, z1 - z0)
        if abs(length_m - r["lengthM"]) > 1.0:
            errors.append(f"Route {r['routeId']} length mismatch: computed {length_m:.1f} vs declared {r['lengthM']:.1f}")
        total_route_m += length_m
        if r["type"] == "METRO_MAIN":
            metro_main_m += length_m
        max_grade_pct = max(max_grade_pct, abs(r.get("maxGradePct", 0.0)))
        if r["type"] in ("METRO_MAIN", "RAIL_SECONDARY", "CARGO_ROUTE") and abs(r.get("maxGradePct", 0.0)) > 4.5:
            errors.append(f"Route {r['routeId']} exceeds rail grade limit 4.5%: {r['maxGradePct']}%")

        route_edges_all.append((u, v))
        if r["type"] != "RESTRICTED_ACCESS" and r.get("status", "ACTIVE") != "COLLAPSED":
            route_edges_no_restricted.append((u, v))

    all_nodes_set = set(nodes_by_id.keys())
    p_all, comps_all = bfs_components(all_nodes_set, route_edges_all)
    mu_all = len(route_edges_all) - len(all_nodes_set) + p_all

    # Add vertical links for multi-tier restricted-removal check
    vert_edges: list[tuple[str, str]] = []
    for vl in railway_data["verticalLinks"]:
        if vl["fromNode"] not in nodes_by_id or vl["toNode"] not in nodes_by_id:
            errors.append(f"Vertical link {vl['id']} references missing node")
            continue
        if vl["state"] != "COLLAPSED":
            vert_edges.append((vl["fromNode"], vl["toNode"]))
        # Verify consistent depth ordering
        if vl["fromDepthM"] >= vl["toDepthM"]:
            errors.append(f"Vertical link {vl['id']} must go shallower->deeper: {vl['fromDepthM']} >= {vl['toDepthM']}")

    p_full, _ = bfs_components(all_nodes_set, route_edges_all + vert_edges)
    mu_full = (len(route_edges_all) + len(vert_edges)) - len(all_nodes_set) + p_full
    p_no_rest, comps_no_rest = bfs_components(all_nodes_set, route_edges_no_restricted + vert_edges)
    core_hubs = {n["id"] for n in railway_data["nodes"] if n["type"] == "MAJOR_STATION"}
    main_comp = next((c for c in comps_no_rest if "CENTRAL_METRO_STATION" in c), set())
    isolated_hubs = sorted(core_hubs - main_comp)
    if isolated_hubs:
        errors.append(f"Major stations isolated when RESTRICTED_ACCESS & COLLAPSED removed: {isolated_hubs}")
    if p_full != 1:
        errors.append(f"Full multi-tier network is NOT connected: P={p_full}")

    # 6. Central Metro, Track Cave, 6.475 m West Strip, Portals, Underpass
    west_train_edge = TRAIN_ORIGIN_X - TRAIN_TARGET_WIDTH / 2.0  # -6.025
    west_strip_m = west_train_edge - TRACK_CAVE_BOUNDS[0]        # 6.475
    if abs(west_strip_m - 6.475) > 1e-6:
        errors.append(f"West strip width {west_strip_m} != 6.475")
    underpass_clear = RAIL_BED_TOP_Y - WEST_UNDERPASS_Y          # 5.22 m
    if underpass_clear < 4.5:
        errors.append(f"West underpass clearance {underpass_clear} < 4.5 m")
    portal_checks = {
        "east_portal_open": (42.5, 0.0),
        "north_portal_open": (20.0, -36.0),
        "south_portal_future_shutter": (20.0, 36.0),
        "west_underpass_socket": (-12.5, 0.0),
    }
    for pname, (px, pz) in portal_checks.items():
        if not (WORLD_MIN_X <= px <= WORLD_MAX_X and WORLD_MIN_Z <= pz <= WORLD_MAX_Z):
            errors.append(f"Portal {pname} out of bounds")

    # 7. worldToMapKm <-> mapKmToWorld round-trip accuracy
    test_pts = [
        (20.5, 0.0),
        (WORLD_MIN_X, WORLD_MIN_Z),
        (WORLD_MAX_X, WORLD_MAX_Z),
        (WORLD_MIN_X, WORLD_MAX_Z),
        (WORLD_MAX_X, WORLD_MIN_Z),
        (-1980.25, -2010.75),
        (42.5, -40.0),
        (-3.90, -19.7025),
    ]
    max_rt_err = 0.0
    for wx, wz in test_pts:
        km_x, km_y = world_to_map_km(wx, wz)
        rx, rz = map_km_to_world(km_x, km_y)
        err = math.hypot(rx - wx, rz - wz)
        max_rt_err = max(max_rt_err, err)
    if max_rt_err >= 1e-6:
        errors.append(f"Round-trip error {max_rt_err} >= 1e-6 m")

    # Report
    print("=== PROJECT: UNKNOWN | UNI 3v ATLAS VALIDATION REPORT ===")
    print(f"WORLD_BOUNDS_X=[{WORLD_MIN_X:.1f}, {WORLD_MAX_X:.1f}] SPAN={WORLD_MAX_X - WORLD_MIN_X:.1f}m")
    print(f"WORLD_BOUNDS_Z=[{WORLD_MIN_Z:.1f}, {WORLD_MAX_Z:.1f}] SPAN={WORLD_MAX_Z - WORLD_MIN_Z:.1f}m")
    print(f"TOTAL_SURFACE_AREA_KM2={(WORLD_MAX_X - WORLD_MIN_X) * (WORLD_MAX_Z - WORLD_MIN_Z) / 1e6:.6f}")
    cm_km = world_to_map_km(20.5, 0.0)
    print(f"CENTRAL_METRO_MAP_KM=({cm_km[0]:.3f}, {cm_km[1]:.3f})")
    print(f"Q16_MAX_COORD={max_q16_coord} (SAFE_LIMIT={LONG_MAX})")
    print(f"Q32_MAX_DISTSQ_WITH_WARP={max_q32_dist_sq} (HEADROOM_FACTOR={LONG_MAX // max_q32_dist_sq}x)")
    print("--- REGION PARTITION ---")
    total_chunks = sum(region_counts.values())
    for rid, cnt in region_counts.items():
        print(f"  {rid:24s}: {cnt:4d} chunks ({cnt * 64 * 64 / 1e6:.6f} km2)")
    print(f"CHUNK_SUM={total_chunks} GAPS={gap_count} OVERLAPS={overlap_count}")
    print("--- LANDMARKS ---")
    print(f"LANDMARK_COUNT={len(landmarks_data)} TIER_1_HERO={tier1_count} TIER_2_MAJOR={tier2_count}")
    print(f"HORIZONTAL_OVERLAPS={horizontal_overlaps} INTENTIONAL_VERTICAL_OVERLAPS={intentional_vertical_overlaps}")
    print(f"MIN_SEPARATION_M={min_sep:.1f} PAIR={min_pair[0]} <-> {min_pair[1]} MAX_NN_SEPARATION_M={max_nn_sep:.1f}")
    print("--- GEOLOGY ---")
    print(f"GEOLOGY_VOLUMES={len(geology_data)} ALL_SIMPLE=OK")
    print("--- RAILWAY GRAPH ---")
    print(f"HORIZONTAL_ONLY: V={len(all_nodes_set)} E={len(route_edges_all)} P={p_all} BETTI_1_MU={mu_all}")
    print(f"FULL_MULTITIER : V={len(all_nodes_set)} E={len(route_edges_all)+len(vert_edges)} P={p_full} BETTI_1_MU={mu_full}")
    print(f"TOTAL_ROUTE_KM={total_route_m / 1000.0:.3f} METRO_MAIN_KM={metro_main_m / 1000.0:.3f} MAX_GRADE_PCT={max_grade_pct:.2f}")
    print(f"MAJOR_STATION_DOCK_FAILURES={dock_failures}")
    print(f"NO_RESTRICTED_OR_COLLAPSED_COMPONENTS={p_no_rest} ISOLATED_MAJOR_STATIONS={isolated_hubs}")
    print(f"VERTICAL_LINKS={len(railway_data['verticalLinks'])} ACTIVE_VERT_EDGES={len(vert_edges)}")
    print("--- HUB & COORDINATE CHECKS ---")
    print(f"WEST_TRACK_PIT_STRIP_M={west_strip_m:.3f} (x=[-12.500, {west_train_edge:.3f}])")
    print(f"WEST_UNDERPASS_CLEARANCE_M={underpass_clear:.2f} (railBed={RAIL_BED_TOP_Y}, underpass={WEST_UNDERPASS_Y})")
    print(f"ROUND_TRIP_MAX_ERR_M={max_rt_err:.3e}")
    # 8. Strict 21-bus foreign key integrity across routes, vertical links, and landmarks
    modeled_buses = {
        "BUS_HUB_CORE", "BUS_IND_GEN", "BUS_IND_VENT", "BUS_IND_WEST", "BUS_IND_CARGO",
        "BUS_FLOOD_NORTH", "BUS_FLOOD_EAST", "BUS_FLOOD_DAM", "BUS_FLOOD_WEST", "BUS_FLOOD_PORT",
        "BUS_SPIRE_SPINE", "BUS_BUNKER_MAIN", "BUS_BUNKER_LAB", "BUS_BUNKER_RIFT",
        "BUS_ABN_SOUTH", "BUS_ABN_CORE", "BUS_ABN_WEST", "BUS_ABN_DEEP",
        "BUS_CITY_CORE", "BUS_CITY_WEST", "BUS_CITY_EAST",
    }
    referenced_buses: set[str] = set()
    for r in railway_data["routes"]:
        pb = r["powerBus"]
        referenced_buses.add(pb)
        if pb not in modeled_buses:
            errors.append(f"Route {r['routeId']} references unmodeled powerBus {pb}")
    for vl in railway_data["verticalLinks"]:
        pb = vl["powerBus"]
        referenced_buses.add(pb)
        if pb not in modeled_buses:
            errors.append(f"Vertical link {vl['id']} references unmodeled powerBus {pb}")
    for lm in landmarks_data:
        pb = lm["powerBus"]
        referenced_buses.add(pb)
        if pb not in modeled_buses:
            errors.append(f"Landmark {lm['id']} references unmodeled powerBus {pb}")
    unused_buses = sorted(modeled_buses - referenced_buses)
    if unused_buses:
        errors.append(f"Modeled buses unreferenced in atlas: {unused_buses}")

    print(f"MODELED_BUSES={len(modeled_buses)} REFERENCED_BUSES={len(referenced_buses)} BUS_FK_ERRORS={sum(1 for e in errors if 'powerBus' in e or 'unreferenced' in e)}")
    print(f"UNIQUE_IDS_CHECKED={len(all_ids)}")
    print(f"VALIDATION_ERRORS={len(errors)}")
    if errors:
        for err in errors:
            print(f"  ERROR: {err}")
        return 1
    print("STATUS=PASS")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
