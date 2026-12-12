#!/usr/bin/env python3
"""Live preflight for the official HaGeZi Pro Hostlists Registry feed.

This verifies the public upstream is reachable and contains a substantial,
DNS-parser-compatible list before an Android build can be considered ready.
It does not assert that the app has downloaded or applied the profile.
"""
from __future__ import annotations

import re
import sys
import urllib.error
import urllib.request

URL = "https://adguardteam.github.io/HostlistsRegistry/assets/filter_48.txt"
MAX_BYTES = 50 * 1024 * 1024
MIN_RULES = 10_000
DOMAIN = re.compile(
    r"^\|\|([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+)\^(?:\$[a-z0-9_,-]+)?$",
    re.IGNORECASE,
)


def main() -> int:
    request = urllib.request.Request(
        URL,
        headers={"User-Agent": "Guardian-AdBlock-HaGeZi-Pro-Preflight/1.0"},
    )
    try:
        with urllib.request.urlopen(request, timeout=45) as response:
            status = response.status
            payload = response.read(MAX_BYTES + 1)
            final_url = response.geturl()
    except (OSError, urllib.error.URLError) as error:
        print(f"HaGeZi Pro upstream download failed: {error}", file=sys.stderr)
        return 1

    if status != 200:
        print(f"HaGeZi Pro upstream returned HTTP {status}", file=sys.stderr)
        return 1
    if not final_url.startswith("https://"):
        print(f"HaGeZi Pro redirected to a non-HTTPS URL: {final_url}", file=sys.stderr)
        return 1
    if not payload or len(payload) > MAX_BYTES:
        print(f"HaGeZi Pro payload size is invalid: {len(payload)} bytes", file=sys.stderr)
        return 1

    text = payload.decode("utf-8-sig", errors="strict")
    domains: set[str] = set()
    for raw_line in text.splitlines():
        line = raw_line.strip()
        match = DOMAIN.fullmatch(line)
        if match:
            domains.add(match.group(1).lower())

    if len(domains) < MIN_RULES:
        print(
            f"HaGeZi Pro parsed-domain count is too small: "
            f"{len(domains)} (minimum {MIN_RULES})",
            file=sys.stderr,
        )
        return 1
    if "doubleclick.net" not in domains:
        print("HaGeZi Pro is missing the expected DNS block sentinel doubleclick.net", file=sys.stderr)
        return 1

    print(
        "HaGeZi Pro upstream preflight passed: "
        f"HTTP {status}, {len(payload)} bytes, "
        f"{len(domains)} unique anchored DNS domains, "
        "doubleclick.net sentinel present."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
