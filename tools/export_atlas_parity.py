#!/usr/bin/env python3
"""
PROJECT: UNKNOWN — UNI 4v Independent Atlas Parity Oracle Exporter.
Re-reads canonical fenced JSON blocks from docs/*.md without modifying tools/validate_atlas.py,
and writes app/src/test/resources/atlas_parity.json with:
  - 4,096 row-major region assignments (cz outer [-32..31], cx inner [-32..31])
  - SHA-256 over the canonical row-major region-ID byte string
  - exact region counts, geology volumes, landmarks, railway nodes/routes, vertical links, barriers
  - sheet IDs (A1..H8), route lengths, Betti-1 cycle ranks (with P), bridges & articulation points
"""

from __future__ import annotations

import hashlib
import json
import math
import sys
from collections import deque
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools"))

import validate_atlas as va  # noqa: E402

OUT_PATH = ROOT / "app" / "src" / "test" / "resources" / "atlas_parity.json"


def sheet_id_for(cx: int, cz: int) -> str:
    col = (cx - va.CX_MIN) // 8
    row = (cz - va.CZ_MIN) // 8 + 1
    return f"{chr(ord('A') + col)}{row}"


def find_bridges_and_articulation_points(
    nodes: list[str], edges: list[tuple[str, str, str]]
) -> tuple[list[dict[str, str]], list[str]]:
    """Tarjan's algorithm on undirected multigraph (edge_id, u, v)."""
    adj: dict[str, list[tuple[str, str]]] = {n: [] for n in nodes}
    for eid, u, v in edges:
        adj[u].append((v, eid))
        adj[v].append((u, eid))
    for n in adj:
        adj[n].sort()

    disc: dict[str, int] = {}
    low: dict[str, int] = {}
    ap: set[str] = set()
    bridges: list[dict[str, str]] = []
    timer = 0

    def dfs(u: str, parent_edge: str | None) -> None:
        nonlocal timer
        disc[u] = low[u] = timer
        timer += 1
        children = 0
        for v, eid in adj[u]:
            if eid == parent_edge:
                continue
            if v not in disc:
                children += 1
                dfs(v, eid)
                low[u] = min(low[u], low[v])
                if low[v] > disc[u]:
                    bridges.append({"edgeId": eid, "from": u, "to": v})
                if parent_edge is not None and low[v] >= disc[u]:
                    ap.add(u)
            else:
                low[u] = min(low[u], disc[v])
        if parent_edge is None and children > 1:
            ap.add(u)

    for n in sorted(nodes):
        if n not in disc:
            dfs(n, None)

    bridges.sort(key=lambda b: b["edgeId"])
    return bridges, sorted(ap)


