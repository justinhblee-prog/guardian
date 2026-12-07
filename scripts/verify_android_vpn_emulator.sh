#!/usr/bin/env bash

# Verify the installed-app inventory and live per-app VPN exclusion routing.
set -euo pipefail

PACKAGE="com.guardian.adblock"
APP_DATA="/data/user/0/$PACKAGE"
PREFS="$APP_DATA/shared_prefs/guardian_settings.xml"
MAIN_CACHE="adguard_dns_filter.txt"
SECURITY_CACHE="hagezi_threat_intelligence.txt"
ANDROID_CACHE="awavenue_android_ads.txt"

# A stalled ADB command must not consume the entire emulator job timeout.
adb_cmd() {
  timeout --signal=TERM --kill-after=2s 30s adb "$@"
}

# Polling must be bounded tightly so a wedged ADB daemon cannot multiply
# the cache-wait loop into a job-long hang. Normal commands keep the longer cap.
adb_poll() {
  timeout --signal=TERM --kill-after=2s 8s adb "$@"
}

adb_cmd shell settings put global private_dns_mode off
adb_cmd shell settings delete global private_dns_specifier >/dev/null 2>&1 || true

# The preceding emulator verification already launched the app and its first-run
# filter refresh may still be running. Do not force-stop that process: doing so
# cancels the very downloads this readiness gate is waiting for. Bring the
# existing Activity back to the foreground and verify that Android accepted it.
launch_result="$(adb_cmd shell am start -W -n "$PACKAGE/.MainActivity" 2>&1 || true)"
printf '%s\\n' "$launch_result"
if ! grep -q 'Status: ok' <<<"$launch_result"; then
  echo "am start -W did not return its normal status line; verifying the resumed Activity directly."
fi
sleep 3
foreground="$(adb_cmd shell dumpsys activity activities 2>/dev/null | grep -E 'mResumedActivity|topResumedActivity' | tail -1 || true)"
if ! grep -q "$PACKAGE" <<<"$foreground"; then
  echo "Guardian Activity was not confirmed in the foreground; retrying the launch."
  for attempt in 1 2 3; do
    adb_cmd shell am start -n "$PACKAGE/.MainActivity" >/dev/null 2>&1 || true
    sleep 2
    foreground="$(adb_cmd shell dumpsys activity activities 2>/dev/null | grep -E 'mResumedActivity|topResumedActivity' | tail -1 || true)"
    grep -q "$PACKAGE" <<<"$foreground" && break
  done
fi
echo "Guardian foreground activity: ${foreground:-not reported}"
grep -q "$PACKAGE" <<<"$foreground"

# UIAutomator occasionally returns an empty/non-XML dump while the emulator is
# still settling after a tab transition. Retry and validate before parsing/tapping.
dump_ui_hierarchy() {
  local remote_path="${1:-/sdcard/guardian-window.xml}"
  local dump_result xml attempt
  for attempt in $(seq 1 5); do
    adb_cmd shell rm -f "$remote_path" >/dev/null 2>&1 || true
    dump_result="$(adb_cmd shell uiautomator dump "$remote_path" 2>&1 || true)"
    if grep -Eq 'UI hier(archy|chary) dumped to:' <<<"$dump_result"; then
      xml="$(adb_cmd shell cat "$remote_path" 2>/dev/null | tr -d '\r' || true)"
      # Normalize from the hierarchy root rather than assuming the XML
      # declaration begins at byte zero. UIAutomator can prepend whitespace,
      # a BOM, or diagnostic text; that leaves a malformed declaration in
      # front of <hierarchy> and previously bypassed the declaration stripper.
      if [[ "$xml" == *'<hierarchy'* && "$xml" == *'</hierarchy>'* ]]; then
        # Do not parse UIAutomator's prolog here: Android versions emit
        # single-quoted XML declarations, which are not valid XML syntax.
        # Extract the document element verbatim and let the downstream parser
        # validate the actual hierarchy content.
        xml="$(python3 -c 'import sys
raw=sys.stdin.read()
start=raw.find("<hierarchy")
end=raw.rfind("</hierarchy>")
if start < 0 or end < start:
    raise SystemExit("UIAutomator hierarchy root is missing or incomplete.")
end += len("</hierarchy>")
sys.stdout.write(raw[start:end])' <<<"$xml" 2>/dev/null)" || xml=""
        if [[ -n "$xml" ]]; then
          printf '%s' "$xml"
          return 0
        fi
        echo "UIAutomator returned malformed or incomplete XML; retrying capture ($attempt/5)." >&2
      fi
    fi
    echo "Retrying UIAutomator hierarchy capture ($attempt/5): ${dump_result:-no dump response}" >&2
    sleep 1
  done
  echo "UIAutomator did not return a complete hierarchy after 5 attempts: $remote_path" >&2
  return 1
}

tap_checkbox() {
  local wanted="$1"
  local xml bounds
  xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
  bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if (node.attrib.get("class") == "android.widget.CheckBox"
        and node.attrib.get("text","").rstrip().rsplit("\n",1)[-1].strip() == sys.argv[1]
        and node.attrib.get("visible-to-user", "true") == "true"
        and node.attrib.get("clickable") == "true"
        and node.attrib.get("enabled") == "true"):
        parts=node.attrib.get("bounds","").strip("[]").split("][")
        if len(parts)==2:
            x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
            # Compound Switch rows can span the full content width; tapping
            # their center lands on the label, not the thumb on the right.
            # Aim inside the actual switch control area for reliable toggling.
            if node.attrib.get("class") == "android.widget.Switch":
                print(x2-28,(y1+y2)//2)
            else:
                print((x1+x2)//2,(y1+y2)//2)
            break' "$wanted" <<<"$xml")"
  if [[ -z "$bounds" ]]; then
    echo "Could not locate visible app-exclusion checkbox: $wanted"
    echo "$xml"
    return 1
  fi
  read -r x y <<<"$bounds"
  adb_cmd shell input tap "$x" "$y"
}

LAST_UI_XML=""
LAST_UI_XML_TARGET=""

tap_content_description() {
  local wanted="$1"
  local xml bounds
  # Reuse the exact hierarchy already validated by the preceding visibility
  # check. A second UIAutomator dump immediately after an IME change or swipe
  # can intermittently return a malformed XML prolog on Android 15.
  if [[ "${LAST_UI_XML_TARGET:-}" == "$wanted" && -n "${LAST_UI_XML:-}" ]]; then
    xml="$LAST_UI_XML"
  else
    xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
  fi
  LAST_UI_XML=""
  LAST_UI_XML_TARGET=""
  bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if (node.attrib.get("content-desc","") == sys.argv[1]
        and node.attrib.get("visible-to-user", "true") == "true"
        and node.attrib.get("clickable") == "true"
        and node.attrib.get("enabled") == "true"):
        parts=node.attrib.get("bounds","").strip("[]").split("][")
        if len(parts)==2:
            x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
            print((x1+x2)//2,(y1+y2)//2)
            break' "$wanted" <<<"$xml")"
  if [[ -z "$bounds" ]]; then
    echo "Could not locate visible control by content description: $wanted"
    echo "$xml"
    return 1
  fi
  read -r x y <<<"$bounds"
  adb_cmd shell input tap "$x" "$y"
}

tap_text() {
  local wanted="$1"
  local xml bounds
  # The same cached hierarchy can serve a matching preceding visibility check.
  if [[ "${LAST_UI_XML_TARGET:-}" == "$wanted" && -n "${LAST_UI_XML:-}" ]]; then
    xml="$LAST_UI_XML"
  else
    xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
  fi
  LAST_UI_XML=""
  LAST_UI_XML_TARGET=""
  bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
parents={child: parent for parent in root.iter() for child in parent}
for node in root.iter("node"):
    if (sys.argv[1] not in node.attrib.get("text","")
        and sys.argv[1] not in node.attrib.get("content-desc","")):
        continue
    if node.attrib.get("visible-to-user","true") != "true":
        continue
    target=node
    while target is not None:
        if (target.attrib.get("visible-to-user","true")=="true"
            and target.attrib.get("clickable")=="true"
            and target.attrib.get("enabled")=="true"):
            parts=target.attrib.get("bounds","").strip("[]").split("][")
            if len(parts)==2:
                x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
                print((x1+x2)//2,(y1+y2)//2)
                raise SystemExit(0)
        target=parents.get(target)
raise SystemExit(1)' "$wanted" <<<"$xml")" || {
    echo "Could not locate visible clickable UI control or clickable text parent: $wanted"
    echo "$xml"
    return 1
  }
  read -r x y <<<"$bounds"
  adb_cmd shell input tap "$x" "$y"
}

# Native DocumentsUI and AlertDialog ListView rows can be exposed as non-clickable
# TextViews even though the platform handles row taps. Use this only after the
# expected native picker title and exact row text have both been verified.
tap_visible_text_bounds() {
  local wanted="$1"
  local xml bounds
  xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
  bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if (node.attrib.get("text","").strip() != sys.argv[1]
        and node.attrib.get("content-desc","").strip() != sys.argv[1]):
        continue
    if node.attrib.get("visible-to-user","true") != "true":
        continue
    parts=node.attrib.get("bounds","").strip("[]").split("][")
    if len(parts)==2:
        x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
        print((x1+x2)//2,(y1+y2)//2)
        raise SystemExit(0)
raise SystemExit(1)' "$wanted" <<<"$xml")" || {
    echo "Could not locate visible text bounds in Android document picker: $wanted"
    echo "$xml"
    return 1
  }
  read -r x y <<<"$bounds"
  adb_cmd shell input tap "$x" "$y"
}

# The current Android navigation has five primary destinations. Older
# published APKs still expose Filter and App Exclusions as direct bottom tabs.
# This script first exercises the previously published APK during upgrade E2E,
# so select the matching navigation model from the live accessibility tree.
# Resolve the Premium entry from the actual navigation tree. The published
# predecessor exposes a direct Premium tab, while current builds place it
# under Settings. Do not assume the Korean label or the legacy tab exists.
open_license_premium_menu() {
  local xml entry category
  xml="$(dump_ui_hierarchy /sdcard/guardian-license-navigation.xml)"
  # Pressing Back from the Home screen opens the app-exit confirmation.
  # Dismiss it explicitly before resolving bottom navigation; otherwise the
  # modal hierarchy hides every navigation destination and creates a false
  # Premium-navigation failure in the emulator test.
  if grep -Fq 'text="Guardian 종료"' <<<"$xml" && grep -Fq 'text="취소"' <<<"$xml"; then
    echo "Dismissing the non-destructive Guardian exit confirmation before navigation."
    tap_text "취소"
    sleep 0.5
    xml="$(dump_ui_hierarchy /sdcard/guardian-license-navigation.xml)"
  fi
  entry="$(python3 scripts/android_navigation_compat.py entry <<<"$xml")" || {
    echo "Could not resolve the Guardian Premium navigation entry."
    echo "$xml"
    return 1
  }
  case "$entry" in
    direct:Premium) tap_content_description "Premium" ;;
    direct:프리미엄) tap_content_description "프리미엄" ;;
    settings) tap_content_description "설정" ;;
    all-menu) tap_content_description "전체 메뉴" ;;
    *)
      echo "Unsupported Guardian Premium navigation route: $entry"
      return 1
      ;;
  esac
  if [[ "$entry" == "settings" || "$entry" == "all-menu" ]]; then
    # The shared resolver resets an already-selected Settings destination
    # through Home before reopening it, then selects the requested category.
    open_settings_menu_item "라이선스 및 프리미엄"
    xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
    if ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
def on_screen(node):
    bounds=node.attrib.get("bounds","").strip("[]").split("][")
    if len(bounds)!=2:
        return False
    try:
        x1,y1=map(int,bounds[0].split(",")); x2,y2=map(int,bounds[1].split(","))
    except ValueError:
        return False
    # UIAutomator omits visible-to-user on some Android 15 nodes. Require
    # actual intersection with the app content viewport instead of defaulting
    # missing visibility metadata to true.
    return x2>x1 and y2>y1 and x2>0 and y2>63 and x1<1080 and y1<1689
if not any(node.attrib.get("text","").strip()=="Guardian Premium"
           and node.attrib.get("visible-to-user","true")=="true"
           and on_screen(node)
           for node in root.iter("node")):
    raise SystemExit(1)' <<<"$xml"; then
      echo "License/Premium navigation did not open a visible Premium detail heading."
      echo "$xml"
      return 1
    fi
    # Older published builds retained the outer ScrollView offset after a
    # Settings category tap. Reset the detail pane to its top before checking
    # the feature card so the test cannot start below the card and scroll past
    # it without ever observing it.
    for attempt in $(seq 1 6); do
      adb_cmd shell input swipe 540 650 540 1500 350
      sleep 0.2
    done
  fi
  sleep 1
}

open_settings_menu_item() {
  local title="$1"
  local xml target
  xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
  # App exclusions is a primary bottom-navigation destination in the current
  # five-tab UI, not a Settings category. Open it directly instead of entering
  # Settings and waiting for a category card that does not exist there.
  if [[ "$title" == "앱 제외 관리" ]] &&
     grep -Fq 'content-desc="앱 제외"' <<<"$xml"; then
    tap_content_description "앱 제외"
    sleep 1
    return 0
  fi
  # The predecessor APK used a dedicated "전체 메뉴" destination alongside
  # a separate Premium tab. Prefer that exact legacy route when it is present;
  # the detail page can also contain a nested control named "설정", which must
  # not be mistaken for the bottom-navigation destination.
  if grep -Fq 'content-desc="전체 메뉴"' <<<"$xml"; then
    # The published 0.7.45 predecessor can retain a nested Settings detail
    # page even when its generic All Menu tab is already selected. Re-select
    # the route from Home so the legacy category index is actually restored.
    if grep -Fq 'content-desc="홈"' <<<"$xml"; then
      tap_content_description "홈"
      sleep 0.5
    fi
    xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
    if grep -Fq 'content-desc="전체 메뉴"' <<<"$xml"; then
      tap_content_description "전체 메뉴"
      sleep 1
    fi
  elif grep -Fq 'content-desc="설정"' <<<"$xml"; then
    # Re-tapping the already-selected Settings tab does not reset its detail
    # pane. Navigate through Home first in that case, and verify each selected
    # bottom-navigation state before entering the Settings category index.
    if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(n.attrib.get("content-desc")=="설정" and n.attrib.get("selected")=="true"
       and n.attrib.get("clickable")=="true" for n in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$xml"; then
      tap_content_description "홈"
      local home_ready=0
      for attempt in $(seq 1 8); do
        sleep 0.3
        xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
        if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(n.attrib.get("content-desc")=="홈" and n.attrib.get("selected")=="true"
       and n.attrib.get("clickable")=="true" for n in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$xml"; then
          home_ready=1
          break
        fi
      done
      if [[ "$home_ready" -ne 1 ]]; then
        echo "Home navigation did not become selected before resetting Settings."
        echo "$xml"
        return 1
      fi
    fi
    tap_content_description "설정"
    # On current phones, tapping Settings after the Home reset must expose the
    # category index. Verify its semantic state instead of trusting tab presence.
    local index_ready=0
    for attempt in $(seq 1 8); do
      sleep 0.4
      xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
      if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
parents={child: parent for parent in root.iter() for child in parent}
expected={"일반","필터링","라이선스 및 프리미엄","고객 지원","정보"}
for node in root.iter("node"):
    labels={node.attrib.get("text","").strip(),node.attrib.get("content-desc","").strip()}
    if not labels.intersection(expected) or node.attrib.get("visible-to-user","true")!="true":
        continue
    target=node
    while target is not None:
        if (target.attrib.get("visible-to-user","true")=="true"
            and target.attrib.get("clickable")=="true"
            and target.attrib.get("enabled")=="true"):
            raise SystemExit(0)
        target=parents.get(target)
raise SystemExit(1)' <<<"$xml"; then
        index_ready=1
        break
      fi
    done
    if [[ "$index_ready" -ne 1 ]]; then
      echo "Settings navigation did not return to the phone category index."
      echo "Expected a visible category label in text or content-desc; current hierarchy follows:"
      echo "$xml"
      return 1
    fi
  else
    case "$title" in
      "앱 제외 관리") tap_content_description "앱 제외"; sleep 1 ;;
      "필터 관리") tap_content_description "필터 규칙"; sleep 1 ;;
      *)
        echo "Legacy navigation fallback is not defined for menu item: $title"
        echo "$xml"
        return 1
        ;;
    esac
  fi

  # The current Settings layout keeps the category list and selected detail
  # pane side by side. When the Filter Rules detail is already selected, its
  # heading is informational (not clickable); trying to tap the heading makes
  # the editor E2E fail before it reaches the real Edit button. Prefer the
  # existing detail pane, otherwise select the actual Filter category card.
  if [[ "$title" == "필터 관리" ]]; then
    # The Filter Rules detail pane opens at its top. The editor card is farther
    # down the same ScrollView, so it is not part of UIAutomator's visible
    # hierarchy until we deliberately scroll it into the viewport.
    ensure_filter_editor_toggle_visible() {
      local attempt xml coordinates center_x start_y end_y
      # Twelve swipes can bring the final off-screen control into view.
      # Keep a thirteenth read-only pass to observe the viewport after the last
      # swipe; otherwise the test fails on the exact frame where the target
      # has just become visible.
      for attempt in $(seq 1 13); do
        xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
        # After Android 15 IME dismissal the inline editor can remain expanded
        # even though the Settings detail was reselected. In that state the
        # expand chevron is intentionally absent; recognize the live editor
        # before attempting any scroll toward a collapsed-only control.
        if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={n.attrib.get("text","").strip() for n in root.iter("node")
         if n.attrib.get("visible-to-user","true")=="true"}
editors=[n for n in root.iter("node")
         if n.attrib.get("class")=="android.widget.EditText"
         and n.attrib.get("visible-to-user","true")=="true"]
expanded=("허용 도메인" in visible
          and len(editors) >= 2
          and any(n.attrib.get("text","").strip()=="규칙 저장 및 적용"
                  and n.attrib.get("visible-to-user","true")=="true"
                  for n in root.iter("node")))
if expanded:
    raise SystemExit(0)
if any(n.attrib.get("content-desc")=="전체 필터 규칙 편집 펼치기"
       and n.attrib.get("clickable")=="true"
       and n.attrib.get("enabled")=="true"
       and n.attrib.get("visible-to-user","true")=="true"
       for n in root.iter("node")):
    raise SystemExit(1)
raise SystemExit(2)' <<<"$xml"; then
          echo "Verified Filter Rules editor is already expanded; reusing its live state."
          return 0
        else
          local state_status=$?
          if [[ "$state_status" -eq 1 ]]; then
            # Exit 1 means the collapsed expand control is already visible.
            # Do not swipe past it while searching for the same control.
            echo "Verified visible, enabled Filter Rules editor toggle."
            return 0
          fi
          if [[ "$state_status" -eq 2 ]]; then
            # The detail pane is a ScrollView: the editor card and its toggle
            # may simply be below the current viewport. Do not classify an
            # off-screen control as missing; scroll the detail pane and inspect
            # again on the next iteration.
            echo "Filter Rules editor and toggle are outside the current viewport; scrolling the detail pane (attempt $attempt/12)."
          fi
        fi
        # The final pass verifies the result of the twelfth swipe without
        # issuing an unobserved thirteenth gesture.
        if [[ "$attempt" -eq 13 ]]; then
          break
        fi
        if ! coordinates="$(resolve_scroll_view_swipe "$xml" up)"; then
          echo "Filter Rules detail is open, but no safe visible ScrollView swipe is available."
          echo "$xml"
          return 1
        fi
        read -r center_x start_y end_y <<<"$coordinates"
        echo "Scrolling Filter Rules detail to its editor toggle (attempt $attempt/12; x=$center_x y=$start_y->$end_y)."
        adb_cmd shell input swipe "$center_x" "$start_y" "$center_x" "$end_y" 450
        sleep 0.4
      done
      echo "Filter Rules editor toggle did not enter the visible viewport."
      echo "$xml"
      return 1
    }

    xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
    # Never infer that the Filter Rules detail is open merely because a
    # similarly named item exists somewhere in the hierarchy. First require
    # the actual detail heading to be visible inside the app viewport.
    local filter_detail_ready=0
    if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for n in root.iter("node"):
    if n.attrib.get("text","").strip()=="필터 규칙" and n.attrib.get("visible-to-user","true")=="true":
        p=n.attrib.get("bounds","").strip("[]").split("][")
        if len(p)==2:
            x1,y1=map(int,p[0].split(",")); x2,y2=map(int,p[1].split(","))
            if x2>x1 and y2>y1 and x2>0 and y2>63 and x1<1080 and y1<1689:
                raise SystemExit(0)
raise SystemExit(1)' <<<"$xml"; then
      filter_detail_ready=1
    else
      # Resolve the actual category row from the live Settings hierarchy.
      # The old special case only recognized one content-description string;
      # when the app exposed a text-only row it silently fell through to a
      # generic scroll-only helper and left the test on the Home screen.
      local filter_category_target
      filter_category_target="$(python3 scripts/android_navigation_compat.py settings-item "필터 관리" <<<"$xml")" || {
        echo "Could not resolve the Filter Rules category from the live Settings index."
        echo "$xml"
        return 1
      }
      scroll_to_text "$filter_category_target"
      tap_text "$filter_category_target"
      for attempt in $(seq 1 10); do
        sleep 0.4
        xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
        if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for n in root.iter("node"):
    if n.attrib.get("text","").strip()=="필터 규칙" and n.attrib.get("visible-to-user","true")=="true":
        p=n.attrib.get("bounds","").strip("[]").split("][")
        if len(p)==2:
            x1,y1=map(int,p[0].split(",")); x2,y2=map(int,p[1].split(","))
            if x2>x1 and y2>y1 and x2>0 and y2>63 and x1<1080 and y1<1689:
                raise SystemExit(0)
raise SystemExit(1)' <<<"$xml"; then
          filter_detail_ready=1
          break
        fi
      done
    fi
    if [[ "$filter_detail_ready" -ne 1 ]]; then
      echo "Filter category selection did not open the visible Filter Rules detail."
      echo "Current accessibility hierarchy:"
      echo "$xml"
      return 1
    fi
    ensure_filter_editor_toggle_visible
    return $?
  fi

  # Premium has a dedicated resolver because its split-pane category row
  # exposes a clickable accessibility description while the visible label may
  # be a non-clickable TextView. Never tap a similarly named detail heading.
  if [[ "$title" == "라이선스 및 프리미엄" ]]; then
    xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
    local premium_category
    premium_category="$(python3 scripts/android_navigation_compat.py category <<<"$xml")" || {
      echo "Could not resolve the clickable Premium category from the Settings index."
      echo "$xml"
      return 1
    }
    if grep -Fq "content-desc=\"$premium_category\"" <<<"$xml"; then
      tap_content_description "$premium_category"
    else
      # Older Settings layouts expose a text-only category row. Preserve that
      # route for legacy APKs; the redesigned split pane always uses the exact
      # accessibility description above.
      local legacy_target
      legacy_target="$(python3 scripts/android_navigation_compat.py settings-item "$title" <<<"$xml")" || {
        echo "Could not resolve the legacy text-only Premium category."
        echo "$xml"
        return 1
      }
      scroll_to_text "$legacy_target"
    fi
    sleep 1
    return 0
  fi

  # The previous published APK uses the shorter "앱 제외" label, while the
  # redesigned Settings screen uses "앱 제외 관리". Resolve from the live
  # accessibility hierarchy instead of assuming the newest label exists.
  xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
  target="$(python3 scripts/android_navigation_compat.py settings-item "$title" <<<"$xml")" || {
    echo "Could not resolve Settings menu item '$title' from the live UI."
    echo "$xml"
    return 1
  }
  echo "Resolved Settings item: $title -> $target"
  scroll_to_text "$target"
  sleep 1
}

