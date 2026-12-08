#!/usr/bin/env python3
"""Create a concise Graphify change-impact report for changed source files."""
from __future__ import annotations
import argparse
import json
from collections import defaultdict, deque
from pathlib import Path
from typing import Any

RELATIONS = {"calls", "imports", "references", "uses", "implements", "inherits", "invokes", "contains"}


def analyze_impact(graph: dict[str, Any], changed_files: list[str], depth: int = 3) -> dict[str, Any]:
    if not 1 <= depth <= 3:
        raise ValueError("Graphify impact depth must be between 1 and 3.")
    nodes, links = graph.get("nodes", []), graph.get("links", [])
    if not isinstance(nodes, list) or not isinstance(links, list):
        raise ValueError("Graphify output must contain nodes and links arrays.")
    nodes_by_id = {node["id"]: node for node in nodes if isinstance(node, dict) and "id" in node}
    file_nodes: dict[str, list[str]] = defaultdict(list)
    for node_id, node in nodes_by_id.items():
        source = node.get("source_file")
        if source:
            file_nodes[str(source).replace("\\", "/").removeprefix("./")].append(node_id)
    changed = sorted({item.strip().replace("\\", "/").removeprefix("./") for item in changed_files if item.strip()})
    adjacency: dict[str, set[str]] = defaultdict(set)
    relation_counts: dict[str, int] = defaultdict(int)
    for edge in links:
        if not isinstance(edge, dict) or str(edge.get("relation", "")).lower() not in RELATIONS:
            continue
        left = nodes_by_id.get(edge.get("source"), {}).get("source_file")
        right = nodes_by_id.get(edge.get("target"), {}).get("source_file")
        if not left or not right:
            continue
        left, right = str(left).replace("\\", "/").removeprefix("./"), str(right).replace("\\", "/").removeprefix("./")
        if left != right:
            adjacency[left].add(right)
            adjacency[right].add(left)
            relation_counts[str(edge.get("relation", "")).lower()] += 1
    matched = [path for path in changed if path in file_nodes]
    queue = deque((path, 0) for path in matched)
    visited = set(matched)
    impacted: dict[str, int] = {}
    while queue:
        current, distance = queue.popleft()
        if distance >= depth:
            continue
        for neighbor in sorted(adjacency.get(current, ())):
            if neighbor in visited:
                continue
            visited.add(neighbor)
            impacted[neighbor] = distance + 1
            queue.append((neighbor, distance + 1))
    rows = [
        {"file": path, "distance": distance, "graph_nodes": len(file_nodes.get(path, []))}
        for path, distance in impacted.items()
    ]
    rows.sort(key=lambda row: (row["distance"], row["file"]))
    return {
        "graph_built_at_commit": graph.get("built_at_commit"),
        "graph_node_count": len(nodes),
        "graph_relationship_count": len(links),
        "changed_files": changed,
        "graph_matched_changed_files": matched,
        "graph_unmatched_changed_files": [path for path in changed if path not in file_nodes],
        "impacted_files": rows,
        "relation_counts": dict(sorted(relation_counts.items())),
        "depth": depth,
    }


def render_report(result: dict[str, Any]) -> str:
    lines = [
        "# Guardian Graphify change-impact report",
        "",
        f"- Graph commit: `{result.get('graph_built_at_commit') or 'unknown'}`",
        f"- Graph nodes / relationships: {result['graph_node_count']} / {result['graph_relationship_count']}",
        f"- Changed files: {len(result['changed_files'])}",
        f"- Changed files represented in graph: {len(result['graph_matched_changed_files'])}",
        f"- Unrepresented changed files: {len(result['graph_unmatched_changed_files'])}",
        f"- Potentially impacted neighboring files (up to {result['depth']} hops): {len(result['impacted_files'])}",
        "",
        "## Changed files represented in the graph",
    ]
    lines.extend([f"- `{path}`" for path in result["graph_matched_changed_files"]] or ["- None"])
    lines.extend(["", "## Changed files not represented in the graph"])
    lines.extend([f"- `{path}`" for path in result["graph_unmatched_changed_files"]] or ["- None"])
    lines.extend(["", "## Potentially impacted files"])
    lines.extend([
        f"- `{row['file']}` (distance {row['distance']}, {row['graph_nodes']} graph nodes)"
        for row in result["impacted_files"]
    ] or ["- No neighboring source files found."])
    lines.extend([
        "",
        "> Static dependency evidence is a review aid, not proof of runtime behavior.",
        "> Graphify does not replace full CI, emulator checks, or physical-device verification.",
        "",
    ])
    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--graph", type=Path, required=True)
    parser.add_argument("--changed-files", type=Path, required=True)
    parser.add_argument("--report", type=Path, required=True)
    parser.add_argument("--json-output", type=Path, required=True)
    parser.add_argument("--depth", type=int, default=3)
    args = parser.parse_args()
    graph = json.loads(args.graph.read_text(encoding="utf-8"))
    result = analyze_impact(graph, args.changed_files.read_text(encoding="utf-8").splitlines(), args.depth)
    args.json_output.parent.mkdir(parents=True, exist_ok=True)
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.json_output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    args.report.write_text(render_report(result), encoding="utf-8")
    print(f"Changed files: {len(result['changed_files'])}; matched: {len(result['graph_matched_changed_files'])}; impacted: {len(result['impacted_files'])}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