def main() -> int:
    regions_data = va.extract_json_block(va.DOCS / "MASTER_GEOGRAPHICAL_ATLAS.md", "regions")
    geology_data = va.extract_json_block(va.DOCS / "GEOLOGY_AND_DEPTH.md", "geology")
    landmarks_data = va.extract_json_block(va.DOCS / "LANDMARK_REGISTRY.md", "landmarks")
    railway_data = va.extract_json_block(va.DOCS / "RAILWAY_NETWORK.md", "railway")
    history_data = va.extract_json_block(va.DOCS / "WORLD_HISTORY.md", "history")

    # Compute region per chunk (row-major: cz outer, cx inner)
    region_counts: dict[str, int] = {r["id"]: 0 for r in regions_data}
    row_major_regions: list[str] = []
    sheet_ids_row_major: list[str] = []
    for cz in range(va.CZ_MIN, va.CZ_MAX + 1):
        for cx in range(va.CX_MIN, va.CX_MAX + 1):
            px, pz = cx + 0.5, cz + 0.5
            hits = [r["id"] for r in regions_data if va.point_in_polygon(px, pz, r["polygonChunks"])]
            if len(hits) != 1:
                raise RuntimeError(f"Partition error at ({cx},{cz}): {hits}")
            rid = hits[0]
            row_major_regions.append(rid)
            sheet_ids_row_major.append(sheet_id_for(cx, cz))
            region_counts[rid] += 1

    region_bytes = ("\n".join(row_major_regions) + "\n").encode("utf-8")
    region_sha256 = hashlib.sha256(region_bytes).hexdigest()

    # Compute railway metrics
    nodes_by_id = {n["id"]: n for n in railway_data["nodes"]}
    all_nodes = sorted(nodes_by_id.keys())
    horiz_edges: list[tuple[str, str]] = []
    horiz_multiedges: list[tuple[str, str, str]] = []
    total_route_m = 0.0
    metro_main_m = 0.0
    max_grade_pct = 0.0
    route_lengths: dict[str, float] = {}

    for r in railway_data["routes"]:
        pts = r["waypointsChunk"]
        length_m = 0.0
        for i in range(len(pts) - 1):
            x0 = pts[i][0] * va.CHUNK_SIZE + va.TUNNEL_ORIGIN_X + 32.0
            z0 = pts[i][1] * va.CHUNK_SIZE + va.TUNNEL_ORIGIN_Z + 32.0
            x1 = pts[i + 1][0] * va.CHUNK_SIZE + va.TUNNEL_ORIGIN_X + 32.0
            z1 = pts[i + 1][1] * va.CHUNK_SIZE + va.TUNNEL_ORIGIN_Z + 32.0
            length_m += math.hypot(x1 - x0, z1 - z0)
        route_lengths[r["routeId"]] = round(length_m, 4)
        total_route_m += length_m
        if r["type"] == "METRO_MAIN":
            metro_main_m += length_m
        max_grade_pct = max(max_grade_pct, abs(r.get("maxGradePct", 0.0)))
        horiz_edges.append((r["from"], r["to"]))
        horiz_multiedges.append((r["routeId"], r["from"], r["to"]))

    active_vert_edges: list[tuple[str, str]] = []
    active_vert_multiedges: list[tuple[str, str, str]] = []
    for vl in railway_data["verticalLinks"]:
        if vl["state"] != "COLLAPSED":
            active_vert_edges.append((vl["fromNode"], vl["toNode"]))
            active_vert_multiedges.append((vl["id"], vl["fromNode"], vl["toNode"]))

    p_horiz, _ = va.bfs_components(set(all_nodes), horiz_edges)
    mu_horiz = len(horiz_edges) - len(all_nodes) + p_horiz

    p_full, _ = va.bfs_components(set(all_nodes), horiz_edges + active_vert_edges)
    mu_full = (len(horiz_edges) + len(active_vert_edges)) - len(all_nodes) + p_full

    bridges_full, aps_full = find_bridges_and_articulation_points(
        all_nodes, horiz_multiedges + active_vert_multiedges
    )

    payload: dict[str, Any] = {
        "schema": "uni4v_atlas_parity_v1",
        "world": {
            "chunkSize": va.CHUNK_SIZE,
            "tunnelOriginX": va.TUNNEL_ORIGIN_X,
            "tunnelOriginZ": va.TUNNEL_ORIGIN_Z,
            "cxMin": va.CX_MIN,
            "cxMax": va.CX_MAX,
            "czMin": va.CZ_MIN,
            "czMax": va.CZ_MAX,
            "minX": va.WORLD_MIN_X,
            "maxX": va.WORLD_MAX_X,
            "minZ": va.WORLD_MIN_Z,
            "maxZ": va.WORLD_MAX_Z,
            "westStripM": round(va.TRAIN_ORIGIN_X - va.TRAIN_TARGET_WIDTH / 2.0 - va.TRACK_CAVE_BOUNDS[0], 6),
            "westUnderpassClearanceM": round(va.RAIL_BED_TOP_Y - va.WEST_UNDERPASS_Y, 6),
        },
        "regionRowMajorSha256": region_sha256,
        "regionCounts": region_counts,
        "regions": regions_data,
        "geology": geology_data,
        "landmarks": landmarks_data,
        "nodes": railway_data["nodes"],
        "routes": railway_data["routes"],
        "routeLengthsM": route_lengths,
        "verticalLinks": railway_data["verticalLinks"],
        "barriers": railway_data.get("barriers", []),
        "eras": history_data["eras"],
        "metrics": {
            "horizontalV": len(all_nodes),
            "horizontalE": len(horiz_edges),
            "horizontalP": p_horiz,
            "horizontalMu": mu_horiz,
            "fullV": len(all_nodes),
            "fullE": len(horiz_edges) + len(active_vert_edges),
            "fullP": p_full,
            "fullMu": mu_full,
            "totalRouteKm": round(total_route_m / 1000.0, 3),
            "metroMainKm": round(metro_main_m / 1000.0, 3),
            "maxGradePct": round(max_grade_pct, 2),
            "landmarkCount": len(landmarks_data),
            "tier1Count": sum(1 for lm in landmarks_data if lm["tier"] == "TIER_1_HERO"),
            "tier2Count": sum(1 for lm in landmarks_data if lm["tier"] == "TIER_2_MAJOR"),
            "activeVerticalLinks": len(active_vert_edges),
            "totalVerticalLinks": len(railway_data["verticalLinks"]),
            "bridgesFull": bridges_full,
            "articulationPointsFull": aps_full,
        },
        "regionGridRowMajor": row_major_regions,
        "sheetIdsSample": {
            "-32,-32": sheet_id_for(-32, -32),
            "-1,-1": sheet_id_for(-1, -1),
            "0,0": sheet_id_for(0, 0),
            "31,31": sheet_id_for(31, 31),
        },
    }

    OUT_PATH.parent.mkdir(parents=True, exist_ok=True)
    OUT_PATH.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8", newline="\n")
    print(f"WROTE={OUT_PATH}")
    print(f"REGION_ROW_MAJOR_SHA256={region_sha256}")
    print(f"HORIZ: V={len(all_nodes)} E={len(horiz_edges)} P={p_horiz} MU={mu_horiz}")
    print(f"FULL : V={len(all_nodes)} E={len(horiz_edges)+len(active_vert_edges)} P={p_full} MU={mu_full}")
    print(f"BRIDGES_FULL={len(bridges_full)} {[b['edgeId'] for b in bridges_full]}")
    print(f"ARTICULATION_POINTS={len(aps_full)} {aps_full}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