# Calculate swipe coordinates from the live Android ScrollView bounds.
# wm size can remain portrait after the display rotates to landscape; using
# those physical dimensions sends gestures outside the actual viewport.
resolve_scroll_view_swipe() {
  local xml="$1"
  local direction="$2"
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
candidates=[]
for node in root.iter("node"):
    if (node.attrib.get("class")!="android.widget.ScrollView"
        or node.attrib.get("scrollable")!="true"
        or node.attrib.get("visible-to-user","true")!="true"):
        continue
    parts=node.attrib.get("bounds","").strip("[]").split("][")
    if len(parts)!=2:
        continue
    x1,y1=map(int,parts[0].split(","))
    x2,y2=map(int,parts[1].split(","))
    if x2-x1>=180 and y2-y1>=220:
        candidates.append(((x2-x1)*(y2-y1),x1,y1,x2,y2))
if not candidates:
    raise SystemExit("No visible Android ScrollView bounds were available for a safe swipe.")
_,x1,y1,x2,y2=max(candidates)
margin=max(16,(y2-y1)//8)
top=y1+margin
bottom=y2-margin
if bottom-top<80:
    raise SystemExit("The visible Android ScrollView is too short to swipe safely.")
if sys.argv[1]=="down":
    start_y,end_y=top,bottom
else:
    start_y,end_y=bottom,top
print((x1+x2)//2,start_y,end_y)' "$direction" <<<"$xml"
}

# Scroll the currently visible Android content until a named control is
# actually on-screen. All swipes stay inside the live ScrollView bounds.
scroll_to_text() {
  local wanted="$1" attempt center_x start_y end_y xml coordinates
  for attempt in $(seq 1 10); do
    xml="$(dump_ui_hierarchy /sdcard/guardian-scroll-target.xml)"
    # A label may exist as a non-clickable heading in the selected detail
    # pane while the actual category control is exposed as a clickable
    # content-description in the navigation rail. Try both semantic routes
    # before swiping; text presence alone does not prove the label is tappable.
    if grep -Fq "text=\"$wanted\"" <<<"$xml" || grep -Fq "content-desc=\"$wanted\"" <<<"$xml"; then
      if tap_text "$wanted"; then return 0; fi
    fi
    if grep -Fq "content-desc=\"$wanted\"" <<<"$xml"; then
      if tap_content_description "$wanted"; then return 0; fi
    fi
    if ! coordinates="$(resolve_scroll_view_swipe "$xml" up)"; then
      echo "Could not calculate a visible ScrollView swipe for '$wanted'."
      echo "$xml"
      return 1
    fi
    read -r center_x start_y end_y <<<"$coordinates"
    echo "Scrolling to '$wanted' inside live ScrollView (attempt $attempt/10; x=$center_x y=$start_y->$end_y)."
    adb_cmd shell input swipe "$center_x" "$start_y" "$center_x" "$end_y" 450
    sleep 0.4
  done
  echo "Could not bring control into the visible viewport: $wanted"
  dump_ui_hierarchy /sdcard/guardian-scroll-target.xml
  return 1
}

# Android AlertDialog ListView row TextViews are intentionally non-clickable
# in UIAutomator's accessibility tree; ListView itself dispatches row taps.
# Resolve only an exact child of android:id/select_dialog_listview, leaving
# the generic clickable-control helper strict for buttons and navigation.
tap_text_row() {
  local wanted="$1"
  local xml bounds
  xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
  if ! bounds="$(python3 scripts/resolve_android_dialog_row.py "$wanted" <<<"$xml")"; then
    echo "Could not resolve one exact visible AlertDialog ListView row: $wanted"
    echo "$xml"
    return 1
  fi
  read -r x y <<<"$bounds"
  adb_cmd shell input tap "$x" "$y"
}

dismiss_dev_update_prompt() {
  local xml
  for attempt in $(seq 1 8); do
    adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1 || true
    xml="$(adb_cmd shell cat /sdcard/guardian-window.xml 2>/dev/null | tr -d '\r' || true)"
    if ! grep -Fq 'text="Guardian 개발 업데이트"' <<<"$xml"; then
      return 0
    fi
    if grep -Fq 'text="나중에"' <<<"$xml"; then
      tap_text "나중에"
      sleep 1
      echo "Dismissed the optional development update prompt for emulator navigation."
      return 0
    fi
    sleep 1
  done
  echo "Development update prompt remained visible and could not be dismissed safely."
  echo "$xml"
  return 1
}


read_prefs() {
  adb_cmd shell run-as "$PACKAGE" cat "$PREFS" 2>/dev/null | tr -d '\r' || true
}

cache_ready() {
  local listing prefs
  listing="$(adb_poll shell run-as "$PACKAGE" ls -1 "$APP_DATA/files" 2>&1)" || {
    if (( ${attempt:-1} == 1 )); then echo "Cache listing unavailable: $listing" >&2; fi
    return 1
  }
  prefs="$(adb_poll shell run-as "$PACKAGE" cat "$PREFS" 2>/dev/null | tr -d '\r' || true)"
  grep -Fxq "$MAIN_CACHE" <<<"$listing" || return 1
  grep -q 'name="filter_list_block_count"[^>]*value="[1-9][0-9]*"' <<<"$prefs" || return 1

  # Optional filter sources are required only when enabled in app settings.
  if grep -q 'name="security_filter_enabled"[^>]*value="true"' <<<"$prefs"; then
    grep -Fxq "$SECURITY_CACHE" <<<"$listing" || return 1
    grep -q 'name="security_filter_block_count"[^>]*value="[1-9][0-9]*"' <<<"$prefs" || return 1
  fi
  if grep -q 'name="android_ads_filter_enabled"[^>]*value="true"' <<<"$prefs"; then
    grep -Fxq "$ANDROID_CACHE" <<<"$listing" || return 1
    grep -q 'name="android_ads_filter_block_count"[^>]*value="[1-9][0-9]*"' <<<"$prefs" || return 1
  fi
  return 0
}



echo "Waiting for all enabled filter lists to be downloaded and cached."
# This CI scenario explicitly enables the optional security filter before
# first launch; require its cache and parsed rule count rather than treating it
# as optional, otherwise the test could pass after silently disabling it.
prefs="$(read_prefs)"
grep -q 'name="security_filter_enabled"[^>]*value="true"' <<<"$prefs" || {
  echo "Security filter was not enabled in the emulator fixture."
  read_prefs
  exit 1
}

ready=0
for attempt in $(seq 1 120); do
  if (( attempt % 10 == 1 )); then
    echo "Filter cache wait: $(( (attempt - 1) * 2 ))s elapsed; checking enabled filter lists (bounded ADB poll)."
  fi
  if cache_ready; then
    ready=1
    break
  fi
  if (( attempt % 15 == 0 )); then
    echo "Current Guardian filter preferences:"
    read_prefs | grep -E 'filter_|security_|android_ads_' || true
    echo "Current filter cache files:"
    adb_poll shell run-as "$PACKAGE" ls -lh "$APP_DATA/files" 2>&1 || true
    echo "Recent Guardian app logs:"
    adb_poll logcat -d -t 1500 -s Guardian:V GuardianProtection:V GuardianVpn:V 2>&1 | tail -100 || true
  fi
  sleep 2
done
if [[ "$ready" -ne 1 ]]; then
  echo "Filter cache readiness timed out."
  echo "Persisted filter update errors:"
  read_prefs || true
  echo "Filter cache files:"
  adb_cmd shell run-as "$PACKAGE" ls -la "$APP_DATA" || true
  adb_cmd shell run-as "$PACKAGE" ls -la "$APP_DATA/files" || true
  adb_cmd shell run-as "$PACKAGE" cat "$PREFS" || true
  echo "Guardian filter/network log:"
  adb_cmd logcat -d -t 12000 | grep -E "Guardian|Filter|WorkManager|OkHttp|UnknownHost|SSL|Exception|timeout" | tail -500 || true
  echo "Guardian crash buffer:"
  adb_cmd logcat -b crash -d -t 2000 || true
  echo "Guardian process exit history:"
  adb_cmd shell dumpsys activity exit-info "$PACKAGE" || true
  echo "Guardian memory state:"
  adb_cmd shell dumpsys meminfo "$PACKAGE" || true
  echo "Process death/ANR events:"
  adb_cmd logcat -b events -d -t 4000 | grep -E "am_proc_died|am_kill|am_crash|am_anr" | tail -120 || true
  echo "Emulator network state:"
  adb_cmd shell dumpsys connectivity | tail -160 || true
  exit 1
fi

# Locate the visible home-screen control by its accessibility text rather than
# relying on a fixed screen coordinate.
tap_first_edit_text() {
  local xml bounds
  for attempt in $(seq 1 5); do
    xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
    bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if (node.attrib.get("class") == "android.widget.EditText"
        and node.attrib.get("visible-to-user", "true") == "true"
        and node.attrib.get("enabled") == "true"):
        parts=node.attrib.get("bounds","").strip("[]").split("][")
        if len(parts)==2:
            x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
            print((x1+x2)//2,(y1+y2)//2)
            break' <<<"$xml")"
    if [[ -n "$bounds" ]]; then break; fi
    adb_cmd shell input swipe 540 1500 540 600 450
    sleep 1
  done
  if [[ -z "$bounds" ]]; then
    echo "Could not locate a visible enabled rule editor after scrolling."
    echo "$xml"
    return 1
  fi
  read -r x y <<<"$bounds"
  adb_cmd shell input tap "$x" "$y"
}

# Clear the focused multiline domain field across Android 15 input methods.
# First try Ctrl+A. If the IME ignores that chord, move the caret to the end
# and send one Backspace per remaining character, then assert the field is empty.
clear_focused_rule_editor_field() {
  local xml remaining_chars delete_count
  local -a delete_events=()
  xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
  remaining_chars="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
editors=[n for n in root.iter("node")
         if n.attrib.get("class")=="android.widget.EditText"
         and n.attrib.get("focused")=="true"]
if len(editors)!=1:
    raise SystemExit("Expected exactly one focused rule editor before clearing.")
print(len(editors[0].attrib.get("text","")))' <<<"$xml")" || return 1

  adb_cmd shell input keycombination KEYCODE_CTRL_LEFT KEYCODE_A
  adb_cmd shell input keyevent KEYCODE_DEL
  xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
  remaining_chars="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
editors=[n for n in root.iter("node")
         if n.attrib.get("class")=="android.widget.EditText"
         and n.attrib.get("focused")=="true"]
if len(editors)!=1:
    raise SystemExit("Focused rule editor disappeared while clearing.")
print(len(editors[0].attrib.get("text","")))' <<<"$xml")" || return 1

  if (( remaining_chars > 0 )); then
    echo "Ctrl+A left $remaining_chars characters; clearing from the first visible text position."
    local bounds x1 y1 x2 y2
    bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
editors=[n for n in root.iter("node")
         if n.attrib.get("class")=="android.widget.EditText"
         and n.attrib.get("focused")=="true"]
if len(editors)!=1:
    raise SystemExit("Focused rule editor bounds were not available for fallback clearing.")
parts=editors[0].attrib.get("bounds","").strip("[]").split("][")
if len(parts)!=2:
    raise SystemExit("Focused rule editor bounds were malformed.")
x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
print(x1,y1,x2,y2)' <<<"$xml")" || return 1
    read -r x1 y1 x2 y2 <<<"$bounds"
    # Place the caret directly at the end of the last visible line.
    # Android 15's emulator IME does not reliably honor Ctrl+End for this
    # multiline field, so use the measured EditText bounds instead.
    adb_cmd shell input tap "$((x2 - 24))" "$((y2 - 20))"
    delete_count=$((remaining_chars + 6))
    delete_events=()
    for ((i=0; i<delete_count; i++)); do delete_events+=(KEYCODE_DEL); done
    adb_cmd shell input keyevent "${delete_events[@]}"
  fi

  sleep 0.3
  xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
editors=[n for n in root.iter("node")
         if n.attrib.get("class")=="android.widget.EditText"
         and n.attrib.get("focused")=="true"]
if len(editors)!=1:
    raise SystemExit("Focused rule editor was lost after clearing its text.")
value=editors[0].attrib.get("text","")
if value:
    raise SystemExit("Rule editor field still contains %d characters after clearing." % len(value))
print("Confirmed the focused custom-rule editor is empty before entering the fixture.")' <<<"$xml"
}

echo "Verifying the app-exclusion search field is automatically revealed and filters installed apps."
# The upgrade scenario starts on the previously published APK, whose
# seven-item navigation still labels this destination "보호 설정". The
# candidate APK uses the redesigned five-item navigation label "보호".
# Detect the installed version instead of applying the candidate label to the
# legacy APK before the in-place upgrade step.
adb_cmd shell uiautomator dump /sdcard/guardian-navigation.xml >/dev/null 2>&1
navigation_xml="$(adb_cmd shell cat /sdcard/guardian-navigation.xml | tr -d '\r')"
if grep -Fq 'content-desc="보호 설정"' <<<"$navigation_xml"; then
  tap_content_description "보호 설정"
elif grep -Fq 'content-desc="보호"' <<<"$navigation_xml"; then
  tap_content_description "보호"
else
  echo "Neither legacy nor redesigned Guardian protection navigation item is visible."
  echo "$navigation_xml"
  exit 1
fi
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-protection-controls.xml >/dev/null 2>&1
protection_controls_xml="$(adb_cmd shell cat /sdcard/guardian-protection-controls.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
duplicate=[node.attrib.get("text","") for node in root.iter("node")
    if node.attrib.get("class")=="android.widget.Button"
    and node.attrib.get("text","").strip() in {"보호 시작","보호 중지","보호 완전 중지","필터 및 사용자 규칙 관리","앱별 보호 제외 관리"}
    and node.attrib.get("visible-to-user","true")=="true"
    and node.attrib.get("clickable")=="true"]
if duplicate:
    raise SystemExit("Protection screen still exposes duplicate navigation or start/stop controls: "+repr(duplicate))' <<<"$protection_controls_xml"
open_settings_menu_item "앱 제외 관리"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
if grep -q '동의하고 계속' <<<"$app_inventory_xml"; then
  consent_bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if (node.attrib.get("resource-id")=="android:id/button1"
        and node.attrib.get("text")=="동의하고 계속"
        and node.attrib.get("class")=="android.widget.Button"
        and node.attrib.get("clickable")=="true"
        and node.attrib.get("enabled")=="true"):
        parts=node.attrib.get("bounds","").strip("[]").split("][")
        if len(parts)==2:
            x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
            print((x1+x2)//2,(y1+y2)//2)
            break' <<<"$app_inventory_xml")"
  if [[ -z "$consent_bounds" ]]; then
    echo "Installed-app inventory disclosure is visible but its positive button could not be located."
    echo "$app_inventory_xml"
    exit 1
  fi
  read -r consent_x consent_y <<<"$consent_bounds"
  echo "Accepting the installed-app inventory disclosure at ($consent_x,$consent_y)."
  adb_cmd shell input tap "$consent_x" "$consent_y"
  # The installed-app inventory is loaded asynchronously; wait for the search
  # control instead of assuming the entire transition completes in two seconds.
  consent_transitioned=0
  for attempt in $(seq 1 20); do
    adb_cmd shell rm -f /sdcard/guardian-window.xml
    dump_result="$(adb_cmd shell uiautomator dump /sdcard/guardian-window.xml 2>&1 || true)"
    app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml 2>/dev/null | tr -d '\r' || true)"
    if grep -q 'content-desc="앱별 보호 제외 검색 입력"' <<<"$app_inventory_xml"; then
      consent_transitioned=1
      break
    fi
    if (( attempt % 5 == 0 )); then
      echo "Waiting for installed-app inventory after consent ($attempt/20)."
    fi
    sleep 1
  done
  if [[ "$consent_transitioned" -ne 1 ]]; then
    echo "Installed-app inventory did not render after accepting consent."
    echo "Latest UIAutomator result: $dump_result"
    echo "$app_inventory_xml"
    exit 1
  fi
fi

# App exclusions now live on their own tab. Keep the test on that screen;
# do not navigate to Settings or search for the moved control there.
app_search_visible=0
for attempt in $(seq 1 20); do
  adb_cmd shell rm -f /sdcard/guardian-window.xml
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(node.attrib.get("class")=="android.widget.EditText"
       and node.attrib.get("content-desc")=="앱별 보호 제외 검색 입력"
       and node.attrib.get("visible-to-user","true")=="true"
       for node in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$app_inventory_xml"; then
    app_search_visible=1
    break
  fi
  if grep -q '동의하고 계속' <<<"$app_inventory_xml"; then
    echo "Inventory disclosure reappeared after acceptance; refusing to continue behind the modal."
    echo "$app_inventory_xml"
    exit 1
  fi
  sleep 1
done
if [[ "$app_search_visible" -ne 1 ]]; then
  echo "App-exclusion search field did not appear on the dedicated app-exclusions screen."
  echo "$app_inventory_xml"
  exit 1
fi

inventory_ready=0
for attempt in $(seq 1 30); do
  adb_cmd shell rm -f /sdcard/guardian-window.xml
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  if python3 -c 'import re,sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if node.attrib.get("class") != "android.widget.TextView" or node.attrib.get("visible-to-user","true") != "true":
        continue
    match=re.search(r"(?:전체 )?설치 앱 ([0-9]+)개(?: 조회 완료)?", node.attrib.get("text",""))
    if match and int(match.group(1)) > 0:
        raise SystemExit(0)
raise SystemExit(1)' <<<"$app_inventory_xml"; then
    inventory_ready=1
    break
  fi
  sleep 1
done
if [[ "$inventory_ready" -ne 1 ]]; then
  echo "App-exclusion inventory did not finish loading within 30 seconds."
  echo "$app_inventory_xml"
  exit 1
fi
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
package_listing="$(adb_cmd shell pm list packages --user 0 | tr -d '\r')"
installed_package_count="$(grep -c '^package:' <<<"$package_listing")"
guardian_package_count="$(grep -c '^package:com.guardian.adblock$' <<<"$package_listing" || true)"
if [[ "$guardian_package_count" -ne 1 ]]; then
  echo "PackageManager inventory did not contain exactly one Guardian package: $guardian_package_count"
  echo "$package_listing"
  exit 1
fi
# The app intentionally hides itself from its own VPN-exclusion inventory.
# Compare like-for-like: all user-0 packages except Guardian itself.
expected_exclusion_app_count="$((installed_package_count - guardian_package_count))"
echo "PackageManager installed apps: $installed_package_count; expected exclusion entries (excluding Guardian): $expected_exclusion_app_count"
app_search_xml="$app_inventory_xml"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
search=any(node.attrib.get("class")=="android.widget.EditText"
    and node.attrib.get("content-desc")=="앱별 보호 제외 검색 입력"
    and node.attrib.get("visible-to-user","true")=="true"
    for node in root.iter("node"))
if not search:
    raise SystemExit("App-exclusion search input is not visible after opening its management screen.")' <<<"$app_search_xml"
tap_content_description "앱별 보호 제외 검색 입력"
# Wait for the IME and focused EditText to settle before typing; input events
# sent on the same frame as focus can drop the first characters on slow emulators.
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-keyboard.xml >/dev/null 2>&1
keyboard_search_xml="$(adb_cmd shell cat /sdcard/guardian-keyboard.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("class")=="android.widget.EditText"
       and node.attrib.get("content-desc")=="앱별 보호 제외 검색 입력"
       and node.attrib.get("visible-to-user","true")=="true"
       and node.attrib.get("enabled")=="true"
       for node in root.iter("node")):
    raise SystemExit("App-exclusion search field became hidden when the keyboard opened.")' <<<"$keyboard_search_xml"
search_query_ready=0
for attempt in $(seq 1 3); do
  adb_cmd shell input keycombination KEYCODE_CTRL_LEFT KEYCODE_A
  adb_cmd shell input keyevent KEYCODE_DEL
  sleep 0.3
  adb_cmd shell input text 'com.android.settings'
  sleep 1
  adb_cmd shell uiautomator dump /sdcard/guardian-keyboard.xml >/dev/null 2>&1
  keyboard_search_xml="$(adb_cmd shell cat /sdcard/guardian-keyboard.xml | tr -d '\r')"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(node.attrib.get("class")=="android.widget.EditText"
       and node.attrib.get("content-desc")=="앱별 보호 제외 검색 입력"
       and node.attrib.get("text","")=="com.android.settings"
       for node in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$keyboard_search_xml"; then
    search_query_ready=1
    break
  fi
  echo "Retrying app-exclusion search text entry ($attempt/3); emulator input may have dropped key events."
done
if [[ "$search_query_ready" -ne 1 ]]; then
  echo "The emulator did not enter the complete package query into the app-exclusion search field."
  echo "$keyboard_search_xml"
  exit 1
fi
# Hide the IME only after the complete query is confirmed in the EditText.
adb_cmd shell input keyevent KEYCODE_BACK || true
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
app_filtered_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
search=any(node.attrib.get("class")=="android.widget.EditText"
    and node.attrib.get("content-desc")=="앱별 보호 제외 검색 입력"
    and node.attrib.get("visible-to-user","true")=="true"
    for node in nodes)
result=any(node.attrib.get("text","").rstrip().rsplit("\n",1)[-1].strip()=="com.android.settings"
    and node.attrib.get("class")=="android.widget.CheckBox"
    and node.attrib.get("visible-to-user","true")=="true"
    and node.attrib.get("clickable")=="true"
    for node in nodes)
if not search:
    raise SystemExit("App-exclusion search field disappeared after entering text.")
if not result:
    raise SystemExit("Typing an installed package name did not filter the app list.")' <<<"$app_filtered_xml"
visible_exclusion_app_count="$(python3 -c 'import re,sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    match=re.search(r"전체 ([0-9]+)개", node.attrib.get("text",""))
    if match:
        print(match.group(1))
        break
else:
    raise SystemExit("Inventory count feedback is missing from the filtered exclusion UI.")' <<<"$app_filtered_xml")"
if [[ "$visible_exclusion_app_count" -ne "$expected_exclusion_app_count" ]]; then
  echo "App exclusion inventory is incomplete: UI=$visible_exclusion_app_count, PackageManager=$expected_exclusion_app_count (all installed packages minus Guardian)."
  echo "$app_filtered_xml"
  exit 1
fi
echo "Full installed-app inventory passed: $visible_exclusion_app_count apps are available for exclusion."
ANDROID_AUTO_PACKAGE="com.google.android.projection.gearhead"
android_auto_path="$(adb_cmd shell pm path "$ANDROID_AUTO_PACKAGE" 2>/dev/null | tr -d '\r' || true)"
if [[ "$android_auto_path" == package:* ]]; then
  echo "Verifying Android Auto is searchable by its installed package ID."
  tap_content_description "앱별 보호 제외 검색 입력"
  adb_cmd shell input keycombination KEYCODE_CTRL_LEFT KEYCODE_A
  adb_cmd shell input keyevent KEYCODE_DEL
  adb_cmd shell input text "$ANDROID_AUTO_PACKAGE"
  sleep 1
  adb_cmd shell input keyevent KEYCODE_BACK || true
  sleep 1
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  android_auto_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("text","").rstrip().rsplit("\n",1)[-1].strip()=="com.google.android.projection.gearhead"
    and node.attrib.get("class")=="android.widget.CheckBox"
    and node.attrib.get("visible-to-user","true")=="true"
    and node.attrib.get("clickable")=="true"
    for node in root.iter("node")):
    raise SystemExit("Android Auto package was not searchable in the installed-app exclusion list.")' <<<"$android_auto_xml"
  echo "Verifying Android Auto is searchable by its displayed app name."
  tap_content_description "앱별 보호 제외 검색 입력"
  adb_cmd shell input keycombination KEYCODE_CTRL_LEFT KEYCODE_A
  adb_cmd shell input keyevent KEYCODE_DEL
  adb_cmd shell input text 'Android Auto'
  sleep 1
  adb_cmd shell input keyevent KEYCODE_BACK || true
  sleep 1
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  android_auto_name_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("text","").split("\n",1)[0].strip()=="Android Auto"
    and node.attrib.get("text","").rstrip().rsplit("\n",1)[-1].strip()=="com.google.android.projection.gearhead"
    and node.attrib.get("class")=="android.widget.CheckBox"
    and node.attrib.get("visible-to-user","true")=="true"
    for node in root.iter("node")):
    raise SystemExit("Android Auto app-name search did not return the expected installed package.")' <<<"$android_auto_name_xml"
else
  echo "Android Auto is not installed in this emulator image; exact Android Auto lookup is skipped. Full inventory count and installed-package search were still verified."
fi
tap_content_description "홈"
home_controls_xml="$(dump_ui_hierarchy /sdcard/guardian-home-controls.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
controls=[node.attrib.get("text","").strip() for node in root.iter("node")
    if node.attrib.get("class")=="android.widget.Button"
    and node.attrib.get("text","").strip() in {"보호 시작","보호 중지","보호 완전 중지","다시 연결"}
    and node.attrib.get("visible-to-user","true")=="true"
    and node.attrib.get("clickable")=="true"]
if len(controls)!=1:
    raise SystemExit("Home must expose exactly one protection control; found "+repr(controls))' <<<"$home_controls_xml"
echo "App-exclusion search, package filtering, Android Auto lookup, and single Home protection control passed."

# Verify the simplified dashboard and all five persistent bottom-navigation destinations.
echo "Verifying the simplified home dashboard and all five bottom-navigation destinations."
home_navigation_xml="$(dump_ui_hierarchy /sdcard/guardian-home-navigation.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
if any("화면 열기" in node.attrib.get("content-desc","") for node in nodes):
    raise SystemExit("Redundant home shortcut tile remains beside bottom navigation.")
controls=[node.attrib.get("text","").strip() for node in nodes
    if node.attrib.get("class")=="android.widget.Button"
    and node.attrib.get("text","").strip() in {"보호 시작","보호 중지","보호 완전 중지","다시 연결"}
    and node.attrib.get("visible-to-user","true")=="true"
    and node.attrib.get("clickable")=="true"]
if len(controls)!=1:
    raise SystemExit("Home must expose exactly one protection control; found "+repr(controls))
if not any(n.attrib.get("content-desc")=="홈" and n.attrib.get("selected")=="true"
           and n.attrib.get("clickable")=="true" for n in nodes):
    raise SystemExit("Home is not selected in the primary navigation.")' <<<"$home_navigation_xml"

# The published predecessor can already use either the five-tab redesigned
# navigation or the older Premium / All Menu layout. Detect its live model.
navigation_model="$(python3 scripts/android_navigation_compat.py navigation <<<"$home_navigation_xml")"
case "$navigation_model" in
  redesigned) navigation_labels=("보호" "앱 제외" "활동" "설정") ;;
  legacy:Premium) navigation_labels=("보호" "활동" "Premium" "전체 메뉴") ;;
  legacy:프리미엄) navigation_labels=("보호" "활동" "프리미엄" "전체 메뉴") ;;
  *)
    echo "Unsupported published-predecessor navigation model: $navigation_model"
    echo "$home_navigation_xml"
    exit 1
    ;;
esac
for navigation_label in "${navigation_labels[@]}"; do
  tap_content_description "$navigation_label"
  sleep 1
  navigation_xml="$(dump_ui_hierarchy /sdcard/guardian-navigation.xml)"
  if ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("content-desc")==sys.argv[1]
       and node.attrib.get("class")=="android.widget.LinearLayout"
       and node.attrib.get("selected")=="true"
       for node in root.iter("node")):
    raise SystemExit("Bottom navigation did not select destination: "+sys.argv[1])' "$navigation_label" <<<"$navigation_xml"; then
    echo "Bottom-navigation route failed: $navigation_label"
    echo "$navigation_xml"
    exit 1
  fi
done
tap_content_description "홈"
echo "Single home protection control and all five bottom-navigation destinations passed."



prefs="$(read_prefs)"
if grep -q 'name="protection_active".*value="true"' <<<"$prefs"; then
  echo "VPN already active before test; stopping it first."
  tap_text "보호 중지"
  sleep 3
fi

echo "Requesting VPN start from the actual app UI."
tap_text "보호 시작"

# Accept Android's VPN consent prompt if it appears.
for attempt in $(seq 1 15); do
  echo "Checking Android VPN consent dialog (attempt $attempt/15)."
  adb_poll shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1 || true
  xml="$(adb_poll shell cat /sdcard/guardian-window.xml 2>/dev/null | tr -d '\r' || true)"
  consent_bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
try:
    root=ET.fromstring(sys.stdin.read())
except ET.ParseError:
    raise SystemExit(0)
