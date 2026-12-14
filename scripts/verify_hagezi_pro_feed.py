#!/usr/bin/env python3
"""Live preflight for the official HaGeZi Pro Hostlists Registry feed.

Counts only DNS-domain rules the Android FilterRuleParser can safely apply.
This prevents a permissive CI regex from counting context-dependent rules that
the app intentionally ignores. It does not assert that the app has downloaded
or applied the profile.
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
    r"^\\|\\|(?P<domain>[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+)\\^?(?:\\$(?P<modifiers>[a-z0-9_,-]*))?$",
    re.IGNORECASE,
)
ANDROID_SUPPORTED_MODIFIERS = {"important", "all", "badfilter"}


def count_android_compatible_domains(text: str) -> tuple[int, int]:
    """Mirror FilterRuleParser's anchored-domain modifier and badfilter behavior.

    Returns (effective unique block domains, unsupported modifier rule lines).
    Context-restricted rules are intentionally excluded rather than broadened
    into unconditional DNS blocks.
    """
    blocked: set[str] = set()
    important_blocked: set[str] = set()
    disabled_blocked: set[str] = set()
    disabled_important_blocked: set[str] = set()
    unsupported_modifier_lines = 0

    for raw_line in text.splitlines():
        line = raw_line.split("#", 1)[0].strip()
        if not line or line.startswith(("!", "[")):
            continue
        match = DOMAIN.fullmatch(line)
        if not match:
            continue

        modifiers = [
            token for token in (match.group("modifiers") or "").split(",")
            if token
        ]
        normalized_modifiers = {token.lower() for token in modifiers}
        if normalized_modifiers - ANDROID_SUPPORTED_MODIFIERS:
            unsupported_modifier_lines += 1
            continue

        domain = match.group("domain").lower()
        is_important = "important" in normalized_modifiers
        if "badfilter" in normalized_modifiers:
            if is_important:
                disabled_important_blocked.add(domain)
            else:
                disabled_blocked.add(domain)
        elif is_important:
            important_blocked.add(domain)
        else:
            blocked.add(domain)

    blocked.difference_update(disabled_blocked)
    important_blocked.difference_update(disabled_important_blocked)
    return len(blocked) + len(important_blocked), unsupported_modifier_lines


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
    compatible_domains, unsupported_modifier_lines = count_android_compatible_domains(text)
    if compatible_domains < MIN_RULES:
        print(
            "HaGeZi Pro Android-compatible DNS-domain count is too small: "
            f"{compatible_domains} (minimum {MIN_RULES}); "
            f"unsupported modifier lines={unsupported_modifier_lines}",
            file=sys.stderr,
        )
        return 1
    print(
        "HaGeZi Pro upstream preflight passed: "
        f"HTTP {status}, {len(payload)} bytes, "
        f"{compatible_domains} unique Android-compatible DNS domains, "
        f"{unsupported_modifier_lines} unsupported modifier lines."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
