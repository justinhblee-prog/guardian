#!/usr/bin/env bash

# Verify the installed-app inventory and live per-app VPN exclusion routing.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# Avoid running the 15-phase VPN/DNS suite for UI-only or unrelated Android changes.
# PR and push runs compare the actual change set; manual workflow_dispatch remains
# an explicit full-suite request. If the base cannot be resolved, fail open and test.
if [[ "${GITHUB_EVENT_NAME:-}" == "pull_request" && -n "${GITHUB_BASE_REF:-}" ]]; then
  runtime_base="origin/${GITHUB_BASE_REF}"
elif [[ "${GITHUB_EVENT_NAME:-}" == "push" && -n "${GITHUB_EVENT_BEFORE:-}" &&
        "${GITHUB_EVENT_BEFORE}" != "0000000000000000000000000000000000000000" ]]; then
  runtime_base="${GITHUB_EVENT_BEFORE}"
else
  runtime_base=""
fi

if [[ -n "$runtime_base" ]] && git rev-parse --verify "${runtime_base}^{commit}" >/dev/null 2>&1; then
  changed_paths="$(git diff --name-only "${runtime_base}...${GITHUB_SHA:-HEAD}" 2>/dev/null || true)"
  if [[ -n "$changed_paths" ]]; then
    runtime_scope="$(printf '%s\n' "$changed_paths" | python3 "$SCRIPT_DIR/android_vpn_runtime_scope.py")"
    if [[ "$runtime_scope" == "not_required" ]]; then
      echo "Skipping the broad VPN/DNS emulator suite: this change set does not touch VPN, DNS, filter-engine, or recovery code."
      echo "UI/layout and dedicated instrumentation checks remain eligible to run in their own workflow steps."
      echo "GUARDIAN_ANDROID_E2E_RESULT=skipped_non_vpn_change"
      exit 0
    fi
    echo "VPN/DNS emulator suite required by changed paths."
  else
    echo "Changed-path list is empty; running the full VPN/DNS suite as a safe fallback."
  fi
else
  echo "Could not resolve a trustworthy base commit; running the full VPN/DNS suite as a safe fallback."
fi

PACKAGE="com.guardian.adblock"
APP_DATA="/data/user/0/$PACKAGE"
PREFS="$APP_DATA/shared_prefs/guardian_settings.xml"
MAIN_CACHE="adguard_dns_filter.txt"
# The security feed moved from the HaGeZi list to the reviewed Steven Black list
# (#635). The previous published APK may still hold either file across an
# upgrade, so the readiness probe accepts both names.
SECURITY_CACHE="stevenblack_suspicious_hosts.txt"
LEGACY_SECURITY_CACHE="hagezi_threat_intelligence.txt"
ANDROID_CACHE="awavenue_android_ads.txt"

# Per-phase diagnostics keep the real emulator session continuous while
# making the first failing functional area and command immediately identifiable.
GUARDIAN_E2E_PHASE_REPORT="${GUARDIAN_E2E_PHASE_REPORT:-${RUNNER_TEMP:-/tmp}/guardian-vpn-e2e-phases.txt}"
GUARDIAN_E2E_PHASE=""
GUARDIAN_E2E_PHASE_STARTED_AT="$SECONDS"
GUARDIAN_E2E_FINISHED=0
mkdir -p "$(dirname "$GUARDIAN_E2E_PHASE_REPORT")"
: > "$GUARDIAN_E2E_PHASE_REPORT"

guardian_e2e_phase() {
  local phase="$1"
  local now="$SECONDS"
  if [[ -n "$GUARDIAN_E2E_PHASE" ]]; then
    local elapsed=$((now - GUARDIAN_E2E_PHASE_STARTED_AT))
    printf 'PHASE_RESULT status=passed phase=%s duration_seconds=%s exit_code=0\n' \
      "$GUARDIAN_E2E_PHASE" "$elapsed" | tee -a "$GUARDIAN_E2E_PHASE_REPORT"
    echo "::endgroup::"
  fi
  GUARDIAN_E2E_PHASE="$phase"
  GUARDIAN_E2E_PHASE_STARTED_AT="$now"
  printf 'PHASE_START phase=%s elapsed_seconds=%s\n' "$phase" "$now" | tee -a "$GUARDIAN_E2E_PHASE_REPORT"
  echo "::group::Guardian Android E2E phase: $phase"
}

guardian_e2e_finish() {
  local exit_code="$1"
  local line="$2"
  local command="$3"
  [[ "$GUARDIAN_E2E_FINISHED" == "1" ]] && return 0
  GUARDIAN_E2E_FINISHED=1
  local status="passed"
  [[ "$exit_code" -eq 0 ]] || status="failed"
  local elapsed=$((SECONDS - GUARDIAN_E2E_PHASE_STARTED_AT))
  printf 'PHASE_RESULT status=%s phase=%s duration_seconds=%s exit_code=%s line=%s command=%q\n' \
    "$status" "$GUARDIAN_E2E_PHASE" "$elapsed" "$exit_code" "$line" "${command:0:240}" \
    | tee -a "$GUARDIAN_E2E_PHASE_REPORT"
  echo "::endgroup::"
  if [[ "$exit_code" -eq 0 ]]; then
    echo "GUARDIAN_ANDROID_E2E_RESULT=passed"
  else
    echo "::error title=Guardian Android E2E failed::phase=$GUARDIAN_E2E_PHASE exit_code=$exit_code line=$line command=${command:0:160}"
    echo "GUARDIAN_ANDROID_E2E_RESULT=failed phase=$GUARDIAN_E2E_PHASE exit_code=$exit_code line=$line"
  fi
}

guardian_e2e_run_phase() {
  local phase="$1"
  local phase_function="$2"
  guardian_e2e_phase "$phase"
  echo "Starting functional verification phase: $phase"
  "$phase_function"
}

guardian_e2e_signal() {
  local signal="$1"
  local exit_code="$2"
  guardian_e2e_finish "$exit_code" "${BASH_LINENO[0]:-0}" "received $signal"
  exit "$exit_code"
}

trap 'guardian_e2e_finish "$?" "${BASH_LINENO[0]:-0}" "$BASH_COMMAND"' EXIT
trap 'guardian_e2e_signal SIGTERM 143' TERM
trap 'guardian_e2e_signal SIGINT 130' INT

# A stalled ADB command must not consume the entire emulator job timeout.
adb_cmd() {
  timeout --signal=TERM --kill-after=2s 30s adb "$@"
}

# Polling must be bounded tightly so a wedged ADB daemon cannot multiply
# the cache-wait loop into a job-long hang. Normal commands keep the longer cap.
adb_poll() {
  timeout --signal=TERM --kill-after=1s 3s adb "$@"
}

# The "vpn" dumpsys alias is not registered on all Android releases. Discover
# the service name from the running image and retain connectivity diagnostics
# so an absent alias is never mistaken for the VPN itself being absent.
dump_vpn_diagnostics() {
  local services vpn_service
  services="$(adb_cmd shell dumpsys -l 2>&1 | tr -d '\r' || true)"
  printf '%s\n' "=== Android dumpsys services ===" "$services"
  vpn_service="$(awk 'tolower($0) ~ /vpn/ {print $1; exit}' <<<"$services")"
  if [[ -n "$vpn_service" ]]; then
    echo "=== VPN service: $vpn_service ==="
    adb_cmd shell dumpsys "$vpn_service" || true
  else
    echo "No VPN-specific dumpsys service was registered in this Android image."
  fi
  adb_cmd shell dumpsys connectivity > /tmp/guardian-connectivity-diagnostics.txt 2>&1 || true
  echo "=== VPN-related connectivity state ==="
  grep -i -C 3 'vpn\|tun[0-9]' /tmp/guardian-connectivity-diagnostics.txt | tail -160 || true
  echo "Full connectivity dump: /tmp/guardian-connectivity-diagnostics.txt"
}

guardian_e2e_phase "emulator_preflight_filter_cache_and_initial_launch"
adb_cmd shell settings put global private_dns_mode off
adb_cmd shell settings delete global private_dns_specifier >/dev/null 2>&1 || true

# The preceding emulator verification already launched the app and its first-run
# filter refresh may still be running. Do not force-stop that process: doing so
# cancels the very downloads this readiness gate is waiting for. Bring the
# existing Activity back to the foreground and verify that Android accepted it.
launch_result="$(adb_cmd shell am start -W -n "$PACKAGE/.MainActivity" 2>&1 || true)"
printf '%s\n' "$launch_result"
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
      if [[ "$xml" == *'<hierarchy'* && "$xml" == *'</hierarchy>'* ]] &&
         python3 -c 'import sys, xml.etree.ElementTree as ET; ET.fromstring(sys.stdin.read())' <<<"$xml" >/dev/null 2>&1; then
        printf '%s' "$xml"
        return 0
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
            # Switch rows span the content width, but the actual thumb is
            # aligned to the right edge. Tap the switch itself, not its label.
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