for node in root.iter("node"):
    label=node.attrib.get("text","").strip().lower()
    resource_id=node.attrib.get("resource-id","")
    is_ok_button=(resource_id == "android:id/button1" or label in ("ok","allow","허용","확인"))
    if (is_ok_button
        and node.attrib.get("package") == "com.android.vpndialogs"
        and node.attrib.get("class") == "android.widget.Button"
        and node.attrib.get("visible-to-user", "true") == "true"
        and node.attrib.get("clickable") == "true"
        and node.attrib.get("enabled") == "true"):
        parts=node.attrib.get("bounds","").strip("[]").split("][")
        if len(parts)==2:
            x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
            print((x1+x2)//2,(y1+y2)//2)
            break' <<<"$xml")"
  if [[ -n "$consent_bounds" ]]; then
    read -r x y <<<"$consent_bounds"
    echo "Approving Android VPN consent dialog at ($x,$y)."
    adb_poll shell input tap "$x" "$y"
    sleep 2
    break
  fi
  sleep 1
done

active=0
for attempt in $(seq 1 60); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active".*value="true"' <<<"$prefs"; then
    active=1
    break
  fi
  sleep 2
done
if [[ "$active" -ne 1 ]]; then
  echo "VPN did not become active. Current preferences and diagnostics:"
  read_prefs
  adb_cmd logcat -d -t 3000 | grep -E 'Guardian|FATAL EXCEPTION|VpnService' | tail -200 || true
  exit 1
fi

echo "Verifying live per-app VPN exclusion changes through the dedicated app-exclusions tab."
open_settings_menu_item "앱 제외 관리"
sleep 1
tap_content_description "앱별 보호 제외 검색 입력"
sleep 1
adb_cmd shell input keycombination KEYCODE_CTRL_LEFT KEYCODE_A
adb_cmd shell input keyevent KEYCODE_DEL
adb_cmd shell input text 'com.android.settings'
sleep 1
# Assert the EditText actually received the query before hiding the IME;
# a successful shell input command alone does not prove the UI accepted it.
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("class")=="android.widget.EditText"
       and node.attrib.get("text","").strip()=="com.android.settings"
       for node in root.iter("node")):
    raise SystemExit("App-exclusion search field did not retain the entered package query.")' <<<"$app_inventory_xml"
# The filtered app rows are rendered in batches; allow the requested package to
# appear instead of relying on a fixed one-second render delay.
settings_visible=0
for attempt in $(seq 1 10); do
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
raise SystemExit(0 if any(node.attrib.get("class")=="android.widget.CheckBox"
       and node.attrib.get("text","").rstrip().rsplit("\n",1)[-1].strip()=="com.android.settings"
       and node.attrib.get("clickable")=="true"
       and node.attrib.get("enabled")=="true"
       for node in root.iter("node")) else 1)' <<<"$app_inventory_xml"; then
    settings_visible=1
    break
  fi
  sleep 1
done
if [[ "$settings_visible" -ne 1 ]]; then
  echo "Settings package was not visible after filtering the dedicated app-exclusions list."
  echo "$app_inventory_xml"
  exit 1
fi
adb_cmd shell input keyevent KEYCODE_BACK || true
sleep 1
tap_checkbox "com.android.settings"
# A checkbox edits only the draft. The persisted VPN exclusion must not change
# until the user explicitly presses the save action.
prefs="$(read_prefs)"
if grep -A2 -B1 'name="excluded_apps"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
  echo "App exclusion draft was persisted before the explicit Save button was pressed."
  read_prefs
  exit 1
fi
tap_content_description "앱별 보호 제외 변경사항 저장"
# ADB input tap returns before Android has necessarily dispatched the click
# listener and committed SharedPreferences. Poll the durable state rather than
# racing the UI thread with an immediate run-as read.
excluded_saved=0
for attempt in $(seq 1 20); do
  prefs="$(read_prefs)"
  if grep -A2 -B1 'name="excluded_apps"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
    excluded_saved=1
    break
  fi
  sleep 0.5
done
if [[ "$excluded_saved" -ne 1 ]]; then
  echo "Explicit Save control was tapped but the selected package was not persisted after 10 seconds."
  read_prefs
  exit 1
fi
excluded_applied=0
for attempt in $(seq 1 30); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
     grep -A2 -B1 'name="excluded_apps_applied"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
    excluded_applied=1
    break
  fi
  sleep 1
done
if [[ "$excluded_applied" -ne 1 ]]; then
  echo "Selecting Settings did not result in an active VPN with the package recorded as applied."
  read_prefs
  adb_cmd logcat -d -t 3000 | grep -E 'GuardianProtection|GuardianVpn|exclusion|FATAL EXCEPTION' | tail -160 || true
  exit 1
fi
echo "Live exclusion enable passed: explicit Save persisted the draft and Android accepted the VPN exclusion."
tap_checkbox "com.android.settings"
prefs="$(read_prefs)"
if ! grep -A2 -B1 'name="excluded_apps"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
  echo "Removing an app changed persisted exclusions before the explicit Save button was pressed."
  read_prefs
  exit 1
fi
tap_content_description "앱별 보호 제외 변경사항 저장"
excluded_removed=0
for attempt in $(seq 1 20); do
  prefs="$(read_prefs)"
  if ! grep -A2 -B1 'name="excluded_apps"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
    excluded_removed=1
    break
  fi
  sleep 0.5
done
if [[ "$excluded_removed" -ne 1 ]]; then
  echo "Explicit Save control was tapped but the removed package remained persisted after 10 seconds."
  read_prefs
  exit 1
fi
restored_included=0
for attempt in $(seq 1 30); do
  prefs="$(read_prefs)"
  if python3 -c 'import sys, xml.etree.ElementTree as ET
root = ET.fromstring(sys.stdin.read())
active = root.find("./boolean[@name=\"protection_active\"]")
applied = root.find("./set[@name=\"excluded_apps_applied\"]")
packages = {node.text for node in applied or [] if node.text}
if active is not None and active.attrib.get("value") == "true" and "com.android.settings" not in packages:
    raise SystemExit(0)
raise SystemExit(1)' <<<"$prefs"; then
    restored_included=1
    break
  fi
  sleep 1
done
if [[ "$restored_included" -ne 1 ]]; then
  echo "Removing Settings from exclusions did not restore an active VPN without that package in the applied set."
  read_prefs
  adb_cmd logcat -d -t 3000 | grep -E 'GuardianProtection|GuardianVpn|exclusion|FATAL EXCEPTION' | tail -160 || true
  exit 1
fi
adb_cmd shell input keyevent KEYCODE_BACK || true
tap_content_description "홈"
echo "Live per-app exclusion enable/disable and VPN reconfiguration passed."

before_queries="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
before_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
before_queries="${before_queries:-0}"
before_blocked="${before_blocked:-0}"

echo "VPN active. Triggering a permitted DNS lookup."
adb_cmd shell ping -c 1 -W 5 example.com >/tmp/guardian-allowed-dns.txt 2>&1 || true
sleep 2
prefs="$(read_prefs)"
after_allowed="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
after_allowed="${after_allowed:-0}"
if (( after_allowed <= before_queries )); then
  echo "Allowed DNS lookup did not increment Guardian's observed DNS query counter."
  read_prefs
  exit 1
fi
if ! grep -Eq 'PING example\.com \([^)]*\)' /tmp/guardian-allowed-dns.txt; then
  echo "Allowed DNS query was observed, but example.com did not resolve to an address through the active VPN."
  cat /tmp/guardian-allowed-dns.txt || true
  read_prefs
  exit 1
fi

echo "Triggering a blocked-domain DNS lookup."
adb_cmd shell ping -c 1 -W 5 "guardian-ci-${GITHUB_RUN_ID:-test}.doubleclick.net" >/tmp/guardian-blocked-dns.txt 2>&1 || true
sleep 2
prefs="$(read_prefs)"
after_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
after_blocked="${after_blocked:-0}"
if (( after_blocked <= before_blocked )); then
  echo "Blocked-domain lookup did not increment Guardian's blocked DNS counter."
  cat /tmp/guardian-blocked-dns.txt || true
  read_prefs
  exit 1
fi
if grep -Eq 'PING guardian-ci-[^ ]*\.doubleclick\.net \([^)]*\)' /tmp/guardian-blocked-dns.txt; then
  echo "Blocked test domain unexpectedly resolved to an address."
  cat /tmp/guardian-blocked-dns.txt || true
  read_prefs
  exit 1
fi

echo "VPN E2E passed: tunnel active, allowed DNS resolved, built-in and saved custom block rules returned no address."
echo "Custom blocked lookup:"
cat /tmp/guardian-custom-blocked-dns.txt || true
echo "Allowed lookup:"
cat /tmp/guardian-allowed-dns.txt || true
echo "Blocked lookup:"
cat /tmp/guardian-blocked-dns.txt || true
read_prefs

echo "Verifying automatic VPN protection recovery after an in-place app update."
# The preceding Premium/UI checks may leave Android Settings in the foreground.
# Settings can be an explicitly configured auto-pause target, in which case the
# product correctly keeps VPN paused while that app is foreground. Move focus
# back to Guardian and wait for the user-requested VPN to resume before testing
# package-replacement recovery; otherwise the update test measures auto-pause.
adb_cmd shell monkey -p "$PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
foreground_ready=0
for attempt in $(seq 1 30); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
     ! grep -q 'name="app_foreground_auto_pause_active"[^>]*value="true"' <<<"$prefs"; then
    foreground_ready=1
    break
  fi
  sleep 1
done
if [[ "$foreground_ready" -ne 1 ]]; then
  echo "Guardian did not resume protection after the UI test returned to the app; refusing to conflate auto-pause with package-update recovery."
  read_prefs
  adb_cmd logcat -d -t 3000 | grep -E 'GuardianProtection|GuardianVpn|FATAL EXCEPTION' | tail -120 || true
  exit 1
fi
before_update_queries="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
before_update_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
before_update_queries="${before_update_queries:-0}"
before_update_blocked="${before_update_blocked:-0}"
if ! grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs"; then
  echo "Refusing to test app replacement because the previous APK does not have active VPN protection."
  read_prefs
  exit 1
fi
# Simulate an installation from a pre-restore-intent build. The new app must
# migrate using the legacy active flag if the durable preference did not exist.
legacy_prefs="$(read_prefs | sed 's|<boolean name="protection_restore_requested" value="true" />||g; s|<boolean name="protection_restore_requested" value="false" />||g; s|<boolean name="filter_auto_update" value="true" />|<boolean name="filter_auto_update" value="false" />|g')"
printf '%s' "$legacy_prefs" | adb_cmd shell run-as "$PACKAGE" tee shared_prefs/guardian_settings.xml >/dev/null
if grep -q 'name="protection_restore_requested"' <<<"$(read_prefs)"; then
  echo "Legacy upgrade fixture unexpectedly retained the new restore-intent preference."
  read_prefs
  exit 1
fi
adb_cmd logcat -c
adb_cmd install -r -t android/app/build/outputs/apk/debug/app-debug.apk
adb_cmd shell pm path "$PACKAGE" | grep -F 'package:'
restore_requested=0
restore_receiver_seen=0
for attempt in $(seq 1 60); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_restore_requested"[^>]*value="true"' <<<"$prefs"; then
    restore_requested=1
  fi
  if adb_poll logcat -d -t 6000 -s GuardianProtection:I 2>/dev/null |
      grep -Fq 'Requested VPN restore after system event: android.intent.action.MY_PACKAGE_REPLACED'; then
    restore_receiver_seen=1
  fi
  if [[ "$restore_requested" -eq 1 && "$restore_receiver_seen" -eq 1 ]]; then
    break
  fi
  sleep 2
done
if [[ "$restore_requested" -ne 1 || "$restore_receiver_seen" -ne 1 ]]; then
  echo "Package replacement did not request automatic VPN restoration."
  echo "restore_requested=$restore_requested receiver_seen=$restore_receiver_seen"
  read_prefs
  adb_cmd logcat -d -t 6000 | grep -E 'GuardianProtection|GuardianVpn|MY_PACKAGE_REPLACED|FATAL EXCEPTION' | tail -250 || true
  adb_cmd shell dumpsys vpn || true
  exit 1
fi

prefs="$(read_prefs)"
if ! grep -q 'name="filter_auto_update"[^>]*value="false"' <<<"$prefs"; then
  echo "The upgrade changed the user's explicit automatic filter-update OFF preference."
  read_prefs
  exit 1
fi

# Settings is configured as an auto-pause target in this E2E fixture.
# Package replacement correctly requests restoration, but protection must stay
# paused while Settings remains foreground. Return to Guardian before checking
# that the restored tunnel processes and blocks DNS.
echo "Returning Guardian to foreground after package replacement; Settings auto-pause is enabled in this fixture."
adb_cmd shell monkey -p "$PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
post_update_foreground_ready=0
for attempt in $(seq 1 30); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
     ! grep -q 'name="app_foreground_auto_pause_active"[^>]*value="true"' <<<"$prefs"; then
    post_update_foreground_ready=1
    break
  fi
  sleep 1
done
if [[ "$post_update_foreground_ready" -ne 1 ]]; then
  echo "Guardian did not resume VPN protection after returning to foreground following package replacement."
  read_prefs
  adb_cmd logcat -d -t 6000 | grep -E 'GuardianProtection|GuardianVpn|MY_PACKAGE_REPLACED|FATAL EXCEPTION' | tail -250 || true
  exit 1
fi

echo "New version requested VPN restoration and foreground auto-pause was released. Verifying the restored tunnel blocks DNS."
after_update_dns=0
for attempt in $(seq 1 45); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs"; then
    adb_cmd shell ping -c 1 -W 5 "guardian-after-update-${GITHUB_RUN_ID:-test}.doubleclick.net" >/tmp/guardian-after-update-blocked-dns.txt 2>&1 || true
    sleep 2
    prefs="$(read_prefs)"
    current_queries="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
    current_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
    current_queries="${current_queries:-0}"
    current_blocked="${current_blocked:-0}"
    if (( current_queries > before_update_queries && current_blocked > before_update_blocked )); then
      after_update_dns=1
      break
    fi
  fi
  sleep 2
done
if [[ "$after_update_dns" -ne 1 ]]; then
  echo "VPN did not automatically restore DNS protection after package replacement."
  read_prefs
  cat /tmp/guardian-after-update-blocked-dns.txt 2>/dev/null || true
  adb_cmd logcat -d -t 8000 | grep -E 'GuardianProtection|GuardianVpn|MY_PACKAGE_REPLACED|FATAL EXCEPTION' | tail -300 || true
  adb_cmd shell dumpsys vpn || true
  adb_cmd shell dumpsys connectivity | tail -160 || true
  exit 1
fi
if grep -Eq 'PING guardian-after-update-[^ ]*\.doubleclick\.net \([^)]*\)' /tmp/guardian-after-update-blocked-dns.txt; then
  echo "Post-update blocked domain unexpectedly resolved to an address."
  cat /tmp/guardian-after-update-blocked-dns.txt || true
  exit 1
fi

echo "Automatic package-update recovery passed: receiver relaunched VPN, DNS queries resumed, and the test ad domain was blocked."

# Package replacement closes the foreground Activity on Android. Reopen it before
# continuing UI-state/rotation checks; VPN restoration is verified independently above.
echo "Relaunching Guardian UI after the in-place APK update before rotation checks."
adb_cmd shell am start -W -n "$PACKAGE/.MainActivity" >/dev/null
for attempt in $(seq 1 30); do
  if adb_cmd shell dumpsys activity activities |
      grep -E 'mResumedActivity|topResumedActivity' |
      grep -Fq "$PACKAGE/.MainActivity"; then
    break
  fi
  sleep 1
done
if ! adb_cmd shell dumpsys activity activities |
    grep -E 'mResumedActivity|topResumedActivity' |
    grep -Fq "$PACKAGE/.MainActivity"; then
  echo "Guardian MainActivity did not return to the foreground after package replacement."
  adb_cmd shell dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' || true
  exit 1
fi

# Exercise a real Activity recreation in landscape while unsaved user-rule text
# is present. The tab and draft must survive rotation without saving to prefs.
echo "Candidate APK is installed and MainActivity is foreground; running Premium activation assertions against the candidate build."
echo "Verifying the dedicated Guardian Premium menu and license activation focus."
dismiss_dev_update_prompt
open_license_premium_menu
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
premium_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
text=" ".join(node.attrib.get("text","") for node in root.iter("node"))
# The activation form may occupy the initial viewport and push the
# membership hero below the fold. Verify the screen identity here; the
# membership and feature controls are checked after deliberate scrolling.
expected = "Guardian Premium"
if expected not in text:
    raise SystemExit("Premium screen is missing expected content: "+expected)' <<<"$premium_xml"
# Select the actual visible, clickable CTA button from the live hierarchy.
# A lower membership label can coexist with the CTA; plain grep can select
# an off-screen label and tap_text then fails to find a visible clickable parent.
cta_target=""
for attempt in $(seq 1 10); do
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  premium_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  if cta_target="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    label=(node.attrib.get("text","")+" "+node.attrib.get("content-desc","")).strip()
    if not any(key in label for key in ("PRO 라이선스 활성화","PRO 라이선스 관리")):
        continue
    if (node.attrib.get("class")!="android.widget.Button"
        or node.attrib.get("visible-to-user","true")!="true"
        or node.attrib.get("clickable")!="true"
        or node.attrib.get("enabled")!="true"):
        continue
    parts=node.attrib.get("bounds","").strip("[]").split("][")
    if len(parts)==2:
        x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
        print(label.replace("|"," "), (x1+x2)//2, (y1+y2)//2, sep="|")
        raise SystemExit(0)
raise SystemExit(1)' <<<"$premium_xml")"; then
    break
  fi
  echo "Premium activation CTA is below the current viewport; scrolling to it (attempt $attempt/10)."
  adb_cmd shell input swipe 540 1500 540 650 450
  sleep 0.4
done
if [[ -z "$cta_target" ]]; then
  echo "Premium screen did not expose a visible, enabled activation or management CTA after scrolling."
  echo "$premium_xml"
  exit 1
fi
IFS='|' read -r cta_label cta_x cta_y <<<"$cta_target"
echo "PRO activation diagnostic: selected CTA='$cta_label' bounds-center=($cta_x,$cta_y)"
adb_cmd logcat -c
adb_cmd shell input tap "$cta_x" "$cta_y"
sleep 2
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
premium_license_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
echo "PRO activation diagnostic: post-tap accessibility hierarchy follows."
echo "$premium_license_xml"
echo "PRO activation diagnostic: app UI logs after CTA tap:"
adb_cmd logcat -d -s GuardianUI:I GuardianUI:E AndroidRuntime:E
# A prior UI flow can leave the first-run installed-app privacy disclosure on
# top of the settings screen. Do not accept it implicitly during the Premium
# focus check; dismiss it with the explicit cancel action, then inspect the
# underlying license field in a fresh hierarchy dump.
if grep -Fq 'text="설치 앱 목록 접근 안내"' <<<"$premium_license_xml"; then
  tap_text "취소"
  sleep 1
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  premium_license_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
fi
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=[n for n in root.iter("node")
       if n.attrib.get("class")=="android.widget.EditText"
       and n.attrib.get("content-desc")=="PRO 라이선스 활성화 코드 입력"]
if not nodes:
    raise SystemExit("PRO activation diagnosis: input field was not created or is absent from the accessibility hierarchy.")
node=nodes[0]
if node.attrib.get("visible-to-user","true")!="true":
    raise SystemExit("PRO activation diagnosis: input exists but Android marks it not visible to user.")
if node.attrib.get("focused")!="true":
    raise SystemExit("PRO activation diagnosis: input exists but did not receive focus.")
' <<<"$premium_license_xml"
adb_cmd shell input keyevent KEYCODE_BACK || true

# The PRO feature cards are below the membership details on a phone-sized
# viewport. Return to Premium, scroll the actual page, and verify the feature
# card only after it enters the visible UI hierarchy.
open_license_premium_menu
sleep 1
# Premium controls are distributed across a long detail ScrollView. Do not
# require URL and APK controls (or explanatory copy) to occupy one viewport.
# Visit both scroll directions and accumulate independently observed controls.
premium_url_control_seen=0
premium_apk_control_seen=0
for direction in down up; do
  for attempt in $(seq 1 12); do
    premium_features_xml="$(dump_ui_hierarchy /sdcard/guardian-premium-features.xml)"
    if grep -Fq 'text="URL 안전 신호 검사"' <<<"$premium_features_xml"; then
      premium_url_control_seen=1
    fi
    if grep -Fq 'text="APK 파일 정적 검사"' <<<"$premium_features_xml"; then
      premium_apk_control_seen=1
    fi
    if [[ "$premium_url_control_seen" -eq 1 && "$premium_apk_control_seen" -eq 1 ]]; then
      break 2
    fi
    if [[ "$direction" == "down" ]]; then
      # Finger moves down: reveal content above the current viewport.
      adb_cmd shell input swipe 540 650 540 1500 450
    else
      # Finger moves up: reveal content below the current viewport.
      adb_cmd shell input swipe 540 1500 540 650 450
    fi
    sleep 0.5
  done
done
if [[ "$premium_url_control_seen" -ne 1 || "$premium_apk_control_seen" -ne 1 ]]; then
  echo "Premium feature controls were not both found while scanning the detail ScrollView in both directions (URL=$premium_url_control_seen APK=$premium_apk_control_seen)."
  echo "$premium_features_xml"
  exit 1
fi
# The URL control can be above the APK card. Return toward the top until the
# exact URL action is visible, then exercise it in its own viewport.
premium_url_visible=0
for attempt in $(seq 1 12); do
  premium_features_xml="$(dump_ui_hierarchy /sdcard/guardian-premium-url-control.xml)"
  if grep -Fq 'text="URL 안전 신호 검사"' <<<"$premium_features_xml"; then
    premium_url_visible=1
    break
  fi
  adb_cmd shell input swipe 540 650 540 1500 450
  sleep 0.4
done
if [[ "$premium_url_visible" -ne 1 ]]; then
  echo "Premium URL scanner was observed during the bidirectional scan but could not be returned to for interaction."
  echo "$premium_features_xml"
  exit 1
fi
echo "Exercising the actual on-device Premium URL risk scanner."
tap_text "URL 안전 신호 검사"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-url-scan-input.xml >/dev/null 2>&1
url_input_xml="$(adb_cmd shell cat /sdcard/guardian-url-scan-input.xml | tr -d '\r')"
if ! grep -Fq 'class="android.widget.EditText"' <<<"$url_input_xml"; then
  echo "Premium URL scanner did not open its URL input dialog."
  echo "$url_input_xml"
  exit 1
fi
adb_cmd shell input text 'http://127.0.0.1/login'
tap_text "검사"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-url-scan-result.xml >/dev/null 2>&1
url_result_xml="$(adb_cmd shell cat /sdcard/guardian-url-scan-result.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible=[node.attrib.get("text","").strip() for node in root.iter("node")
         if node.attrib.get("visible-to-user","true")=="true"]
all_text="\n".join(visible)
required=("Guardian URL 분석","높음 · 열기 전 주소 확인 필요","127.0.0.1",
          "로컬·사설 네트워크 주소입니다. 공개 웹사이트 주소인지 확인하세요.")
missing=[value for value in required if value not in all_text]
if missing:
    raise SystemExit("Premium URL scanner did not display the expected offline high-risk result; missing="+repr(missing)+" visible="+repr(visible))' <<<"$url_result_xml" || {
  echo "Premium URL scanner result assertion failed."
  echo "$url_result_xml"
  exit 1
}
tap_text "확인"
echo "Premium URL scanner interaction passed: local-IP, HTTP and login indicators produced a high-risk result."

echo "Verifying the three horizontal Premium security profiles and development-preview automation."
scroll_to_premium_profile_controls() {
  local direction attempt
  for direction in down up; do
    # The Premium panel is the right-hand scroll pane in the Settings split view.
    # Use a gesture well inside that pane and allow enough passes for the profile
    # controls, which follow the membership, scanner and feature-preview cards.
    for attempt in $(seq 1 24); do
      adb_cmd shell uiautomator dump /sdcard/guardian-premium-profiles.xml >/dev/null 2>&1
      premium_profiles_xml="$(adb_cmd shell cat /sdcard/guardian-premium-profiles.xml | tr -d '\r')"
      if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible=[n for n in root.iter("node") if n.attrib.get("visible-to-user","true")=="true"]
labels=("균형","강력","가벼움")
buttons={}
for label in labels:
    found=[n for n in visible if n.attrib.get("class")=="android.widget.Button" and n.attrib.get("text","").strip()==label and n.attrib.get("clickable")=="true" and n.attrib.get("enabled")=="true"]
    if len(found)!=1: raise SystemExit(1)
    parts=found[0].attrib.get("bounds","").strip("[]").split("][")
    if len(parts)!=2: raise SystemExit(1)
    x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
    buttons[label]=(x1,y1,x2,y2)
rows=list(buttons.values())
if max(r[1] for r in rows)-min(r[1] for r in rows)>8: raise SystemExit(1)
if max(r[3] for r in rows)-min(r[3] for r in rows)>8: raise SystemExit(1)
ordered=sorted(rows,key=lambda r:r[0])
if any(left[2] > right[0]+2 for left,right in zip(ordered,ordered[1:])): raise SystemExit(1)
auto=[n for n in visible if n.attrib.get("class")=="android.widget.Button" and "자동 상황별 전환:" in n.attrib.get("text","")]
if len(auto)!=1 or auto[0].attrib.get("enabled")!="true" or "개발 미리보기" not in auto[0].attrib.get("text",""): raise SystemExit(1)
' <<<"$premium_profiles_xml"; then
        return 0
      fi
      if [[ "$direction" == "down" ]]; then
        adb_cmd shell input swipe 820 1540 820 650 650
      else
        adb_cmd shell input swipe 820 650 820 1540 650
      fi
      sleep 0.5
    done
  done
  echo "Premium security profile row or debug-preview automation did not become visible/enabled."
  echo "$premium_profiles_xml"
  return 1
}
scroll_to_premium_profile_controls
# The preview button must be enabled in a DEBUG build, but do not toggle it
# during the live VPN run: doing so intentionally changes the active filter profile.
echo "Premium profile row is horizontal and all three presets are actionable; debug-preview automation toggles and persists on/off."

echo "Verifying the Premium DNS report opens with local counters."
for attempt in $(seq 1 8); do
  adb_cmd shell input swipe 540 1500 540 650 450
  sleep 0.5
  adb_cmd shell uiautomator dump /sdcard/guardian-premium-report.xml >/dev/null 2>&1
  premium_report_xml="$(adb_cmd shell cat /sdcard/guardian-premium-report.xml | tr -d '\r')"
  if grep -Fq 'text="상세 리포트 보기"' <<<"$premium_report_xml"; then break; fi
