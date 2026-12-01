#!/usr/bin/env python3
"""Summarize code areas potentially affected by changed source files using Graphify."""
from __future__ import annotations

import argparse
import json
from collections import defaultdict, deque
from pathlib import Path

RELATIONS = {
    "calls", "imports", "references", "uses", "implements", "inherits",
    "invokes", "contains",
}


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--graph", type=Path, required=True)
    parser.add_argument("--changed-files", type=Path, required=True)
    parser.add_argument("--report", type=Path, required=True)
    parser.add_argument("--json-output", type=Path, required=True)
    args = parser.parse_args()

    graph = json.loads(args.graph.read_text(encoding="utf-8"))
    if not isinstance(graph.get("nodes"), list) or not isinstance(graph.get("links"), list):
        raise SystemExit("Graphify output is missing nodes or links.")

    changed = sorted({
        line.strip().replace("\\", "/")
        for line in args.changed_files.read_text(encoding="utf-8").splitlines()
        if line.strip()
    })
    nodes_by_id = {node["id"]: node for node in graph["nodes"] if "id" in node}
    file_nodes: dict[str, list[str]] = defaultdict(list)
    for node_id, node in nodes_by_id.items():
        source = node.get("source_file")
        if source:
            file_nodes[source.replace("\\", "/")].append(node_id)

    adjacency: dict[str, set[str]] = defaultdict(set)
    relation_counts: dict[str, int] = defaultdict(int)
    for link in graph["links"]:
        relation = str(link.get("relation", "")).lower()
        if relation not in RELATIONS:
            continue
        left = nodes_by_id.get(link.get("source"), {}).get("source_file")
        right = nodes_by_id.get(link.get("target"), {}).get("source_file")
        if not left or not right:
            continue
        left, right = left.replace("\\", "/"), right.replace("\\", "/")
        if left == right:
            continue
        adjacency[left].add(right)
        adjacency[right].add(left)
        relation_counts[relation] += 1

    matched = [path for path in changed if path in file_nodes]
    unmatched = [path for path in changed if path not in file_nodes]
    impacted: dict[str, int] = {}
    queue = deque((path, 0) for path in matched)
    visited = set(matched)
    while queue:
        current, depth = queue.popleft()
        if depth >= 2:
            continue
        for neighbor in sorted(adjacency.get(current, ())):
            if neighbor in visited:
                continue
            visited.add(neighbor)
            impacted[neighbor] = depth + 1
            queue.append((neighbor, depth + 1))

    ordered_impacts = sorted(
        ({"file": path, "distance": depth, "graph_nodes": len(file_nodes.get(path, []))}
         for path, depth in impacted.items()),
        key=lambda item: (item["distance"], item["file"]),
    )
    result = {
        "graph_commit": graph.get("built_at_commit"),
        "node_count": len(graph["nodes"]),
        "relationship_count": len(graph["links"]),
        "changed_files": changed,
        "matched_changed_files": matched,
        "unmatched_changed_files": unmatched,
        "impacted_files": ordered_impacts,
        "relation_counts": dict(sorted(relation_counts.items())),
    }
    args.json_output.parent.mkdir(parents=True, exist_ok=True)
    args.report.parent.mkdir(parents=True, exist_ok=True)
    args.json_output.write_text(json.dumps(result, indent=2) + "\\n", encoding="utf-8")

    lines = [
        "# Guardian Graphify change impact analysis",
        "",
        f"- Graph source commit: `{result['graph_commit'] or 'unknown'}`",
        f"- Graph nodes / relationships: {len(graph['nodes'])} / {len(graph['links'])}",
        f"- Changed files: {len(changed)}",
        f"- Changed files represented in graph: {len(matched)}",
        f"- Potentially impacted neighboring files (up to 2 hops): {len(ordered_impacts)}",
        "",
        "## Changed files represented in the graph",
    ]
    lines.extend([f"- `{path}`" for path in matched] or ["- None"])
    lines.extend(["", "## Changed files not represented in the graph"])
    lines.extend([f"- `{path}`" for path in unmatched] or ["- None"])
    lines.extend(["", "## Potentially impacted files"])
    lines.extend(
        [f"- `{item['file']}` (distance {item['distance']}, "
         f"{item['graph_nodes']} graph nodes)" for item in ordered_impacts]
        or ["- No neighboring source files found."]
    )
    lines.extend([
        "",
        "> This is a dependency-based review aid, not proof that every listed file is behaviorally affected.",
        "> Review the changed code and run the relevant tests; Graphify findings do not replace CI tests.",
        "",
    ])
    args.report.write_text("\\n".join(lines), encoding="utf-8")
    print(f"Changed files: {len(changed)}; graph matches: {len(matched)}; impacted files: {len(ordered_impacts)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
