#!/usr/bin/env python3
"""Select a DNS probe hostname that FilterRuleParser will actually block."""

from __future__ import annotations

import ipaddress
import re
import sys

DOMAIN_RE = re.compile(
    r"^(?=.{1,253}$)(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+"
    r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$"
)
SUPPORTED_MODIFIERS = {"important", "all", "badfilter"}


def normalize(value: str) -> str | None:
    candidate = value.strip().rstrip(".").lower()
    if not DOMAIN_RE.fullmatch(candidate):
        return None
    try:
        ipaddress.ip_address(candidate)
    except ValueError:
        return candidate
    return None


def matches_domain_or_parent(domain: str, rules: set[str]) -> bool:
    candidate = domain
    while True:
        if candidate in rules:
            return True
        if "." not in candidate:
            return False
        candidate = candidate.split(".", 1)[1]


def extract_probe_domain(lines) -> str | None:
    blocked: set[str] = set()
    allowed: set[str] = set()
    important: set[str] = set()
    disabled_blocked: set[str] = set()
    disabled_important: set[str] = set()
    disabled_allowed: set[str] = set()
    candidates: list[str] = []

    for raw in lines:
        line = raw.removeprefix("\ufeff").split("#", 1)[0].strip()
        if not line or line.startswith(("!", "[")):
            continue
        lower = line.lower()
        if lower.startswith("@@||") or lower.startswith("||"):
            is_allow = lower.startswith("@@||")
            expression = line[4:] if is_allow else line[2:]
            separator = expression.find("$")
            modifiers = (
                set()
                if separator < 0
                else {token.strip().lower() for token in expression[separator + 1 :].split(",")}
            )
            if modifiers - SUPPORTED_MODIFIERS:
                continue
            host_expression = (expression if separator < 0 else expression[:separator]).strip().rstrip(".")
            if host_expression.endswith("^"):
                host = host_expression[:-1]
            elif "^" in host_expression:
                continue
            else:
                host = host_expression
            domain = normalize(host)
            if domain is None:
                continue
            is_important = "important" in modifiers
            is_badfilter = "badfilter" in modifiers
            if is_allow and is_badfilter:
                disabled_allowed.add(domain)
            elif is_allow:
                if not is_important:
                    allowed.add(domain)
            elif is_badfilter:
                (disabled_important if is_important else disabled_blocked).add(domain)
            elif is_important:
                important.add(domain)
                candidates.append(domain)
            else:
                blocked.add(domain)
                candidates.append(domain)
            continue

        fields = line.split()
        if len(fields) >= 2 and fields[0] in {"0.0.0.0", "127.0.0.1", "::", "::1"}:
            for host in fields[1:]:
                domain = normalize(host)
                if domain and domain != "localhost":
                    blocked.add(domain)
                    candidates.append(domain)

    blocked.difference_update(disabled_blocked)
    important.difference_update(disabled_important)
    allowed.difference_update(disabled_allowed)

    for domain in candidates:
        is_important = matches_domain_or_parent(domain, important)
        if is_important or (
            matches_domain_or_parent(domain, blocked)
            and not matches_domain_or_parent(domain, allowed)
        ):
            return domain
    return None


if __name__ == "__main__":
    result = extract_probe_domain(sys.stdin)
    if result:
        print(result)