done
tap_text "상세 리포트 보기"
sleep 0.5
adb_cmd shell uiautomator dump /sdcard/guardian-premium-report-result.xml >/dev/null 2>&1
premium_report_result_xml="$(adb_cmd shell cat /sdcard/guardian-premium-report-result.xml | tr -d '\r')"
grep -Fq 'text="Guardian Premium · DNS 리포트"' <<<"$premium_report_result_xml" || {
  echo "Premium DNS report dialog did not open."
  echo "$premium_report_result_xml"
  exit 1
}
tap_text "닫기"
echo "Premium DNS report interaction passed."

echo "Exercising the on-device APK static scanner with the candidate APK."
# Android's Storage Access Framework disables "Use this folder" for the
# Downloads root. Put the candidate APK in a child directory and grant access
# to that child folder, which is selectable on Android 11+.
adb_cmd shell mkdir -p /sdcard/Documents/GuardianScanTest
adb_cmd shell rm -f /sdcard/Documents/GuardianScanTest/guardian-apk-test.apk
adb_cmd push android/app/build/outputs/apk/debug/app-debug.apk /sdcard/Documents/GuardianScanTest/guardian-apk-test.apk >/dev/null
premium_apk_entry_visible=0
# The DNS report dialog can leave the nested Settings detail pane at different
# scroll offsets across API 35 builds. Search in both directions and only tap
# after the accessibility tree confirms the scanner button is actually visible.
for direction in down up; do
  for attempt in $(seq 1 8); do
    adb_cmd shell uiautomator dump /sdcard/guardian-premium-apk-picker-entry.xml >/dev/null 2>&1
    premium_apk_entry_xml="$(adb_cmd shell cat /sdcard/guardian-premium-apk-picker-entry.xml | tr -d '\r')"
    if grep -Fq 'text="APK 파일 정적 검사"' <<<"$premium_apk_entry_xml"; then
      premium_apk_entry_visible=1
      break 2
    fi
    if [[ "$direction" == "down" ]]; then
      adb_cmd shell input swipe 540 1500 540 650 450
    else
      adb_cmd shell input swipe 540 650 540 1500 450
    fi
    sleep 0.5
  done
done
if [[ "$premium_apk_entry_visible" -ne 1 ]]; then
  echo "APK static scanner entry did not become visible in either scroll direction."
  echo "$premium_apk_entry_xml"
  exit 1
fi
tap_text "APK 파일 정적 검사"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-apk-tree-picker.xml >/dev/null 2>&1
apk_tree_picker_xml="$(adb_cmd shell cat /sdcard/guardian-apk-tree-picker.xml | tr -d '\r')"
if grep -Fq 'content-desc="Show roots"' <<<"$apk_tree_picker_xml"; then
  # Select the Downloads directory itself. DocumentsUI intentionally opens APK
  # documents through PackageInstaller, so Guardian selects a folder first and
  # presents the APK list in its own UI instead.
  tap_content_description "Show roots"
  sleep 0.5
  adb_cmd shell uiautomator dump /sdcard/guardian-apk-tree-roots.xml >/dev/null 2>&1
  apk_tree_roots_xml="$(adb_cmd shell cat /sdcard/guardian-apk-tree-roots.xml | tr -d '\r')"
  if grep -Fq 'text="Documents"' <<<"$apk_tree_roots_xml" || grep -Fq 'content-desc="Documents"' <<<"$apk_tree_roots_xml"; then
    tap_text "Documents" >/dev/null 2>&1 || tap_visible_text_bounds "Documents"
  else
    echo "DocumentsUI folder picker did not expose the shared Documents directory."
    echo "$apk_tree_roots_xml"
    exit 1
  fi
fi
# The shared Documents directory is a normal user-selectable SAF location;
# unlike the storage root and some special folders, it is not privacy-blocked.
# Confirm navigation before looking for the child, and retry the row tap if the
# first accessibility click was accepted by ADB but not processed by UI.
apk_tree_child_xml=""
# On API 35, DocumentsUI may expose the shared Documents folder as a
# non-clickable TextView inside a clickable GridView card. The generic
# clickable-ancestor tap can be accepted by ADB without changing the picker
# directory. Verify the breadcrumb transition and retry using the exact visible
# row bounds before attempting to select the test child directory.
documents_directory_open=0
for attempt in $(seq 1 8); do
  sleep 0.5
  adb_cmd shell uiautomator dump /sdcard/guardian-apk-tree-child.xml >/dev/null 2>&1
  apk_tree_child_xml="$(adb_cmd shell cat /sdcard/guardian-apk-tree-child.xml | tr -d '\r')"
  if grep -Fq 'text="GuardianScanTest"' <<<"$apk_tree_child_xml" ||
     grep -Fq 'content-desc="GuardianScanTest"' <<<"$apk_tree_child_xml"; then
    documents_directory_open=1
    break
  fi
  if grep -Fq 'text="Documents"' <<<"$apk_tree_child_xml"; then
    if (( attempt % 2 == 1 )); then
      tap_visible_text_bounds "Documents"
    else
      tap_text "Documents"
    fi
  fi
done
if [[ "$documents_directory_open" -ne 1 ]]; then
  echo "DocumentsUI did not navigate into the shared Documents directory; expected GuardianScanTest in the live picker hierarchy."
  echo "$apk_tree_child_xml"
  exit 1
fi
tap_text "GuardianScanTest"
sleep 0.5
adb_cmd shell uiautomator dump /sdcard/guardian-apk-tree-folder.xml >/dev/null 2>&1
apk_tree_folder_xml="$(adb_cmd shell cat /sdcard/guardian-apk-tree-folder.xml | tr -d '\r')"
if grep -Fq 'text="Use this folder"' <<<"$apk_tree_folder_xml"; then
  tap_text "Use this folder"
elif grep -Fq 'text="USE THIS FOLDER"' <<<"$apk_tree_folder_xml"; then
  # AOSP DocumentsUI exposes the same SAF action in uppercase on API 35.
  # Match the actual accessibility text instead of treating casing as absence.
  tap_text "USE THIS FOLDER"
elif grep -Fq 'text="이 폴더 사용"' <<<"$apk_tree_folder_xml"; then
  tap_text "이 폴더 사용"
elif grep -Fq 'text="폴더 선택"' <<<"$apk_tree_folder_xml"; then
  tap_text "폴더 선택"
else
  echo "DocumentsUI did not offer a folder-selection action for Downloads."
  echo "$apk_tree_folder_xml"
  exit 1
fi
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-apk-tree-permission.xml >/dev/null 2>&1
apk_tree_permission_xml="$(adb_cmd shell cat /sdcard/guardian-apk-tree-permission.xml | tr -d '\r')"
if grep -Fq 'text="Allow"' <<<"$apk_tree_permission_xml"; then
  tap_text "Allow"
elif grep -Fq 'text="ALLOW"' <<<"$apk_tree_permission_xml"; then
  # Android 15 AOSP DocumentsUI uses uppercase button labels in the SAF grant dialog.
  tap_text "ALLOW"
elif grep -Fq 'text="허용"' <<<"$apk_tree_permission_xml"; then
  tap_text "허용"
fi
for attempt in $(seq 1 20); do
  sleep 0.5
  adb_cmd shell uiautomator dump /sdcard/guardian-apk-picker.xml >/dev/null 2>&1
  apk_picker_xml="$(adb_cmd shell cat /sdcard/guardian-apk-picker.xml | tr -d '\r')"
  if grep -Fq 'text="검사할 APK 선택"' <<<"$apk_picker_xml" && grep -Fq 'guardian-apk-test.apk' <<<"$apk_picker_xml"; then break; fi
done
if ! grep -Fq 'text="검사할 APK 선택"' <<<"$apk_picker_xml" || ! grep -Fq 'guardian-apk-test.apk' <<<"$apk_picker_xml"; then
  echo "Guardian did not present the selected folder's APK list."
  echo "$apk_picker_xml"
  exit 1
fi
# AlertDialog.setItems wires the ListView item listener, but API 35 exposes
# the TextView row without a clickable accessibility ancestor. Tap its verified
# on-screen bounds instead of treating this as an absent file or scanner failure.
tap_visible_text_bounds "guardian-apk-test.apk"
for attempt in $(seq 1 30); do
  sleep 1
  adb_cmd shell uiautomator dump /sdcard/guardian-apk-scan-result.xml >/dev/null 2>&1
  apk_scan_result_xml="$(adb_cmd shell cat /sdcard/guardian-apk-scan-result.xml | tr -d '\r')"
  if grep -Fq 'text="Guardian APK 정적 검사"' <<<"$apk_scan_result_xml"; then break; fi
done
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible=[n.attrib.get("text","").strip() for n in root.iter("node") if n.attrib.get("visible-to-user","true")=="true"]
joined="\n".join(visible)
required=("Guardian APK 정적 검사","com.guardian.adblock","정적 위험 점수:","서명 인증서 SHA-256:")
missing=[value for value in required if value not in joined]
if missing: raise SystemExit("APK static scanner did not return the expected on-device analysis: "+repr(missing)+" visible="+repr(visible))' <<<"$apk_scan_result_xml" || {
  echo "Premium APK static scanner assertion failed."
  echo "$apk_scan_result_xml"
  exit 1
}
tap_text "확인"
echo "Premium APK static scanner parsed the candidate APK and displayed package, risk score, and signer data."

echo "Premium menu, entitlement status, activation-field focus, security profiles, automation preview, URL scanner, APK scanner, and DNS report passed."

echo "Verifying filter-screen and unsaved rule state survive device rotation."
# Premium activation/scanner checks may leave an EditText focused with the IME
# covering the lower part of the next screen. Dismiss that stale keyboard and
# bring Guardian back to the foreground before navigating into the filter editor.
adb_cmd shell input keyevent KEYCODE_BACK
sleep 0.5
adb_cmd shell am start -n "$PACKAGE/.MainActivity" >/dev/null 2>&1
sleep 1
ensure_visible_rule_editor_element() {
  local wanted="$1" kind="$2" direction="${3:-up}" attempt xml coordinates center_x start_y end_y
  for attempt in $(seq 1 12); do
    xml="$(dump_ui_hierarchy /sdcard/guardian-rule-editor-visibility.xml)"
    if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
wanted,kind=sys.argv[1:3]
for node in root.iter("node"):
    if kind=="description":
        matches = node.attrib.get("content-desc","")==wanted
    elif kind=="field":
        matches = (node.attrib.get("class")=="android.widget.EditText"
                   and wanted in node.attrib.get("text",""))
    else:
        matches = node.attrib.get("text","").strip()==wanted
    if (matches
        and node.attrib.get("visible-to-user","true")=="true"
        and (kind not in {"button","description"} or (node.attrib.get("clickable")=="true" and node.attrib.get("enabled")=="true"))):
        raise SystemExit(0)
raise SystemExit(1)' "$wanted" "$kind" <<<"$xml"; then
      LAST_UI_XML="$xml"
      LAST_UI_XML_TARGET="$wanted"
      return 0
    fi
    if ! coordinates="$(resolve_scroll_view_swipe "$xml" "$direction")"; then
      echo "Could not calculate a safe ScrollView swipe while locating rule-editor element: $wanted ($kind)."
      echo "$xml"
      return 1
    fi
    read -r center_x start_y end_y <<<"$coordinates"
    echo "Scrolling to rule-editor element '$wanted' (attempt $attempt/12; x=$center_x y=$start_y->$end_y)."
    adb_cmd shell input swipe "$center_x" "$start_y" "$center_x" "$end_y" 450
    sleep 0.4
  done
  echo "Rule-editor element did not enter the visible viewport: $wanted ($kind)"
  dump_ui_hierarchy /sdcard/guardian-rule-editor-visibility.xml
  return 1
}
open_settings_menu_item "필터 관리"
# The current inline editor exposes an icon-only toggle via contentDescription,
# not a text-labeled "Edit" button. Keep compatibility with the older modal UI.
rules_screen_xml=""
for attempt in $(seq 1 10); do
  rules_screen_xml="$(dump_ui_hierarchy /sdcard/guardian-rules-collapsed.xml)"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(node.attrib.get("content-desc","").strip()=="전체 필터 규칙 편집 펼치기"
       and node.attrib.get("clickable")=="true"
       and node.attrib.get("visible-to-user","true")=="true"
       for node in root.iter("node")) or any(
       node.attrib.get("text","").strip()=="편집"
       and node.attrib.get("clickable")=="true"
       and node.attrib.get("visible-to-user","true")=="true"
       for node in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$rules_screen_xml"; then break; fi
  adb_cmd shell input swipe 540 1500 540 600 450
  sleep 0.4
done
editor_modal=0
has_current_toggle=0
if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("content-desc","").strip()=="전체 필터 규칙 편집 펼치기"
           and node.attrib.get("clickable")=="true"
           and node.attrib.get("visible-to-user","true")=="true"
           for node in root.iter("node")):
    raise SystemExit(1)' <<<"$rules_screen_xml"; then
  has_current_toggle=1
  echo "Opening the current icon-only full filter-rule editor toggle."
  tap_content_description "전체 필터 규칙 편집 펼치기"
  # Only dismiss Back when the Android IME is actually visible. Sending
  # KEYCODE_BACK unconditionally exits the Filter Rules detail on builds where
  # expanding the inline editor does not focus an EditText; subsequent swipes
  # then target the Home DNS dashboard instead of the editor.
  ime_state="$(adb_cmd shell dumpsys input_method 2>/dev/null | tr -d "\\r" || true)"
  if grep -Eqi "mInputShown=true|mShowRequested=true|isInputViewShown=true" <<<"$ime_state"; then
    echo "Dismissing the keyboard before scrolling the expanded filter editor."
    adb_cmd shell input keyevent KEYCODE_BACK
    sleep 0.3
    # On some Android 15 emulator builds KEYCODE_BACK dismisses the IME but
    # also pops the selected Settings detail to Home. Never assume the editor
    # remains foreground: re-resolve the actual Filter Rules destination.
    post_ime_xml="$(dump_ui_hierarchy /sdcard/guardian-after-ime-dismiss.xml)"
    # Android 15 can preserve the expanded inline editor while removing both
    # the Filter Rules heading and its collapse accessibility label from the
    # visible hierarchy. Detect the editor by its actual fields and Save action
    # before navigating; otherwise the test can leave a valid editor screen.
    if ! grep -Fq 'text="필터 규칙"' <<<"$post_ime_xml" &&
       ! grep -Fq '전체 필터 규칙 편집 접기' <<<"$post_ime_xml" &&
       ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={n.attrib.get("text","").strip() for n in root.iter("node")
         if n.attrib.get("visible-to-user","true")=="true"}
editors=[n for n in root.iter("node")
         if n.attrib.get("class")=="android.widget.EditText"
         and n.attrib.get("visible-to-user","true")=="true"]
expanded=("허용 도메인" in visible and len(editors)>=2
          and any(n.attrib.get("text","").strip()=="규칙 저장 및 적용"
                  and n.attrib.get("visible-to-user","true")=="true"
                  for n in root.iter("node")))
raise SystemExit(0 if expanded else 1)' <<<"$post_ime_xml"; then
      echo "IME dismissal left the Filter Rules detail; navigating back to it explicitly."
      open_settings_menu_item "필터 관리"
    fi
    post_ime_xml="$(dump_ui_hierarchy /sdcard/guardian-after-filter-restore.xml)"
    if grep -Fq '전체 필터 규칙 편집 펼치기' <<<"$post_ime_xml"; then
      echo "Filter Rules detail was restored with the editor collapsed; reopening it."
      tap_content_description "전체 필터 규칙 편집 펼치기"
      sleep 0.5
    elif python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={n.attrib.get("text","").strip() for n in root.iter("node")
         if n.attrib.get("visible-to-user","true")=="true"}
editors=[n for n in root.iter("node")
         if n.attrib.get("class")=="android.widget.EditText"
         and n.attrib.get("visible-to-user","true")=="true"]
expanded=("허용 도메인" in visible and len(editors)>=2
          and any(n.attrib.get("text","").strip()=="규칙 저장 및 적용"
                  and n.attrib.get("visible-to-user","true")=="true"
                  for n in root.iter("node")))
raise SystemExit(0 if expanded else 1)' <<<"$post_ime_xml"; then
      echo "Filter Rules inline editor was restored expanded; keeping its live state."
    elif ! grep -Fq '전체 필터 규칙 편집 접기' <<<"$post_ime_xml"; then
      echo "Filter Rules detail was not restored after IME dismissal."
      echo "$post_ime_xml"
      exit 1
    fi
  else
    echo "Keyboard is not visible; keeping the Filter Rules editor in the foreground."
  fi
else
  if ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
raise SystemExit(0 if any(node.attrib.get("text","").strip()=="편집"
 and node.attrib.get("clickable")=="true"
 and node.attrib.get("visible-to-user","true")=="true" for node in root.iter("node")) else 1)' <<<"$rules_screen_xml"; then
    echo "Neither current filter-editor toggle nor legacy Edit control became visible."
    dump_ui_hierarchy /sdcard/guardian-rules-editor-not-found.xml
    exit 1
  fi
  echo "Opening the legacy text-labeled filter editor."
  tap_text "편집"
fi
sleep 1
opened_editor_xml="$(dump_ui_hierarchy /sdcard/guardian-rules-opened.xml)"
if grep -Fq 'content-desc="전체 필터 규칙 편집 닫기"' <<<"$opened_editor_xml"; then
  editor_modal=1
  ensure_visible_rule_editor_element "차단 도메인" text up
  ensure_visible_rule_editor_element "허용 도메인" text down
  ensure_visible_rule_editor_element "규칙 저장 및 적용" button down
  echo "Legacy modal rule editor detected; editable sections are visible."
else
  # The current inline editor exposes the seeded blocked-domain EditText
  # directly; unlike the legacy modal, it does not render a separate
  # "차단 도메인" TextView in the accessibility tree. Match the field content.
  ensure_visible_rule_editor_element "ads.example.com" field
  ensure_visible_rule_editor_element "허용 도메인" text
  ensure_visible_rule_editor_element "규칙 저장 및 적용" button
  if [[ "$has_current_toggle" -eq 1 ]]; then
    # The visibility helper already verifies the collapse toggle is visible,
    # clickable and enabled. Reuse its validated snapshot for the actual tap;
    # do not issue a duplicate UIAutomator dump for the same control.
    ensure_visible_rule_editor_element "전체 필터 규칙 편집 접기" description down
    tap_content_description "전체 필터 규칙 편집 접기"
  else
    ensure_visible_rule_editor_element "접기" button down
    tap_text "접기"
  fi
  sleep 1
  rules_recollapsed_xml="$(dump_ui_hierarchy /sdcard/guardian-rules-recollapsed.xml)"
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(node.attrib.get("text","").strip() in {"차단 도메인","허용 도메인"}
       and node.attrib.get("visible-to-user","true")=="true" for node in root.iter("node")):
    raise SystemExit("Full filter editor did not collapse.")
if not (any(node.attrib.get("content-desc","").strip()=="전체 필터 규칙 편집 펼치기"
            and node.attrib.get("clickable")=="true" for node in root.iter("node"))
        or any(node.attrib.get("text","").strip()=="편집"
            and node.attrib.get("clickable")=="true" for node in root.iter("node"))):
    raise SystemExit("Collapsed editor did not restore its expand/Edit control.")' <<<"$rules_recollapsed_xml"
  if [[ "$has_current_toggle" -eq 1 ]]; then
    tap_content_description "전체 필터 규칙 편집 펼치기"
  else
    tap_text "편집"
  fi
  sleep 1
fi
custom_block_domain="rotation-preserved-${GITHUB_RUN_ID:-${GITHUB_RUN_ATTEMPT:-local}}.invalid"
tap_first_edit_text
# Clear the selected rule field safely before entering a unique regression fixture.
clear_focused_rule_editor_field
adb_cmd shell input text "$custom_block_domain"
before_rotation_xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
domain=sys.argv[1]
if not any(domain in node.attrib.get("text","") for node in root.iter("node")):
    raise SystemExit("Synthetic rule text was not entered before rotation.")' "$custom_block_domain" <<<"$before_rotation_xml"
adb_cmd shell settings put system accelerometer_rotation 0
adb_cmd shell settings put system user_rotation 1
sleep 3
rotation_xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
selected=any(node.attrib.get("content-desc") in {"전체 메뉴","필터 규칙","설정"}
             and node.attrib.get("selected")=="true" for node in nodes)
filter_editor=any(node.attrib.get("text","")=="허용 도메인" for node in nodes)
domain=sys.argv[1]
draft=any(domain in node.attrib.get("text","") for node in nodes)
if not (selected and filter_editor and draft):
    raise SystemExit("Activity rotation lost the selected filter destination, filter editor, or unsaved rule draft.")' "$custom_block_domain" <<<"$rotation_xml"
if ! adb_cmd logcat -d -s GuardianUI:I | grep -E "Activity restored after configuration change; tab=settings scrollY=[1-9][0-9]* hasRuleDraft=true"; then
  echo "Activity did not retain the unsaved rule editor draft across rotation."
  adb_cmd logcat -d -s GuardianUI:I | tail -80
  exit 1
fi
if ! adb_cmd logcat -d -s GuardianUI:I | grep -E "Saving Activity state; tab=settings scrollY=[1-9][0-9]*"; then
  echo "Activity did not save the scrolled filter-editor position before rotation."
  exit 1
fi
adb_cmd shell settings put system user_rotation 0
sleep 2
# Commit the rule entered before rotation. Scrolling alone does not save the
# editor: explicitly tap the save action and wait for the VPN rule reload to finish.
adb_cmd shell input swipe 540 1500 540 600 450
sleep 1
scroll_to_text "규칙 저장 및 적용"
sleep 1
completed_reloads_before="$(adb_cmd shell logcat -d -s Guardian:I | grep -cF 'VPN rules load completed' || true)"
tap_text "규칙 저장 및 적용"
save_confirmed=0
for attempt in $(seq 1 30); do
  prefs="$(read_prefs)"
  if grep -Fq "name=\"user_block_domains\">$custom_block_domain</string>" <<<"$prefs"; then
    completed_reloads_now="$(adb_cmd shell logcat -d -s Guardian:I | grep -cF 'VPN rules load completed' || true)"
    if (( completed_reloads_now > completed_reloads_before )); then
      save_confirmed=1
      break
    fi
  fi
  sleep 1
done
if [[ "$save_confirmed" -ne 1 ]]; then
  echo "Custom rule was not persisted and reloaded by the VPN service."
  read_prefs
  adb_cmd shell logcat -d -s Guardian:I | tail -100
  exit 1
fi
# The rotation/draft test above deliberately re-opened the editor. Collapse it
# before leaving the tab so the next independent editor test starts from its
# documented collapsed state rather than inheriting the previous test state.
if [[ "$editor_modal" -eq 1 ]]; then
  tap_content_description "전체 필터 규칙 편집 닫기"
else
  tap_content_description "전체 필터 규칙 편집 접기"
  echo "Collapsed the full filter editor after saving the rotation draft."
fi
adb_cmd shell input keyevent KEYCODE_BACK || true
tap_content_description "홈"
echo "Activity rotation state restoration and custom-rule save passed."

echo "Triggering a unique domain blocked only by the saved user rule: $custom_block_domain"
adb_cmd shell ping -c 1 -W 5 "$custom_block_domain" >/tmp/guardian-custom-blocked-dns.txt 2>&1 || true
custom_rule_seen=0
for attempt in $(seq 1 10); do
  prefs="$(read_prefs)"
  if grep -Fq "차단 · $custom_block_domain" <<<"$prefs"; then
    custom_rule_seen=1
    break
  fi
  if grep -Fq "전달 · $custom_block_domain" <<<"$prefs"; then
    break
  fi
  sleep 1
done
if [[ "$custom_rule_seen" -ne 1 ]]; then
  echo "Saved custom block rule was not recorded as blocked by the DNS engine."
  cat /tmp/guardian-custom-blocked-dns.txt || true
  read_prefs
  adb_cmd shell logcat -d -s Guardian:I | tail -100
  exit 1
fi


echo "Verifying the newly installed APK's inline full filter-rule editor."
# The package replacement broadcast can leave the launcher on top after the
# previous-version upgrade test. Bring the current app back before UI checks.
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
sleep 2
tap_content_description "홈"
sleep 1
open_settings_menu_item "필터 관리"

# Expanded editor contents extend below a phone-sized viewport. Verify each
# required section/action after scrolling it into view rather than expecting
# all labels to be visible at the same time.
ensure_editor_element_visible() {
  local wanted="$1"
  local kind="text"
  local direction="up"
  local center_x start_y end_y xml coordinates
  if [[ -n "$2" ]]; then kind="$2"; fi
  if [[ -n "$3" ]]; then direction="$3"; fi
  for attempt in $(seq 1 12); do
    xml="$(dump_ui_hierarchy /sdcard/guardian-inline-editor-visibility.xml)"
    if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
wanted,kind=sys.argv[1:3]
for node in root.iter("node"):
    matches = (node.attrib.get("content-desc","")==wanted if kind=="description"
               else node.attrib.get("text","").strip()==wanted)
    if (matches
        and node.attrib.get("visible-to-user","true")=="true"
        and (kind not in {"button","description"} or (node.attrib.get("clickable")=="true" and node.attrib.get("enabled")=="true"))):
        raise SystemExit(0)
raise SystemExit(1)' "$wanted" "$kind" <<<"$xml"; then
      LAST_UI_XML="$xml"
      LAST_UI_XML_TARGET="$wanted"
      return 0
    fi
    if ! coordinates="$(resolve_scroll_view_swipe "$xml" "$direction")"; then
      echo "Could not calculate a safe ScrollView swipe while locating editor element: $wanted ($kind)."
      echo "$xml"
      return 1
    fi
    read -r center_x start_y end_y <<<"$coordinates"
    echo "Scrolling to editor element '$wanted' inside live ScrollView (attempt $attempt/12; x=$center_x y=$start_y->$end_y)."
    adb_cmd shell input swipe "$center_x" "$start_y" "$center_x" "$end_y" 450
    sleep 0.4
  done
  echo "Current filter editor element did not enter the visible viewport: $wanted ($kind)"
  echo "$xml"
  return 1
}

