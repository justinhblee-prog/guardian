#!/usr/bin/env python3
"""Extract one DNS-safe blocking hostname from a raw Adblock/hosts filter."""

from __future__ import annotations

import ipaddress
import re
import sys


DOMAIN_RE = re.compile(
    r"^(?=.{1,253}$)(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\.)+"
    r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$"
)


def is_dns_hostname(value: str) -> bool:
    candidate = value.strip().rstrip(".")
    if not DOMAIN_RE.fullmatch(candidate):
        return False
    try:
        ipaddress.ip_address(candidate)
    except ValueError:
        return True
    return False


def extract_probe_domain(lines) -> str | None:
    for raw in lines:
        line = raw.removeprefix("\ufeff").split("#", 1)[0].strip()
        if not line or line.startswith(("!", "[")):
            continue
        if line.startswith("@@||"):
            continue
        if line.startswith("||"):
            expression = line[2:]
            separator = expression.find("$")
            modifiers = (
                set()
                if separator < 0
                else {token.strip().lower() for token in expression[separator + 1 :].split(",")}
            )
            # Match FilterRuleParser.adblockDomain exactly. Unsupported modifiers
            # are ignored by the app parser, and badfilter disables rather than blocks.
            if modifiers - {"important", "all"}:
                continue
            host_expression = (expression if separator < 0 else expression[:separator]).rstrip(".")
            if host_expression.endswith("^"):
                host = host_expression[:-1]
            elif "^" in host_expression:
                continue
            else:
                host = host_expression
            if is_dns_hostname(host):
                return host.lower()
            continue
        fields = line.split()
        if len(fields) >= 2 and fields[0] in {"0.0.0.0", "127.0.0.1", "::", "::1"}:
            for host in fields[1:]:
                if host.lower() != "localhost" and is_dns_hostname(host):
                    return host.lower()
    return None


if __name__ == "__main__":
    domain = extract_probe_domain(sys.stdin)
    if domain:
        print(domain)
