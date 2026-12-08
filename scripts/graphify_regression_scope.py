#!/usr/bin/env python3
"""Select focused regression tests from a local Graphify dependency graph."""
from __future__ import annotations
import argparse
import json
from collections import defaultdict, deque
from pathlib import Path
from typing import Any

RELATIONS = {"calls", "imports", "references", "uses", "implements", "inherits", "invokes", "contains"}
ANDROID_SUFFIXES = {".kt", ".java"}
NODE_TEST_SUFFIXES = {".test.mjs", ".test.js", ".spec.mjs", ".spec.js"}


def normalize_path(value: str) -> str:
    normalized = value.strip().replace("\\", "/")
    while normalized.startswith("./"):
        normalized = normalized[2:]
    return normalized


def is_test(path: str) -> bool:
    normalized = normalize_path(path).lower()
    name = normalized.rsplit("/", 1)[-1]
    suffix = Path(name).suffix
    if "/src/test/" in normalized:
        return suffix in ANDROID_SUFFIXES
    if normalized.startswith("server/"):
        return any(name.endswith(item) for item in NODE_TEST_SUFFIXES)
    if normalized.startswith("scripts/"):
        return (name.startswith("test_") and suffix == ".py") or name.endswith("_test.py")
    return ("/tests/" in normalized or "/test/" in normalized) and (
        any(name.endswith(item) for item in NODE_TEST_SUFFIXES) or name.startswith("test_")
    )


def scan_platform_tests(repo_root: Path, platform: str) -> set[str]:
    """Conservative filesystem fallback when Graphify omits test edges."""
    root = repo_root.resolve()
    if platform == "android":
        candidates = list(root.glob("android/**/src/test/**/*.kt"))
        candidates += list(root.glob("android/**/src/test/**/*.java"))
    elif platform == "server":
        candidates = []
        for suffix in NODE_TEST_SUFFIXES:
            pattern = f"*{suffix}"
            candidates.extend(root.glob(f"server/**/test/**/{pattern}"))
            candidates.extend(root.glob(f"server/**/{pattern}"))
    elif platform == "scripts":
        candidates = list(root.glob("scripts/test_*.py"))
        candidates += list(root.glob("scripts/**/*_test.py"))
    else:
        candidates = []
    found: set[str] = set()
    for path in candidates:
        if any(part in {"node_modules", "build", ".gradle", "graphify-out"} for part in path.parts):
            continue
        try:
            found.add(path.relative_to(root).as_posix())
        except ValueError:
            continue
    return found


def select_regression_scope(
    graph: dict[str, Any],
    changed_files: list[str],
    depth: int = 3,
    repo_root: Path | str = Path("."),
) -> dict[str, Any]:
    if not 1 <= depth <= 3:
        raise ValueError("Graphify regression depth must be between 1 and 3.")
    nodes, links = graph.get("nodes", []), graph.get("links", [])
    if not isinstance(nodes, list) or not isinstance(links, list):
        raise ValueError("Graphify output must contain nodes and links arrays.")
    nodes_by_id = {node["id"]: node for node in nodes if isinstance(node, dict) and "id" in node}
    file_nodes: dict[str, list[str]] = defaultdict(list)
    for node_id, node in nodes_by_id.items():
        source = node.get("source_file")
        if source:
            file_nodes[normalize_path(str(source))].append(node_id)

    changed = sorted({normalize_path(item) for item in changed_files if normalize_path(item)})
    matched = [path for path in changed if path in file_nodes]
    adjacency: dict[str, set[str]] = defaultdict(set)
    relation_counts: dict[str, int] = defaultdict(int)
    for edge in links:
        if not isinstance(edge, dict):
            continue
        relation = str(edge.get("relation", "")).lower()
        if relation not in RELATIONS:
            continue
        left = nodes_by_id.get(edge.get("source"), {}).get("source_file")
        right = nodes_by_id.get(edge.get("target"), {}).get("source_file")
        if not left or not right:
            continue
        left, right = normalize_path(str(left)), normalize_path(str(right))
        if left != right:
            adjacency[left].add(right)
            adjacency[right].add(left)
            relation_counts[relation] += 1

    queue = deque((path, 0) for path in matched)
    visited = set(matched)
    distances: dict[str, int] = {}
    while queue:
        current, distance = queue.popleft()
        if distance >= depth:
            continue
        for neighbor in sorted(adjacency.get(current, ())):
            if neighbor in visited:
                continue
            visited.add(neighbor)
            distances[neighbor] = distance + 1
            queue.append((neighbor, distance + 1))

    selected = {path for path in changed if is_test(path)}
    selected.update(path for path in distances if is_test(path))
    changed_platforms = {
        platform: any(path.startswith(f"{platform}/") for path in changed)
        for platform in ("android", "server", "scripts")
    }
    if any(path.startswith("shared/") for path in changed):
        changed_platforms["android"] = True
        changed_platforms["server"] = True
    fallback_platforms: list[str] = []
    for platform, touched in changed_platforms.items():
        if touched and not any(path.startswith(f"{platform}/") for path in selected):
            selected.update(scan_platform_tests(Path(repo_root), platform))
            fallback_platforms.append(platform)

    changed_text = " ".join(changed).lower()
    domains = {
        "android_unit": any(path.startswith("android/") for path in selected),
        "android_vpn_runtime": any(
            token in changed_text
            for token in ("guardianvpn", "dns", "filter", "packet", "vpn", "androidmanifest", "assets/")
        ),
        "backend": changed_platforms["server"] or any(path.startswith("server/") for path in selected),
        "python": changed_platforms["scripts"] or any(path.startswith("scripts/") for path in selected),
    }
    impacted = [
        {"file": path, "distance": distance, "graph_nodes": len(file_nodes.get(path, []))}
        for path, distance in distances.items()
    ]
    impacted.sort(key=lambda item: (item["distance"], item["file"]))
    return {
        "graph_built_at_commit": graph.get("built_at_commit"),
        "graph_node_count": len(nodes),
        "graph_relationship_count": len(links),
        "relation_counts": dict(sorted(relation_counts.items())),
        "changed_files": changed,
        "graph_matched_changed_files": matched,
        "graph_unmatched_changed_files": [path for path in changed if path not in file_nodes],
        "impacted_files": impacted,
        "selected_regression_tests": sorted(selected),
        "regression_domains": domains,
        "fallback_platforms": sorted(fallback_platforms),
        "depth": depth,
        "selection_policy": "Graphify dependency neighborhood up to three hops with filesystem platform fallback",
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--graph", type=Path, required=True)
    parser.add_argument("--changed-files", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--github-output", type=Path)
    parser.add_argument("--repo-root", type=Path, default=Path("."))
    parser.add_argument("--depth", type=int, default=3)
    args = parser.parse_args()
    graph = json.loads(args.graph.read_text(encoding="utf-8"))
    result = select_regression_scope(
        graph,
        args.changed_files.read_text(encoding="utf-8").splitlines(),
        depth=args.depth,
        repo_root=args.repo_root,
    )
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    if args.github_output:
        with args.github_output.open("a", encoding="utf-8") as output:
            for key, value in result["regression_domains"].items():
                output.write(f"{key}={str(value).lower()}\n")
            output.write(f"selected_test_count={len(result['selected_regression_tests'])}\n")
            output.write("scope_ready=true\n")
    print(json.dumps(result, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