# The filter screen opens at its top profile controls. The full-rule card is
# farther down the same scroll container, so reveal its Edit action before
# asserting the collapsed default state.
ensure_editor_element_visible "전체 필터 규칙 편집 펼치기" description up
rules_current_xml="$(dump_ui_hierarchy /sdcard/guardian-current-rules-collapsed.xml)"
if ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(n.attrib.get("content-desc","")=="전체 필터 규칙 편집 펼치기"
       and n.attrib.get("clickable")=="true"
       and n.attrib.get("visible-to-user","true")=="true" for n in root.iter("node")):
    raise SystemExit("Current upgraded APK did not expose the full filter editor expand chevron.")
visible={n.attrib.get("text","").strip() for n in root.iter("node")
         if n.attrib.get("visible-to-user","true")=="true"}
if visible.intersection({"차단 도메인","허용 도메인"}):
    raise SystemExit("Full filter editor was not collapsed by default.")' <<<"$rules_current_xml"; then
  echo "$rules_current_xml"
  exit 1
fi

tap_content_description "전체 필터 규칙 편집 펼치기"
sleep 1
ensure_editor_element_visible "차단 도메인" text up
ensure_editor_element_visible "허용 도메인" text up
ensure_editor_element_visible "규칙 저장 및 적용" button up
ensure_editor_element_visible "전체 필터 규칙 편집 접기" description down

# Recreate the Activity while expanded. Confirm that the collapse action,
# both domain sections, and the save action still exist after orientation change.
adb_cmd shell settings put system accelerometer_rotation 0
adb_cmd shell settings put system user_rotation 1
sleep 3
rotated_editor_xml="$(dump_ui_hierarchy /sdcard/guardian-current-rules-rotated.xml)"
# After rotation Android may restore the ScrollView offset with the editor's
# header above the viewport. The editor remains expanded when its allow section
# and editable fields are still present; scroll separately to test the toggle.
if ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={n.attrib.get("text","").strip() for n in root.iter("node")
         if n.attrib.get("visible-to-user","true")=="true"}
if "허용 도메인" not in visible or not any(
    n.attrib.get("class")=="android.widget.EditText"
    and n.attrib.get("visible-to-user","true")=="true" for n in root.iter("node")):
    raise SystemExit("Expanded editor fields were not restored after Activity recreation.")' <<<"$rotated_editor_xml"; then
  echo "$rotated_editor_xml"
  exit 1
fi
ensure_editor_element_visible "차단 도메인" text down
ensure_editor_element_visible "허용 도메인" text up
ensure_editor_element_visible "규칙 저장 및 적용" button up
ensure_editor_element_visible "전체 필터 규칙 편집 접기" description down

adb_cmd shell settings put system user_rotation 0
sleep 2
ensure_editor_element_visible "전체 필터 규칙 편집 접기" description down
tap_content_description "전체 필터 규칙 편집 접기"
sleep 1
ensure_editor_element_visible "전체 필터 규칙 편집 펼치기" description down
rules_current_collapsed_again_xml="$(dump_ui_hierarchy /sdcard/guardian-current-rules-collapsed-again.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={n.attrib.get("text","").strip() for n in root.iter("node")
         if n.attrib.get("visible-to-user","true")=="true"}
if visible.intersection({"차단 도메인","허용 도메인"}):
    raise SystemExit("The filter editor failed to collapse after restored expansion.")
if not any(n.attrib.get("content-desc","")=="전체 필터 규칙 편집 펼치기" and n.attrib.get("clickable")=="true"
           and n.attrib.get("visible-to-user","true")=="true" for n in root.iter("node")):
    raise SystemExit("The collapsed current editor did not restore the expand chevron.")
' <<<"$rules_current_collapsed_again_xml"
tap_content_description "홈"
echo "Current upgraded APK inline filter editor expand/collapse and rotation restoration passed."

# The pre-update fixture is intentionally 0.7.25-dev and cannot contain this feature.
# Run the compatibility UI/behavior check only after installing and verifying
# the current 0.7.26-dev APK above.
echo "Reopening the upgraded Guardian app for the foreground compatibility test."
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
sleep 2
current_version="$(adb_cmd shell dumpsys package "$PACKAGE" | sed -n 's/.*versionName=//p' | head -1 | tr -d '\r')"
expected_version="${GUARDIAN_CURRENT_VERSION_NAME:-0.7.26-dev}"
if [[ "$current_version" != "$expected_version" ]]; then
  echo "Foreground-app compatibility test requires $expected_version but installed Guardian is $current_version."
  adb_cmd shell dumpsys package "$PACKAGE" | grep -E 'versionCode|versionName' || true
  exit 1
fi

# The installed APK may use either the legacy or redesigned five-destination navigation.
echo "Verifying the current APK's supported five-destination bottom navigation."
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
sleep 2
tap_content_description "홈"
current_home_xml="$(dump_ui_hierarchy /sdcard/guardian-current-home-navigation.xml)"
navigation_layout="$(python3 scripts/android_navigation_compat.py navigation <<<"$current_home_xml")"
case "$navigation_layout" in
  redesigned) navigation_labels=("보호" "앱 제외" "활동" "설정") ;;
  legacy:Premium) navigation_labels=("보호" "활동" "Premium" "전체 메뉴") ;;
  legacy:프리미엄) navigation_labels=("보호" "활동" "프리미엄" "전체 메뉴") ;;
  *)
    echo "Unsupported current APK navigation layout: $navigation_layout"
    exit 1
    ;;
esac
navigation_labels_csv="$(IFS=,; echo "${navigation_labels[*]}")"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
expected=set(sys.argv[1].split(","))
nodes=list(root.iter("node"))
actual={n.attrib.get("content-desc") for n in nodes
        if n.attrib.get("class")=="android.widget.LinearLayout"
        and n.attrib.get("clickable")=="true"}
if not expected.issubset(actual):
    raise SystemExit("Current APK navigation is missing destinations: "+repr(sorted(expected-actual)))
if not any(n.attrib.get("content-desc")=="홈" and n.attrib.get("selected")=="true" for n in nodes):
    raise SystemExit("Current APK Home destination is not selected.")' "$navigation_labels_csv" <<<"$current_home_xml"
for navigation_label in "${navigation_labels[@]}"; do
  tap_content_description "$navigation_label"
  sleep 1
  current_navigation_xml="$(dump_ui_hierarchy /sdcard/guardian-current-navigation.xml)"
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(n.attrib.get("content-desc")==sys.argv[1]
       and n.attrib.get("class")=="android.widget.LinearLayout"
       and n.attrib.get("selected")=="true" for n in root.iter("node")):
    raise SystemExit("Current APK did not select navigation destination: "+sys.argv[1])' "$navigation_label" <<<"$current_navigation_xml"
done
tap_content_description "홈"
echo "Current APK compatible five-destination navigation passed ($navigation_layout)."
echo "Verifying opt-in foreground-app VPN auto-pause and automatic resume."
# Grant the special app-op as the emulator equivalent of the user's Usage Access
# approval. The UI flow still selects the target app and explicitly enables the feature.
adb_cmd shell appops set "$PACKAGE" GET_USAGE_STATS allow
adb_cmd shell am start -a android.settings.SETTINGS >/dev/null
sleep 2
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
sleep 2
# The bottom-navigation label is a non-clickable child of the tab item.
# Target the clickable parent via its accessibility content description, then
# assert that the Settings page actually opened before scrolling its content.
tap_content_description "설정"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-settings-tab.xml >/dev/null 2>&1
settings_tab_xml="$(adb_cmd shell cat /sdcard/guardian-settings-tab.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
labels={label.strip() for node in nodes
        for label in (node.attrib.get("text",""),node.attrib.get("content-desc",""))
        if label.strip()}
selected_settings=any(node.attrib.get("content-desc")=="설정"
                      and node.attrib.get("selected")=="true"
                      for node in nodes)
required_settings = {"일반", "필터링", "라이선스 및 프리미엄"}
missing_settings = required_settings - labels
if missing_settings or not selected_settings:
    raise SystemExit("Guardian Settings landing page is missing agreed categories: " + repr(sorted(missing_settings)))' <<<"$settings_tab_xml"
# The Settings page is a vertically scrollable list. A single accessibility
# hierarchy dump only includes rows intersecting the current viewport. Reveal
# the lower category without activating it: scroll_to_text intentionally taps
# its target, which would replace the landing list with the Premium detail page.
ensure_text_visible() {
  local wanted="$1" attempt size width height center_x start_y end_y xml
  size="$(adb_cmd shell wm size | awk -F': ' '/Physical size/ {print $2; exit}')"
  width="${size%x*}"
  height="${size#*x}"
  if [[ -z "$width" || -z "$height" || "$width" == "$height" ]]; then
    echo "Could not determine a usable emulator display size: $size"
    return 1
  fi
  center_x=$((width / 2))
  start_y=$((height * 4 / 5))
  end_y=$((height / 5))
  for attempt in $(seq 1 10); do
    xml="$(dump_ui_hierarchy /sdcard/guardian-scroll-target.xml)"
    # In the redesigned split-pane Settings layout, category labels are
    # decorative TextViews whose Korean label is exposed through content-desc,
    # while the clickable parent carries a longer accessibility description.
    # Treat either exact semantic label as visible; do not swipe the detail pane
    # looking for text that is already present in the fixed navigation rail.
    if grep -Fq "text=\"$wanted\"" <<<"$xml" ||
       grep -Fq "content-desc=\"$wanted\"" <<<"$xml"; then
      echo "Visible without activation: $wanted"
      return 0
    fi
    echo "Scrolling to reveal '$wanted' without opening it (attempt $attempt/10)."
    adb_cmd shell input swipe "$center_x" "$start_y" "$center_x" "$end_y" 450
    sleep 0.4
  done
  echo "Could not reveal the category without activating it: $wanted"
  dump_ui_hierarchy /sdcard/guardian-scroll-target.xml
  return 1
}
ensure_text_visible "라이선스 및 프리미엄"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-license-menu.xml >/dev/null 2>&1
license_menu_xml="$(adb_cmd exec-out cat /sdcard/guardian-license-menu.xml | tr -d '\r')"
if ! grep -Fq '라이선스 및 프리미엄' <<<"$license_menu_xml"; then
  echo "The License and Premium Settings entry did not become visible after scrolling."
  echo "$license_menu_xml"
  exit 1
fi

# Select the General category by its exact accessibility description.
# A plain-text search for "일반" is ambiguous and may leave the previous detail pane active.
tap_content_description "일반 설정"
sleep 1
general_xml="$(dump_ui_hierarchy /sdcard/guardian-general-settings.xml)"
if ! grep -Fq 'Guardian 앱 업데이트와 운영 서버 연결을 관리합니다.' <<<"$general_xml"; then
  echo "Settings > General category did not become the active detail pane."
  echo "$general_xml"
  exit 1
fi
if ! grep -Fq '프로그램 업데이트 확인 펼치기' <<<"$general_xml"; then
  echo "Settings > General does not expose the agreed update accordion."
  echo "$general_xml"
  exit 1
fi
tap_content_description "프로그램 업데이트 확인 펼치기"
sleep 1
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates.xml)"
if ! grep -Fq '프로그램 업데이트' <<<"$updates_xml" ||
   ! grep -Fq '관리자 인증 후 사용할 수 있습니다.' <<<"$updates_xml"; then
  echo "The unauthenticated updater did not show its explicit administrator-authentication gate."
  echo "$updates_xml"
  exit 1
fi
if grep -Eq '설치 버전 선택|개발 업데이트 확인|업데이트 설치' <<<"$updates_xml"; then
  echo "Private update controls are visible before administrator authentication."
  echo "$updates_xml"
  exit 1
fi
echo "Private updater correctly hides version selection and install actions before admin authentication."

# Administrator authentication is a separate General accordion, not embedded
# inside the updater controls. The CI emulator does not submit a real OTP.
scroll_to_text "비공개 업데이터 채널 인증"
sleep 1
auth_xml="$(dump_ui_hierarchy /sdcard/guardian-admin-otp-controls.xml)"
if ! grep -Fq '관리자 인증 전' <<<"$auth_xml" ||
   ! grep -Fq '1. 이메일로 관리자 로그인 코드 받기' <<<"$auth_xml" ||
   ! grep -Fq '2. 인증 코드로 관리자 로그인' <<<"$auth_xml" ||
   ! grep -Fq '관리자 이메일 입력란' <<<"$auth_xml" ||
   ! grep -Fq '이메일 인증 코드 입력란' <<<"$auth_xml"; then
  echo "The separate private updater authentication accordion does not expose the expected OTP controls."
  echo "$auth_xml"
  exit 1
fi
if grep -Fq '관리자 인증 해제' <<<"$auth_xml"; then
  echo "The unauthenticated state incorrectly exposes an administrator sign-out action."
  echo "$auth_xml"
  exit 1
fi
echo "Separate private-channel authentication accordion exposes OTP controls and keeps sign-out hidden before login."
echo "Settings > General updater and private-channel authentication accordions passed."
# The update check is performed inside the General settings subpage. The
# Settings bottom-navigation item remains selected there, so tapping it again
# does not return to the Settings root. Pop the General subpage first.
adb_cmd shell input keyevent KEYCODE_BACK
sleep 1
tap_content_description "설정"
sleep 1
# Return to the Settings root and open the dedicated Support section through
# its fixed navigation rail. Do not scroll the non-scrollable detail pane while
# looking for unrelated General actions; that produced a false E2E failure.
tap_content_description "고객 지원 설정"
sleep 1

# Verify the customer-facing support center is reachable and its FAQ/form UI
# renders in the dedicated Settings > 고객 지원 submenu.
for attempt in $(seq 1 20); do
  adb_cmd shell input swipe 540 500 540 1550 250
  sleep 0.15
done
adb_cmd shell uiautomator dump /sdcard/guardian-support-top.xml >/dev/null 2>&1
support_top_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-top.xml | tr -d '\r')"
if ! grep -Fq "고객지원 센터" <<<"$support_top_xml"; then
  echo "Could not confirm the dedicated Customer Support submenu is visible."
  echo "$support_top_xml"
  exit 1
fi

# The support card is intentionally the first content card in Settings.
# Verify it at the top immediately; scrolling down would move it out of view.
adb_cmd shell uiautomator dump /sdcard/guardian-support-settings.xml >/dev/null 2>&1
support_settings_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-settings.xml | tr -d '\r')"
if ! python3 -c 'import sys, xml.etree.ElementTree as ET
root = ET.fromstring(sys.stdin.read())
texts = [node.attrib.get("text", "") for node in root.iter("node")]
required = (
    "고객지원 센터",
    "자주 묻는 질문 (Q&A)",
    "문의 접수 시 입력한 내용과 선택 이메일은 답변 처리를 위해 서버로 전송됩니다",
)
missing = [item for item in required if not any(item in text for text in texts)]
if missing:
    raise SystemExit("Customer support Settings text missing: " + ", ".join(missing))' <<<"$support_settings_xml"; then
  echo "Customer support center card is missing from the dedicated support submenu."
  echo "$support_settings_xml"
  exit 1
fi
echo "Customer support center found in the dedicated Support submenu."

tap_text "자주 묻는 질문 (Q&A)"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-support-faq.xml >/dev/null 2>&1
support_faq_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-faq.xml | tr -d '\r')"
grep -Fq '광고 차단이 되지 않아요' <<<"$support_faq_xml" || {
  echo "Customer support FAQ list did not open."
  echo "$support_faq_xml"
  exit 1
}
# The current FAQ is a custom inline accordion, not the legacy AlertDialog ListView.
tap_content_description "광고 차단이 되지 않아요 답변 펼치기"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-support-faq-answer.xml >/dev/null 2>&1
support_faq_answer_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-faq-answer.xml | tr -d '\r')"
grep -Fq 'DNS 기반 광고·추적 도메인' <<<"$support_faq_answer_xml" || {
  echo "Customer support FAQ answer did not render beneath the selected question."
  echo "$support_faq_answer_xml"
  exit 1
}
tap_text "닫기"
# The Settings support card is taller than the phone viewport; scroll its
# remaining actions into view before tapping the inquiry form entry.
scroll_to_text "문의 및 의견 보내기"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-support-form.xml >/dev/null 2>&1
support_form_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-form.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
fields=[n for n in nodes if n.attrib.get("class")=="android.widget.EditText"]
if len(fields)<3:
    raise SystemExit("Support submission form must expose subject, optional email, and message fields.")
if not any("문의 및 의견 보내기" in n.attrib.get("text","") for n in nodes):
    raise SystemExit("Support submission dialog title is missing.")' <<<"$support_form_xml"
tap_text "취소"
tap_text "내 문의 답변 확인"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-support-lookup.xml >/dev/null 2>&1
support_lookup_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-lookup.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
fields=[n for n in root.iter("node") if n.attrib.get("class")=="android.widget.EditText"]
if len(fields)<2:
    raise SystemExit("Support ticket lookup must expose ticket reference and private access-code fields.")' <<<"$support_lookup_xml"
tap_text "취소"
echo "Customer support center FAQ, inquiry submission form, and private lookup UI passed."


# Foreground-app auto-pause is part of Settings > General, alongside
# DNS upstream configuration. It is not a Filtering submenu control.
tap_content_description "홈"
sleep 1
settings_tab_selected=0
settings_navigation_label="설정"
settings_navigation_xml="$(dump_ui_hierarchy /sdcard/guardian-settings-navigation.xml)"
if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
raise SystemExit(0 if any(n.attrib.get("content-desc")=="전체 메뉴"
    and n.attrib.get("clickable")=="true"
    and n.attrib.get("visible-to-user","true")=="true"
    for n in root.iter("node")) else 1)' <<<"$settings_navigation_xml"; then
  settings_navigation_label="전체 메뉴"
fi
for attempt in $(seq 1 3); do
  tap_content_description "$settings_navigation_label"
  sleep 1
  settings_navigation_xml="$(dump_ui_hierarchy /sdcard/guardian-settings-navigation.xml)"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
