#!/usr/bin/env python3
"""Resolve Android Premium navigation across published and redesigned builds."""
from __future__ import annotations

import sys
import xml.etree.ElementTree as ET


def _root(hierarchy: str) -> ET.Element:
    try:
        return ET.fromstring(hierarchy)
    except ET.ParseError as exc:
        raise ValueError("Android UI hierarchy is not valid XML") from exc


def resolve_premium_entry(hierarchy: str) -> str:
    """Return a stable route for the Premium screen from a UIAutomator dump."""
    root = _root(hierarchy)
    # A nested Settings label may remain visible inside a detail page. Only
    # clickable, enabled navigation controls can identify a route; otherwise
    # the emulator can falsely accept the current page without changing tabs.
    descriptions = {
        node.attrib.get("content-desc", "").strip()
        for node in root.iter("node")
        if node.attrib.get("visible-to-user", "true") == "true"
        and node.attrib.get("enabled", "true") == "true"
        and node.attrib.get("clickable", "false") == "true"
    }
    # Legacy releases expose Premium as a direct bottom-navigation tab.
    for label in ("Premium", "프리미엄"):
        if label in descriptions:
            return "direct:" + label
    # Current releases expose Premium inside the Settings hierarchy.
    if "설정" in descriptions:
        return "settings"
    # Intermediate builds used a generic All Menu destination.
    if "전체 메뉴" in descriptions:
        return "all-menu"
    raise ValueError("No supported Premium or Settings navigation item is visible")


def resolve_premium_category(hierarchy: str) -> str:
    """Return a visible, actionable License/Premium Settings category."""
    root = _root(hierarchy)
    parents = {child: parent for parent in root.iter() for child in parent}
    candidates = ("라이선스 및 프리미엄", "라이선스 및 Premium", "PRO")
    for node in root.iter("node"):
        label = node.attrib.get("text", "").strip()
        if label not in candidates or node.attrib.get("visible-to-user", "true") != "true":
            continue
        parent = parents.get(node)
        while parent is not None:
            if (parent.attrib.get("visible-to-user", "true") == "true"
                and parent.attrib.get("enabled", "true") == "true"
                and parent.attrib.get("clickable", "false") == "true"):
                return label
            parent = parents.get(parent)
    raise ValueError("No visible clickable License/Premium category is present in Settings")


def resolve_settings_item(hierarchy: str, requested: str) -> str:
    """Resolve current or legacy labels for a Settings destination."""
    root = _root(hierarchy)
    aliases = {
        "일반": ("일반", "일반 설정"),
        # Published 0.7.45 uses "필터 관리" in the Full Menu index.
        # The current Settings workspace renamed this destination to "필터링".
        "필터링": ("필터링", "필터 관리", "필터 규칙"),
        "앱 제외 관리": ("앱 제외 관리", "앱 제외"),
        "필터 관리": ("필터 관리", "필터 규칙"),
    }
    candidates = aliases.get(requested, (requested,))
    visible = {
        value.strip()
        for node in root.iter("node")
        if node.attrib.get("visible-to-user", "true") == "true"
        for value in (node.attrib.get("text", ""), node.attrib.get("content-desc", ""))
        if value.strip()
    }
    for candidate in candidates:
        if candidate in visible:
            return candidate
    raise ValueError("No visible compatible Settings item for: " + requested)


def resolve_primary_navigation(hierarchy: str) -> str:
    """Identify the legacy or redesigned five-destination navigation in an APK."""
    root = _root(hierarchy)
    descriptions = {
        node.attrib.get("content-desc", "").strip()
        for node in root.iter("node")
        if node.attrib.get("visible-to-user", "true") == "true"
        and node.attrib.get("enabled", "true") == "true"
        and node.attrib.get("clickable", "false") == "true"
    }
    redesigned = {"홈", "보호", "앱 제외", "활동", "설정"}
    if redesigned.issubset(descriptions):
        return "redesigned"
    legacy_base = {"홈", "보호", "활동", "전체 메뉴"}
    if legacy_base.issubset(descriptions):
        if "Premium" in descriptions:
            return "legacy:Premium"
        if "프리미엄" in descriptions:
            return "legacy:프리미엄"
    raise ValueError("Current APK does not expose a supported five-destination navigation")


def resolve_dialog_dismiss_label(hierarchy: str) -> str:
    """Resolve the visible FAQ dialog button across localized Android builds."""
    root = _root(hierarchy)
    for label in ("확인", "닫기"):
        if any(
            node.attrib.get("class") == "android.widget.Button"
            and node.attrib.get("text", "").strip() == label
            and node.attrib.get("visible-to-user", "true") == "true"
            and node.attrib.get("enabled", "false") == "true"
            and node.attrib.get("clickable", "false") == "true"
            for node in root.iter("node")
        ):
            return label
    raise ValueError("No visible clickable FAQ dialog dismissal button is present")


def main() -> int:
    if len(sys.argv) not in (2, 3) or sys.argv[1] not in {"entry", "category", "settings-item", "navigation", "dismiss"}:
        print("usage: android_navigation_compat.py entry|category|settings-item|navigation|dismiss [title]", file=sys.stderr)
        return 2
    if sys.argv[1] == "settings-item" and len(sys.argv) != 3:
        print("settings-item requires a requested title", file=sys.stderr)
        return 2
    hierarchy = sys.stdin.read()
    try:
        if sys.argv[1] == "entry":
            value = resolve_premium_entry(hierarchy)
        elif sys.argv[1] == "category":
            value = resolve_premium_category(hierarchy)
        elif sys.argv[1] == "navigation":
            value = resolve_primary_navigation(hierarchy)
        elif sys.argv[1] == "dismiss":
            value = resolve_dialog_dismiss_label(hierarchy)
        else:
            value = resolve_settings_item(hierarchy, sys.argv[2])
    except ValueError as exc:
        print(str(exc), file=sys.stderr)
        return 1
    print(value)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