tap_content_description() {
  local wanted="$1"
  local xml bounds
  xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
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
            # Switch accessibility bounds span the full row. Tap the right-side
            # thumb, not the label at the row center.
            if node.attrib.get("class") == "android.widget.Switch":
                print(x2-28,(y1+y2)//2)
            else:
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

# Android Spinner popup rows are rendered as ListView TextViews whose
# accessibility nodes are often non-clickable even though tapping their bounds
# selects the row. Resolve the visible row by text and tap its center directly.
tap_spinner_item() {
  local wanted="$1"
  local xml bounds
  xml="$(dump_ui_hierarchy /sdcard/guardian-spinner-popup.xml)"
  bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if (node.attrib.get("text","").strip() == sys.argv[1]
        and node.attrib.get("visible-to-user","true") == "true"):
        parts=node.attrib.get("bounds","").strip("[]").split("][")
        if len(parts)==2:
            x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
            if x2>x1 and y2>y1:
                print((x1+x2)//2,(y1+y2)//2)
                break' "$wanted" <<<"$xml")"
  if [[ -z "$bounds" ]]; then
    echo "Could not locate visible Spinner option: $wanted"
    echo "$xml"
    return 1
  fi
  read -r x y <<<"$bounds"
  adb_cmd shell input tap "$x" "$y"
}

tap_text() {
  local wanted="$1"
  local xml bounds
  xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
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
    xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
    if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible=[n.attrib.get("text","").strip() for n in root.iter("node")
         if n.attrib.get("visible-to-user","true")=="true"]
if "필터 규칙" in visible and any(n.attrib.get("content-desc")=="전체 필터 규칙 편집 펼치기"
       and n.attrib.get("clickable")=="true" and n.attrib.get("enabled")=="true"
       for n in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$xml"; then
      echo "Filter Rules detail is already selected; continuing to the inline editor."
      return 0
    fi
    if grep -Fq 'content-desc="필터링 설정"' <<<"$xml"; then
      tap_content_description "필터링 설정"
      sleep 1
      return 0
    fi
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
    if ! grep -Fxq "$SECURITY_CACHE" <<<"$listing" &&
       ! grep -Fxq "$LEGACY_SECURITY_CACHE" <<<"$listing"; then
      return 1
    fi
    grep -q 'name="security_filter_block_count"[^>]*value="[1-9][0-9]*"' <<<"$prefs" || return 1
  fi
  if grep -q 'name="android_ads_filter_enabled"[^>]*value="true"' <<<"$prefs"; then
    grep -Fxq "$ANDROID_CACHE" <<<"$listing" || return 1
    grep -q 'name="android_ads_filter_block_count"[^>]*value="[1-9][0-9]*"' <<<"$prefs" || return 1
  fi
  return 0
}



echo "Waiting for all enabled filter lists to be downloaded and cached."
# Optional third-party feeds are intentionally not enabled until their
# signed redistribution approvals are published. Validate the approved core
# filter path only; do not treat unavailable third-party sources as a cache failure.
prefs="$(read_prefs)"
# The pre-upgrade APK predates explicit-choice migration and defaults the
# security filter to enabled. Do not assert current-version feed policy against
# this legacy installation; the test is exercising its real upgrade behavior.
grep -q 'name="security_filter_enabled"[^>]*value="true"' <<<"$prefs" || {
  echo "Legacy APK did not retain its expected default security-filter state."
  read_prefs
  exit 1
}

ready=0
cache_wait_started=$SECONDS
for attempt in $(seq 1 120); do
  if (( SECONDS - cache_wait_started >= 300 )); then
    echo "Filter cache readiness reached its 300-second wall-clock limit; collecting diagnostics."
    break
  fi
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
    adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
    xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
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

# Reused editor screens can retain a draft across navigation or an in-place
# upgrade. Clear the focused field before entering a new synthetic test rule;
# otherwise a second scenario can append to the first scenario's value and
# report a false persistence failure.
clear_focused_edit_text() {
  local xml
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  if ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("class") == "android.widget.EditText"
           and node.attrib.get("focused") == "true"
           for node in root.iter("node")):
    raise SystemExit("No focused rule editor field was found before clearing.")' <<<"$xml"; then
    return 1
  fi
  # Accessibility dumps expose EditText hint text through the text attribute
  # on this emulator image. Treat the built-in examples as empty-field hints;
  # otherwise a clean editor incorrectly opens a Select all menu that does not exist.
  if ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
hints={"ads.example.com\ntracker.example.net","trusted.example.com"}
if not any(node.attrib.get("class") == "android.widget.EditText"
           and node.attrib.get("focused") == "true"
           and node.attrib.get("text","").strip() not in hints
           and node.attrib.get("text","").strip()
           for node in root.iter("node")):
    raise SystemExit(1)' <<<"$xml"; then
    echo "Rule editor is empty (placeholder hints are not user-entered text); no clearing is needed."
    return 0
  fi
  # Use the native text-selection action rather than synthetic keyboard
  # shortcuts. Compose's multiline editor exposes Select all in its long-press
  # context menu, while emulator Ctrl+A / cursor key events are unreliable.
  local bounds x y menu_xml menu_bounds
  bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if node.attrib.get("class") == "android.widget.EditText" and node.attrib.get("focused") == "true":
        parts=node.attrib.get("bounds","").strip("[]").split("][")
        if len(parts)==2:
            x1,y1=map(int,parts[0].split(",")); print(x1+24,y1+26); break' <<<"$xml")"
  if [[ -z "$bounds" ]]; then
    echo "Could not locate focused rule editor bounds before clearing."
    return 1
  fi
  read -r x y <<<"$bounds"
  adb_cmd shell input swipe "$x" "$y" "$x" "$y" 1000
  sleep 0.5
  menu_xml="$(dump_ui_hierarchy /sdcard/guardian-rule-editor-selection-menu.xml)"
  menu_bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if node.attrib.get("text","").strip() in {"Select all","모두 선택"}:
        parts=node.attrib.get("bounds","").strip("[]").split("][")
        if len(parts)==2:
            x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(",")); print((x1+x2)//2,(y1+y2)//2); break' <<<"$menu_xml")"
  if [[ -z "$menu_bounds" ]]; then
    echo "Native Select all action did not appear in the rule editor context menu."
    echo "$menu_xml"
    return 1
  fi
  read -r x y <<<"$menu_bounds"
  adb_cmd shell input tap "$x" "$y"
  adb_cmd shell input keyevent KEYCODE_DEL
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
hints={"ads.example.com\ntracker.example.net","trusted.example.com"}
if any(node.attrib.get("class") == "android.widget.EditText"
       and node.attrib.get("focused") == "true"
       and node.attrib.get("text","").strip() not in hints
       and node.attrib.get("text","").strip() for node in root.iter("node")):
    raise SystemExit("Focused rule editor field still contains user-entered text after clearing.")' <<<"$xml"
}

run_app_inventory_and_navigation() {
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
python3 -c 'import sys,re,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
def label(text):
    # The Home protection control renders a state icon before its label ("▶  보호 시작").
    return re.sub(r"^[^0-9A-Za-z가-힣]+","",text.strip())
duplicate=[node.attrib.get("text","") for node in root.iter("node")
    if node.attrib.get("class")=="android.widget.Button"
    and label(node.attrib.get("text","")) in {"보호 시작","보호 중지","보호 완전 중지","필터 및 사용자 규칙 관리","앱별 보호 제외 관리"}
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
python3 -c 'import sys,re,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
def label(text):
    # The Home protection control renders a state icon before its label ("▶  보호 시작").
    return re.sub(r"^[^0-9A-Za-z가-힣]+","",text.strip())
controls=[node.attrib.get("text","").strip() for node in root.iter("node")
    if node.attrib.get("class")=="android.widget.Button"
    and label(node.attrib.get("text","")) in {"보호 시작","보호 중지","보호 완전 중지","다시 연결"}
    and node.attrib.get("visible-to-user","true")=="true"
    and node.attrib.get("clickable")=="true"]
if len(controls)!=1:
    raise SystemExit("Home must expose exactly one protection control; found "+repr(controls))' <<<"$home_controls_xml"
echo "App-exclusion search, package filtering, Android Auto lookup, and single Home protection control passed."

# Verify the simplified dashboard and all five persistent bottom-navigation destinations.
echo "Verifying the simplified home dashboard and all five bottom-navigation destinations."
home_navigation_xml="$(dump_ui_hierarchy /sdcard/guardian-home-navigation.xml)"
python3 -c 'import sys,re,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
if any("화면 열기" in node.attrib.get("content-desc","") for node in nodes):
    raise SystemExit("Redundant home shortcut tile remains beside bottom navigation.")
controls=[node.attrib.get("text","").strip() for node in nodes
    if node.attrib.get("class")=="android.widget.Button"
    and re.sub(r"^[^0-9A-Za-z가-힣]+","",node.attrib.get("text","").strip()) in {"보호 시작","보호 중지","보호 완전 중지","다시 연결"}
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

}

run_live_per_app_vpn_and_dns() {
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
  if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
     ! grep -A2 -B1 'name="excluded_apps_applied"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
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

echo "VPN E2E passed: tunnel active, allowed DNS resolved, and the built-in block rule returned no address."
echo "Allowed lookup:"
cat /tmp/guardian-allowed-dns.txt || true
echo "Blocked lookup:"
cat /tmp/guardian-blocked-dns.txt || true
read_prefs

}

run_hagezi_pro_profile_dns() {
  echo "Selecting HaGeZi Pro through Guardian's real settings UI so the profile-change listener starts the downloader."
  local prefs selected cached count update_error probe_domain before_blocked after_blocked cache_content
  local launch_result bounds rules_loads_before rules_loads_after rules_ready
  # Record the completed VPN rules-load count before changing profiles. The
  # filter cache commit and VPN engine reload are asynchronous; probing between
  # those events tests the previous ruleset and can produce a false failure.
  rules_loads_before="$(adb_cmd logcat -d -s Guardian:I | grep -c 'VPN rules load completed; blocked=' || true)"
  rules_loads_before="${rules_loads_before:-0}"
  launch_result="$(adb_cmd shell am start -W -n "$PACKAGE/.MainActivity" 2>&1)"
  printf '%s\n' "$launch_result"
  grep -q 'Status: ok' <<<"$launch_result" || {
    echo "Guardian did not launch before selecting HaGeZi Pro."
    exit 1
  }

  # The filter selector is under Settings > Filtering. Do not edit the
  # SharedPreferences fixture directly: doing so bypasses the Spinner's
  # onItemSelected listener, which is the production path that starts a refresh.
  tap_content_description "설정"
  tap_content_description "필터링 설정"
  bounds="$(dump_ui_hierarchy /sdcard/guardian-filter-spinner.xml | python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if node.attrib.get("class")=="android.widget.Spinner" and node.attrib.get("visible-to-user","true")=="true" and node.attrib.get("enabled")=="true":
        parts=node.attrib.get("bounds","").strip("[]").split("][")
        if len(parts)==2:
            x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
            if x2>x1 and y2>y1:
                print((x1+x2)//2,(y1+y2)//2)
                break')"
  if [[ -z "$bounds" ]]; then
    echo "Could not locate the real filter profile Spinner in Settings > Filtering."
    dump_ui_hierarchy /sdcard/guardian-filter-spinner.xml
    exit 1
  fi
  read -r x y <<<"$bounds"
  adb_cmd shell input tap "$x" "$y"
  tap_spinner_item "HaGeZi Pro · 매우 강력"

  # SharedPreferences.apply() updates the in-memory value immediately but
  # writes the XML file asynchronously. read_prefs() uses run-as/cat from a
  # separate adb process, so an immediate disk read can race that write even
  # after onItemSelected has already started the real download.
  local selection_persisted=0
  for attempt in $(seq 1 20); do
    prefs="$(read_prefs)"
    if grep -q 'name="filter_profile">hagezi_pro</string>' <<<"$prefs"; then
      selection_persisted=1
      break
    fi
    if adb_cmd logcat -d -s Guardian:I | grep -q 'Starting filter update for hagezi_pro'; then
      echo "HaGeZi Pro profile-change callback observed; waiting for asynchronous preference-file flush."
    fi
    sleep 0.5
  done
  if [[ "$selection_persisted" -ne 1 ]]; then
    if adb_cmd logcat -d -s Guardian:I | grep -q 'Starting filter update for hagezi_pro'; then
      echo "HaGeZi Pro callback started; preference XML did not flush within 10 seconds. Continuing to verify the committed cache."
    else
      echo "The real profile selector did not persist HaGeZi Pro or start its update callback."
      read_prefs
      adb_cmd logcat -d -s Guardian:I | tail -100 || true
      exit 1
    fi
  fi
  echo "HaGeZi Pro selected through UI; production profile-change download callback confirmed."

  local ready=0
  for attempt in $(seq 1 180); do
    prefs="$(read_prefs)"
    selected="$(sed -n 's/.*name="filter_profile">\([^<]*\)<\/string>.*/\1/p' <<<"$prefs" | tail -1)"
    cached="$(sed -n 's/.*name="filter_cached_profile">\([^<]*\)<\/string>.*/\1/p' <<<"$prefs" | tail -1)"
    count="$(sed -n 's/.*name="filter_list_block_count"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
    update_error="$(sed -n 's/.*name="filter_list_last_error">\([^<]*\)<\/string>.*/\1/p' <<<"$prefs" | tail -1)"
    if [[ "$selected" == "hagezi_pro" && "$cached" == "hagezi_pro" && "${count:-0}" -ge 10000 ]]; then
      ready=1
      break
    fi
    if (( attempt % 15 == 0 )); then
      echo "HaGeZi Pro app update wait: $((attempt * 2))s selected=${selected:-missing} cached=${cached:-missing} parsedRules=${count:-0} error=${update_error:-none}"
      adb_cmd logcat -d -s Guardian:I | grep -E 'Filter download|Filter HTTP|Filter bytes|Filter parsing|Filter cache|filter' | tail -30 || true
    fi
    sleep 2
  done
  if [[ "$ready" -ne 1 ]]; then
    echo "Guardian did not download and commit HaGeZi Pro within 360 seconds."
    read_prefs
    adb_cmd shell run-as "$PACKAGE" ls -lh "$APP_DATA/files" || true
    adb_cmd logcat -d -s Guardian:I | tail -160 || true
    exit 1
  fi

  # Read the committed raw source before extracting a domain for the DNS probe.
  if ! cache_content="$(adb_cmd shell run-as "$PACKAGE" cat "$APP_DATA/files/$MAIN_CACHE" | tr -d '\r')"; then
    echo "Could not read the committed HaGeZi Pro cache file: $MAIN_CACHE"
    adb_cmd shell run-as "$PACKAGE" ls -l "$APP_DATA/files/$MAIN_CACHE" || true
    exit 1
  fi

  # Parse the same DNS-safe hostname forms as FilterRuleParser. Keep this
  # extraction in a tested Python helper rather than relying on awk escaping
  # for Adblock's leading "||" token on different runner implementations.
  probe_input_file="$(mktemp)"
  printf '%s\n' "$cache_content" > "$probe_input_file"
  probe_domain="$(python3 "$SCRIPT_DIR/extract_dns_probe_domain.py" < "$probe_input_file")"
  rm -f "$probe_input_file"
  if [[ -z "$probe_domain" ]]; then
    echo "Could not extract a DNS-anchored domain from the committed HaGeZi Pro cache."
    exit 1
  fi
  # FilterListManager commits the downloaded file before the VPN service has
  # finished rebuilding its in-memory matcher. Wait for a *new* completed load
  # after this profile change; otherwise the probe races the old ruleset.
  rules_ready=0
  for attempt in $(seq 1 60); do
    rules_loads_after="$(adb_cmd logcat -d -s Guardian:I | grep -c 'VPN rules load completed; blocked=' || true)"
    rules_loads_after="${rules_loads_after:-0}"
    if (( rules_loads_after > rules_loads_before )); then
      rules_ready=1
      break
    fi
    sleep 0.5
  done
  if [[ "$rules_ready" -ne 1 ]]; then
    echo "HaGeZi Pro cache committed, but the VPN engine did not report a new completed rules load."
    adb_cmd logcat -d -s Guardian:I | grep -E 'VPN rules load|Filter update|Filter cache' | tail -100 || true
    read_prefs
    exit 1
  fi
  echo "HaGeZi Pro VPN matcher reload confirmed: completedLoads=$rules_loads_after (before=$rules_loads_before)."

  # HaGeZi's DNS-compatible feed includes ads, trackers, telemetry, and
  # miscellaneous categories. Assert Guardian's total blocked counter because
  # a valid blocked hostname is not guaranteed to map to the AD reporting bucket.
  before_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  before_blocked="${before_blocked:-0}"
  probe_query="ci-${GITHUB_RUN_ID:-test}-${RANDOM}.${probe_domain}"
  echo "HaGeZi Pro cache committed: parsedRules=$count, probeDomain=$probe_domain, uniqueProbe=$probe_query, previousTotalBlocked=$before_blocked"
  adb_cmd shell ping -c 1 -W 2 "$probe_query" > /tmp/guardian-hagezi-probe-dns.txt 2>&1 || true

  local blocked=0
  for attempt in $(seq 1 20); do
    prefs="$(read_prefs)"
    after_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
    after_blocked="${after_blocked:-0}"
    if (( after_blocked > before_blocked )); then
      blocked=1
      break
    fi
    sleep 0.5
  done
  if [[ "$blocked" -ne 1 ]] || grep -Fq "PING $probe_query (" /tmp/guardian-hagezi-probe-dns.txt; then
    echo "HaGeZi Pro runtime DNS assertion failed: cache domain did not increment the aggregate blocked counter or resolved to an address."
    cat /tmp/guardian-hagezi-probe-dns.txt || true
    read_prefs
    exit 1
  fi
  echo "HaGeZi Pro runtime passed: selected=cached=hagezi_pro parsedRules=$count; cache-derived DNS probe $probe_domain incremented total dns_blocked to $after_blocked with no resolved address."
}

run_package_update_recovery() {
echo "Verifying automatic VPN protection recovery after an in-place app update."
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
# The test edits SharedPreferences XML to model a legacy installation.
# Stop the running app first so its in-memory SharedPreferences cache cannot
# race the fixture write or overwrite the user's explicit OFF value.
adb_cmd shell am force-stop "$PACKAGE"
sleep 1
legacy_prefs="$(read_prefs | sed 's|<boolean name="protection_restore_requested" value="true" />||g; s|<boolean name="protection_restore_requested" value="false" />||g; s|<boolean name="filter_auto_update" value="true" />|<boolean name="filter_auto_update" value="false" />|g')"
# The fixture represents a real user's explicit OFF choice, not the legacy
# default that the current app intentionally migrates to ON.
if grep -q 'name="filter_auto_update_user_choice_v1"' <<<"$legacy_prefs"; then
  legacy_prefs="$(sed 's|<boolean name="filter_auto_update_user_choice_v1" value="[^"]*" />|<boolean name="filter_auto_update_user_choice_v1" value="true" />|g' <<<"$legacy_prefs")"
else
  legacy_prefs="$(sed 's|</map>|    <boolean name="filter_auto_update_user_choice_v1" value="true" />\n</map>|' <<<"$legacy_prefs")"
fi
printf '%s' "$legacy_prefs" | adb_cmd shell run-as "$PACKAGE" tee shared_prefs/guardian_settings.xml >/dev/null
fixture_prefs="$(read_prefs)"
if ! grep -q 'name="filter_auto_update"[^>]*value="false"' <<<"$fixture_prefs" ||
   ! grep -q 'name="filter_auto_update_user_choice_v1"[^>]*value="true"' <<<"$fixture_prefs"; then
  echo "Legacy upgrade fixture did not persist the explicit filter-update OFF choice."
  read_prefs
  exit 1
fi
if grep -q 'name="protection_restore_requested"' <<<"$(read_prefs)"; then
  echo "Legacy upgrade fixture unexpectedly retained the new restore-intent preference."
  read_prefs
  exit 1
fi
# am force-stop marks the package stopped, and this API 35 emulator image
# does not expose cmd package set-stopped-state. Launch the app after writing
# the fixture so Android clears the stopped bit through its supported Activity
# launch path. The explicit OFF choice is already persisted; verify the app
# reads it unchanged before the in-place replacement.
launch_fixture_result="$(adb_cmd shell am start -W -n "$PACKAGE/.MainActivity" 2>&1)"
printf '%s\n' "$launch_fixture_result"
if ! grep -q 'Status: ok' <<<"$launch_fixture_result"; then
  echo "Could not launch Guardian to clear the package-stopped state before update."
  exit 1
fi
# Activity launch completion does not guarantee that the legacy preference
# migration has finished writing SharedPreferences. Poll the actual persisted
# values instead of treating the first post-launch read as authoritative.
fixture_launch_prefs=""
fixture_preferences_ready=0
for attempt in $(seq 1 15); do
  fixture_launch_prefs="$(read_prefs)"
  if grep -q 'name="filter_auto_update"[^>]*value="false"' <<<"$fixture_launch_prefs" &&
     grep -q 'name="filter_auto_update_user_choice_v1"[^>]*value="true"' <<<"$fixture_launch_prefs"; then
    fixture_preferences_ready=1
    break
  fi
  sleep 1
done
if [[ "$fixture_preferences_ready" -ne 1 ]]; then
  echo "Launching Guardian did not preserve the explicit filter-update OFF fixture after 15 seconds."
  printf '%s\n' "$fixture_launch_prefs"
  adb_cmd logcat -d -t 2500 | grep -E 'GuardianProtection|GuardianSettings|filter_auto_update|FATAL EXCEPTION' | tail -160 || true
  exit 1
fi
package_state="$(adb_cmd shell dumpsys package "$PACKAGE" | grep -m1 'User 0:' || true)"
if ! grep -q 'stopped=false' <<<"$package_state"; then
  echo "Guardian package is still stopped after launching the fixture."
  printf '%s\n' "$package_state"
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
  dump_vpn_diagnostics
  exit 1
fi

prefs="$(read_prefs)"
if ! grep -q 'name="filter_auto_update"[^>]*value="false"' <<<"$prefs"; then
  echo "The upgrade changed the user's explicit automatic filter-update OFF preference."
  read_prefs
  exit 1
fi

echo "New version requested VPN restoration automatically. Verifying the restored tunnel blocks DNS."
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
    # Recent DNS history proves this exact domain was blocked. The aggregate
    # blocked counter can remain unchanged when a cached block result is reused.
    if (( current_queries > before_update_queries )) &&
       grep -Fq "차단 · guardian-after-update-${GITHUB_RUN_ID:-test}.doubleclick.net" <<<"$prefs"; then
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
  dump_vpn_diagnostics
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

# Run Premium activation-focus checks only after the new APK has replaced the predecessor.
# The earlier phase intentionally runs on the previous published APK to verify VPN survival;
# it cannot be expected to contain UI behavior introduced by this current source revision.
}

run_premium_entitlement_ui() {
echo "Verifying the dedicated Guardian Premium menu and license activation focus."
dismiss_dev_update_prompt
open_license_premium_menu
sleep 1

premium_xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
text=" ".join(node.attrib.get("text","") for node in root.iter("node"))
for expected in ("Guardian Premium", "GUARDIAN  /  PRO MEMBERSHIP"):
    if expected not in text:
        raise SystemExit("Premium screen is missing expected content: "+expected)' <<<"$premium_xml"
# Select the actual visible, clickable CTA button from the live hierarchy.
# A lower membership label can coexist with the CTA; plain grep can select
# an off-screen label and tap_text then fails to find a visible clickable parent.
cta_bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    label=node.attrib.get("text","")+" "+node.attrib.get("content-desc","")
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
        print((x1+x2)//2,(y1+y2)//2)
        raise SystemExit(0)
raise SystemExit(1)' <<<"$premium_xml")" || {
  echo "Premium screen did not expose a visible, enabled activation or management CTA button."
  echo "$premium_xml"
  exit 1
}
read -r cta_x cta_y <<<"$cta_bounds"
adb_cmd shell input tap "$cta_x" "$cta_y"
sleep 1

premium_license_xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
# A prior UI flow can leave the first-run installed-app privacy disclosure on
# top of the settings screen. Do not accept it implicitly during the Premium
# focus check; dismiss it with the explicit cancel action, then inspect the
# underlying license field in a fresh hierarchy dump.
if grep -Fq 'text="설치 앱 목록 접근 안내"' <<<"$premium_license_xml"; then
  tap_text "취소"
  sleep 1

premium_license_xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
fi
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("class")=="android.widget.EditText"
    and node.attrib.get("content-desc")=="PRO 라이선스 활성화 코드 입력"
    and node.attrib.get("visible-to-user","true")=="true"
    and node.attrib.get("focused")=="true"
    for node in root.iter("node")):
    raise SystemExit("Premium CTA did not focus the PRO license activation input.")' <<<"$premium_license_xml"
adb_cmd shell input keyevent KEYCODE_BACK || true

# The PRO feature cards are below the membership details on a phone-sized
# viewport. The feature title/status are product-owned copy: keep this assertion
# synchronized with MainActivity.previewFeatures rather than obsolete copy from
# an earlier Premium screen revision.
premium_feature_card_visible() {
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
def rect(node):
    parts=node.attrib.get("bounds","").strip("[]").split("][")
    if len(parts)!=2:
        return None
    try:
        x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
        return x1,y1,x2,y2
    except ValueError:
        return None
scroll_views=[]
for node in root.iter("node"):
    if (node.attrib.get("class")=="android.widget.ScrollView"
        and node.attrib.get("scrollable")=="true"
        and node.attrib.get("visible-to-user","true")=="true"):
        bounds=rect(node)
        if bounds:
            x1,y1,x2,y2=bounds
            scroll_views.append(((x2-x1)*(y2-y1),bounds))
if not scroll_views:
    raise SystemExit("Premium page has no visible scrollable content viewport.")
_,(sx1,sy1,sx2,sy2)=max(scroll_views,key=lambda item:item[0])
expected=(
    "피싱 링크·APK 위험 신호 검사",
    "URL 휴리스틱 및 APK Manifest/DEX 문자열 정적 검사 구현 · 실기기 검증 대기",
)
for label in expected:
    found=False
    for node in root.iter("node"):
        if node.attrib.get("text","").strip()!=label or node.attrib.get("visible-to-user","true")!="true":
            continue
        bounds=rect(node)
        if bounds and bounds[0]>=sx1-2 and bounds[1]>=sy1-2 and bounds[2]<=sx2+2 and bounds[3]<=sy2+2:
            found=True
            break
    if not found:
        raise SystemExit("Premium feature text is not fully inside the visible scroll viewport: "+label)' <<<"$premium_features_xml"
}
premium_features_xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
premium_features_visible=0
if premium_feature_card_visible; then
  premium_features_visible=1
fi
# Scroll using measured content bounds; stop if gestures no longer change visible content.
previous_visible_signature=""
stagnant_scrolls=0
for attempt in $(seq 1 24); do
  [[ "$premium_features_visible" -eq 1 ]] && break
  current_visible_signature="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
print("\n".join(node.attrib.get("text","").strip() for node in root.iter("node")
               if node.attrib.get("text","").strip()
               and node.attrib.get("visible-to-user","true")=="true"))' <<<"$premium_features_xml")"
  if [[ "$current_visible_signature" == "$previous_visible_signature" ]]; then
    stagnant_scrolls=$((stagnant_scrolls + 1))
  else
    stagnant_scrolls=0
  fi
  if [[ -n "$previous_visible_signature" && "$stagnant_scrolls" -ge 2 ]]; then
    echo "Premium ScrollView did not change after two consecutive swipes; stopping repeated no-op gestures."
    break
  fi
  previous_visible_signature="$current_visible_signature"
  scroll_coordinates="$(resolve_scroll_view_swipe "$premium_features_xml" up)" || {
    echo "No visible Premium ScrollView bounds are available."
    break
  }
  read -r center_x swipe_start_y swipe_limit_y <<<"$scroll_coordinates"
  swipe_distance=$((swipe_start_y - swipe_limit_y))
  swipe_step=$((swipe_distance / 2))
  if (( swipe_step < 120 )); then swipe_step=120; fi
  swipe_end_y=$((swipe_start_y - swipe_step))
  if (( swipe_end_y < swipe_limit_y )); then swipe_end_y=$swipe_limit_y; fi
  if (( swipe_end_y >= swipe_start_y )); then
    echo "Premium ScrollView produced invalid swipe bounds: $scroll_coordinates"
    break
  fi
  echo "Premium visibility scan $attempt/12: swipe x=$center_x y=$swipe_start_y->$swipe_end_y."
  adb_cmd shell input swipe "$center_x" "$swipe_start_y" "$center_x" "$swipe_end_y" 400
  sleep 0.5
  premium_features_xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
  if premium_feature_card_visible; then
    premium_features_visible=1
    break
  fi
done
if [[ "$premium_features_visible" -ne 1 ]]; then
  echo "Premium title/status were not both fully visible inside the Premium scroll viewport."
  echo "Visible Premium text and bounds at failure:"
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    text=node.attrib.get("text","").strip()
    if text and node.attrib.get("visible-to-user","true")=="true":
        print(text,node.attrib.get("bounds",""))' <<<"$premium_features_xml"
  exit 1
fi
echo "Premium menu, entitlement status, activation-field focus, and fully visible feature status passed."

# The preview control must open the real destination, not only display a card.
echo "Verifying actionable PRO preview navigation to the security profile controls."
scroll_to_text "보안 프로필 및 자동화 기능 열기"
sleep 0.5
profile_preview_xml="$(dump_ui_hierarchy /sdcard/guardian-profile-preview.xml)"
grep -Fq 'text="균형"' <<<"$profile_preview_xml" &&
  grep -Fq 'text="강력"' <<<"$profile_preview_xml" &&
  grep -Fq 'text="가벼움"' <<<"$profile_preview_xml" &&
  grep -Fq 'text="피싱 의심 URL 검사"' <<<"$profile_preview_xml" || {
  echo "The PRO preview action did not open the existing security profile and protection controls."
  echo "$profile_preview_xml"
  exit 1
}
echo "PRO preview navigation opened the security profile controls (balanced, strong, and light profiles visible)."

# Exercise the actual on-device URL and installed-app scan actions in the DEBUG
# emulator preview. These checks prove the buttons open real scan flows, not
# merely that feature cards are rendered.
}

run_local_security_scans() {
echo "Verifying the existing local URL-risk scan action."
scroll_to_text "URL 안전 신호 검사"
url_scan_dialog_xml="$(dump_ui_hierarchy /sdcard/guardian-url-scan-dialog.xml)"
grep -Fq 'content-desc="URL 위험 신호 검사 입력란"' <<<"$url_scan_dialog_xml" || {
  echo "URL risk scan dialog did not expose its themed input field."
  echo "$url_scan_dialog_xml"
  exit 1
}
tap_content_description "URL 위험 신호 검사 입력란"
adb_cmd shell input text "example.com"
# Dismiss the software keyboard first so it cannot intercept the dialog action.
adb_cmd shell input keyevent KEYCODE_BACK
sleep 0.5
tap_content_description "URL 검사 실행"
url_scan_result_xml=""
for attempt in $(seq 1 10); do
  url_scan_result_xml="$(dump_ui_hierarchy /sdcard/guardian-url-scan-result.xml)"
  grep -Fq 'text="Guardian URL 분석"' <<<"$url_scan_result_xml" && break
  sleep 0.5
done
if ! grep -Fq 'text="Guardian URL 분석"' <<<"$url_scan_result_xml" ||
   ! grep -Fq '분석 결과:' <<<"$url_scan_result_xml" ||
   ! grep -Fq 'example.com' <<<"$url_scan_result_xml"; then
  echo "URL risk scan did not produce the expected local heuristic result."
  echo "$url_scan_result_xml"
  exit 1
fi
adb_cmd shell input keyevent KEYCODE_BACK || true

echo "Verifying the installed-app metadata and bounded DEX scan action."
scroll_to_text "설치 앱 권한·서명·코드 점검"
app_scan_result_xml=""
for attempt in $(seq 1 60); do
  app_scan_result_xml="$(dump_ui_hierarchy /sdcard/guardian-app-security-scan-result.xml)"
  grep -Fq 'text="설치 앱 보안 점검 결과"' <<<"$app_scan_result_xml" && break
  sleep 1
done
if ! grep -Fq 'text="설치 앱 보안 점검 결과"' <<<"$app_scan_result_xml" ||
   ! grep -Fq 'Guardian PRO · 설치 앱 보안 위험 신호 점검' <<<"$app_scan_result_xml"; then
  echo "Installed-app security scan did not produce its on-device report."
  echo "$app_scan_result_xml"
  exit 1
fi
tap_text "확인"
echo "Local URL-risk and installed-app security scan UI flows passed."

# Exercise a real Activity recreation in landscape while unsaved user-rule text
# is present. The tab and draft must survive rotation without saving to prefs.
}

run_rotation_and_custom_dns_rules() {
echo "Verifying filter-screen and unsaved rule state survive device rotation."
ensure_visible_rule_editor_element() {
  local wanted="$1" kind="$2" attempt xml coordinates center_x start_y end_y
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
      return 0
    fi
    if ! coordinates="$(resolve_scroll_view_swipe "$xml" up)"; then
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
  ensure_visible_rule_editor_element "차단 도메인" text
  ensure_visible_rule_editor_element "허용 도메인" text
  ensure_visible_rule_editor_element "규칙 저장 및 적용" button
  if [[ "$has_current_toggle" -eq 1 ]]; then
    ensure_visible_rule_editor_element "전체 필터 규칙 편집 접기" description
    rules_expanded_xml="$(dump_ui_hierarchy /sdcard/guardian-rules-expanded.xml)"
    python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("content-desc","").strip()=="전체 필터 규칙 편집 접기"
 and node.attrib.get("clickable")=="true"
 and node.attrib.get("visible-to-user","true")=="true" for node in root.iter("node")):
    raise SystemExit("Expanded inline editor did not expose its collapse toggle.")' <<<"$rules_expanded_xml"
    tap_content_description "전체 필터 규칙 편집 접기"
  else
    ensure_visible_rule_editor_element "접기" button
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
custom_block_domain="rotation${GITHUB_RUN_ID:-${GITHUB_RUN_ATTEMPT:-local}}$(date +%s%N).invalid"
tap_first_edit_text
# Reused editor destinations can retain a draft from earlier E2E scenarios or
# the pre-upgrade app. Start from an empty field so this rotation fixture is
# exactly one domain and cannot be contaminated by a previous scenario.
clear_focused_edit_text
# Android's input-text injection can occasionally drop the first event while
# the multiline Compose editor/IME is settling. Retry the same unique fixture
# and inspect the focused EditText after every attempt before rotating.
before_rotation_xml=""
for attempt in 1 2 3; do
  adb_cmd shell input text "$custom_block_domain"
  sleep 0.8
  before_rotation_xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
domain=sys.argv[1]
fields=[node for node in root.iter("node")
        if node.attrib.get("class")=="android.widget.EditText"
        and node.attrib.get("focused")=="true"]
if len(fields)==1 and domain in fields[0].attrib.get("text",""):
    raise SystemExit(0)
raise SystemExit(1)' "$custom_block_domain" <<<"$before_rotation_xml"; then
    echo "Synthetic rule text accepted on input attempt $attempt."
    break
  fi
  echo "Synthetic rule input was not reflected in the focused editor (attempt $attempt/3)."
done
if ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
domain=sys.argv[1]
fields=[node for node in root.iter("node")
        if node.attrib.get("class")=="android.widget.EditText"
        and node.attrib.get("focused")=="true"]
if len(fields)!=1 or domain not in fields[0].attrib.get("text",""):
    raise SystemExit("Synthetic rule text was not entered into the focused rule editor.")' "$custom_block_domain" <<<"$before_rotation_xml"; then
  echo "Rule-editor text entry failed after three verified input attempts."
  echo "$before_rotation_xml"
  return 1
fi
adb_cmd shell settings put system accelerometer_rotation 0
adb_cmd shell settings put system user_rotation 1
sleep 3
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
rotation_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
selected=any(node.attrib.get("content-desc") in {"전체 메뉴","필터 규칙","설정"}
             and node.attrib.get("selected")=="true" for node in nodes)
filter_editor=any(node.attrib.get("text","").strip() in {"차단 도메인","허용 도메인"} for node in nodes)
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
  if grep -Fq "$custom_block_domain" <<<"$prefs"; then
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
prefs="$(read_prefs)"
custom_before_queries="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
custom_before_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
custom_before_queries="${custom_before_queries:-0}"
custom_before_blocked="${custom_before_blocked:-0}"
adb_cmd shell ping -c 1 -W 5 "$custom_block_domain" >/tmp/guardian-custom-blocked-dns.txt 2>&1 || true
custom_rule_seen=0
for attempt in $(seq 1 15); do
  prefs="$(read_prefs)"
  custom_after_queries="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  custom_after_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  custom_after_queries="${custom_after_queries:-0}"
  custom_after_blocked="${custom_after_blocked:-0}"
  if grep -Fq "차단 · $custom_block_domain" <<<"$prefs" &&
     (( custom_after_queries > custom_before_queries )) &&
     (( custom_after_blocked > custom_before_blocked )); then
    custom_rule_seen=1
    break
  fi
  if grep -Fq "전달 · $custom_block_domain" <<<"$prefs"; then
    break
  fi
  sleep 1
done
if [[ "$custom_rule_seen" -ne 1 ]]; then
  echo "Saved custom rule did not produce a blocked event with DNS query and block counters advancing."
  cat /tmp/guardian-custom-blocked-dns.txt || true
  read_prefs
  adb_cmd shell logcat -d -s Guardian:I | tail -100
  exit 1
fi
if grep -Fq "PING $custom_block_domain (" /tmp/guardian-custom-blocked-dns.txt; then
  echo "Saved custom-block domain unexpectedly resolved to an address."
  cat /tmp/guardian-custom-blocked-dns.txt || true
  read_prefs
  exit 1
fi
echo "Saved custom DNS rule passed: blocked event and counters advanced; no address was returned."
cat /tmp/guardian-custom-blocked-dns.txt || true

}

run_inline_filter_editor() {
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

# The pre-update fixture is intentionally older and cannot contain this feature.
# The CI caller must pass the exact current build version so this compatibility
# assertion follows the APK being tested instead of a historical hard-coded version.
echo "Reopening the upgraded Guardian app for the foreground compatibility test."
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
sleep 2
current_version="$(adb_cmd shell dumpsys package "$PACKAGE" | sed -n 's/.*versionName=//p' | head -1 | tr -d '\r')"
expected_version="${GUARDIAN_CURRENT_VERSION_NAME:-}"
if [[ -z "$expected_version" ]]; then
  echo "GUARDIAN_CURRENT_VERSION_NAME must be supplied by the Android build workflow."
  exit 1
fi
if [[ "$current_version" != "$expected_version" ]]; then
  echo "Foreground-app compatibility test requires $expected_version but installed Guardian is $current_version."
  adb_cmd shell dumpsys package "$PACKAGE" | grep -E 'versionCode|versionName' || true
  exit 1
fi

# The installed APK may use either the legacy or redesigned five-destination navigation.
}

run_current_apk_navigation() {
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
}

run_settings_and_private_updater_auth() {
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
# The General pane now opens with the in-app browser card, so the updater
# accordion starts below the fold and is missing from a single UI dump. Scroll
# the detail pane until its heading is present before asserting the accordion.
if ! ensure_text_visible "프로그램 업데이트 확인"; then
  echo "Settings > General does not expose the agreed update accordion."
  echo "$general_xml"
  exit 1
fi
general_xml="$(dump_ui_hierarchy /sdcard/guardian-general-settings.xml)"
if ! grep -Fq '프로그램 업데이트 확인 펼치기' <<<"$general_xml"; then
  echo "Settings > General does not expose the agreed update accordion."
  echo "$general_xml"
  exit 1
fi
# Expand the updater accordion and verify its state before inspecting the
# nested controls. Do not use scroll_to_text here: that helper may tap a
# matching heading while bringing it into view, which can collapse the same
# accordion and create a false authentication-gate failure.
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates.xml)"
if grep -Fq '프로그램 업데이트 확인 펼치기' <<<"$updates_xml"; then
  tap_content_description "프로그램 업데이트 확인 펼치기"
fi
updater_expanded=0
for attempt in $(seq 1 8); do
  sleep 0.5
  updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates.xml)"
  if grep -Fq '프로그램 업데이트 확인 접기' <<<"$updates_xml"; then
    updater_expanded=1
  elif grep -Fq '프로그램 업데이트 확인 펼치기' <<<"$updates_xml"; then
    tap_content_description "프로그램 업데이트 확인 펼치기"
  fi
  if grep -Fq '관리자 인증 후 사용할 수 있습니다.' <<<"$updates_xml"; then
    break
  fi
  if [[ "$updater_expanded" -eq 1 ]]; then
    # The updater sits inside the right-hand Settings detail ScrollView.
    # Its header can be visible at the bottom while expanded controls remain
    # clipped below the viewport. Scroll that pane (not the left category rail)
    # until the administrator gate is actually rendered in the hierarchy.
    # Swipe through the center of the detail pane, away from the clipped
    # first-step button at the bottom edge. This lets the parent Settings
    # ScrollView receive the gesture and reveal the second OTP action.
    adb_cmd shell input swipe 600 1500 600 650 600
  fi
done
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates.xml)"
if [[ "$updater_expanded" -ne 1 ]] ||
   ! grep -Fq '관리자 인증 후 사용할 수 있습니다.' <<<"$updates_xml"; then
  echo "The unauthenticated updater did not expose its administrator-authentication gate after the accordion was expanded."
  echo "$updates_xml"
  exit 1
fi
if grep -Eq '설치 버전 선택|개발 업데이트 확인|업데이트 설치' <<<"$updates_xml"; then
  echo "Private update controls are visible before administrator authentication."
  echo "$updates_xml"
  exit 1
fi
echo "Private updater correctly hides version selection and install actions before admin authentication."

# The private-channel authentication accordion is directly below the
# updater accordion in the same General detail ScrollView. Its header may
# already be expanded while the OTP controls remain below the viewport.
# Never use scroll_to_text here: it taps the matching clickable header and can
# collapse the accordion instead of merely revealing its children.
# The authentication accordion is below the expanded updater content and
# may be outside the current viewport. Reveal its header in the right detail
# pane before attempting to tap it; otherwise the hidden-header state is
# mistaken for a missing OTP UI and no scroll is ever initiated.
auth_xml="$(dump_ui_hierarchy /sdcard/guardian-admin-otp-controls.xml)"
auth_header_visible=0
for attempt in $(seq 1 10); do
  if grep -Eq '비공개 업데이터 채널 인증 (펼치기|접기)' <<<"$auth_xml"; then
    auth_header_visible=1
    break
  fi
  adb_cmd shell input swipe 600 1500 600 650 600
  sleep 0.4
  auth_xml="$(dump_ui_hierarchy /sdcard/guardian-admin-otp-controls.xml)"
done
if [[ "$auth_header_visible" -ne 1 ]]; then
  echo "Could not reveal the private updater authentication accordion header in Settings > General."
  echo "$auth_xml"
  exit 1
fi
if grep -Fq '비공개 업데이터 채널 인증 펼치기' <<<"$auth_xml"; then
  tap_content_description "비공개 업데이터 채널 인증 펼치기"
fi
auth_expanded=0
for attempt in $(seq 1 10); do
  sleep 0.4
  auth_xml="$(dump_ui_hierarchy /sdcard/guardian-admin-otp-controls.xml)"
  if grep -Fq '비공개 업데이터 채널 인증 접기' <<<"$auth_xml"; then
    auth_expanded=1
  elif grep -Fq '비공개 업데이터 채널 인증 펼치기' <<<"$auth_xml"; then
    tap_content_description "비공개 업데이터 채널 인증 펼치기"
  fi
  # The email/code fields can be present while the second OTP action is
  # still clipped below the Settings detail viewport. Keep scrolling until
  # both actions are actually exposed in the accessibility hierarchy.
  if grep -Fq '이메일 인증 코드 입력란' <<<"$auth_xml" &&
     grep -Fq '2. 인증 코드로 관리자 로그인' <<<"$auth_xml"; then
    break
  fi
  if [[ "$auth_expanded" -eq 1 ]]; then
    adb_cmd shell input swipe 600 1500 600 650 600
  fi
done
auth_xml="$(dump_ui_hierarchy /sdcard/guardian-admin-otp-controls.xml)"
if [[ "$auth_expanded" -ne 1 ]] ||
   ! grep -Fq '관리자 인증 전' <<<"$auth_xml" ||
   ! grep -Fq '1. 이메일로 관리자 로그인 코드 받기' <<<"$auth_xml" ||
   ! grep -Fq '2. 인증 코드로 관리자 로그인' <<<"$auth_xml" ||
   ! grep -Fq '관리자 이메일 입력란' <<<"$auth_xml" ||
   ! grep -Fq '이메일 인증 코드 입력란' <<<"$auth_xml"; then
  echo "The expanded private updater authentication accordion did not expose the expected OTP controls."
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
}

run_customer_support_center() {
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
  echo "Could not confirm the dedicated Customer Support submenu is visible."  echo "$support_top_xml"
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
    "접수 번호와 조회 정보는 이 기기에 암호화해 저장합니다",
    "이메일은 선택 연락처이며",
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
nodes=list(root.iter("node"))
fields=[n for n in nodes if n.attrib.get("class")=="android.widget.EditText"]
texts=[n.attrib.get("text", "") for n in nodes]
if fields:
    raise SystemExit("Support ticket lookup must not ask users to manually enter receipt or access codes.")
if not any(
    phrase in text
    for text in texts
    for phrase in ("아직 접수한 문의가 없습니다", "이 기기에 저장된 문의가 없습니다")
):
    raise SystemExit("Support ticket lookup must show the empty-inbox state without requiring manual receipt codes.")' <<<"$support_lookup_xml"
# The current empty-inbox dialog offers a close action and a direct inquiry CTA.
tap_text "닫기"
echo "Customer support center FAQ, inquiry submission form, and private lookup UI passed."
}

run_encrypted_dns_upstreams() {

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

expand_dns_upstream_settings() {
  local xml prefs current_dns current_dns_label
  ensure_text_visible "DNS 업스트림 서버 · 암호화 연결"
  xml="$(dump_ui_hierarchy /sdcard/guardian-encrypted-dns-settings.xml)"
  if grep -Fq 'content-desc="DNS 업스트림 서버 · 암호화 연결 펼치기"' <<<"$xml"; then
    tap_content_description "DNS 업스트림 서버 · 암호화 연결 펼치기"
    sleep 1
  elif ! grep -Fq 'content-desc="DNS 업스트림 서버 · 암호화 연결 접기"' <<<"$xml"; then
    echo "Encrypted DNS settings accordion was not available."
    echo "$xml"
    return 1
  fi

  # The initial cache bootstrap uses the emulator DNS proxy. Switch back to a
  # real public resolver before verifying TLS certificate/SNI behavior.
  prefs="$(read_prefs)"
  current_dns="$(sed -n 's/.*<string name="upstream_dns">\([^<]*\)<\/string>.*/\1/p' <<<"$prefs" | tail -1)"
  if [[ "$current_dns" != "1.1.1.1" ]]; then
    current_dns_label="사용자 지정 · ${current_dns:-10.0.2.3}"
    ensure_text_visible "$current_dns_label"
    tap_text "$current_dns_label"
    sleep 0.5
    tap_spinner_item "Cloudflare · IPv4 · 1.1.1.1"
    sleep 1
  fi
}

open_general_dns_settings() {
  tap_content_description "$settings_navigation_label"
  sleep 1
  if [[ "$settings_navigation_label" == "전체 메뉴" ]]; then
    local target
    target="$(python3 scripts/android_navigation_compat.py settings-item "일반" <<<"$(dump_ui_hierarchy /sdcard/guardian-encrypted-dns-navigation.xml)" 2>/dev/null || true)"
    if [[ -z "$target" ]]; then
      echo "Legacy settings navigation did not expose the General destination for encrypted DNS testing."
      return 1
    fi
    scroll_to_text "$target"
  else
    ensure_text_visible "일반"
    tap_text "일반"
  fi
  sleep 1
  expand_dns_upstream_settings
}

verify_encrypted_upstream_transport() {
  local transport="$1" option="$2" prefs current current_label before_test_at test_at diagnostic
  prefs="$(read_prefs)"
  current="$(sed -n 's/.*<string name="upstream_transport">\([^<]*\)<\/string>.*/\1/p' <<<"$prefs" | tail -1)"
  current="${current:-udp}"
  case "$current" in
    udp) current_label="UDP · 일반 DNS/53" ;;
    tcp) current_label="TCP · DNS/53" ;;
    dot) current_label="DNS-over-TLS · 암호화/853" ;;
    doh) current_label="DNS-over-HTTPS · 암호화/443" ;;
    *) echo "Unexpected DNS upstream transport: $current"; return 1 ;;
  esac

  ensure_text_visible "$current_label"
  tap_text "$current_label"
  sleep 0.5
  tap_spinner_item "$option"
  sleep 1
  # The TLS hostname control exists only for DoT/DoH. Plain TCP/53
  # has no TLS SNI/hostname field, so do not search for or tap it on TCP.
  if [[ "$transport" == "dot" || "$transport" == "doh" ]]; then
    ensure_text_visible "TLS 호스트 저장"
    tap_text "TLS 호스트 저장"
    sleep 0.5
  fi

  tap_content_description "활동"
  sleep 1
  ensure_text_visible "업스트림 연결 테스트"
  prefs="$(read_prefs)"
  before_test_at="$(sed -n 's/.*name="upstream_test_at"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  before_test_at="${before_test_at:-0}"
  tap_text "업스트림 연결 테스트"

  for attempt in $(seq 1 20); do
    prefs="$(read_prefs)"
    test_at="$(sed -n 's/.*name="upstream_test_at"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
    test_at="${test_at:-0}"
    if [[ "$test_at" =~ ^[0-9]+$ ]] && (( test_at > before_test_at )); then
      if grep -Fq '<boolean name="upstream_test_success" value="true" />' <<<"$prefs" &&
         grep -Fq "<string name=\"upstream_test_transport\">$transport</string>" <<<"$prefs"; then
        echo "Encrypted DNS upstream live query passed: $transport."
        return 0
      fi
      diagnostic="$(sed -n 's/.*<string name="dns_diagnostic">\([^<]*\)<\/string>.*/\1/p' <<<"$prefs" | tail -1)"
      echo "Encrypted DNS upstream live query failed: $transport. ${diagnostic:-No diagnostic was recorded.}"
      return 1
    fi
    sleep 1
  done
  echo "Encrypted DNS upstream live query timed out: $transport."
  return 1
}