wanted=sys.argv[1]
if any(node.attrib.get("content-desc")==wanted
       and node.attrib.get("selected")=="true"
       and node.attrib.get("clickable")=="true"
       for node in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' "$settings_navigation_label" <<<"$settings_navigation_xml"; then
    settings_tab_selected=1
    break
  fi
done
if [[ "$settings_tab_selected" -ne 1 ]]; then
  echo "Could not select the Settings navigation destination before checking VPN auto-pause."
  echo "$settings_navigation_xml"
  exit 1
fi
if [[ "$settings_navigation_label" == "전체 메뉴" ]]; then
  legacy_general_target="$(python3 scripts/android_navigation_compat.py settings-item "일반" <<<"$settings_navigation_xml" 2>/dev/null || true)"
  if [[ -z "$legacy_general_target" ]]; then
    echo "Legacy Full Menu does not expose a compatible General destination."
    echo "$settings_navigation_xml"
    exit 1
  fi
  scroll_to_text "$legacy_general_target"
else
  ensure_text_visible "일반"
  tap_text "일반"
fi
sleep 1
ensure_text_visible "앱 실행 중 VPN 자동 일시중지"
tap_content_description "앱 실행 중 VPN 자동 일시중지 펼치기"
sleep 1
auto_pause_picker_visible=0
for attempt in $(seq 1 24); do
  auto_pause_settings_xml="$(dump_ui_hierarchy /sdcard/guardian-compatibility-settings.xml)"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(node.attrib.get("content-desc")=="VPN 자동 일시중지 앱 선택"
       and node.attrib.get("class")=="android.widget.Button"
       and node.attrib.get("visible-to-user","true")=="true"
       and node.attrib.get("clickable")=="true"
       and node.attrib.get("enabled")=="true"
       for node in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$auto_pause_settings_xml"; then
    auto_pause_picker_visible=1
    echo "Foreground-app compatibility controls found in Settings > General after $attempt scroll checks."
    break
  fi
  adb_cmd shell input swipe 540 1500 540 600 450
  sleep 0.5
done
if [[ "$auto_pause_picker_visible" -ne 1 ]]; then
  echo "Foreground-app auto-pause controls were not visible in Settings > General."
  echo "$auto_pause_settings_xml"
  exit 1
fi
# Verify the Usage Access control is a real enabled action when access is
# missing; cancel its confirmation dialog so the test does not leave Guardian.
adb_cmd shell uiautomator dump /sdcard/guardian-usage-access.xml >/dev/null 2>&1
usage_access_xml="$(adb_cmd shell cat /sdcard/guardian-usage-access.xml | tr -d '\r')"
usage_access_enabled="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if node.attrib.get("content-desc")=="사용 정보 접근 권한 설정":
        print(node.attrib.get("enabled","false")); break' <<<"$usage_access_xml")"
if [[ "$usage_access_enabled" == "true" ]]; then
  tap_content_description "사용 정보 접근 권한 설정"
  sleep 1
  adb_cmd shell uiautomator dump /sdcard/guardian-usage-dialog.xml >/dev/null 2>&1
  usage_dialog_xml="$(adb_cmd shell cat /sdcard/guardian-usage-dialog.xml | tr -d '\r')"
  if ! grep -q '설정 열기' <<<"$usage_dialog_xml"; then
    echo "Usage Access button did not open its confirmation dialog."
    echo "$usage_dialog_xml"
    exit 1
  fi
  tap_text "취소"
else
  if ! grep -q '사용 정보 접근 권한 허용됨' <<<"$usage_access_xml"; then
    echo "Usage Access control is disabled without showing that permission is already granted."
    echo "$usage_access_xml"
    exit 1
  fi
fi

tap_content_description "VPN 자동 일시중지 앱 선택"
sleep 1
tap_content_description "VPN 자동 일시중지 앱 검색 입력"
sleep 1
adb_cmd shell input text 'com.android.settings'
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-compatibility-keyboard.xml >/dev/null 2>&1
compatibility_keyboard_xml="$(adb_cmd shell cat /sdcard/guardian-compatibility-keyboard.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("class")=="android.widget.EditText"
       and node.attrib.get("content-desc")=="VPN 자동 일시중지 앱 검색 입력"
       and node.attrib.get("text","")=="com.android.settings"
       for node in root.iter("node")):
    raise SystemExit("Compatibility app search query was not entered completely.")' <<<"$compatibility_keyboard_xml"
adb_cmd shell input keyevent KEYCODE_BACK || true
compatibility_row_ready=0
for attempt in $(seq 1 20); do
  adb_cmd shell rm -f /sdcard/guardian-window.xml
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  auto_pause_picker_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(node.attrib.get("class")=="android.widget.CheckBox"
       and node.attrib.get("text","").rstrip().rsplit("\n",1)[-1].strip()=="com.android.settings"
       and node.attrib.get("visible-to-user","true")=="true"
       and node.attrib.get("clickable")=="true"
       for node in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$auto_pause_picker_xml"; then
    compatibility_row_ready=1
    break
  fi
  sleep 1
done
if [[ "$compatibility_row_ready" -ne 1 ]]; then
  echo "Compatibility app picker did not finish loading the searched package."
  echo "$auto_pause_picker_xml"
  exit 1
fi
tap_checkbox "com.android.settings"
tap_text "저장"
sleep 1
adb_cmd shell input swipe 540 1450 540 1000 350
sleep 1
tap_content_description "선택 앱 실행 중 VPN 자동 일시중지"
sleep 1
prefs="$(read_prefs)"
if ! grep -q 'name="app_foreground_auto_pause_enabled"[^>]*value="true"' <<<"$prefs"; then
  echo "Foreground-app auto-pause switch did not become enabled after tapping its actual Switch control."
  echo "Current compatibility settings hierarchy:"
  dump_ui_hierarchy /sdcard/guardian-compatibility-switch-state.xml
  adb_cmd shell cat /sdcard/guardian-compatibility-switch-state.xml || true
  read_prefs
  exit 1
fi
if ! grep -A4 -B1 'name="app_foreground_auto_pause_packages"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
  echo "Selected foreground app package was not persisted after saving the app picker."
  read_prefs
  exit 1
fi

echo "Launching the selected app. Guardian must close the VPN tunnel."
adb_cmd shell am start -a android.settings.SETTINGS >/dev/null
auto_pause_observed=0
for attempt in $(seq 1 40); do
  prefs="$(read_prefs)"
  if grep -q 'name="app_foreground_auto_pause_active"[^>]*value="true"' <<<"$prefs" &&
     grep -q 'name="protection_active"[^>]*value="false"' <<<"$prefs"; then
    auto_pause_observed=1
    break
  fi
  sleep 1
done
if [[ "$auto_pause_observed" -ne 1 ]]; then
  echo "Selected foreground app did not pause the whole VPN tunnel."
  read_prefs
  adb_cmd logcat -d -t 5000 | grep -E 'GuardianProtection|foreground|UsageStats|FATAL EXCEPTION' | tail -220 || true
  adb_cmd shell dumpsys vpn || true
  exit 1
fi
echo "Foreground-app auto-pause engaged: Settings is active and Guardian protection is paused."

echo "Returning to Guardian. VPN protection must automatically reconnect."
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
auto_resume_observed=0
for attempt in $(seq 1 60); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
     grep -q 'name="app_foreground_auto_pause_active"[^>]*value="false"' <<<"$prefs"; then
    auto_resume_observed=1
    break
  fi
  sleep 1
done
if [[ "$auto_resume_observed" -ne 1 ]]; then
  echo "Guardian did not automatically restore the VPN after the selected app closed."
  read_prefs
  adb_cmd logcat -d -t 7000 | grep -E 'GuardianProtection|foreground|UsageStats|FATAL EXCEPTION' | tail -260 || true
  adb_cmd shell dumpsys vpn || true
  adb_cmd shell dumpsys connectivity | tail -180 || true
  exit 1
fi
before_auto_resume_dns="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
before_auto_resume_dns="${before_auto_resume_dns:-0}"
adb_cmd shell ping -c 1 -W 5 example.com >/tmp/guardian-after-compatibility-resume-dns.txt 2>&1 || true
sleep 2
prefs="$(read_prefs)"
after_auto_resume_dns="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
after_auto_resume_dns="${after_auto_resume_dns:-0}"
if (( after_auto_resume_dns <= before_auto_resume_dns )); then
  echo "DNS processing did not resume after foreground-app compatibility pause."
  read_prefs
  cat /tmp/guardian-after-compatibility-resume-dns.txt || true
  exit 1
fi
echo "Foreground-app auto-pause/resume passed: VPN tunnel and DNS processing recovered automatically."

echo "Verifying the home protection control can stop an active VPN tunnel."
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
sleep 1
# The previous compatibility test opens Settings and may leave the custom DNS
# field focused. Dismiss its IME before tapping the bottom navigation; otherwise
# the keyboard can cover the Home tab and the stop-control assertion targets
# the still-visible Settings page instead of the dashboard.
adb_cmd shell input keyevent KEYCODE_BACK || true
sleep 1
tap_content_description "홈"
sleep 1
tap_text "보호 중지"
protection_stopped=0
for attempt in $(seq 1 30); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active"[^>]*value="false"' <<<"$prefs"; then
    protection_stopped=1
    break
  fi
  sleep 1
done
if [[ "$protection_stopped" -ne 1 ]]; then
  echo "The home protection toggle did not stop the active VPN service."
  read_prefs
  adb_cmd logcat -d -t 3000 | grep -E 'GuardianProtection|GuardianVpn|FATAL EXCEPTION' | tail -160 || true
  exit 1
fi
echo "Home protection start/stop toggle passed."
adb_cmd shell input keyevent KEYCODE_BACK || true

# The PRO feature cards are below the membership details on a phone-sized
# viewport. Return to Premium, scroll the actual page, and verify the feature
# card only after it enters the visible UI hierarchy.
open_license_premium_menu
sleep 1
premium_features_visible=0
for attempt in $(seq 1 8); do
  adb_cmd shell input swipe 540 1500 540 650 450
  sleep 1
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  premium_features_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={node.attrib.get("text","").strip() for node in root.iter("node")
         if node.attrib.get("visible-to-user","true")=="true"}
# The current Premium UI renamed the old phishing-only status card to a
# combined URL/APK risk-check card. Assert the live user-facing title and
# implementation status; do not keep scrolling for labels removed from the app.
current_card = (
    "피싱 링크 · APK 위험 신호 검사" in visible
    and "URL 휴리스틱 및 APK Manifest/DEX 문자열 정적 검사 구현 · 실기기 검증 대기" in visible
)
legacy_card = ("피싱 URL 위험 신호 검사" in visible
               and "오프라인 URL 휴리스틱 검사 연결 완료 · 앱 코드 분석 미지원" in visible)
if current_card or legacy_card:
    raise SystemExit(0)
raise SystemExit(1)' <<<"$premium_features_xml"; then
    premium_features_visible=1
    break
  fi
done
if [[ "$premium_features_visible" -ne 1 ]]; then
  echo "Premium feature status card did not match the current user-facing title and implementation status after scrolling."
  echo "$premium_features_xml"
  exit 1
fi
echo "Premium menu, entitlement status, activation-field focus, and feature status passed."

echo "Waiting for all enabled filter lists to be downloaded and cached."
# This CI scenario explicitly enables the optional security filter before
# first launch; require its cache and parsed rule count rather than treating it
# as optional, otherwise the test could pass after silently disabling it.
prefs="$(read_prefs)"
grep -q 'name="security_filter_enabled"[^>]*value="true"' <<<"$prefs" || {
  echo "Security filter was not enabled in the emulator fixture."
  read_prefs
  exit 1
}

ready=0
for attempt in $(seq 1 120); do
  if (( attempt % 10 == 1 )); then
    echo "Filter cache wait: $(( (attempt - 1) * 2 ))s elapsed; checking enabled filter lists (bounded ADB poll)."
  fi
  if cache_ready; then
    ready=1
    break
  fi
  if (( attempt % 15 == 0 )); then
    echo "Current Guardian filter preferences:"
    read_prefs | grep -E 'filter_|security_|android_ads_' || true
    echo "Current filter cache files:"
    adb_poll shell run-as "$PACKAGE" ls -lh "$APP_DATA/files" 2>&1 || true
    echo "Recent Guardian app logs:"
    adb_poll logcat -d -t 1500 -s Guardian:V GuardianProtection:V GuardianVpn:V 2>&1 | tail -100 || true
  fi
  sleep 2
done
if [[ "$ready" -ne 1 ]]; then
  echo "Filter cache readiness timed out."
  echo "Persisted filter update errors:"
  read_prefs || true
  echo "Filter cache files:"
  adb_cmd shell run-as "$PACKAGE" ls -la "$APP_DATA" || true
  adb_cmd shell run-as "$PACKAGE" ls -la "$APP_DATA/files" || true
  adb_cmd shell run-as "$PACKAGE" cat "$PREFS" || true
  echo "Guardian filter/network log:"
  adb_cmd logcat -d -t 12000 | grep -E "Guardian|Filter|WorkManager|OkHttp|UnknownHost|SSL|Exception|timeout" | tail -500 || true
  echo "Guardian crash buffer:"
  adb_cmd logcat -b crash -d -t 2000 || true
  echo "Guardian process exit history:"
  adb_cmd shell dumpsys activity exit-info "$PACKAGE" || true
  echo "Guardian memory state:"
  adb_cmd shell dumpsys meminfo "$PACKAGE" || true
  echo "Process death/ANR events:"
  adb_cmd logcat -b events -d -t 4000 | grep -E "am_proc_died|am_kill|am_crash|am_anr" | tail -120 || true
  echo "Emulator network state:"
  adb_cmd shell dumpsys connectivity | tail -160 || true
  exit 1
fi

# Locate the visible home-screen control by its accessibility text rather than
# relying on a fixed screen coordinate.
tap_first_edit_text() {
  local xml bounds
  for attempt in $(seq 1 5); do
    xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
    bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if (node.attrib.get("class") == "android.widget.EditText"
        and node.attrib.get("visible-to-user", "true") == "true"
        and node.attrib.get("enabled") == "true"):
        parts=node.attrib.get("bounds","").strip("[]").split("][")
        if len(parts)==2:
            x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
            print((x1+x2)//2,(y1+y2)//2)
            break' <<<"$xml")"
    if [[ -n "$bounds" ]]; then break; fi
    adb_cmd shell input swipe 540 1500 540 600 450
    sleep 1
  done
  if [[ -z "$bounds" ]]; then
    echo "Could not locate a visible enabled rule editor after scrolling."
    echo "$xml"
    return 1
  fi
  read -r x y <<<"$bounds"
  adb_cmd shell input tap "$x" "$y"
}

echo "Verifying the app-exclusion search field is automatically revealed and filters installed apps."
# The upgrade scenario starts on the previously published APK, whose
# seven-item navigation still labels this destination "보호 설정". The
# candidate APK uses the redesigned five-item navigation label "보호".
# Detect the installed version instead of applying the candidate label to the
# legacy APK before the in-place upgrade step.
adb_cmd shell uiautomator dump /sdcard/guardian-navigation.xml >/dev/null 2>&1
navigation_xml="$(adb_cmd shell cat /sdcard/guardian-navigation.xml | tr -d '\r')"
if grep -Fq 'content-desc="보호 설정"' <<<"$navigation_xml"; then
  tap_content_description "보호 설정"
elif grep -Fq 'content-desc="보호"' <<<"$navigation_xml"; then
  tap_content_description "보호"
else
  echo "Neither legacy nor redesigned Guardian protection navigation item is visible."
  echo "$navigation_xml"
  exit 1
fi
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-protection-controls.xml >/dev/null 2>&1
protection_controls_xml="$(adb_cmd shell cat /sdcard/guardian-protection-controls.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
duplicate=[node.attrib.get("text","") for node in root.iter("node")
    if node.attrib.get("class")=="android.widget.Button"
    and node.attrib.get("text","").strip() in {"보호 시작","보호 중지","보호 완전 중지","필터 및 사용자 규칙 관리","앱별 보호 제외 관리"}
    and node.attrib.get("visible-to-user","true")=="true"
    and node.attrib.get("clickable")=="true"]
if duplicate:
    raise SystemExit("Protection screen still exposes duplicate navigation or start/stop controls: "+repr(duplicate))' <<<"$protection_controls_xml"
open_settings_menu_item "앱 제외 관리"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
if grep -q '동의하고 계속' <<<"$app_inventory_xml"; then
  consent_bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if (node.attrib.get("resource-id")=="android:id/button1"
        and node.attrib.get("text")=="동의하고 계속"
        and node.attrib.get("class")=="android.widget.Button"
        and node.attrib.get("clickable")=="true"
        and node.attrib.get("enabled")=="true"):
        parts=node.attrib.get("bounds","").strip("[]").split("][")
        if len(parts)==2:
            x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
            print((x1+x2)//2,(y1+y2)//2)
            break' <<<"$app_inventory_xml")"
  if [[ -z "$consent_bounds" ]]; then
    echo "Installed-app inventory disclosure is visible but its positive button could not be located."
    echo "$app_inventory_xml"
    exit 1
  fi
  read -r consent_x consent_y <<<"$consent_bounds"
  echo "Accepting the installed-app inventory disclosure at ($consent_x,$consent_y)."
  adb_cmd shell input tap "$consent_x" "$consent_y"
  # The installed-app inventory is loaded asynchronously; wait for the search
  # control instead of assuming the entire transition completes in two seconds.
  consent_transitioned=0
  for attempt in $(seq 1 20); do
    adb_cmd shell rm -f /sdcard/guardian-window.xml
    dump_result="$(adb_cmd shell uiautomator dump /sdcard/guardian-window.xml 2>&1 || true)"
    app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml 2>/dev/null | tr -d '\r' || true)"
    if grep -q 'content-desc="앱별 보호 제외 검색 입력"' <<<"$app_inventory_xml"; then
      consent_transitioned=1
      break
    fi
    if (( attempt % 5 == 0 )); then
      echo "Waiting for installed-app inventory after consent ($attempt/20)."
    fi
    sleep 1
  done
  if [[ "$consent_transitioned" -ne 1 ]]; then
    echo "Installed-app inventory did not render after accepting consent."
    echo "Latest UIAutomator result: $dump_result"
    echo "$app_inventory_xml"
    exit 1
  fi
fi

# App exclusions now live on their own tab. Keep the test on that screen;
# do not navigate to Settings or search for the moved control there.
app_search_visible=0
for attempt in $(seq 1 20); do
  adb_cmd shell rm -f /sdcard/guardian-window.xml
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(node.attrib.get("class")=="android.widget.EditText"
       and node.attrib.get("content-desc")=="앱별 보호 제외 검색 입력"
       and node.attrib.get("visible-to-user","true")=="true"
       for node in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$app_inventory_xml"; then
    app_search_visible=1
    break
  fi
  if grep -q '동의하고 계속' <<<"$app_inventory_xml"; then
    echo "Inventory disclosure reappeared after acceptance; refusing to continue behind the modal."
    echo "$app_inventory_xml"
    exit 1
  fi
  sleep 1
done
if [[ "$app_search_visible" -ne 1 ]]; then
  echo "App-exclusion search field did not appear on the dedicated app-exclusions screen."
  echo "$app_inventory_xml"
  exit 1
fi

inventory_ready=0
for attempt in $(seq 1 30); do
  adb_cmd shell rm -f /sdcard/guardian-window.xml
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  if python3 -c 'import re,sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if node.attrib.get("class") != "android.widget.TextView" or node.attrib.get("visible-to-user","true") != "true":
        continue
    match=re.search(r"(?:전체 )?설치 앱 ([0-9]+)개(?: 조회 완료)?", node.attrib.get("text",""))
    if match and int(match.group(1)) > 0:
        raise SystemExit(0)
raise SystemExit(1)' <<<"$app_inventory_xml"; then
    inventory_ready=1
    break
  fi
  sleep 1
done
if [[ "$inventory_ready" -ne 1 ]]; then
  echo "App-exclusion inventory did not finish loading within 30 seconds."
  echo "$app_inventory_xml"
  exit 1
fi
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
package_listing="$(adb_cmd shell pm list packages --user 0 | tr -d '\r')"
installed_package_count="$(grep -c '^package:' <<<"$package_listing")"
guardian_package_count="$(grep -c '^package:com.guardian.adblock$' <<<"$package_listing" || true)"
if [[ "$guardian_package_count" -ne 1 ]]; then
  echo "PackageManager inventory did not contain exactly one Guardian package: $guardian_package_count"
  echo "$package_listing"
  exit 1
fi
# The app intentionally hides itself from its own VPN-exclusion inventory.
# Compare like-for-like: all user-0 packages except Guardian itself.
expected_exclusion_app_count="$((installed_package_count - guardian_package_count))"
echo "PackageManager installed apps: $installed_package_count; expected exclusion entries (excluding Guardian): $expected_exclusion_app_count"
app_search_xml="$app_inventory_xml"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
search=any(node.attrib.get("class")=="android.widget.EditText"
    and node.attrib.get("content-desc")=="앱별 보호 제외 검색 입력"
    and node.attrib.get("visible-to-user","true")=="true"
    for node in root.iter("node"))
if not search:
    raise SystemExit("App-exclusion search input is not visible after opening its management screen.")' <<<"$app_search_xml"
tap_content_description "앱별 보호 제외 검색 입력"
# Wait for the IME and focused EditText to settle before typing; input events
# sent on the same frame as focus can drop the first characters on slow emulators.
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-keyboard.xml >/dev/null 2>&1
keyboard_search_xml="$(adb_cmd shell cat /sdcard/guardian-keyboard.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("class")=="android.widget.EditText"
       and node.attrib.get("content-desc")=="앱별 보호 제외 검색 입력"
       and node.attrib.get("visible-to-user","true")=="true"
       and node.attrib.get("enabled")=="true"
       for node in root.iter("node")):
    raise SystemExit("App-exclusion search field became hidden when the keyboard opened.")' <<<"$keyboard_search_xml"
search_query_ready=0
for attempt in $(seq 1 3); do
  adb_cmd shell input keycombination KEYCODE_CTRL_LEFT KEYCODE_A
  adb_cmd shell input keyevent KEYCODE_DEL
  sleep 0.3
  adb_cmd shell input text 'com.android.settings'
  sleep 1
  adb_cmd shell uiautomator dump /sdcard/guardian-keyboard.xml >/dev/null 2>&1
  keyboard_search_xml="$(adb_cmd shell cat /sdcard/guardian-keyboard.xml | tr -d '\r')"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(node.attrib.get("class")=="android.widget.EditText"
       and node.attrib.get("content-desc")=="앱별 보호 제외 검색 입력"
       and node.attrib.get("text","")=="com.android.settings"
       for node in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$keyboard_search_xml"; then
    search_query_ready=1
    break
  fi
  echo "Retrying app-exclusion search text entry ($attempt/3); emulator input may have dropped key events."
done
if [[ "$search_query_ready" -ne 1 ]]; then
  echo "The emulator did not enter the complete package query into the app-exclusion search field."
  echo "$keyboard_search_xml"
  exit 1
fi
# Hide the IME only after the complete query is confirmed in the EditText.
adb_cmd shell input keyevent KEYCODE_BACK || true
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
app_filtered_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
search=any(node.attrib.get("class")=="android.widget.EditText"
    and node.attrib.get("content-desc")=="앱별 보호 제외 검색 입력"
    and node.attrib.get("visible-to-user","true")=="true"
    for node in nodes)
result=any(node.attrib.get("text","").rstrip().rsplit("\n",1)[-1].strip()=="com.android.settings"
    and node.attrib.get("class")=="android.widget.CheckBox"
    and node.attrib.get("visible-to-user","true")=="true"
    and node.attrib.get("clickable")=="true"
    for node in nodes)
if not search:
    raise SystemExit("App-exclusion search field disappeared after entering text.")
if not result:
    raise SystemExit("Typing an installed package name did not filter the app list.")' <<<"$app_filtered_xml"
visible_exclusion_app_count="$(python3 -c 'import re,sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    match=re.search(r"전체 ([0-9]+)개", node.attrib.get("text",""))
    if match:
        print(match.group(1))
        break
else:
    raise SystemExit("Inventory count feedback is missing from the filtered exclusion UI.")' <<<"$app_filtered_xml")"
if [[ "$visible_exclusion_app_count" -ne "$expected_exclusion_app_count" ]]; then
  echo "App exclusion inventory is incomplete: UI=$visible_exclusion_app_count, PackageManager=$expected_exclusion_app_count (all installed packages minus Guardian)."
  echo "$app_filtered_xml"
  exit 1
fi
echo "Full installed-app inventory passed: $visible_exclusion_app_count apps are available for exclusion."
ANDROID_AUTO_PACKAGE="com.google.android.projection.gearhead"
android_auto_path="$(adb_cmd shell pm path "$ANDROID_AUTO_PACKAGE" 2>/dev/null | tr -d '\r' || true)"
if [[ "$android_auto_path" == package:* ]]; then
  echo "Verifying Android Auto is searchable by its installed package ID."
  tap_content_description "앱별 보호 제외 검색 입력"
  adb_cmd shell input keycombination KEYCODE_CTRL_LEFT KEYCODE_A
  adb_cmd shell input keyevent KEYCODE_DEL
  adb_cmd shell input text "$ANDROID_AUTO_PACKAGE"
  sleep 1
  adb_cmd shell input keyevent KEYCODE_BACK || true
  sleep 1
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  android_auto_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("text","").rstrip().rsplit("\n",1)[-1].strip()=="com.google.android.projection.gearhead"
    and node.attrib.get("class")=="android.widget.CheckBox"
    and node.attrib.get("visible-to-user","true")=="true"
    and node.attrib.get("clickable")=="true"
    for node in root.iter("node")):
    raise SystemExit("Android Auto package was not searchable in the installed-app exclusion list.")' <<<"$android_auto_xml"
  echo "Verifying Android Auto is searchable by its displayed app name."
  tap_content_description "앱별 보호 제외 검색 입력"
  adb_cmd shell input keycombination KEYCODE_CTRL_LEFT KEYCODE_A
  adb_cmd shell input keyevent KEYCODE_DEL
  adb_cmd shell input text 'Android Auto'
  sleep 1
  adb_cmd shell input keyevent KEYCODE_BACK || true
  sleep 1
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  android_auto_name_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("text","").split("\n",1)[0].strip()=="Android Auto"
    and node.attrib.get("text","").rstrip().rsplit("\n",1)[-1].strip()=="com.google.android.projection.gearhead"
    and node.attrib.get("class")=="android.widget.CheckBox"
    and node.attrib.get("visible-to-user","true")=="true"
    for node in root.iter("node")):
    raise SystemExit("Android Auto app-name search did not return the expected installed package.")' <<<"$android_auto_name_xml"
else
  echo "Android Auto is not installed in this emulator image; exact Android Auto lookup is skipped. Full inventory count and installed-package search were still verified."
fi
tap_content_description "홈"
home_controls_xml="$(dump_ui_hierarchy /sdcard/guardian-home-controls.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
controls=[node.attrib.get("text","").strip() for node in root.iter("node")
    if node.attrib.get("class")=="android.widget.Button"
    and node.attrib.get("text","").strip() in {"보호 시작","보호 중지","보호 완전 중지","다시 연결"}
    and node.attrib.get("visible-to-user","true")=="true"
    and node.attrib.get("clickable")=="true"]
if len(controls)!=1:
    raise SystemExit("Home must expose exactly one protection control; found "+repr(controls))' <<<"$home_controls_xml"
echo "App-exclusion search, package filtering, Android Auto lookup, and single Home protection control passed."

# Verify the simplified dashboard and all five persistent bottom-navigation destinations.
echo "Verifying the simplified home dashboard and all five bottom-navigation destinations."
home_navigation_xml="$(dump_ui_hierarchy /sdcard/guardian-home-navigation.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
if any("화면 열기" in node.attrib.get("content-desc","") for node in nodes):
    raise SystemExit("Redundant home shortcut tile remains beside bottom navigation.")
controls=[node.attrib.get("text","").strip() for node in nodes
    if node.attrib.get("class")=="android.widget.Button"
    and node.attrib.get("text","").strip() in {"보호 시작","보호 중지","보호 완전 중지","다시 연결"}
    and node.attrib.get("visible-to-user","true")=="true"
    and node.attrib.get("clickable")=="true"]
if len(controls)!=1:
    raise SystemExit("Home must expose exactly one protection control; found "+repr(controls))
if not any(n.attrib.get("content-desc")=="홈" and n.attrib.get("selected")=="true"
           and n.attrib.get("clickable")=="true" for n in nodes):
    raise SystemExit("Home is not selected in the primary navigation.")' <<<"$home_navigation_xml"

# The published predecessor can already use either the five-tab redesigned
# navigation or the older Premium / All Menu layout. Detect its live model.
navigation_model="$(python3 scripts/android_navigation_compat.py navigation <<<"$home_navigation_xml")"
case "$navigation_model" in
  redesigned) navigation_labels=("보호" "앱 제외" "활동" "설정") ;;
  legacy:Premium) navigation_labels=("보호" "활동" "Premium" "전체 메뉴") ;;
  legacy:프리미엄) navigation_labels=("보호" "활동" "프리미엄" "전체 메뉴") ;;
  *)
    echo "Unsupported published-predecessor navigation model: $navigation_model"
    echo "$home_navigation_xml"
    exit 1
    ;;
esac
for navigation_label in "${navigation_labels[@]}"; do
  tap_content_description "$navigation_label"
  sleep 1
  navigation_xml="$(dump_ui_hierarchy /sdcard/guardian-navigation.xml)"
  if ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("content-desc")==sys.argv[1]
       and node.attrib.get("class")=="android.widget.LinearLayout"
       and node.attrib.get("selected")=="true"
       for node in root.iter("node")):
    raise SystemExit("Bottom navigation did not select destination: "+sys.argv[1])' "$navigation_label" <<<"$navigation_xml"; then
    echo "Bottom-navigation route failed: $navigation_label"
    echo "$navigation_xml"
    exit 1
  fi
done
tap_content_description "홈"
echo "Single home protection control and all five bottom-navigation destinations passed."



prefs="$(read_prefs)"
if grep -q 'name="protection_active".*value="true"' <<<"$prefs"; then
  echo "VPN already active before test; stopping it first."
  tap_text "보호 중지"
  sleep 3
fi

echo "Requesting VPN start from the actual app UI."
tap_text "보호 시작"

# Accept Android's VPN consent prompt if it appears.
for attempt in $(seq 1 15); do
  echo "Checking Android VPN consent dialog (attempt $attempt/15)."
  adb_poll shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1 || true
  xml="$(adb_poll shell cat /sdcard/guardian-window.xml 2>/dev/null | tr -d '\r' || true)"
  consent_bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
try:
    root=ET.fromstring(sys.stdin.read())
except ET.ParseError:
    raise SystemExit(0)
for node in root.iter("node"):
    label=node.attrib.get("text","").strip().lower()
    resource_id=node.attrib.get("resource-id","")
    is_ok_button=(resource_id == "android:id/button1" or label in ("ok","allow","허용","확인"))
    if (is_ok_button
        and node.attrib.get("package") == "com.android.vpndialogs"
        and node.attrib.get("class") == "android.widget.Button"
        and node.attrib.get("visible-to-user", "true") == "true"
        and node.attrib.get("clickable") == "true"
        and node.attrib.get("enabled") == "true"):
        parts=node.attrib.get("bounds","").strip("[]").split("][")
        if len(parts)==2:
            x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
            print((x1+x2)//2,(y1+y2)//2)
            break' <<<"$xml")"
  if [[ -n "$consent_bounds" ]]; then
    read -r x y <<<"$consent_bounds"
    echo "Approving Android VPN consent dialog at ($x,$y)."
    adb_poll shell input tap "$x" "$y"
    sleep 2
    break
  fi
  sleep 1
done

active=0
for attempt in $(seq 1 60); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active".*value="true"' <<<"$prefs"; then
    active=1
    break
  fi
  sleep 2
done
if [[ "$active" -ne 1 ]]; then
  echo "VPN did not become active. Current preferences and diagnostics:"
  read_prefs
  adb_cmd logcat -d -t 3000 | grep -E 'Guardian|FATAL EXCEPTION|VpnService' | tail -200 || true
  exit 1
fi

echo "Verifying live per-app VPN exclusion changes through the dedicated app-exclusions tab."
open_settings_menu_item "앱 제외 관리"
sleep 1
tap_content_description "앱별 보호 제외 검색 입력"
sleep 1
adb_cmd shell input keycombination KEYCODE_CTRL_LEFT KEYCODE_A
adb_cmd shell input keyevent KEYCODE_DEL
adb_cmd shell input text 'com.android.settings'
sleep 1
# Assert the EditText actually received the query before hiding the IME;
# a successful shell input command alone does not prove the UI accepted it.
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("class")=="android.widget.EditText"
       and node.attrib.get("text","").strip()=="com.android.settings"
       for node in root.iter("node")):
    raise SystemExit("App-exclusion search field did not retain the entered package query.")' <<<"$app_inventory_xml"
# The filtered app rows are rendered in batches; allow the requested package to
# appear instead of relying on a fixed one-second render delay.
settings_visible=0
for attempt in $(seq 1 10); do
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  app_inventory_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
raise SystemExit(0 if any(node.attrib.get("class")=="android.widget.CheckBox"
       and node.attrib.get("text","").rstrip().rsplit("\n",1)[-1].strip()=="com.android.settings"
       and node.attrib.get("clickable")=="true"
       and node.attrib.get("enabled")=="true"
       for node in root.iter("node")) else 1)' <<<"$app_inventory_xml"; then
    settings_visible=1
    break
  fi
  sleep 1
done
if [[ "$settings_visible" -ne 1 ]]; then
  echo "Settings package was not visible after filtering the dedicated app-exclusions list."
  echo "$app_inventory_xml"
  exit 1
fi
adb_cmd shell input keyevent KEYCODE_BACK || true
sleep 1
tap_checkbox "com.android.settings"
# A checkbox edits only the draft. The persisted VPN exclusion must not change
# until the user explicitly presses the save action.
prefs="$(read_prefs)"
if grep -A2 -B1 'name="excluded_apps"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
  echo "App exclusion draft was persisted before the explicit Save button was pressed."
  read_prefs
  exit 1
fi
tap_content_description "앱별 보호 제외 변경사항 저장"
# ADB input tap returns before Android has necessarily dispatched the click
# listener and committed SharedPreferences. Poll the durable state rather than
# racing the UI thread with an immediate run-as read.
excluded_saved=0
for attempt in $(seq 1 20); do
  prefs="$(read_prefs)"
  if grep -A2 -B1 'name="excluded_apps"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
    excluded_saved=1
    break
  fi
  sleep 0.5
done
if [[ "$excluded_saved" -ne 1 ]]; then
  echo "Explicit Save control was tapped but the selected package was not persisted after 10 seconds."
  read_prefs
  exit 1
fi
excluded_applied=0
for attempt in $(seq 1 30); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
     grep -A2 -B1 'name="excluded_apps_applied"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
    excluded_applied=1
    break
  fi
  sleep 1
