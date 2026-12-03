#!/usr/bin/env python3
"""Select regression tests from Graphify dependency neighborhoods and safe fallbacks."""
from __future__ import annotations

import argparse
import json
from collections import defaultdict, deque
from pathlib import Path

TEST_MARKERS = ("/src/test/", "/src/androidTest/", "/tests/", "/test/")
RELATIONS = {"calls", "imports", "references", "uses", "implements", "inherits", "invokes", "contains"}


def is_test(path: str) -> bool:
    p = path.lower().replace("\\", "/")
    name = p.rsplit("/", 1)[-1]
    return (any(marker in p for marker in TEST_MARKERS)
            or name.startswith("test_") or ".test." in name or name.endswith("_test.py")
            or name.endswith("test.kt") or name.endswith("tests.kt"))


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--graph", type=Path, required=True)
    ap.add_argument("--changed-files", type=Path, required=True)
    ap.add_argument("--output", type=Path, required=True)
    ap.add_argument("--github-output", type=Path)
    ap.add_argument("--depth", type=int, default=3)
    args = ap.parse_args()
    graph = json.loads(args.graph.read_text(encoding="utf-8"))
    nodes = {n["id"]: n for n in graph.get("nodes", []) if "id" in n}
    file_nodes: dict[str, list[str]] = defaultdict(list)
    for nid, node in nodes.items():
        path = node.get("source_file")
        if path:
            file_nodes[path.replace("\\", "/")].append(nid)
    changed = sorted({x.strip().replace("\\", "/") for x in args.changed_files.read_text().splitlines() if x.strip()})
    adjacency: dict[str, set[str]] = defaultdict(set)
    for edge in graph.get("links", []):
        if str(edge.get("relation", "")).lower() not in RELATIONS:
            continue
        a = nodes.get(edge.get("source"), {}).get("source_file")
        b = nodes.get(edge.get("target"), {}).get("source_file")
        if a and b and a != b:
            a, b = a.replace("\\", "/"), b.replace("\\", "/")
            adjacency[a].add(b)
            adjacency[b].add(a)

    matched = [p for p in changed if p in file_nodes]
    queue = deque((p, 0) for p in matched)
    visited = set(matched)
    candidates: dict[str, int] = {}
    while queue:
        current, distance = queue.popleft()
        if distance >= args.depth:
            continue
        for neighbor in sorted(adjacency.get(current, ())):
            if neighbor in visited:
                continue
            visited.add(neighbor)
            candidates[neighbor] = distance + 1
            queue.append((neighbor, distance + 1))

    selected = {p for p in candidates if is_test(p)}
    # Conservative fallback: when graph extraction misses test edges, select the
    # matching platform's existing tests rather than silently selecting none.
    changed_text = " ".join(changed).lower()
    if any(p.startswith("android/") for p in changed) and not any(p.startswith("android/") for p in selected):
        selected.update(p for p in file_nodes if p.startswith("android/") and is_test(p))
    if any(p.startswith("server/") for p in changed) and not any(p.startswith("server/") for p in selected):
        selected.update(p for p in file_nodes if p.startswith("server/") and is_test(p))
    if any(p.startswith("scripts/") for p in changed) and not any(p.startswith("scripts/") for p in selected):
        selected.update(p for p in file_nodes if p.startswith("scripts/") and is_test(p))

    domains = {
        "android_unit": any(p.startswith("android/") for p in selected),
        "android_vpn_runtime": any(
            token in changed_text for token in ("guardianvpn", "dns", "filter", "packet", "vpn", "androidmanifest", "assets/")
        ),
        "backend": any(p.startswith("server/") for p in selected) or any(p.startswith("server/") for p in changed),
        "python": any(p.startswith("scripts/") for p in selected) or any(p.startswith("scripts/") for p in changed),
    }
    result = {
        "graph_node_count": len(graph.get("nodes", [])),
        "graph_relationship_count": len(graph.get("links", [])),
        "changed_files": changed,
        "graph_matched_changed_files": matched,
        "graph_unmatched_changed_files": [p for p in changed if p not in file_nodes],
        "impacted_files": sorted(candidates),
        "selected_regression_tests": sorted(selected),
        "regression_domains": domains,
        "depth": args.depth,
        "selection_policy": "Graphify dependency neighborhood with conservative platform fallback",
    }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    if args.github_output:
        with args.github_output.open("a", encoding="utf-8") as out:
            for key, value in domains.items():
                out.write(f"{key}={str(value).lower()}\n")
            out.write("selected_test_count=" + str(len(selected)) + "\n")
    print(json.dumps(result, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