expand_dns_upstream_settings
verify_encrypted_upstream_transport "tcp" "TCP · DNS/53"
# Each transport test ends on the Activity screen. Return to General settings
# before locating the next transport selector; otherwise the UI helper searches
# for a setting that is not present on the Activity screen.
open_general_dns_settings
verify_encrypted_upstream_transport "dot" "DNS-over-TLS · 암호화/853"
open_general_dns_settings
verify_encrypted_upstream_transport "doh" "DNS-over-HTTPS · 암호화/443"
open_general_dns_settings
echo "Live TCP, DoT, and DoH upstream resolution passed; subsequent VPN/DNS checks continue with DoH selected."

ensure_text_visible "앱 실행 중 VPN 자동 일시중지"
}

run_foreground_app_vpn_pause_resume() {
# The preceding HaGeZi phase deliberately leaves Settings > Filtering open.
# Re-select General in the fixed Settings rail before opening its VPN auto-pause accordion.
tap_content_description "일반 설정"
sleep 1
general_settings_xml="$(dump_ui_hierarchy /sdcard/guardian-general-before-auto-pause.xml)"
if ! grep -Fq "Guardian 앱 업데이트와 운영 서버 연결을 관리합니다." <<<"$general_settings_xml"; then
  echo "Could not switch from Settings > Filtering to Settings > General before foreground-app verification."
  dump_ui_hierarchy /sdcard/guardian-general-before-auto-pause.xml
  exit 1
fi
# The General settings content is vertically scrollable. On a fresh navigation,
# the auto-pause accordion is below the initially visible theme/update controls.
# Scroll the content pane until the real clickable accordion is exposed instead
# of treating an off-screen control as an app failure.
auto_pause_accordion_visible=0
auto_pause_accordion_xml=""
for attempt in $(seq 1 24); do
  auto_pause_accordion_xml="$(dump_ui_hierarchy /sdcard/guardian-auto-pause-accordion.xml)"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(node.attrib.get("content-desc")=="앱 실행 중 VPN 자동 일시중지 펼치기"
       and node.attrib.get("class")=="android.widget.LinearLayout"
       and node.attrib.get("visible-to-user","true")=="true"
       and node.attrib.get("clickable")=="true"
       and node.attrib.get("enabled")=="true"
       for node in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$auto_pause_accordion_xml"; then
    auto_pause_accordion_visible=1
    echo "Foreground-app auto-pause accordion found after $attempt scroll checks."
    break
  fi
  adb_cmd shell input swipe 700 1500 700 650 450
  sleep 0.5
done
if [[ "$auto_pause_accordion_visible" -ne 1 ]]; then
  echo "Foreground-app auto-pause accordion was not visible after scrolling Settings > General."
  echo "$auto_pause_accordion_xml"
  exit 1
fi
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
auto_pause_confirmation_xml="$(dump_ui_hierarchy /sdcard/guardian-auto-pause-confirmation.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
title=any(node.attrib.get("text")=="기기 전체 VPN 일시중지"
          for node in nodes)
activate=any(node.attrib.get("text")=="활성화"
             and node.attrib.get("class")=="android.widget.Button"
             and node.attrib.get("visible-to-user","true")=="true"
             and node.attrib.get("clickable")=="true"
             and node.attrib.get("enabled")=="true"
             for node in nodes)
if not title or not activate:
    raise SystemExit("VPN auto-pause disclosure confirmation dialog or its enabled activation action was not shown.")' <<<"$auto_pause_confirmation_xml"
# The setting is deliberately not persisted until the user acknowledges that
# all-device DNS protection will stop while the selected app is foregrounded.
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
  dump_vpn_diagnostics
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
  dump_vpn_diagnostics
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

}

run_home_protection_stop_toggle() {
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

}

run_activity_exit_vpn_continuity() {
  echo "Verifying VPN/DNS protection remains active after the Guardian Activity finishes."
  adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
  sleep 1
  tap_content_description "홈"
  sleep 1
  local prefs protection_started=0 before_dns before_blocked after_dns after_blocked
  prefs="$(read_prefs)"
  if ! grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs"; then
    tap_text "보호 시작"
  fi
  for attempt in $(seq 1 30); do
    prefs="$(read_prefs)"
    if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
       grep -q 'name="protection_restore_requested"[^>]*value="true"' <<<"$prefs"; then
      protection_started=1
      break
    fi
    sleep 1
  done
  if [[ "$protection_started" -ne 1 ]]; then
    echo "Could not establish active VPN protection and persisted restore intent before Activity finish."
    read_prefs
    exit 1
  fi

  before_dns="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  before_dns="${before_dns:-0}"
  before_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  before_blocked="${before_blocked:-0}"

  echo "Finishing Guardian Activity through the app's exit confirmation; this exercises Activity.finish() without stopping the VPN service."
  adb_cmd shell input keyevent KEYCODE_BACK
  sleep 1
  tap_text "종료"

  # Android renders Toasts in a short-lived system-owned window. UIAutomator
  # dumps the app's accessibility hierarchy and can finish after the Toast has
  # expired, so it is not a reliable visibility assertion. Confirm that the
  # Activity issued Toast.show() through its post-show log, then independently
  # verify the VPN service and DNS counters below.
  local notice_requested=0 notice_log
  for attempt in $(seq 1 10); do
    notice_log="$(adb_poll logcat -d -t 3000 2>/dev/null)"
    if grep -Fq "Window-close notice displayed; requesting VPN continuity check" <<<"$notice_log"; then
      notice_requested=1
      break
    fi
    sleep 0.25
  done
  if [[ "$notice_requested" -ne 1 ]]; then
    echo "Activity finish did not issue the exit-notice Toast request."
    adb_cmd logcat -d -t 3000 | grep -E 'GuardianProtection|Toast|FATAL EXCEPTION' | tail -120 || true
    exit 1
  fi
  echo "Activity-finish exit-notice Toast request was confirmed by the Guardian log.";

  local continuity_logged=0
  for attempt in $(seq 1 30); do
    prefs="$(read_prefs)"
    if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
       grep -q 'name="protection_restore_requested"[^>]*value="true"' <<<"$prefs"; then
      local exit_log
      exit_log="$(adb_poll logcat -d -t 3000 2>/dev/null)"
      if grep -Fq "Window-close notice displayed; requesting VPN continuity check" <<<"$exit_log" &&
         grep -Fq "Exit continuity check passed; existing VPN tunnel remains active" <<<"$exit_log"; then
        continuity_logged=1
        break
      fi
    fi
    sleep 1
  done
  if [[ "$continuity_logged" -ne 1 ]]; then
    echo "Activity finish did not produce the expected continuity-check log while preserving active protection."
    read_prefs
    adb_cmd logcat -d -t 5000 | grep -E 'GuardianProtection|GuardianVpn|FATAL EXCEPTION' | tail -220 || true
    dump_vpn_diagnostics
    exit 1
  fi

  adb_cmd shell ping -c 1 -W 5 "guardian-exit-${GITHUB_RUN_ID:-test}.example.com" >/tmp/guardian-after-activity-exit-allowed-dns.txt 2>&1 || true
  sleep 2
  prefs="$(read_prefs)"
  after_dns="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  after_dns="${after_dns:-0}"
  if (( after_dns <= before_dns )); then
    echo "Allowed DNS processing stopped after Guardian Activity finished."
    read_prefs
    cat /tmp/guardian-after-activity-exit-allowed-dns.txt || true
    exit 1
  fi

  before_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  before_blocked="${before_blocked:-0}"
  adb_cmd shell ping -c 1 -W 5 "guardian-exit-${GITHUB_RUN_ID:-test}.doubleclick.net" >/tmp/guardian-after-activity-exit-blocked-dns.txt 2>&1 || true
  sleep 2
  prefs="$(read_prefs)"
  after_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  after_blocked="${after_blocked:-0}"
  if (( after_blocked <= before_blocked )) ||
     grep -Eq 'PING guardian-exit-[^ ]*\.doubleclick\.net \([^)]*\)' /tmp/guardian-after-activity-exit-blocked-dns.txt; then
    echo "DNS ad blocking stopped after Guardian Activity finished."
    read_prefs
    cat /tmp/guardian-after-activity-exit-blocked-dns.txt || true
    dump_vpn_diagnostics
    exit 1
  fi

  echo "Activity finish continuity passed: foreground VPN remained active, allowed DNS resolved, and the ad test domain stayed blocked."
  adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
  sleep 2
}

run_android_reboot_recovery() {
  echo "Verifying automatic VPN protection recovery after a full Android device reboot."
  adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
  sleep 1
  local prefs protection_started=0 before_restore_at before_dns before_blocked after_restore_at after_dns after_blocked
  prefs="$(read_prefs)"
  # The preceding Activity-exit phase intentionally leaves protection running.
  # Do not tap the start/stop toggle blindly: on an already-protected device
  # that tap can explicitly stop the VPN and clear the durable restore intent.
  if ! grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs"; then
    if ! tap_text "보호 시작"; then
      echo "Could not start Guardian protection before the reboot recovery check."
      exit 1
    fi
  fi
  for attempt in $(seq 1 30); do
    prefs="$(read_prefs)"
    if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
       grep -q 'name="protection_restore_requested"[^>]*value="true"' <<<"$prefs" &&
       ! grep -q 'name="protection_recovery_pending"[^>]*value="true"' <<<"$prefs"; then
      protection_started=1
      break
    fi
    sleep 1
  done
  if [[ "$protection_started" -ne 1 ]]; then
    echo "Could not establish VPN protection before the reboot recovery test."
    read_prefs
    exit 1
  fi
  local before_reboot_restore_at
  before_reboot_restore_at="$(sed -n 's/.*name="protection_recovery_requested_at"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  before_reboot_restore_at="${before_reboot_restore_at:-0}"
  if ! grep -q 'name="protection_restore_requested"[^>]*value="true"' <<<"$prefs"; then
    echo "Reboot recovery requires the persisted user restore intent."
    read_prefs
    exit 1
  fi
  before_dns="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  before_dns="${before_dns:-0}"
  echo "Rebooting Android emulator with Guardian protection active."
  adb_cmd reboot
  timeout --signal=TERM --kill-after=2s 30s adb wait-for-device
  local boot_completed=0 boot_state
  for attempt in $(seq 1 60); do
    boot_state="$(adb_poll shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
    if [[ "$boot_state" == "1" ]]; then boot_completed=1; break; fi
    sleep 2
  done
  if [[ "$boot_completed" -ne 1 ]]; then
    echo "Android emulator did not finish rebooting within the bounded recovery window."
    dump_vpn_diagnostics
    exit 1
  fi
  local recovery=0
  for attempt in $(seq 1 60); do
    prefs="$(read_prefs)"
    after_restore_at="$(sed -n 's/.*name="protection_recovery_requested_at"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
    after_restore_at="${after_restore_at:-0}"
    if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
       ! grep -q 'name="protection_recovery_pending"[^>]*value="true"' <<<"$prefs" &&
       (( after_restore_at > before_reboot_restore_at )); then
      recovery=1
      break
    fi
    sleep 2
  done
  if [[ "$recovery" -ne 1 ]]; then
    echo "Guardian did not automatically restore VPN protection after Android reboot."
    read_prefs
    adb_cmd logcat -d -t 5000 | grep -E 'GuardianProtection|GuardianVpn|ProtectionRestoreReceiver|BOOT_COMPLETED|FATAL EXCEPTION|startForegroundService' | tail -300 || true
    dump_vpn_diagnostics
    exit 1
  fi
  before_dns="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  before_dns="${before_dns:-0}"
  adb_cmd shell ping -c 1 -W 5 "guardian-reboot-${GITHUB_RUN_ID:-test}.example.com" >/tmp/guardian-after-reboot-allowed-dns.txt 2>&1 || true
  sleep 2
  prefs="$(read_prefs)"
  after_dns="$(sed -n 's/.*name="dns_queries"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  after_dns="${after_dns:-0}"
  if (( after_dns <= before_dns )); then
    echo "VPN service restored after reboot, but allowed DNS processing did not resume."
    read_prefs
    cat /tmp/guardian-after-reboot-allowed-dns.txt || true
    exit 1
  fi
  before_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  before_blocked="${before_blocked:-0}"
  adb_cmd shell ping -c 1 -W 5 "guardian-reboot-${GITHUB_RUN_ID:-test}.doubleclick.net" >/tmp/guardian-after-reboot-blocked-dns.txt 2>&1 || true
  sleep 2
  prefs="$(read_prefs)"
  after_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
  after_blocked="${after_blocked:-0}"
  if (( after_blocked <= before_blocked )) ||
     grep -Eq 'PING guardian-reboot-[^ ]*\.doubleclick\.net \([^)]*\)' /tmp/guardian-after-reboot-blocked-dns.txt; then
    echo "VPN service restored after reboot, but DNS ad blocking did not resume."
    read_prefs
    cat /tmp/guardian-after-reboot-blocked-dns.txt || true
    exit 1
  fi
  echo "Device reboot recovery passed: boot receiver restored VPN protection, allowed DNS resumed, and the ad test domain was blocked."
}


# Keep Android UI, VPN state, and persisted preferences continuous across
# functional phases while recording each phase's own duration and result.
guardian_e2e_run_phase "app_inventory_and_navigation" "run_app_inventory_and_navigation"
guardian_e2e_run_phase "live_per_app_vpn_exclusion_and_dns" "run_live_per_app_vpn_and_dns"
guardian_e2e_run_phase "in_place_apk_update_and_vpn_recovery" "run_package_update_recovery"
guardian_e2e_run_phase "premium_license_and_entitlement_ui" "run_premium_entitlement_ui"
guardian_e2e_run_phase "local_security_scan_flows" "run_local_security_scans"
guardian_e2e_run_phase "rotation_and_custom_dns_rules" "run_rotation_and_custom_dns_rules"
guardian_e2e_run_phase "inline_filter_rule_editor" "run_inline_filter_editor"
guardian_e2e_run_phase "current_apk_navigation_compatibility" "run_current_apk_navigation"
guardian_e2e_run_phase "settings_general_and_private_updater_auth" "run_settings_and_private_updater_auth"
guardian_e2e_run_phase "customer_support_faq_inquiry_lookup" "run_customer_support_center"
guardian_e2e_run_phase "encrypted_dns_dot_doh_live_queries" "run_encrypted_dns_upstreams"
guardian_e2e_run_phase "hagezi_pro_profile_download_parse_and_dns_block" "run_hagezi_pro_profile_dns"
guardian_e2e_run_phase "foreground_app_vpn_pause_and_resume" "run_foreground_app_vpn_pause_resume"
guardian_e2e_run_phase "home_protection_stop_toggle" "run_home_protection_stop_toggle"
guardian_e2e_run_phase "activity_exit_vpn_dns_continuity" "run_activity_exit_vpn_continuity"
guardian_e2e_run_phase "android_reboot_vpn_recovery" "run_android_reboot_recovery"