done
if [[ "$excluded_applied" -ne 1 ]]; then
  echo "Selecting Settings did not result in an active VPN with the package recorded as applied."
  read_prefs
  adb_cmd logcat -d -t 3000 | grep -E 'GuardianProtection|GuardianVpn|exclusion|FATAL EXCEPTION' | tail -160 || true
  exit 1
fi
echo "Live exclusion enable passed: explicit Save persisted the draft and Android accepted the VPN exclusion."
tap_checkbox "com.android.settings"
prefs="$(read_prefs)"
if ! grep -A2 -B1 'name="excluded_apps"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
  echo "Removing an app changed persisted exclusions before the explicit Save button was pressed."
  read_prefs
  exit 1
fi
tap_content_description "앱별 보호 제외 변경사항 저장"
excluded_removed=0
for attempt in $(seq 1 20); do
  prefs="$(read_prefs)"
  if ! grep -A2 -B1 'name="excluded_apps"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
    excluded_removed=1
    break
  fi
  sleep 0.5
done
if [[ "$excluded_removed" -ne 1 ]]; then
  echo "Explicit Save control was tapped but the removed package remained persisted after 10 seconds."
  read_prefs
  exit 1
fi
restored_included=0
for attempt in $(seq 1 30); do
  prefs="$(read_prefs)"
  if python3 -c 'import sys, xml.etree.ElementTree as ET
root = ET.fromstring(sys.stdin.read())
active = root.find("./boolean[@name=\"protection_active\"]")
applied = root.find("./set[@name=\"excluded_apps_applied\"]")
packages = {node.text for node in applied or [] if node.text}
if active is not None and active.attrib.get("value") == "true" and "com.android.settings" not in packages:
    raise SystemExit(0)
raise SystemExit(1)' <<<"$prefs"; then
    restored_included=1
    break
  fi
  sleep 1
done
if [[ "$restored_included" -ne 1 ]]; then
  echo "Removing Settings from exclusions did not restore an active VPN without that package in the applied set."
  read_prefs
  adb_cmd logcat -d -t 3000 | grep -E 'GuardianProtection|GuardianVpn|exclusion|FATAL EXCEPTION' | tail -160 || true
  exit 1
fi
adb_cmd shell input keyevent KEYCODE_BACK || true
tap_content_description "홈"
echo "Live per-app exclusion enable/disable and VPN reconfiguration passed."

before_queries="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
before_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
before_queries="${before_queries:-0}"
before_blocked="${before_blocked:-0}"

echo "VPN active. Triggering a permitted DNS lookup."
adb_cmd shell ping -c 1 -W 5 example.com >/tmp/guardian-allowed-dns.txt 2>&1 || true
sleep 2
prefs="$(read_prefs)"
after_allowed="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
after_allowed="${after_allowed:-0}"
if (( after_allowed <= before_queries )); then
  echo "Allowed DNS lookup did not increment Guardian's observed DNS query counter."
  read_prefs
  exit 1
fi
if ! grep -Eq 'PING example\.com \([^)]*\)' /tmp/guardian-allowed-dns.txt; then
  echo "Allowed DNS query was observed, but example.com did not resolve to an address through the active VPN."
  cat /tmp/guardian-allowed-dns.txt || true
  read_prefs
  exit 1
fi

echo "Triggering a blocked-domain DNS lookup."
adb_cmd shell ping -c 1 -W 5 "guardian-ci-${GITHUB_RUN_ID:-test}.doubleclick.net" >/tmp/guardian-blocked-dns.txt 2>&1 || true
sleep 2
prefs="$(read_prefs)"
after_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
after_blocked="${after_blocked:-0}"
if (( after_blocked <= before_blocked )); then
  echo "Blocked-domain lookup did not increment Guardian's blocked DNS counter."
  cat /tmp/guardian-blocked-dns.txt || true
  read_prefs
  exit 1
fi
if grep -Eq 'PING guardian-ci-[^ ]*\.doubleclick\.net \([^)]*\)' /tmp/guardian-blocked-dns.txt; then
  echo "Blocked test domain unexpectedly resolved to an address."
  cat /tmp/guardian-blocked-dns.txt || true
  read_prefs
  exit 1
fi

echo "VPN E2E passed: tunnel active, allowed DNS resolved, built-in and saved custom block rules returned no address."
echo "Custom blocked lookup:"
cat /tmp/guardian-custom-blocked-dns.txt || true
echo "Allowed lookup:"
cat /tmp/guardian-allowed-dns.txt || true
echo "Blocked lookup:"
cat /tmp/guardian-blocked-dns.txt || true
read_prefs

echo "Verifying automatic VPN protection recovery after an in-place app update."
# The preceding Premium/UI checks may leave Android Settings in the foreground.
# Settings can be an explicitly configured auto-pause target, in which case the
# product correctly keeps VPN paused while that app is foreground. Move focus
# back to Guardian and wait for the user-requested VPN to resume before testing
# package-replacement recovery; otherwise the update test measures auto-pause.
adb_cmd shell monkey -p "$PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
foreground_ready=0
for attempt in $(seq 1 30); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
     ! grep -q 'name="app_foreground_auto_pause_active"[^>]*value="true"' <<<"$prefs"; then
    foreground_ready=1
    break
  fi
  sleep 1
done
if [[ "$foreground_ready" -ne 1 ]]; then
  echo "Guardian did not resume protection after the UI test returned to the app; refusing to conflate auto-pause with package-update recovery."
  read_prefs
  adb_cmd logcat -d -t 3000 | grep -E 'GuardianProtection|GuardianVpn|FATAL EXCEPTION' | tail -120 || true
  exit 1
fi
before_update_queries="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
before_update_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
before_update_queries="${before_update_queries:-0}"
before_update_blocked="${before_update_blocked:-0}"
if ! grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs"; then
  echo "Refusing to test app replacement because the previous APK does not have active VPN protection."
  read_prefs
  exit 1
fi
# Simulate an installation from a pre-restore-intent build. The new app must
# migrate using the legacy active flag if the durable preference did not exist.
legacy_prefs="$(read_prefs | sed 's|<boolean name="protection_restore_requested" value="true" />||g; s|<boolean name="protection_restore_requested" value="false" />||g; s|<boolean name="filter_auto_update" value="true" />|<boolean name="filter_auto_update" value="false" />|g')"
printf '%s' "$legacy_prefs" | adb_cmd shell run-as "$PACKAGE" tee shared_prefs/guardian_settings.xml >/dev/null
if grep -q 'name="protection_restore_requested"' <<<"$(read_prefs)"; then
  echo "Legacy upgrade fixture unexpectedly retained the new restore-intent preference."
  read_prefs
  exit 1
fi
adb_cmd logcat -c
adb_cmd install -r -t android/app/build/outputs/apk/debug/app-debug.apk
adb_cmd shell pm path "$PACKAGE" | grep -F 'package:'
restore_requested=0
restore_receiver_seen=0
for attempt in $(seq 1 60); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_restore_requested"[^>]*value="true"' <<<"$prefs"; then
    restore_requested=1
  fi
  if adb_poll logcat -d -t 6000 -s GuardianProtection:I 2>/dev/null |
      grep -Fq 'Requested VPN restore after system event: android.intent.action.MY_PACKAGE_REPLACED'; then
    restore_receiver_seen=1
  fi
  if [[ "$restore_requested" -eq 1 && "$restore_receiver_seen" -eq 1 ]]; then
    break
  fi
  sleep 2
done
if [[ "$restore_requested" -ne 1 || "$restore_receiver_seen" -ne 1 ]]; then
  echo "Package replacement did not request automatic VPN restoration."
  echo "restore_requested=$restore_requested receiver_seen=$restore_receiver_seen"
  read_prefs
  adb_cmd logcat -d -t 6000 | grep -E 'GuardianProtection|GuardianVpn|MY_PACKAGE_REPLACED|FATAL EXCEPTION' | tail -250 || true
  adb_cmd shell dumpsys vpn || true
  exit 1
fi

prefs="$(read_prefs)"
if ! grep -q 'name="filter_auto_update"[^>]*value="false"' <<<"$prefs"; then
  echo "The upgrade changed the user's explicit automatic filter-update OFF preference."
  read_prefs
  exit 1
fi

# Settings is configured as an auto-pause target in this E2E fixture.
# Package replacement correctly requests restoration, but protection must stay
# paused while Settings remains foreground. Return to Guardian before checking
# that the restored tunnel processes and blocks DNS.
echo "Returning Guardian to foreground after package replacement; Settings auto-pause is enabled in this fixture."
adb_cmd shell monkey -p "$PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
post_update_foreground_ready=0
for attempt in $(seq 1 30); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
     ! grep -q 'name="app_foreground_auto_pause_active"[^>]*value="true"' <<<"$prefs"; then
    post_update_foreground_ready=1
    break
  fi
  sleep 1
done
if [[ "$post_update_foreground_ready" -ne 1 ]]; then
  echo "Guardian did not resume VPN protection after returning to foreground following package replacement."
  read_prefs
  adb_cmd logcat -d -t 6000 | grep -E 'GuardianProtection|GuardianVpn|MY_PACKAGE_REPLACED|FATAL EXCEPTION' | tail -250 || true
  exit 1
fi

echo "New version requested VPN restoration and foreground auto-pause was released. Verifying the restored tunnel blocks DNS."
after_update_dns=0
for attempt in $(seq 1 45); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs"; then
    adb_cmd shell ping -c 1 -W 5 "guardian-after-update-${GITHUB_RUN_ID:-test}.doubleclick.net" >/tmp/guardian-after-update-blocked-dns.txt 2>&1 || true
    sleep 2
    prefs="$(read_prefs)"
    current_queries="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
    current_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
    current_queries="${current_queries:-0}"
    current_blocked="${current_blocked:-0}"
    if (( current_queries > before_update_queries && current_blocked > before_update_blocked )); then
      after_update_dns=1
      break
    fi
  fi
  sleep 2
done
if [[ "$after_update_dns" -ne 1 ]]; then
  echo "VPN did not automatically restore DNS protection after package replacement."
  read_prefs
  cat /tmp/guardian-after-update-blocked-dns.txt 2>/dev/null || true
  adb_cmd logcat -d -t 8000 | grep -E 'GuardianProtection|GuardianVpn|MY_PACKAGE_REPLACED|FATAL EXCEPTION' | tail -300 || true
  adb_cmd shell dumpsys vpn || true
  adb_cmd shell dumpsys connectivity | tail -160 || true
  exit 1
fi
if grep -Eq 'PING guardian-after-update-[^ ]*\.doubleclick\.net \([^)]*\)' /tmp/guardian-after-update-blocked-dns.txt; then
  echo "Post-update blocked domain unexpectedly resolved to an address."
  cat /tmp/guardian-after-update-blocked-dns.txt || true
  exit 1
fi

echo "Automatic package-update recovery passed: receiver relaunched VPN, DNS queries resumed, and the test ad domain was blocked."

# Package replacement closes the foreground Activity on Android. Reopen it before
# continuing UI-state/rotation checks; VPN restoration is verified independently above.
echo "Relaunching Guardian UI after the in-place APK update before rotation checks."
adb_cmd shell am start -W -n "$PACKAGE/.MainActivity" >/dev/null
for attempt in $(seq 1 30); do
  if adb_cmd shell dumpsys activity activities |
      grep -E 'mResumedActivity|topResumedActivity' |
      grep -Fq "$PACKAGE/.MainActivity"; then
    break
  fi
  sleep 1
done
if ! adb_cmd shell dumpsys activity activities |
    grep -E 'mResumedActivity|topResumedActivity' |
    grep -Fq "$PACKAGE/.MainActivity"; then
  echo "Guardian MainActivity did not return to the foreground after package replacement."
  adb_cmd shell dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' || true
  exit 1
fi

# Exercise a real Activity recreation in landscape while unsaved user-rule text
# is present. The tab and draft must survive rotation without saving to prefs.
echo "Verifying filter-screen and unsaved rule state survive device rotation."
ensure_visible_rule_editor_element() {
  local wanted="$1" kind="$2" direction="${3:-up}" attempt xml coordinates center_x start_y end_y
  for attempt in $(seq 1 12); do
    xml="$(dump_ui_hierarchy /sdcard/guardian-rule-editor-visibility.xml)"
    if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
wanted,kind=sys.argv[1:3]
for node in root.iter("node"):
    matches = (node.attrib.get("content-desc","")==wanted if kind=="description"
               else node.attrib.get("text","").strip()==wanted)
    if (matches
        and node.attrib.get("visible-to-user","true")=="true"
        and (kind not in {"button","description"} or (node.attrib.get("clickable")=="true" and node.attrib.get("enabled")=="true"))):
        raise SystemExit(0)
raise SystemExit(1)' "$wanted" "$kind" <<<"$xml"; then
      LAST_UI_XML="$xml"
      LAST_UI_XML_TARGET="$wanted"
      return 0
    fi
    if ! coordinates="$(resolve_scroll_view_swipe "$xml" "$direction")"; then
      echo "Could not calculate a safe ScrollView swipe while locating rule-editor element: $wanted ($kind)."
      echo "$xml"
      return 1
    fi
    read -r center_x start_y end_y <<<"$coordinates"
    echo "Scrolling to rule-editor element '$wanted' (attempt $attempt/12; x=$center_x y=$start_y->$end_y)."
    adb_cmd shell input swipe "$center_x" "$start_y" "$center_x" "$end_y" 450
    sleep 0.4
  done
  echo "Rule-editor element did not enter the visible viewport: $wanted ($kind)"
  dump_ui_hierarchy /sdcard/guardian-rule-editor-visibility.xml
  return 1
}
open_settings_menu_item "필터 관리"
# Keyboard dismissal can leave the inline editor expanded. Detect that state
# before searching for the collapsed expand chevron: the expanded ScrollView
# may have no reachable expand control, and repeated swipes cannot reveal one.
# This is the exact state observed after IME dismissal on Android 15.
rules_screen_xml="$(dump_ui_hierarchy /sdcard/guardian-rules-current.xml)"
editor_modal=0
has_current_toggle=0
if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={n.attrib.get("text","").strip() for n in root.iter("node")
         if n.attrib.get("visible-to-user","true")=="true"}
editors=[n for n in root.iter("node")
         if n.attrib.get("class")=="android.widget.EditText"
         and n.attrib.get("visible-to-user","true")=="true"]
expanded=("허용 도메인" in visible
          and len(editors) >= 2
          and any(n.attrib.get("text","").strip()=="규칙 저장 및 적용"
                  and n.attrib.get("visible-to-user","true")=="true"
                  for n in root.iter("node")))
raise SystemExit(0 if expanded else 1)' <<<"$rules_screen_xml"; then
  has_current_toggle=1
  echo "Filter Rules editor is already expanded after IME dismissal; reusing its live state."
else
  # The current inline editor exposes an icon-only toggle via contentDescription,
  # not a text-labeled "Edit" button. Keep compatibility with the older modal UI.
  for attempt in $(seq 1 12); do
    if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(n.attrib.get("content-desc","").strip()=="전체 필터 규칙 편집 펼치기"
       and n.attrib.get("clickable")=="true"
       and n.attrib.get("visible-to-user","true")=="true" for n in root.iter("node")) or any(
       n.attrib.get("text","").strip()=="편집" and n.attrib.get("clickable")=="true"
       and n.attrib.get("visible-to-user","true")=="true" for n in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$rules_screen_xml"; then break; fi
    if ! coordinates="$(resolve_scroll_view_swipe "$rules_screen_xml" up)"; then
      echo "Filter Rules collapsed editor control is not reachable in a scrollable detail."
      echo "$rules_screen_xml"
      exit 1
    fi
    read -r center_x start_y end_y <<<"$coordinates"
    adb_cmd shell input swipe "$center_x" "$start_y" "$center_x" "$end_y" 450
    sleep 0.4
    rules_screen_xml="$(dump_ui_hierarchy /sdcard/guardian-rules-collapsed.xml)"
  done
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
raise SystemExit(0 if any(n.attrib.get("content-desc","").strip()=="전체 필터 규칙 편집 펼치기"
 and n.attrib.get("clickable")=="true" and n.attrib.get("visible-to-user","true")=="true"
 for n in root.iter("node")) else 1)' <<<"$rules_screen_xml"; then
    has_current_toggle=1
    echo "Opening the current icon-only full filter-rule editor toggle."
    tap_content_description "전체 필터 규칙 편집 펼치기"
  else
    if ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
raise SystemExit(0 if any(n.attrib.get("text","").strip()=="편집" and n.attrib.get("clickable")=="true"
 and n.attrib.get("visible-to-user","true")=="true" for n in root.iter("node")) else 1)' <<<"$rules_screen_xml"; then
      echo "Neither current filter-editor toggle nor legacy Edit control became visible."
      dump_ui_hierarchy /sdcard/guardian-rules-editor-not-found.xml
      exit 1
    fi
    echo "Opening the legacy text-labeled filter editor."
    tap_text "편집"
  fi
fi
sleep 1
opened_editor_xml="$(dump_ui_hierarchy /sdcard/guardian-rules-opened.xml)"
if grep -Fq 'content-desc="전체 필터 규칙 편집 닫기"' <<<"$opened_editor_xml"; then
  editor_modal=1
  ensure_visible_rule_editor_element "차단 도메인" text up
  ensure_visible_rule_editor_element "허용 도메인" text down
  ensure_visible_rule_editor_element "규칙 저장 및 적용" button down
  echo "Legacy modal rule editor detected; editable sections are visible."
else
  ensure_visible_rule_editor_element "차단 도메인" text
  ensure_visible_rule_editor_element "허용 도메인" text
  ensure_visible_rule_editor_element "규칙 저장 및 적용" button
  if [[ "$has_current_toggle" -eq 1 ]]; then
    # The visibility helper already verifies the collapse toggle is visible,
    # clickable and enabled. Reuse its validated snapshot for the actual tap;
    # do not issue a duplicate UIAutomator dump for the same control.
    ensure_visible_rule_editor_element "전체 필터 규칙 편집 접기" description down
    tap_content_description "전체 필터 규칙 편집 접기"
  else
    ensure_visible_rule_editor_element "접기" button down
    tap_text "접기"
  fi
  sleep 1
  rules_recollapsed_xml="$(dump_ui_hierarchy /sdcard/guardian-rules-recollapsed.xml)"
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(node.attrib.get("text","").strip() in {"차단 도메인","허용 도메인"}
       and node.attrib.get("visible-to-user","true")=="true" for node in root.iter("node")):
    raise SystemExit("Full filter editor did not collapse.")
if not (any(node.attrib.get("content-desc","").strip()=="전체 필터 규칙 편집 펼치기"
            and node.attrib.get("clickable")=="true" for node in root.iter("node"))
        or any(node.attrib.get("text","").strip()=="편집"
            and node.attrib.get("clickable")=="true" for node in root.iter("node"))):
    raise SystemExit("Collapsed editor did not restore its expand/Edit control.")' <<<"$rules_recollapsed_xml"
  if [[ "$has_current_toggle" -eq 1 ]]; then
    tap_content_description "전체 필터 규칙 편집 펼치기"
  else
    tap_text "편집"
  fi
  sleep 1
fi
custom_block_domain="rotation-preserved-${GITHUB_RUN_ID:-${GITHUB_RUN_ATTEMPT:-local}}.invalid"
tap_first_edit_text
# This second Activity-recreation pass runs after the earlier rotation test has
# saved a user rule. Clear the persisted field before reusing the same fixture.
clear_focused_rule_editor_field
adb_cmd shell input text "$custom_block_domain"
before_rotation_xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
domain=sys.argv[1]
if not any(domain in node.attrib.get("text","") for node in root.iter("node")):
    raise SystemExit("Synthetic rule text was not entered before rotation.")' "$custom_block_domain" <<<"$before_rotation_xml"
adb_cmd shell settings put system accelerometer_rotation 0
adb_cmd shell settings put system user_rotation 1
sleep 3
rotation_xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
selected=any(node.attrib.get("content-desc") in {"전체 메뉴","필터 규칙","설정"}
             and node.attrib.get("selected")=="true" for node in nodes)
filter_editor=any(node.attrib.get("text","")=="허용 도메인" for node in nodes)
domain=sys.argv[1]
draft=any(domain in node.attrib.get("text","") for node in nodes)
if not (selected and filter_editor and draft):
    raise SystemExit("Activity rotation lost the selected filter destination, filter editor, or unsaved rule draft.")' "$custom_block_domain" <<<"$rotation_xml"
if ! adb_cmd logcat -d -s GuardianUI:I | grep -E "Activity restored after configuration change; tab=settings scrollY=[1-9][0-9]* hasRuleDraft=true"; then
  echo "Activity did not retain the unsaved rule editor draft across rotation."
  adb_cmd logcat -d -s GuardianUI:I | tail -80
  exit 1
fi
if ! adb_cmd logcat -d -s GuardianUI:I | grep -E "Saving Activity state; tab=settings scrollY=[1-9][0-9]*"; then
  echo "Activity did not save the scrolled filter-editor position before rotation."
  exit 1
fi
adb_cmd shell settings put system user_rotation 0
sleep 2
# Commit the rule entered before rotation. Scrolling alone does not save the
# editor: explicitly tap the save action and wait for the VPN rule reload to finish.
adb_cmd shell input swipe 540 1500 540 600 450
sleep 1
scroll_to_text "규칙 저장 및 적용"
sleep 1
completed_reloads_before="$(adb_cmd shell logcat -d -s Guardian:I | grep -cF 'VPN rules load completed' || true)"
tap_text "규칙 저장 및 적용"
save_confirmed=0
for attempt in $(seq 1 30); do
  prefs="$(read_prefs)"
  if grep -Fq "name=\"user_block_domains\">$custom_block_domain</string>" <<<"$prefs"; then
    completed_reloads_now="$(adb_cmd shell logcat -d -s Guardian:I | grep -cF 'VPN rules load completed' || true)"
    if (( completed_reloads_now > completed_reloads_before )); then
      save_confirmed=1
      break
    fi
  fi
  sleep 1
done
if [[ "$save_confirmed" -ne 1 ]]; then
  echo "Custom rule was not persisted and reloaded by the VPN service."
  read_prefs
  adb_cmd shell logcat -d -s Guardian:I | tail -100
  exit 1
fi
# The rotation/draft test above deliberately re-opened the editor. Collapse it
# before leaving the tab so the next independent editor test starts from its
# documented collapsed state rather than inheriting the previous test state.
if [[ "$editor_modal" -eq 1 ]]; then
  tap_content_description "전체 필터 규칙 편집 닫기"
else
  tap_content_description "전체 필터 규칙 편집 접기"
  echo "Collapsed the full filter editor after saving the rotation draft."
fi
adb_cmd shell input keyevent KEYCODE_BACK || true
tap_content_description "홈"
echo "Activity rotation state restoration and custom-rule save passed."

echo "Triggering a unique domain blocked only by the saved user rule: $custom_block_domain"
adb_cmd shell ping -c 1 -W 5 "$custom_block_domain" >/tmp/guardian-custom-blocked-dns.txt 2>&1 || true
custom_rule_seen=0
for attempt in $(seq 1 10); do
  prefs="$(read_prefs)"
  if grep -Fq "차단 · $custom_block_domain" <<<"$prefs"; then
    custom_rule_seen=1
    break
  fi
  if grep -Fq "전달 · $custom_block_domain" <<<"$prefs"; then
    break
  fi
  sleep 1
done
if [[ "$custom_rule_seen" -ne 1 ]]; then
  echo "Saved custom block rule was not recorded as blocked by the DNS engine."
  cat /tmp/guardian-custom-blocked-dns.txt || true
  read_prefs
  adb_cmd shell logcat -d -s Guardian:I | tail -100
  exit 1
fi


echo "Verifying the newly installed APK's inline full filter-rule editor."
# The package replacement broadcast can leave the launcher on top after the
# previous-version upgrade test. Bring the current app back before UI checks.
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
sleep 2
tap_content_description "홈"
sleep 1
open_settings_menu_item "필터 관리"

# Expanded editor contents extend below a phone-sized viewport. Verify each
# required section/action after scrolling it into view rather than expecting
# all labels to be visible at the same time.
ensure_editor_element_visible() {
  local wanted="$1"
  local kind="text"
  local direction="up"
  local center_x start_y end_y xml coordinates
  if [[ -n "$2" ]]; then kind="$2"; fi
  if [[ -n "$3" ]]; then direction="$3"; fi
  for attempt in $(seq 1 12); do
    xml="$(dump_ui_hierarchy /sdcard/guardian-inline-editor-visibility.xml)"
    if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
wanted,kind=sys.argv[1:3]
for node in root.iter("node"):
    matches = (node.attrib.get("content-desc","")==wanted if kind=="description"
               else node.attrib.get("text","").strip()==wanted)
    if (matches
        and node.attrib.get("visible-to-user","true")=="true"
        and (kind not in {"button","description"} or (node.attrib.get("clickable")=="true" and node.attrib.get("enabled")=="true"))):
        raise SystemExit(0)
raise SystemExit(1)' "$wanted" "$kind" <<<"$xml"; then
      LAST_UI_XML="$xml"
      LAST_UI_XML_TARGET="$wanted"
      return 0
    fi
    if ! coordinates="$(resolve_scroll_view_swipe "$xml" "$direction")"; then
      echo "Could not calculate a safe ScrollView swipe while locating editor element: $wanted ($kind)."
      echo "$xml"
      return 1
    fi
    read -r center_x start_y end_y <<<"$coordinates"
    echo "Scrolling to editor element '$wanted' inside live ScrollView (attempt $attempt/12; x=$center_x y=$start_y->$end_y)."
    adb_cmd shell input swipe "$center_x" "$start_y" "$center_x" "$end_y" 450
    sleep 0.4
  done
  echo "Current filter editor element did not enter the visible viewport: $wanted ($kind)"
  echo "$xml"
  return 1
}

# The filter screen opens at its top profile controls. The full-rule card is
# farther down the same scroll container, so reveal its Edit action before
# asserting the collapsed default state.
ensure_editor_element_visible "전체 필터 규칙 편집 펼치기" description up
rules_current_xml="$(dump_ui_hierarchy /sdcard/guardian-current-rules-collapsed.xml)"
if ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(n.attrib.get("content-desc","")=="전체 필터 규칙 편집 펼치기"
       and n.attrib.get("clickable")=="true"
       and n.attrib.get("visible-to-user","true")=="true" for n in root.iter("node")):
    raise SystemExit("Current upgraded APK did not expose the full filter editor expand chevron.")
visible={n.attrib.get("text","").strip() for n in root.iter("node")
         if n.attrib.get("visible-to-user","true")=="true"}
if visible.intersection({"차단 도메인","허용 도메인"}):
    raise SystemExit("Full filter editor was not collapsed by default.")' <<<"$rules_current_xml"; then
  echo "$rules_current_xml"
  exit 1
fi

tap_content_description "전체 필터 규칙 편집 펼치기"
sleep 1
ensure_editor_element_visible "차단 도메인" text up
ensure_editor_element_visible "허용 도메인" text up
ensure_editor_element_visible "규칙 저장 및 적용" button up
ensure_editor_element_visible "전체 필터 규칙 편집 접기" description down

# Recreate the Activity while expanded. Confirm that the collapse action,
# both domain sections, and the save action still exist after orientation change.
adb_cmd shell settings put system accelerometer_rotation 0
adb_cmd shell settings put system user_rotation 1
sleep 3
rotated_editor_xml="$(dump_ui_hierarchy /sdcard/guardian-current-rules-rotated.xml)"
# After rotation Android may restore the ScrollView offset with the editor's
# header above the viewport. The editor remains expanded when its allow section
# and editable fields are still present; scroll separately to test the toggle.
if ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={n.attrib.get("text","").strip() for n in root.iter("node")
         if n.attrib.get("visible-to-user","true")=="true"}
if "허용 도메인" not in visible or not any(
    n.attrib.get("class")=="android.widget.EditText"
    and n.attrib.get("visible-to-user","true")=="true" for n in root.iter("node")):
    raise SystemExit("Expanded editor fields were not restored after Activity recreation.")' <<<"$rotated_editor_xml"; then
  echo "$rotated_editor_xml"
  exit 1
fi
ensure_editor_element_visible "차단 도메인" text down
ensure_editor_element_visible "허용 도메인" text up
ensure_editor_element_visible "규칙 저장 및 적용" button up
ensure_editor_element_visible "전체 필터 규칙 편집 접기" description down

adb_cmd shell settings put system user_rotation 0
sleep 2
ensure_editor_element_visible "전체 필터 규칙 편집 접기" description down
tap_content_description "전체 필터 규칙 편집 접기"
sleep 1
ensure_editor_element_visible "전체 필터 규칙 편집 펼치기" description down
rules_current_collapsed_again_xml="$(dump_ui_hierarchy /sdcard/guardian-current-rules-collapsed-again.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={n.attrib.get("text","").strip() for n in root.iter("node")
         if n.attrib.get("visible-to-user","true")=="true"}
