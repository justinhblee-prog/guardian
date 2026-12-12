#!/usr/bin/env python3
"""Select a DNS hostname that survives the app's Adblock/hosts rule semantics."""

from __future__ import annotations

import ipaddress
import re
import sys


DOMAIN_RE = re.compile(
    r"^(?=.{1,253}$)(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+"
    r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?$"
)
SUPPORTED_MODIFIERS = {"important", "all", "badfilter"}


def is_dns_hostname(value: str) -> bool:
    candidate = value.strip().rstrip(".").lower()
    if not DOMAIN_RE.fullmatch(candidate):
        return False
    try:
        ipaddress.ip_address(candidate)
    except ValueError:
        return True
    return False


def parent_domains(domain: str):
    candidate = domain
    while "." in candidate:
        yield candidate
        candidate = candidate.split(".", 1)[1]
    yield candidate


def extract_probe_domain(lines) -> str | None:
    blocked: list[str] = []
    important: list[str] = []
    allowed: set[str] = set()
    disabled_blocked: set[str] = set()
    disabled_important: set[str] = set()
    disabled_allowed: set[str] = set()

    def add_adblock(expression: str, destination: list[str] | set[str], kind: str) -> None:
        separator = expression.find("$")
        modifiers = (
            set()
            if separator < 0
            else {token.strip().lower() for token in expression[separator + 1 :].split(",")}
        )
        if modifiers - SUPPORTED_MODIFIERS:
            return
        host_expression = (expression if separator < 0 else expression[:separator]).strip().rstrip(".")
        if host_expression.endswith("^"):
            host = host_expression[:-1]
        elif "^" in host_expression:
            return
        else:
            host = host_expression
        if not is_dns_hostname(host):
            return
        domain = host.lower()
        if "badfilter" in modifiers:
            if kind == "allow":
                disabled_allowed.add(domain)
            elif kind == "important":
                disabled_important.add(domain)
            else:
                disabled_blocked.add(domain)
        else:
            destination.add(domain)

    for raw in lines:
        line = raw.removeprefix("\\ufeff").split("#", 1)[0].strip()
        if not line or line.startswith(("!", "[")):
            continue
        if line.startswith("@@||"):
            add_adblock(line[4:], allowed, "allow")
        elif line.startswith("||"):
            expression = line[2:]
            separator = expression.find("$")
            modifiers = (
                set()
                if separator < 0
                else {token.strip().lower() for token in expression[separator + 1 :].split(",")}
            )
            add_adblock(
                expression,
                important if "important" in modifiers else blocked,
                "important" if "important" in modifiers else "block",
            )
        else:
            fields = line.split()
            if len(fields) >= 2 and fields[0] in {"0.0.0.0", "127.0.0.1", "::", "::1"}:
                for host in fields[1:]:
                    if host.lower() != "localhost" and is_dns_hostname(host):
                        blocked.append(host.lower())

    blocked = [domain for domain in blocked if domain not in disabled_blocked]
    important = [domain for domain in important if domain not in disabled_important]
    allowed.difference_update(disabled_allowed)

    # DomainFilter checks important blocks before allows, then ordinary blocks.
    for domain in important:
        return domain
    for domain in blocked:
        if not any(parent in allowed for parent in parent_domains(domain)):
            return domain
    return None


if __name__ == "__main__":
    domain = extract_probe_domain(sys.stdin)
    if domain:
        print(domain)
