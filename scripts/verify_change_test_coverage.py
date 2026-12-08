#!/usr/bin/env python3
"""Require changed production areas to carry changed automated regression coverage."""
from __future__ import annotations
import argparse
import subprocess
import sys
from pathlib import PurePosixPath


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", required=True)
    parser.add_argument("--head", default="HEAD")
    args = parser.parse_args()
    raw = subprocess.run(
        ["git", "diff", "--name-only", "--diff-filter=ACMRT", f"{args.base}...{args.head}"],
        check=True, capture_output=True, text=True,
    ).stdout
    changed = [x.strip() for x in raw.splitlines() if x.strip()]

    def is_test(path: str) -> bool:
        p = PurePosixPath(path)
        n = p.name.lower()
        return (
            "/src/test/" in path or "/src/androidtest/" in path
            or n.startswith(("test_", "tests_"))
            or n.endswith(("_test.py", ".spec.ts", ".test.ts", ".spec.js", ".test.js", ".spec.mjs", ".test.mjs"))
            or (path.startswith("scripts/verify_") and n.endswith((".sh", ".py")))
        )

    tests = [p for p in changed if is_test(p)]
    production = [
        p for p in changed
        if p.startswith(("android/app/src/main/", "server/", "shared/"))
        and not p.endswith((".md", ".txt"))
    ]
    missing: list[str] = []
    for source in production:
        if source.startswith("android/"):
            covered = any(
                p.startswith(("android/app/src/test/", "android/app/src/androidTest/", "scripts/verify_android_", "scripts/test_android_"))
                for p in tests
            )
        elif source.startswith("server/"):
            area = source.split("/")[1] if len(source.split("/")) > 1 else ""
            covered = any(
                (p.startswith(f"server/{area}/") and is_test(p))
                or p.startswith(("server/test/", "server/tests/"))
                for p in tests
            )
        else:
            covered = any(p.startswith(("android/app/src/test/", "server/", "scripts/verify_", "scripts/test_android_")) for p in tests)
        if not covered:
            missing.append(source)

    print(f"Changed files: {len(changed)}")
    print(f"Production files: {len(production)}")
    print(f"Changed verification files: {len(tests)}")
    for p in tests:
        print(f"  COVERAGE: {p}")
    if missing:
        print("FAIL: add/update automated regression coverage for:")
        for p in missing:
            print(f"  - {p}")
        return 1
    print("PASS: changed production areas include changed automated verification.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