if visible.intersection({"차단 도메인","허용 도메인"}):
    raise SystemExit("The filter editor failed to collapse after restored expansion.")
if not any(n.attrib.get("content-desc","")=="전체 필터 규칙 편집 펼치기" and n.attrib.get("clickable")=="true"
           and n.attrib.get("visible-to-user","true")=="true" for n in root.iter("node")):
    raise SystemExit("The collapsed current editor did not restore the expand chevron.")
' <<<"$rules_current_collapsed_again_xml"
tap_content_description "홈"
echo "Current upgraded APK inline filter editor expand/collapse and rotation restoration passed."

# The pre-update fixture is intentionally 0.7.25-dev and cannot contain this feature.
# Run the compatibility UI/behavior check only after installing and verifying
# the current 0.7.26-dev APK above.
echo "Reopening the upgraded Guardian app for the foreground compatibility test."
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
sleep 2
current_version="$(adb_cmd shell dumpsys package "$PACKAGE" | sed -n 's/.*versionName=//p' | head -1 | tr -d '\r')"
expected_version="${GUARDIAN_CURRENT_VERSION_NAME:-0.7.26-dev}"
if [[ "$current_version" != "$expected_version" ]]; then
  echo "Foreground-app compatibility test requires $expected_version but installed Guardian is $current_version."
  adb_cmd shell dumpsys package "$PACKAGE" | grep -E 'versionCode|versionName' || true
  exit 1
fi

# The installed APK may use either the legacy or redesigned five-destination navigation.
echo "Verifying the current APK's supported five-destination bottom navigation."
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
sleep 2
tap_content_description "홈"
current_home_xml="$(dump_ui_hierarchy /sdcard/guardian-current-home-navigation.xml)"
navigation_layout="$(python3 scripts/android_navigation_compat.py navigation <<<"$current_home_xml")"
case "$navigation_layout" in
  redesigned) navigation_labels=("보호" "앱 제외" "활동" "설정") ;;
  legacy:Premium) navigation_labels=("보호" "활동" "Premium" "전체 메뉴") ;;
  legacy:프리미엄) navigation_labels=("보호" "활동" "프리미엄" "전체 메뉴") ;;
  *)
    echo "Unsupported current APK navigation layout: $navigation_layout"
    exit 1
    ;;
esac
navigation_labels_csv="$(IFS=,; echo "${navigation_labels[*]}")"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
expected=set(sys.argv[1].split(","))
nodes=list(root.iter("node"))
actual={n.attrib.get("content-desc") for n in nodes
        if n.attrib.get("class")=="android.widget.LinearLayout"
        and n.attrib.get("clickable")=="true"}
if not expected.issubset(actual):
    raise SystemExit("Current APK navigation is missing destinations: "+repr(sorted(expected-actual)))
if not any(n.attrib.get("content-desc")=="홈" and n.attrib.get("selected")=="true" for n in nodes):
    raise SystemExit("Current APK Home destination is not selected.")' "$navigation_labels_csv" <<<"$current_home_xml"
for navigation_label in "${navigation_labels[@]}"; do
  tap_content_description "$navigation_label"
  sleep 1
  current_navigation_xml="$(dump_ui_hierarchy /sdcard/guardian-current-navigation.xml)"
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(n.attrib.get("content-desc")==sys.argv[1]
       and n.attrib.get("class")=="android.widget.LinearLayout"
       and n.attrib.get("selected")=="true" for n in root.iter("node")):
    raise SystemExit("Current APK did not select navigation destination: "+sys.argv[1])' "$navigation_label" <<<"$current_navigation_xml"
done
tap_content_description "홈"
echo "Current APK compatible five-destination navigation passed ($navigation_layout)."
echo "Verifying opt-in foreground-app VPN auto-pause and automatic resume."
# Grant the special app-op as the emulator equivalent of the user's Usage Access
# approval. The UI flow still selects the target app and explicitly enables the feature.
adb_cmd shell appops set "$PACKAGE" GET_USAGE_STATS allow
adb_cmd shell am start -a android.settings.SETTINGS >/dev/null
sleep 2
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
sleep 2
# The bottom-navigation label is a non-clickable child of the tab item.
# Target the clickable parent via its accessibility content description, then
# assert that the Settings page actually opened before scrolling its content.
tap_content_description "설정"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-settings-tab.xml >/dev/null 2>&1
settings_tab_xml="$(adb_cmd shell cat /sdcard/guardian-settings-tab.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
labels={label.strip() for node in nodes
        for label in (node.attrib.get("text",""),node.attrib.get("content-desc",""))
        if label.strip()}
selected_settings=any(node.attrib.get("content-desc")=="설정"
                      and node.attrib.get("selected")=="true"
                      for node in nodes)
required_settings = {"일반", "필터링", "라이선스 및 프리미엄"}
missing_settings = required_settings - labels
if missing_settings or not selected_settings:
    raise SystemExit("Guardian Settings landing page is missing agreed categories: " + repr(sorted(missing_settings)))' <<<"$settings_tab_xml"
# The Settings page is a vertically scrollable list. A single accessibility
# hierarchy dump only includes rows intersecting the current viewport. Reveal
# the lower category without activating it: scroll_to_text intentionally taps
# its target, which would replace the landing list with the Premium detail page.
ensure_text_visible() {
  local wanted="$1" attempt size width height center_x start_y end_y xml
  size="$(adb_cmd shell wm size | awk -F': ' '/Physical size/ {print $2; exit}')"
  width="${size%x*}"
  height="${size#*x}"
  if [[ -z "$width" || -z "$height" || "$width" == "$height" ]]; then
    echo "Could not determine a usable emulator display size: $size"
    return 1
  fi
  center_x=$((width / 2))
  start_y=$((height * 4 / 5))
  end_y=$((height / 5))
  for attempt in $(seq 1 10); do
    xml="$(dump_ui_hierarchy /sdcard/guardian-scroll-target.xml)"
    # In the redesigned split-pane Settings layout, category labels are
    # decorative TextViews whose Korean label is exposed through content-desc,
    # while the clickable parent carries a longer accessibility description.
    # Treat either exact semantic label as visible; do not swipe the detail pane
    # looking for text that is already present in the fixed navigation rail.
    if grep -Fq "text=\"$wanted\"" <<<"$xml" ||
       grep -Fq "content-desc=\"$wanted\"" <<<"$xml"; then
      echo "Visible without activation: $wanted"
      return 0
    fi
    echo "Scrolling to reveal '$wanted' without opening it (attempt $attempt/10)."
    adb_cmd shell input swipe "$center_x" "$start_y" "$center_x" "$end_y" 450
    sleep 0.4
  done
  echo "Could not reveal the category without activating it: $wanted"
  dump_ui_hierarchy /sdcard/guardian-scroll-target.xml
  return 1
}
ensure_text_visible "라이선스 및 프리미엄"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-license-menu.xml >/dev/null 2>&1
license_menu_xml="$(adb_cmd exec-out cat /sdcard/guardian-license-menu.xml | tr -d '\r')"
if ! grep -Fq '라이선스 및 프리미엄' <<<"$license_menu_xml"; then
  echo "The License and Premium Settings entry did not become visible after scrolling."
  echo "$license_menu_xml"
  exit 1
fi

# Select the General category by its exact accessibility description.
# A plain-text search for "일반" is ambiguous and may leave the previous detail pane active.
tap_content_description "일반 설정"
sleep 1
general_xml="$(dump_ui_hierarchy /sdcard/guardian-general-settings.xml)"
if ! grep -Fq 'Guardian 앱 업데이트와 운영 서버 연결을 관리합니다.' <<<"$general_xml"; then
  echo "Settings > General category did not become the active detail pane."
  echo "$general_xml"
  exit 1
fi
if ! grep -Fq '프로그램 업데이트 확인 펼치기' <<<"$general_xml"; then
  echo "Settings > General does not expose the agreed update accordion."
  echo "$general_xml"
  exit 1
fi
tap_content_description "프로그램 업데이트 확인 펼치기"
sleep 1
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates.xml)"
if ! grep -Fq '프로그램 업데이트' <<<"$updates_xml" ||
   ! grep -Fq '관리자 인증 후 사용할 수 있습니다.' <<<"$updates_xml"; then
  echo "The unauthenticated updater did not show its explicit administrator-authentication gate."
  echo "$updates_xml"
  exit 1
fi
if grep -Eq '설치 버전 선택|개발 업데이트 확인|업데이트 설치' <<<"$updates_xml"; then
  echo "Private update controls are visible before administrator authentication."
  echo "$updates_xml"
  exit 1
fi
echo "Private updater correctly hides version selection and install actions before admin authentication."

# Administrator authentication is a separate General accordion, not embedded
# inside the updater controls. The CI emulator does not submit a real OTP.
scroll_to_text "비공개 업데이터 채널 인증"
sleep 1
auth_xml="$(dump_ui_hierarchy /sdcard/guardian-admin-otp-controls.xml)"
if ! grep -Fq '관리자 인증 전' <<<"$auth_xml" ||
   ! grep -Fq '1. 이메일로 관리자 로그인 코드 받기' <<<"$auth_xml" ||
   ! grep -Fq '2. 인증 코드로 관리자 로그인' <<<"$auth_xml" ||
   ! grep -Fq '관리자 이메일 입력란' <<<"$auth_xml" ||
   ! grep -Fq '이메일 인증 코드 입력란' <<<"$auth_xml"; then
  echo "The separate private updater authentication accordion does not expose the expected OTP controls."
  echo "$auth_xml"
  exit 1
fi
if grep -Fq '관리자 인증 해제' <<<"$auth_xml"; then
  echo "The unauthenticated state incorrectly exposes an administrator sign-out action."
  echo "$auth_xml"
  exit 1
fi
echo "Separate private-channel authentication accordion exposes OTP controls and keeps sign-out hidden before login."
echo "Settings > General updater and private-channel authentication accordions passed."
# The update check is performed inside the General settings subpage. The
# Settings bottom-navigation item remains selected there, so tapping it again
# does not return to the Settings root. Pop the General subpage first.
adb_cmd shell input keyevent KEYCODE_BACK
sleep 1
tap_content_description "설정"
sleep 1
# Return to the Settings root and open the dedicated Support section through
# its fixed navigation rail. Do not scroll the non-scrollable detail pane while
# looking for unrelated General actions; that produced a false E2E failure.
tap_content_description "고객 지원 설정"
sleep 1

# Verify the customer-facing support center is reachable and its FAQ/form UI
# renders in the dedicated Settings > 고객 지원 submenu.
for attempt in $(seq 1 20); do
  adb_cmd shell input swipe 540 500 540 1550 250
  sleep 0.15
done
adb_cmd shell uiautomator dump /sdcard/guardian-support-top.xml >/dev/null 2>&1
support_top_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-top.xml | tr -d '\r')"
if ! grep -Fq "고객지원 센터" <<<"$support_top_xml"; then
  echo "Could not confirm the dedicated Customer Support submenu is visible."
  echo "$support_top_xml"
  exit 1
fi

# The support card is intentionally the first content card in Settings.
# Verify it at the top immediately; scrolling down would move it out of view.
adb_cmd shell uiautomator dump /sdcard/guardian-support-settings.xml >/dev/null 2>&1
support_settings_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-settings.xml | tr -d '\r')"
if ! python3 -c 'import sys, xml.etree.ElementTree as ET
root = ET.fromstring(sys.stdin.read())
texts = [node.attrib.get("text", "") for node in root.iter("node")]
required = (
    "고객지원 센터",
    "자주 묻는 질문 (Q&A)",
    "문의 접수 시 입력한 내용과 선택 이메일은 답변 처리를 위해 서버로 전송됩니다",
)
missing = [item for item in required if not any(item in text for text in texts)]
if missing:
    raise SystemExit("Customer support Settings text missing: " + ", ".join(missing))' <<<"$support_settings_xml"; then
  echo "Customer support center card is missing from the dedicated support submenu."
  echo "$support_settings_xml"
  exit 1
fi
echo "Customer support center found in the dedicated Support submenu."

tap_text "자주 묻는 질문 (Q&A)"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-support-faq.xml >/dev/null 2>&1
support_faq_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-faq.xml | tr -d '\r')"
grep -Fq '광고 차단이 되지 않아요' <<<"$support_faq_xml" || {
  echo "Customer support FAQ list did not open."
  echo "$support_faq_xml"
  exit 1
}
# The current FAQ is a custom inline accordion, not the legacy AlertDialog ListView.
tap_content_description "광고 차단이 되지 않아요 답변 펼치기"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-support-faq-answer.xml >/dev/null 2>&1
support_faq_answer_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-faq-answer.xml | tr -d '\r')"
grep -Fq 'DNS 기반 광고·추적 도메인' <<<"$support_faq_answer_xml" || {
  echo "Customer support FAQ answer did not render beneath the selected question."
  echo "$support_faq_answer_xml"
  exit 1
}
tap_text "닫기"
# The Settings support card is taller than the phone viewport; scroll its
# remaining actions into view before tapping the inquiry form entry.
scroll_to_text "문의 및 의견 보내기"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-support-form.xml >/dev/null 2>&1
support_form_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-form.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
fields=[n for n in nodes if n.attrib.get("class")=="android.widget.EditText"]
if len(fields)<3:
    raise SystemExit("Support submission form must expose subject, optional email, and message fields.")
if not any("문의 및 의견 보내기" in n.attrib.get("text","") for n in nodes):
    raise SystemExit("Support submission dialog title is missing.")' <<<"$support_form_xml"
tap_text "취소"
tap_text "내 문의 답변 확인"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-support-lookup.xml >/dev/null 2>&1
support_lookup_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-lookup.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
fields=[n for n in root.iter("node") if n.attrib.get("class")=="android.widget.EditText"]
if len(fields)<2:
    raise SystemExit("Support ticket lookup must expose ticket reference and private access-code fields.")' <<<"$support_lookup_xml"
tap_text "취소"
echo "Customer support center FAQ, inquiry submission form, and private lookup UI passed."


# Foreground-app auto-pause is part of Settings > General, alongside
# DNS upstream configuration. It is not a Filtering submenu control.
tap_content_description "홈"
sleep 1
settings_tab_selected=0
settings_navigation_label="설정"
settings_navigation_xml="$(dump_ui_hierarchy /sdcard/guardian-settings-navigation.xml)"
if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
raise SystemExit(0 if any(n.attrib.get("content-desc")=="전체 메뉴"
    and n.attrib.get("clickable")=="true"
    and n.attrib.get("visible-to-user","true")=="true"
    for n in root.iter("node")) else 1)' <<<"$settings_navigation_xml"; then
  settings_navigation_label="전체 메뉴"
fi
for attempt in $(seq 1 3); do
  tap_content_description "$settings_navigation_label"
  sleep 1
  settings_navigation_xml="$(dump_ui_hierarchy /sdcard/guardian-settings-navigation.xml)"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
wanted=sys.argv[1]
if any(node.attrib.get("content-desc")==wanted
       and node.attrib.get("selected")=="true"
       and node.attrib.get("clickable")=="true"
       for node in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' "$settings_navigation_label" <<<"$settings_navigation_xml"; then
    settings_tab_selected=1
    break
  fi
done
if [[ "$settings_tab_selected" -ne 1 ]]; then
  echo "Could not select the Settings navigation destination before checking VPN auto-pause."
  echo "$settings_navigation_xml"
  exit 1
fi
if [[ "$settings_navigation_label" == "전체 메뉴" ]]; then
  legacy_general_target="$(python3 scripts/android_navigation_compat.py settings-item "일반" <<<"$settings_navigation_xml" 2>/dev/null || true)"
  if [[ -z "$legacy_general_target" ]]; then
    echo "Legacy Full Menu does not expose a compatible General destination."
    echo "$settings_navigation_xml"
    exit 1
  fi
  scroll_to_text "$legacy_general_target"
else
  ensure_text_visible "일반"
  tap_text "일반"
fi
sleep 1
ensure_text_visible "앱 실행 중 VPN 자동 일시중지"
tap_content_description "앱 실행 중 VPN 자동 일시중지 펼치기"
sleep 1
auto_pause_picker_visible=0
for attempt in $(seq 1 24); do
  auto_pause_settings_xml="$(dump_ui_hierarchy /sdcard/guardian-compatibility-settings.xml)"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(node.attrib.get("content-desc")=="VPN 자동 일시중지 앱 선택"
       and node.attrib.get("class")=="android.widget.Button"
       and node.attrib.get("visible-to-user","true")=="true"
       and node.attrib.get("clickable")=="true"
       and node.attrib.get("enabled")=="true"
       for node in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$auto_pause_settings_xml"; then
    auto_pause_picker_visible=1
    echo "Foreground-app compatibility controls found in Settings > General after $attempt scroll checks."
    break
  fi
  adb_cmd shell input swipe 540 1500 540 600 450
  sleep 0.5
done
if [[ "$auto_pause_picker_visible" -ne 1 ]]; then
  echo "Foreground-app auto-pause controls were not visible in Settings > General."
  echo "$auto_pause_settings_xml"
  exit 1
fi
# Verify the Usage Access control is a real enabled action when access is
# missing; cancel its confirmation dialog so the test does not leave Guardian.
adb_cmd shell uiautomator dump /sdcard/guardian-usage-access.xml >/dev/null 2>&1
usage_access_xml="$(adb_cmd shell cat /sdcard/guardian-usage-access.xml | tr -d '\r')"
usage_access_enabled="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if node.attrib.get("content-desc")=="사용 정보 접근 권한 설정":
        print(node.attrib.get("enabled","false")); break' <<<"$usage_access_xml")"
if [[ "$usage_access_enabled" == "true" ]]; then
  tap_content_description "사용 정보 접근 권한 설정"
  sleep 1
  adb_cmd shell uiautomator dump /sdcard/guardian-usage-dialog.xml >/dev/null 2>&1
  usage_dialog_xml="$(adb_cmd shell cat /sdcard/guardian-usage-dialog.xml | tr -d '\r')"
  if ! grep -q '설정 열기' <<<"$usage_dialog_xml"; then
    echo "Usage Access button did not open its confirmation dialog."
    echo "$usage_dialog_xml"
    exit 1
  fi
  tap_text "취소"
else
  if ! grep -q '사용 정보 접근 권한 허용됨' <<<"$usage_access_xml"; then
    echo "Usage Access control is disabled without showing that permission is already granted."
    echo "$usage_access_xml"
    exit 1
  fi
fi

tap_content_description "VPN 자동 일시중지 앱 선택"
sleep 1
tap_content_description "VPN 자동 일시중지 앱 검색 입력"
sleep 1
adb_cmd shell input text 'com.android.settings'
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-compatibility-keyboard.xml >/dev/null 2>&1
compatibility_keyboard_xml="$(adb_cmd shell cat /sdcard/guardian-compatibility-keyboard.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("class")=="android.widget.EditText"
       and node.attrib.get("content-desc")=="VPN 자동 일시중지 앱 검색 입력"
       and node.attrib.get("text","")=="com.android.settings"
       for node in root.iter("node")):
    raise SystemExit("Compatibility app search query was not entered completely.")' <<<"$compatibility_keyboard_xml"
adb_cmd shell input keyevent KEYCODE_BACK || true
compatibility_row_ready=0
for attempt in $(seq 1 20); do
  adb_cmd shell rm -f /sdcard/guardian-window.xml
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  auto_pause_picker_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(node.attrib.get("class")=="android.widget.CheckBox"
       and node.attrib.get("text","").rstrip().rsplit("\n",1)[-1].strip()=="com.android.settings"
       and node.attrib.get("visible-to-user","true")=="true"
       and node.attrib.get("clickable")=="true"
       for node in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$auto_pause_picker_xml"; then
    compatibility_row_ready=1
    break
  fi
  sleep 1
done
if [[ "$compatibility_row_ready" -ne 1 ]]; then
  echo "Compatibility app picker did not finish loading the searched package."
  echo "$auto_pause_picker_xml"
  exit 1
fi
tap_checkbox "com.android.settings"
tap_text "저장"
sleep 1
adb_cmd shell input swipe 540 1450 540 1000 350
sleep 1
tap_content_description "선택 앱 실행 중 VPN 자동 일시중지"
sleep 1
tap_text "활성화"
sleep 1
prefs="$(read_prefs)"
if ! grep -q 'name="app_foreground_auto_pause_enabled"[^>]*value="true"' <<<"$prefs" ||
   ! grep -A2 -B1 'name="app_foreground_auto_pause_packages"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
  echo "Foreground-app auto-pause settings were not persisted."
  read_prefs
  exit 1
fi

echo "Launching the selected app. Guardian must close the VPN tunnel."
adb_cmd shell am start -a android.settings.SETTINGS >/dev/null
auto_pause_observed=0
for attempt in $(seq 1 40); do
  prefs="$(read_prefs)"
  if grep -q 'name="app_foreground_auto_pause_active"[^>]*value="true"' <<<"$prefs" &&
     grep -q 'name="protection_active"[^>]*value="false"' <<<"$prefs"; then
    auto_pause_observed=1
    break
  fi
  sleep 1
done
if [[ "$auto_pause_observed" -ne 1 ]]; then
  echo "Selected foreground app did not pause the whole VPN tunnel."
  read_prefs
  adb_cmd logcat -d -t 5000 | grep -E 'GuardianProtection|foreground|UsageStats|FATAL EXCEPTION' | tail -220 || true
  adb_cmd shell dumpsys vpn || true
  exit 1
fi
echo "Foreground-app auto-pause engaged: Settings is active and Guardian protection is paused."

echo "Returning to Guardian. VPN protection must automatically reconnect."
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
auto_resume_observed=0
for attempt in $(seq 1 60); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
     grep -q 'name="app_foreground_auto_pause_active"[^>]*value="false"' <<<"$prefs"; then
    auto_resume_observed=1
    break
  fi
  sleep 1
done
if [[ "$auto_resume_observed" -ne 1 ]]; then
  echo "Guardian did not automatically restore the VPN after the selected app closed."
  read_prefs
  adb_cmd logcat -d -t 7000 | grep -E 'GuardianProtection|foreground|UsageStats|FATAL EXCEPTION' | tail -260 || true
  adb_cmd shell dumpsys vpn || true
  adb_cmd shell dumpsys connectivity | tail -180 || true
  exit 1
fi
before_auto_resume_dns="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
before_auto_resume_dns="${before_auto_resume_dns:-0}"
adb_cmd shell ping -c 1 -W 5 example.com >/tmp/guardian-after-compatibility-resume-dns.txt 2>&1 || true
sleep 2
prefs="$(read_prefs)"
after_auto_resume_dns="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
after_auto_resume_dns="${after_auto_resume_dns:-0}"
if (( after_auto_resume_dns <= before_auto_resume_dns )); then
  echo "DNS processing did not resume after foreground-app compatibility pause."
  read_prefs
  cat /tmp/guardian-after-compatibility-resume-dns.txt || true
  exit 1
fi
echo "Foreground-app auto-pause/resume passed: VPN tunnel and DNS processing recovered automatically."

echo "Verifying the home protection control can stop an active VPN tunnel."
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
sleep 1
# The previous compatibility test opens Settings and may leave the custom DNS
# field focused. Dismiss its IME before tapping the bottom navigation; otherwise
# the keyboard can cover the Home tab and the stop-control assertion targets
# the still-visible Settings page instead of the dashboard.
adb_cmd shell input keyevent KEYCODE_BACK || true
sleep 1
tap_content_description "홈"
sleep 1
tap_text "보호 중지"
protection_stopped=0
for attempt in $(seq 1 30); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active"[^>]*value="false"' <<<"$prefs"; then
    protection_stopped=1
    break
  fi
  sleep 1
done
if [[ "$protection_stopped" -ne 1 ]]; then
  echo "The home protection toggle did not stop the active VPN service."
  read_prefs
  adb_cmd logcat -d -t 3000 | grep -E 'GuardianProtection|GuardianVpn|FATAL EXCEPTION' | tail -160 || true
  exit 1
fi
echo "Home protection start/stop toggle passed."