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
      if [[ "$xml" == *'<hierarchy'* && "$xml" == *'</hierarchy>'* ]]; then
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

dismiss_faq_dialog() {
  local hierarchy="$1"
  local bounds x y after_xml
  bounds="$(python3 scripts/android_navigation_compat.py dismiss <<<"$hierarchy")" || {
    echo "Could not resolve the FAQ dialog close-button coordinates."
    return 1
  }
  read -r x y <<<"$bounds"
  if [[ -z "${x:-}" || -z "${y:-}" ]]; then
    echo "FAQ dialog close-button coordinates were empty."
    return 1
  fi
  adb_cmd shell input tap "$x" "$y"
  sleep 0.8
  after_xml="$(dump_ui_hierarchy /sdcard/guardian-faq-dismissed.xml)"
  if grep -Fq 'Guardian 자주 묻는 질문' <<<"$after_xml"; then
    echo "FAQ dialog remained visible after tapping its primary close button."
    echo "$after_xml"
    return 1
  fi
}


tap_clickable_parent_of_text() {
  local wanted="$1" xml bounds
  xml="$(dump_ui_hierarchy /sdcard/guardian-window.xml)"
  bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
parents={child:parent for parent in root.iter() for child in parent}
for node in root.iter("node"):
    if node.attrib.get("text","").strip()==sys.argv[1] and node.attrib.get("visible-to-user","true")=="true":
        parent=parents.get(node)
        while parent is not None:
            if parent.attrib.get("clickable")=="true" and parent.attrib.get("enabled")=="true" and parent.attrib.get("visible-to-user","true")=="true":
                p=parent.attrib.get("bounds","").strip("[]").split("][")
                if len(p)==2:
                    x1,y1=map(int,p[0].split(",")); x2,y2=map(int,p[1].split(","))
                    print((x1+x2)//2,(y1+y2)//2); raise SystemExit(0)
            parent=parents.get(parent)
raise SystemExit("No clickable parent found for exact visible text: "+sys.argv[1])' "$wanted" <<<"$xml")"
  local x y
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
    # Android Spinner dropdown rows are CheckedTextViews inside a ListView.
    # They are selectable by touch even though accessibility reports
    # clickable=false and exposes no clickable ancestor. Tap the row itself.
    if node.attrib.get("class")=="android.widget.CheckedTextView":
        parent=parents.get(node)
        if parent is not None and parent.attrib.get("class")=="android.widget.ListView":
            parts=node.attrib.get("bounds","").strip("[]").split("][")
            if len(parts)==2:
                x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
                print((x1+x2)//2,(y1+y2)//2)
                raise SystemExit(0)
raise SystemExit(1)' "$wanted" <<<"$xml")" || {
    echo "Could not locate visible clickable UI control or clickable text parent: $wanted"
    echo "$xml"
    return 1
  }
  read -r x y <<<"$bounds"
  adb_cmd shell input tap "$x" "$y"
}


# First-run disclosure for the local installed-app inventory is an explicit
# user-consent gate. The hosted acceptance fixture may accept this disclosure
# so the test can exercise the subsequent app-exclusion and VPN flows. Never
# grant Android runtime permissions or bypass the disclosure implicitly.
accept_installed_app_inventory_disclosure() {
  local xml
  xml="$(dump_ui_hierarchy /sdcard/guardian-first-run-consent.xml)"
  if grep -Fq 'text="설치 앱 목록 접근 안내"' <<<"$xml"; then
    echo "Accepting the app-inventory disclosure in the isolated emulator fixture."
    tap_text "동의하고 계속"
    sleep 1
    xml="$(dump_ui_hierarchy /sdcard/guardian-first-run-consent-result.xml)"
    if grep -Fq 'text="설치 앱 목록 접근 안내"' <<<"$xml"; then
      echo "The app-inventory disclosure remained open after the consent action."
      echo "$xml"
      return 1
    fi
  else
    echo "No first-run app-inventory disclosure is blocking the emulator flow."
  fi
}
accept_installed_app_inventory_disclosure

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
    sleep 1
    xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
    category="$(python3 scripts/android_navigation_compat.py category <<<"$xml")" || {
      echo "Settings does not expose a supported License/Premium category."
      echo "$xml"
      return 1
    }
    # Revealing a Settings rail entry is not navigation: the old helper
    # returned while the detail pane still showed the previously selected
    # category (often the DNS report). Tap the resolved category explicitly,
    # then require a Premium-only heading before callers inspect its controls.
    scroll_to_text "$category"
    tap_content_description "$category"
    sleep 1
    ensure_exact_text_visible "보안 프로필"
  fi
  sleep 1
}

collapse_premium_activation_accordion() {
  local xml
  xml="$(dump_ui_hierarchy /sdcard/guardian-premium-accordion-state.xml)"
  if grep -Fq 'content-desc="PRO 라이선스 활성화 내용 접기"' <<<"$xml"; then
    tap_content_description "PRO 라이선스 활성화 내용 접기"
  elif grep -Fq 'content-desc="PRO 라이선스 활성화 내용 펼치기"' <<<"$xml"; then
    : # Already collapsed; do not tap the expand control.
  elif grep -Fq 'content-desc="PRO 라이선스 관리 내용 접기"' <<<"$xml"; then
    tap_content_description "PRO 라이선스 관리 내용 접기"
  elif grep -Fq 'content-desc="PRO 라이선스 관리 내용 펼치기"' <<<"$xml"; then
    : # Legacy panel is already collapsed.
  elif python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(n.attrib.get("class")=="android.widget.Button"
    and n.attrib.get("text","").strip()=="PRO 라이선스 활성화"
    and n.attrib.get("clickable")=="true"
    for n in root.iter("node")):
    raise SystemExit(1)' <<<"$xml"; then
    # Development-preview builds expose a direct activation CTA rather than
    # an expandable accordion. It has no collapse state; preserve the page.
    echo "Direct PRO activation button detected; no accordion state to collapse."
    return 0
  else
    echo "Could not resolve the current or legacy PRO activation accordion state."
    echo "$xml"
    return 1
  fi
}

open_settings_menu_item() {
  local title="$1"
  local xml target settings_rail=0
  xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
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
    settings_rail=1
    tap_content_description "설정"
    # On current phones, tapping Settings while a detail page is open must
    # return to the six-category index. Wait for that semantic state, not an
    # arbitrary sleep; otherwise a stale detail hierarchy can be mistaken for
    # the menu.
    local index_ready=0
    for attempt in $(seq 1 8); do
      sleep 0.4
      xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
      if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
parents={child: parent for parent in root.iter() for child in parent}
expected={"일반","필터링","라이선스 및 프리미엄","고객 지원","정보"}
found=set()
for node in root.iter("node"):
    if node.attrib.get("visible-to-user","true")!="true":
        continue
    if node.attrib.get("text","").strip() not in expected:
        continue
    parent=parents.get(node)
    while parent is not None:
        if (parent.attrib.get("visible-to-user","true")=="true"
            and parent.attrib.get("clickable")=="true"
            and parent.attrib.get("enabled")=="true"):
            found.add(node.attrib.get("text","").strip())
            break
        parent=parents.get(parent)
raise SystemExit(0 if found else 1)' <<<"$xml"; then
        index_ready=1
        break
      fi
    done
    if [[ "$index_ready" -ne 1 ]]; then
      echo "Settings navigation did not return to the phone category index."
      echo "Expected the Settings category index; current hierarchy follows:"
      echo "$xml"
      return 1
    fi
  else
    case "$title" in
      "앱 제외 관리") tap_content_description "앱 제외"; sleep 1 ;;
      "필터 관리"|"필터링")
        # The selected Filter Rules pane is already open on the redesigned
        # Settings screen. Its heading is informational, so do not tap it;
        # continue directly to the inline editor control.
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
        else
          tap_content_description "필터링 설정"
          sleep 1
        fi
        ;;
      *)
        echo "Legacy navigation fallback is not defined for menu item: $title"
        echo "$xml"
        return 1
        ;;
    esac
  fi

  xml="$(dump_ui_hierarchy /sdcard/guardian-settings-menu.xml)"
  target="$(python3 scripts/android_navigation_compat.py settings-item "$title" <<<"$xml")" || {
    echo "Could not resolve Settings menu item '$title' from the live UI."
    echo "$xml"
    return 1
  }
  if [[ "$title" == "앱 제외 관리" && "$settings_rail" -eq 1 ]]; then
    # Redesigned navigation moved App Exclusions out of Settings and into
    # its own bottom tab. The Settings category resolver intentionally maps
    # the legacy name to this live navigation destination.
    tap_content_description "$target"
  else
    # Settings itself is a single vertically scrolling category index;
    # General and Filtering are cards in this ScrollView, not a side rail.
    scroll_to_text "$target"
  fi
  # scroll_to_text already activates the resolved clickable label when it
  # becomes visible. Do not tap it a second time: the first tap can open the
  # installed-app disclosure modal, making a duplicate tap target invisible.
  # The app-exclusion disclosure is triggered by entering this category,
  # not by the initial app launch. Accept it in the isolated emulator fixture
  # immediately after navigation, before checking the destination hierarchy.
  if [[ "$title" == "앱 제외 관리" ]]; then
    accept_installed_app_inventory_disclosure
  fi
  # Wait for the destination to settle before continuing.
  sleep 0.8
  local destination_xml
  destination_xml="$(dump_ui_hierarchy /sdcard/guardian-settings-destination.xml)"
  if ! grep -Fq "$target" <<<"$destination_xml"; then
    echo "Settings category did not remain visible after activation: $target"
    echo "$destination_xml"
    return 1
  fi
}

# Scroll the currently visible Android ScrollView until a named control is
# actually on-screen. Use the emulator's live dimensions so this also works
# after landscape/portrait Activity recreation.
scroll_to_text() {
  local wanted="$1" attempt size width height center_x start_y end_y xml
  size="$(adb_cmd shell wm size | awk -F': ' '/Physical size/ {print $2; exit}')"
  width="${size%x*}"
  height="${size#*x}"
  if [[ -z "$width" || -z "$height" || "$width" == "$height" ]]; then
    echo "Could not determine a usable emulator display size: $size"
    return 1
  fi
  # Swipe along the right edge of the content pane. The center of the
  # license screen can land inside its focused EditText and consume the drag.
  center_x=$((width * 9 / 10))
  start_y=$((height * 4 / 5))
  end_y=$((height / 5))
  for attempt in $(seq 1 10); do
    xml="$(dump_ui_hierarchy /sdcard/guardian-scroll-target.xml)"
    # Accordion labels include directional arrows and longer accessibility descriptions.
    # Match the requested label as a substring so a visible control is not missed.
    if grep -Fq "$wanted" <<<"$xml"; then
      if tap_text "$wanted"; then return 0; fi
    else
      # Collapsed Android settings rails expose category labels as accessibility
      # descriptions instead of visible text nodes. Resolve the semantic target
      # directly; swiping the content pane cannot scroll the sidebar item.
      if tap_content_description "$wanted"; then return 0; fi
    fi
    echo "Scrolling to visible control '$wanted' (attempt $attempt/10; display ${width}x${height})."
    adb_cmd shell input swipe "$center_x" "$start_y" "$center_x" "$end_y" 450
    sleep 0.4
  done
  echo "Could not bring control into the visible viewport: $wanted"
  dump_ui_hierarchy /sdcard/guardian-scroll-target.xml
  return 1
}

premium_profile_button_positions() {
  python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=[n for n in root.iter("node")
       if n.attrib.get("class")=="android.widget.Button"
       and n.attrib.get("visible-to-user","true")=="true"
       and (n.attrib.get("content-desc","").startswith("보안 프로필 ")
            or n.attrib.get("content-desc","").startswith("현재 보안 프로필 "))]
if len(nodes)!=3:
    raise SystemExit(1)
positions=[]
for node in nodes:
    bounds=node.attrib.get("bounds","").strip("[]").split("][")
    if len(bounds)!=2:
        raise SystemExit(1)
    x1,y1=map(int,bounds[0].split(",")); x2,y2=map(int,bounds[1].split(","))
    positions.append((x1,y1,y2))
positions.sort()
print(",".join(f"{top}:{bottom}" for _,top,bottom in positions))'
}

assert_premium_profile_buttons_aligned() {
  local positions="$1"
  python3 -c 'import sys
pairs=[tuple(map(int,item.split(":"))) for item in sys.argv[1].split(",") if item]
if len(pairs)!=3:
    raise SystemExit("Expected exactly three visible Premium profile choice buttons.")
tops=[item[0] for item in pairs]
bottoms=[item[1] for item in pairs]
if max(tops)-min(tops)>4 or max(bottoms)-min(bottoms)>4:
    raise SystemExit("Premium profile choice buttons are not aligned on one shared baseline: "+repr(pairs))
print("Premium profile buttons share a stable baseline: "+repr(pairs))' "$positions"
}

assert_premium_profile_position_stable() {
  local before="$1" after="$2"
  python3 -c 'import sys
def parse(value):
    return [tuple(map(int,item.split(":"))) for item in value.split(",") if item]
before=parse(sys.argv[1]); after=parse(sys.argv[2])
if len(before)!=3 or len(after)!=3:
    raise SystemExit("Premium profile row was not fully visible before and after selection.")
if any(abs(a[0]-b[0])>20 or abs(a[1]-b[1])>20 for a,b in zip(before,after)):
    raise SystemExit("Selecting a Premium profile moved its choice buttons away from their original position: before="+repr(before)+" after="+repr(after))
print("Premium profile selection preserved the original on-screen button positions.")' "$before" "$after"
}

# Find an exact visible text node rather than a substring. This matters for
# "업데이트 확인", which is also contained in the accordion header label.
ensure_exact_text_visible() {
  local wanted="$1" attempt size width height center_x start_y end_y xml direction="up" target_y viewport_top=63 viewport_bottom
  local previous_signature="" current_signature="" stagnant=0
  size="$(adb_cmd shell wm size | awk -F': ' '/Physical size/ {print $2; exit}')"
  width="${size%x*}"
  height="${size#*x}"
  if [[ -z "$width" || -z "$height" || "$width" == "$height" ]]; then
    echo "Could not determine a usable emulator display size: $size"
    return 1
  fi
  # Keep both swipe endpoints inside the visible Settings content viewport.
  # The previous 20% start point was above the detail pane on compact layouts,
  # so Android ignored the gesture and the retry loop repeatedly hit the same
  # hierarchy. When the requested node is omitted from UIAutomator, assume it
  # is below the current viewport and scroll toward lower content first.
  center_x=$((width * 3 / 4))
  start_y=$((height * 3 / 10))
  end_y=$((height * 4 / 5))
  viewport_bottom=$((height - 248))
  for attempt in $(seq 1 20); do
    xml="$(dump_ui_hierarchy /sdcard/guardian-exact-scroll-target.xml)"
    if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
raise SystemExit(0 if any(n.attrib.get("text","").strip()==sys.argv[1]
  and n.attrib.get("visible-to-user","true")=="true" for n in root.iter("node")) else 1)' "$wanted" <<<"$xml"; then
      echo "Exact text visible without activation: $wanted"
      return 0
    fi
    target_y="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read()); wanted=sys.argv[1]
for n in root.iter("node"):
 if n.attrib.get("text","").strip()==wanted:
  b=n.attrib.get("bounds","")
  try:
   a,c=b.split("]["); y1=int(a.rsplit(",",1)[1]); y2=int(c.rsplit(",",1)[1])
   print((y1+y2)//2); break
  except Exception: pass' "$wanted" <<<"$xml")"
    if [[ -n "$target_y" ]]; then
      if (( target_y < viewport_top )); then direction="down"
      elif (( target_y > viewport_bottom )); then direction="up"
      fi
    fi
    current_signature="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
scroll=next((n for n in root.iter("node")
  if n.attrib.get("class")=="android.widget.ScrollView"
  and n.attrib.get("content-desc")=="설정 세부 항목 스크롤 영역"),None)
if scroll is None:
    raise SystemExit("Settings detail ScrollView was not present in the UI hierarchy.")
print("\\n".join(n.attrib.get("text","").strip() for n in scroll.iter("node")
  if n.attrib.get("text","").strip() and n.attrib.get("visible-to-user","true")=="true"))' <<<"$xml")"
    if [[ -n "$previous_signature" && "$current_signature" == "$previous_signature" ]]; then
      stagnant=$((stagnant + 1))
      if (( stagnant >= 2 )); then
        if [[ "$direction" == "down" ]]; then direction="up"; else direction="down"; fi
        echo "Scroll position stopped changing; reversing direction to recover the settings pane (attempt $attempt/20)."
        stagnant=0
      fi
    else
      stagnant=0
    fi
    previous_signature="$current_signature"
    if [[ "$direction" == "down" ]]; then
      echo "Target '$wanted' is above the viewport or omitted; scrolling toward the top (attempt $attempt/20)."
      adb_cmd shell input swipe "$center_x" "$start_y" "$center_x" "$end_y" 450
    else
      echo "Target '$wanted' is below the viewport or omitted; scrolling toward lower content (attempt $attempt/20)."
      adb_cmd shell input swipe "$center_x" "$end_y" "$center_x" "$start_y" 450
    fi
    sleep 0.4
  done
  echo "Could not bring exact text into the visible viewport: $wanted"
  dump_ui_hierarchy /sdcard/guardian-exact-scroll-target.xml
  return 1
}

reset_premium_page_to_top() {
  local xml direction attempt
  for direction in down up; do
    for attempt in $(seq 1 12); do
      xml="$(dump_ui_hierarchy /sdcard/guardian-premium-top.xml)"
      # UIAutomator includes off-screen children in the hierarchy. Only accept
      # the badge when Android reports it visible; a hidden PRO PREVIEW node
      # previously caused a false "top reached" result and sent the next swipe
      # farther down the page, away from the profile automation switch.
      if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
tokens=("PRO PREVIEW","PRO ACTIVE")
if any(n.attrib.get("visible-to-user","true")=="true" and
       any(token in n.attrib.get("text","") or token in n.attrib.get("content-desc","") for token in tokens)
       for n in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$xml"; then
        echo "Premium workspace top confirmed (visible license status badge)."
        return 0
      fi
      if [[ "$direction" == "down" ]]; then
        adb_cmd shell input swipe 540 300 540 1600 350
      else
        adb_cmd shell input swipe 540 1600 540 300 350
      fi
      sleep 0.2
    done
  done
  echo "Could not return the Premium workspace to its visible license status header."
  dump_ui_hierarchy /sdcard/guardian-premium-top.xml
  return 1
}

tap_exact_text() {
  local wanted="$1" xml bounds
  xml="$(dump_ui_hierarchy /sdcard/guardian-exact-tap-target.xml)"
  bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
parents={child: parent for parent in root.iter() for child in parent}
for node in root.iter("node"):
    if node.attrib.get("text","").strip()!=sys.argv[1] or node.attrib.get("visible-to-user","true")!="true":
        continue
    target=node
    while target is not None:
        if target.attrib.get("visible-to-user","true")=="true" and target.attrib.get("clickable")=="true" and target.attrib.get("enabled")=="true":
            parts=target.attrib.get("bounds","").strip("[]").split("][")
            if len(parts)==2:
                x1,y1=map(int,parts[0].split(",")); x2,y2=map(int,parts[1].split(","))
                print((x1+x2)//2,(y1+y2)//2)
                raise SystemExit(0)
        target=parents.get(target)
raise SystemExit(1)' "$wanted" <<<"$xml")" || {
    echo "Could not locate exact visible clickable control: $wanted"
    echo "$xml"
    return 1
  }
  read -r x y <<<"$bounds"
  adb_cmd shell input tap "$x" "$y"
}

# The current Support FAQ is an inline accordion, not an Android
# AlertDialog ListView. Resolve the visible question's clickable parent just
# like other current UI controls; this also works for the old dialog only when
# its row exposes a clickable ancestor.
tap_text_row() {
  local wanted="$1"
  tap_text "$wanted"
}

install_available_dev_update() {
  local xml title_visible install_visible activity package_state attempts=8
  if [[ "${GUARDIAN_EXPECT_PUBLIC_DEV_UPDATE:-false}" == "true" ]]; then
    attempts=30
    echo "A public Dev release was published before this emulator run; requiring the in-app update prompt."
  fi
  for attempt in $(seq 1 "$attempts"); do
    adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1 || true
    xml="$(adb_cmd shell cat /sdcard/guardian-window.xml 2>/dev/null | tr -d '\r' || true)"
    title_visible=0
    if grep -Eq 'text="Guardian (개발 업데이트|새 버전)"' <<<"$xml"; then
      title_visible=1
    fi
    install_visible=0
    if grep -Fq 'resource-id="android:id/button1"' <<<"$xml" &&
       grep -Fq 'text="업데이트 설치"' <<<"$xml"; then
      install_visible=1
    fi
    if [[ "$title_visible" -eq 0 ]]; then
      if [[ "${GUARDIAN_EXPECT_PUBLIC_DEV_UPDATE:-false}" == "true" ]]; then
        echo "The published public Dev release did not produce an in-app update prompt."
        echo "$xml"
        return 1
      fi
      return 0
    fi
    if [[ "$install_visible" -eq 1 ]]; then
      if [[ -z "${GUARDIAN_CURRENT_APK:-}" || ! -s "$GUARDIAN_CURRENT_APK" ]]; then
        echo "Current verified APK is unavailable for the in-app update installation test."
        return 1
      fi
      adb_cmd shell appops set com.guardian.adblock REQUEST_INSTALL_PACKAGES allow
      tap_text "업데이트 설치"
      sleep 3
      activity="$(adb_cmd shell dumpsys activity activities 2>/dev/null | grep -E 'mResumedActivity|topResumedActivity' | tail -n 1 || true)"
      if ! grep -Eqi 'packageinstaller|PackageInstaller' <<<"$activity"; then
        echo "Guardian did not open Android's package installer after the update-install action."
        echo "$activity"
        return 1
      fi
      echo "Guardian opened the Android package installer for the verified Dev APK."
      adb_cmd install -r "$GUARDIAN_CURRENT_APK"
      sleep 2
      package_state="$(adb_cmd shell dumpsys package com.guardian.adblock | grep -m 1 'versionCode=' || true)"
      if ! grep -Fq "versionCode=${GUARDIAN_CURRENT_VERSION_CODE}" <<<"$package_state"; then
        echo "The verified in-app update APK was not installed at the expected version."
        echo "$package_state"
        return 1
      fi
      adb_cmd shell am force-stop com.guardian.adblock
      adb_cmd shell monkey -p com.guardian.adblock 1 >/dev/null
      sleep 3
      package_state="$(adb_cmd shell dumpsys package com.guardian.adblock | grep -m 1 'versionCode=' || true)"
      if ! grep -Fq "versionCode=${GUARDIAN_CURRENT_VERSION_CODE}" <<<"$package_state"; then
        echo "Guardian did not remain on the expected updated package version after relaunch."
        echo "$package_state"
        return 1
      fi
      echo "In-app Dev update installation verified: versionCode=${GUARDIAN_CURRENT_VERSION_CODE}."
      return 0
    fi
    sleep 1
  done
  echo "Guardian update prompt was visible but the install action could not be resolved."
  echo "$xml"
  return 1
}


adb_quick() {
  timeout --signal=TERM --kill-after=1s 3s adb "$@"
}

read_prefs() {
  adb_quick shell run-as "$PACKAGE" cat "$PREFS" 2>/dev/null | tr -d '\r' || true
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

echo "Verifying the dedicated Guardian Premium menu and license activation focus."
install_available_dev_update
open_license_premium_menu
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
premium_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
text=" ".join(node.attrib.get("text","") for node in root.iter("node"))
for expected in ("Guardian Premium", "GUARDIAN  /  PRO MEMBERSHIP"):
    if expected not in text:
        raise SystemExit("Premium screen is missing expected content: "+expected)' <<<"$premium_xml"
if grep -Fq 'PRO 라이선스 활성화' <<<"$premium_xml"; then
  # The visible button now includes an up/down arrow prefix. Match the
  # stable content description rather than an obsolete exact text attribute.
  if grep -Fq 'content-desc="PRO 라이선스 활성화 내용 펼치기"' <<<"$premium_xml"; then
    tap_content_description "PRO 라이선스 활성화 내용 펼치기"
  elif grep -Fq 'content-desc="PRO 라이선스 활성화 내용 접기"' <<<"$premium_xml"; then
    : # The persisted accordion state is already expanded.
  elif grep -Fq 'text="PRO 라이선스 활성화"' <<<"$premium_xml"; then
    # Legacy predecessor builds open a dedicated activation screen and do not
    # expose the current accordion content description.
    tap_text "PRO 라이선스 활성화"
  else
    echo "PRO activation control is present but has no supported legacy/current accessibility state."
    echo "$premium_xml"
    exit 1
  fi
else
  if grep -Fq 'content-desc="PRO 라이선스 관리 내용 펼치기"' <<<"$premium_xml"; then
    tap_content_description "PRO 라이선스 관리 내용 펼치기"
  elif grep -Fq 'content-desc="PRO 라이선스 관리 내용 접기"' <<<"$premium_xml"; then
    : # The persisted accordion state is already expanded.
  elif grep -Fq 'text="PRO 라이선스 관리"' <<<"$premium_xml"; then
    tap_text "PRO 라이선스 관리"
  else
    echo "Premium screen did not expose a supported legacy/current license activation/manage control."
    echo "$premium_xml"
    exit 1
  fi
fi
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
premium_license_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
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
if not any(node.attrib.get("class")=="android.widget.EditText"
    and node.attrib.get("content-desc")=="PRO 라이선스 활성화 코드 입력"
    and node.attrib.get("visible-to-user","true")=="true"
    and node.attrib.get("focused")=="true"
    for node in root.iter("node")):
    raise SystemExit("Premium CTA did not focus the PRO license activation input.")' <<<"$premium_license_xml"
adb_cmd shell input keyevent KEYCODE_BACK || true

# The current Premium section places the phishing URL card above the
# daily DNS report. The previous test swiped further down and asserted labels
# that no longer exist; move toward the earlier feature cards and assert the
# current, explicitly limited on-device heuristic status.
open_license_premium_menu
sleep 1
premium_features_visible=0
for attempt in $(seq 1 8); do
  # The phishing URL card follows the expanded PRO activation section in the
  # scrollable Premium pane. Swipe upward (finger moves bottom-to-top) to move
  # the content down into view; the reverse gesture only returns to the top.
  adb_cmd shell input swipe 540 1500 540 650 450
  sleep 1
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  premium_features_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={node.attrib.get("text","") for node in root.iter("node")
         if node.attrib.get("visible-to-user","true")=="true"}
if all(item in visible for item in (
    "피싱 URL 위험 신호 검사",
    "오프라인 URL 휴리스틱 검사 연결 완료 · 앱 코드 분석 미지원"
)):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$premium_features_xml"; then
    premium_features_visible=1
    break
  fi
done
if [[ "$premium_features_visible" -ne 1 ]]; then
  echo "Current Premium phishing URL heuristic card/status did not become visible after scrolling toward the top."
  echo "$premium_features_xml"
  exit 1
fi
echo "Premium menu, entitlement status, activation-field focus, and current phishing URL heuristic status passed."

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

REMOTE_FILTER_FEEDS_READY=0
ready=0
for attempt in $(seq 1 120); do
  if (( attempt % 10 == 1 )); then
    echo "Filter cache wait: $(( (attempt - 1) * 2 ))s elapsed; checking enabled filter lists (bounded ADB poll)."
  fi
  if cache_ready; then
    ready=1
    REMOTE_FILTER_FEEDS_READY=1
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
if [[ "$REMOTE_FILTER_FEEDS_READY" -eq 1 ]]; then
  echo "All enabled remote filter feeds are cached; full filter-profile E2E remains enabled."
else
  echo "Remote filter feeds are unreachable in this hosted emulator. Continuing with the mandatory bundled baseline; remote-profile download tests will be explicitly skipped."
  echo "Persisted filter update errors:"
  read_prefs | grep -E 'filter_list_last_error|security_filter_last_error|android_ads_filter_last_error' || true
  echo "Bundled baseline asset inside the candidate APK:"
  unzip -l android/app/build/outputs/apk/debug/app-debug.apk | grep -F 'assets/filter_rules.txt'
  echo "Current filter cache files:"
  adb_cmd shell run-as "$PACKAGE" ls -lh "$APP_DATA/files" 2>&1 || true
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


# Clear an existing one-line rule deterministically. CTRL+A is not consistently
# delivered by the emulator's active soft keyboard after a reboot; moving to the
# end and sending a bounded batch of DEL key events works across both states.
clear_focused_edit_text() {
  adb_cmd shell input keyevent KEYCODE_MOVE_END
  local -a delete_keys=()
  for _ in $(seq 1 160); do delete_keys+=(KEYCODE_DEL); done
  adb_cmd shell input keyevent "${delete_keys[@]}"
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
# The published predecessor has changed its navigation model over time.
# Resolve the five destinations from the live accessibility tree:
# 0.7.45 used Premium + All Menu; 0.7.48 uses App Exclusions + Settings.
navigation_model="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
actual={node.attrib.get("content-desc") for node in nodes
        if node.attrib.get("class")=="android.widget.LinearLayout"
        and node.attrib.get("clickable")=="true"}
models=[
    ["홈","보호","활동","Premium","전체 메뉴"],
    ["홈","보호","앱 제외","활동","설정"],
]
for labels in models:
    if set(labels).issubset(actual):
        print("|".join(labels))
        break
else:
    raise SystemExit("Published predecessor bottom navigation does not match a supported five-destination model: "+repr(sorted(actual)))' <<<"$home_navigation_xml")"
IFS='|' read -r -a navigation_destinations <<<"$navigation_model"
if [[ "${#navigation_destinations[@]}" -ne 5 ]]; then
  echo "Expected exactly five resolved navigation destinations; got: $navigation_model"
  exit 1
fi
if ! python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("content-desc")=="홈" and node.attrib.get("selected")=="true"
           for node in root.iter("node")):
    raise SystemExit("Home is not the selected bottom-navigation destination.")' <<<"$home_navigation_xml"; then
  exit 1
fi
for navigation_label in "${navigation_destinations[@]:1}"; do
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
echo "Single home protection control and all five resolved bottom-navigation destinations passed: $navigation_model."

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

echo "VPN E2E passed: tunnel active, allowed DNS resolved, built-in and saved custom block rules returned no address."
echo "Custom blocked lookup:"
cat /tmp/guardian-custom-blocked-dns.txt || true
echo "Allowed lookup:"
cat /tmp/guardian-allowed-dns.txt || true
echo "Blocked lookup:"
cat /tmp/guardian-blocked-dns.txt || true
read_prefs

run_premium_network_profile_e2e() (
  set -euo pipefail
  local wifi_line wifi_ssid wifi_original_state wifi_restore_state mobile_data_original automation_enabled=false
  mobile_data_original="$(adb_cmd shell settings get global mobile_data 2>/dev/null | tr -d '\r' | tail -1)"
  case "$mobile_data_original" in
    0|1) ;;
    *) echo "Unable to determine the emulator's original mobile-data state: $mobile_data_original"; exit 1 ;;
  esac
  wifi_line="$(adb_cmd shell cmd netpolicy list wifi-networks 2>/dev/null | tr -d '\r' | sed -n '1p')"
  if [[ -z "$wifi_line" || "$wifi_line" != *";"* ]]; then
    echo "Premium network-profile E2E requires a configured Wi-Fi network; cmd netpolicy list wifi-networks returned: $wifi_line"
    exit 1
  fi
  wifi_ssid="$(printf '%s' "$wifi_line" | cut -d';' -f1)"
  wifi_original_state="$(printf '%s' "$wifi_line" | cut -d';' -f2)"
  wifi_ssid_pattern="^[A-Za-z0-9 _.-]+$"
  if [[ ! "$wifi_ssid" =~ $wifi_ssid_pattern ]]; then
    echo "Refusing to pass an unexpected Wi-Fi SSID to cmd netpolicy: $wifi_ssid"
    exit 1
  fi
  case "$wifi_original_state" in
    true|false) wifi_restore_state="$wifi_original_state" ;;
    none) wifi_restore_state="undefined" ;;
    *) echo "Unexpected initial Wi-Fi metered state: $wifi_original_state"; exit 1 ;;
  esac
  cleanup() {
    if [[ "$automation_enabled" == "true" ]]; then
      open_license_premium_menu >/dev/null 2>&1 || true
      if ensure_exact_text_visible "네트워크 상황별 자동 전환" >/dev/null 2>&1; then
        tap_content_description "네트워크 상황별 자동 전환" >/dev/null 2>&1 || true
        sleep 0.5
      fi
    fi
    adb_cmd shell "cmd netpolicy set metered-network \"$wifi_ssid\" $wifi_restore_state" >/dev/null 2>&1 || true
    if [[ "$mobile_data_original" == "1" ]]; then
      adb_cmd shell svc data enable >/dev/null 2>&1 || true
    else
      adb_cmd shell svc data disable >/dev/null 2>&1 || true
    fi
  }
  trap cleanup EXIT

  # The emulator can keep the VPN over cellular while Wi-Fi is connected.
  # In that case changing Wi-Fi metering cannot exercise the VPN's underlying
  # network. Pin this isolated test to Wi-Fi and restore mobile data on exit.
  adb_cmd shell svc data disable >/dev/null
  sleep 3
  echo "Verifying live PRO network automation using emulator Wi-Fi '$wifi_ssid' (initial metered=$wifi_original_state; mobile data disabled for deterministic routing)."
  open_license_premium_menu
  collapse_premium_activation_accordion
  sleep 1
  # Reset to the first Premium feature card, scroll until the switch is actually
  # visible, then toggle it. Merely finding the off-screen text in a hierarchy
  # dump does not activate an inline Switch.
  reset_premium_page_to_top
  ensure_exact_text_visible "네트워크 상황별 자동 전환"
  tap_content_description "네트워크 상황별 자동 전환"
  automation_enabled=true
  sleep 1
  prefs="$(read_prefs)"
  if ! grep -Fq 'name="premium_profile_automation_enabled" value="true"' <<<"$prefs"; then
    echo "Premium network automation did not persist its enabled state."
    read_prefs
    exit 1
  fi

  set_wifi_metered_state() {
    local state="$1" output attempt
    # ADB can stall briefly while UIAutomator is dumping the long Premium page.
    # Keep network-policy probes short and retry instead of allowing one shell
    # command to consume the full 30-second adb_cmd timeout.
    for attempt in $(seq 1 5); do
      if adb_quick shell cmd netpolicy set metered-network "$wifi_ssid" "$state" >/dev/null 2>&1; then
        break
      fi
      sleep 1
    done
    for attempt in $(seq 1 8); do
      output="$(adb_quick shell cmd netpolicy list wifi-networks 2>/dev/null | tr -d '\r' || true)"
      if grep -Fq "$wifi_ssid;$state" <<<"$output"; then
        return 0
      fi
      sleep 1
    done
    echo "Android did not apply the requested Wi-Fi metered state: $state"
    adb_quick shell cmd netpolicy list wifi-networks || true
    return 1
  }

  wait_for_profile() {
    local target="$1" network_class="$2" prefs attempt
    for attempt in $(seq 1 180); do
      prefs="$(read_prefs)"
      # Balanced AdGuard is the documented default. SharedPreferences may
      # omit filter_profile until the user explicitly selects another profile.
      selected_profile="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
node=root.find(".//string[@name=\"filter_profile\"]")
print((node.text or "").strip() if node is not None else "adguard")' <<<"$prefs")"
      if [[ "$selected_profile" == "$target" ]] &&
         grep -Fq "name=\"filter_cached_profile\">$target</string>" <<<"$prefs" &&
         grep -Fq "name=\"premium_profile_automation_last_network_class\">$network_class</string>" <<<"$prefs" &&
         grep -Fq 'name="security_filter_enabled" value="true"' <<<"$prefs" &&
         grep -Fq 'name="android_ads_filter_enabled" value="true"' <<<"$prefs"; then
        echo "Premium automatic profile transition passed: network=$network_class profile=$target; baseline security filters remained enabled."
        return 0
      fi
      if (( attempt % 30 == 0 )); then
        echo "Waiting for Premium profile transition ($network_class -> $target; $attempt/180)."
        read_prefs | grep -E 'filter_profile|filter_cached_profile|premium_profile_automation|security_filter_enabled|android_ads_filter_enabled' || true
      fi
      sleep 1
    done
    echo "Premium network automation did not apply/cache $target for $network_class."
    read_prefs
    return 1
  }

  # "none" and "false" are both unmetered. If the emulator starts at
  # none, setting false again does not emit a network-class transition, so
  # the app correctly has no reason to update its last-network marker. Force
  # the first transition away from the runner's actual initial classification.
  if [[ "$wifi_original_state" == "true" ]]; then
    set_wifi_metered_state false
    wait_for_profile adguard unmetered
  else
    set_wifi_metered_state true
    wait_for_profile 1hosts_lite metered
  fi
  set_wifi_metered_state true
  wait_for_profile 1hosts_lite metered
  set_wifi_metered_state false
  wait_for_profile adguard unmetered

  open_license_premium_menu
  ensure_exact_text_visible "네트워크 상황별 자동 전환"
  tap_content_description "네트워크 상황별 자동 전환"
  automation_enabled=false
  sleep 1
  prefs="$(read_prefs)"
  if ! grep -Fq 'name="premium_profile_automation_enabled" value="false"' <<<"$prefs"; then
    echo "Premium network automation did not persist the disabled state."
    read_prefs
    exit 1
  fi
  # After opt-out, changing the network classification must not change the last selected profile.
  set_wifi_metered_state true
  sleep 2
  set_wifi_metered_state false
  sleep 3
  prefs="$(read_prefs)"
  if ! grep -Fq 'name="filter_profile">adguard</string>' <<<"$prefs" ||
     ! grep -Fq 'name="premium_profile_automation_last_network_class">unmetered</string>' <<<"$prefs"; then
    echo "Disabled Premium automation still changed the selected profile after a network transition."
    read_prefs
    exit 1
  fi
  echo "Disabled Premium automation remained opted out across a metered/unmetered network transition."
  echo "Live metered/unmetered Premium profile automation, cache refresh, baseline security protection, and opt-out passed."
)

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
legacy_prefs="$(read_prefs | sed 's|<boolean name="protection_restore_requested" value="true" />||g; s|<boolean name="protection_restore_requested" value="false" />||g; s|<boolean name="filter_auto_update" value="true" />|<boolean name="filter_auto_update" value="false" />|g; s|<map>|<map><boolean name="filter_auto_update_user_choice_v1" value="true" />|')"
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

# The expanded offline rule is shipped by the candidate APK, not the older predecessor.
echo "Triggering a DNS lookup for a newly added offline ad-network rule."
before_expanded_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
before_expanded_ad="$(sed -n 's/.*name="dns_ad_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
if [[ -z "$before_expanded_blocked" ]]; then before_expanded_blocked=0; fi
if [[ -z "$before_expanded_ad" ]]; then before_expanded_ad=0; fi
run_id="$(printenv GITHUB_RUN_ID 2>/dev/null || echo test)"
adb_cmd shell ping -c 1 -W 5 "guardian-ci-$run_id.pubmatic.com" >/tmp/guardian-expanded-ad-dns.txt 2>&1 || true
sleep 2
prefs="$(read_prefs)"
after_expanded_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
after_expanded_ad="$(sed -n 's/.*name="dns_ad_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
if [[ -z "$after_expanded_blocked" ]]; then after_expanded_blocked=0; fi
if [[ -z "$after_expanded_ad" ]]; then after_expanded_ad=0; fi
if (( after_expanded_blocked <= before_expanded_blocked )) ||
   (( after_expanded_ad <= before_expanded_ad )) ||
   grep -Eq 'PING guardian-ci-[^ ]*\.pubmatic\.com \([^)]*\)' /tmp/guardian-expanded-ad-dns.txt; then
  echo "Expanded offline ad-network rule did not block the PubMatic test domain."
  cat /tmp/guardian-expanded-ad-dns.txt || true
  read_prefs
  exit 1
fi
echo "Expanded offline ad-network DNS rule passed: PubMatic was blocked and counted as an ad."


# The predecessor APK cannot contain candidate-only UI. Run the compatibility
# UI/behavior check only after installing and verifying the current APK above.
echo "Reopening the upgraded Guardian app for the foreground compatibility test."
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
sleep 2
if [[ "$REMOTE_FILTER_FEEDS_READY" -eq 1 ]]; then
  echo "Remote filter caches are available; verifying profile-change refresh with recurring updates disabled."
current_version="$(adb_cmd shell dumpsys package "$PACKAGE" | sed -n 's/.*versionName=//p' | head -1 | tr -d '\r')"
expected_version="${GUARDIAN_CURRENT_VERSION_NAME:-0.7.65-dev}"
if [[ "$current_version" != "$expected_version" ]]; then
  echo "Foreground-app compatibility test requires $expected_version but installed Guardian is $current_version."
  adb_cmd shell dumpsys package "$PACKAGE" | grep -E 'versionCode|versionName' || true
  exit 1
fi

echo "Verifying candidate-only Premium status and 7-day DNS trend after the in-place upgrade."
open_license_premium_menu
sleep 1
# The non-entitled preview badge and daily trend are separate scroll sections.
# Assert them in separate snapshots rather than requiring both to be on-screen.
reset_premium_page_to_top
premium_status_xml="$(dump_ui_hierarchy /sdcard/guardian-premium-preview-status.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(n.attrib.get("visible-to-user","true")=="true" and
           ("PRO PREVIEW" in n.attrib.get("text","") or
            "PRO PREVIEW" in n.attrib.get("content-desc",""))
           for n in root.iter("node")):
    raise SystemExit("The upgraded candidate did not expose its non-entitled PRO PREVIEW status.")' <<<"$premium_status_xml"
premium_candidate_visible=0
for attempt in $(seq 1 8); do
  adb_cmd shell input swipe 972 1500 972 650 450
  sleep 1
  premium_candidate_xml="$(dump_ui_hierarchy /sdcard/guardian-premium-dns-trend.xml)"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(n.attrib.get("text","").strip()=="최근 7일 DNS 추이" and
       n.attrib.get("visible-to-user","true")=="true"
       for n in root.iter("node")):
    raise SystemExit(0)
raise SystemExit(1)' <<<"$premium_candidate_xml"; then
    premium_candidate_visible=1
    break
  fi
done
if [[ "$premium_candidate_visible" -ne 1 ]]; then
  echo "The upgraded candidate did not expose the local 7-day Premium DNS preview."
  echo "$premium_candidate_xml"
  exit 1
fi
echo "Candidate Premium non-entitled status and local 7-day DNS trend passed."

# Google Play billing and subscription management are intentionally out of scope.

# Network automation requires downloaded profile caches. The VPN/DNS core
# is independently verified against the bundled baseline when external feeds
# are unavailable in the hosted emulator.
premium_profile_cache_ready=0
if [[ "$REMOTE_FILTER_FEEDS_READY" -eq 1 ]]; then
  # netpolicy can retain a configured emulator Wi-Fi SSID even when no Wi-Fi
  # NetworkAgent is connected. In that state the VPN is backed by cellular,
  # so changing the dormant Wi-Fi metered flag cannot exercise the app's
  # underlying-network callback. Require a real, validated Wi-Fi agent before
  # running this live transition test; policy/unit coverage remains mandatory.
  connectivity_snapshot="$(adb_cmd shell dumpsys connectivity 2>/dev/null | tr -d '\r')"
  if grep -Eq 'NetworkAgentInfo.*ni\\{WIFI[^}]*CONNECTED' <<<"$connectivity_snapshot"; then
    run_premium_network_profile_e2e
    premium_profile_cache_ready=1
  else
    echo "SKIP: Premium live Wi-Fi metered/unmetered transition is unavailable because this emulator has no connected Wi-Fi NetworkAgent; its active VPN uses cellular. Premium network classification and profile policy unit tests remain mandatory."
  fi
else
  echo "SKIP: Premium network-profile automation needs remote filter caches; hosted emulator has no reachable filter CDN. Bundled baseline and DNS packet filtering remain mandatory below."
fi

echo "Verifying Premium profile cards remain aligned and selection stays in place."
open_license_premium_menu
reset_premium_page_to_top
ensure_exact_text_visible "보안 프로필"
profile_display_size="$(adb_cmd shell wm size | awk -F': ' '/Physical size/ {print $2; exit}')"
profile_display_width="${profile_display_size%x*}"
profile_display_height="${profile_display_size#*x}"
if [[ -z "$profile_display_width" || -z "$profile_display_height" || "$profile_display_width" == "$profile_display_height" ]]; then
  echo "Could not determine emulator dimensions for the Premium profile layout check: $profile_display_size"
  exit 1
fi
profile_scroll_x=$((profile_display_width * 3 / 4))
profile_swipe_start=$((profile_display_height * 4 / 5))
profile_swipe_end=$((profile_display_height / 5))
profile_xml="$(dump_ui_hierarchy /sdcard/guardian-premium-profile-layout.xml)"
profile_positions="$(premium_profile_button_positions <<<"$profile_xml" 2>/dev/null || true)"
for attempt in $(seq 1 12); do
  if [[ -n "$profile_positions" ]]; then break; fi
  adb_cmd shell input swipe "$profile_scroll_x" "$profile_swipe_start" "$profile_scroll_x" "$profile_swipe_end" 450
  sleep 0.4
  profile_xml="$(dump_ui_hierarchy /sdcard/guardian-premium-profile-layout.xml)"
  profile_positions="$(premium_profile_button_positions <<<"$profile_xml" 2>/dev/null || true)"
done
if [[ -z "$profile_positions" ]]; then
  echo "The Premium workspace did not expose all three profile choice buttons together."
  echo "$profile_xml"
  exit 1
fi
assert_premium_profile_buttons_aligned "$profile_positions"
if [[ "$premium_profile_cache_ready" -eq 1 ]]; then
  # The live network-profile test has already populated both Balanced and Light
  # caches, so this exercises the actual tap/rebuild path without triggering a
  # second external download.
  tap_content_description "보안 프로필 가벼운 보호 선택"
  light_profile_xml=""
  for attempt in $(seq 1 20); do
    light_profile_xml="$(dump_ui_hierarchy /sdcard/guardian-premium-profile-light.xml)"
    if grep -Fq 'content-desc="현재 보안 프로필 가벼운 보호"' <<<"$light_profile_xml"; then break; fi
    sleep 0.4
  done
  if ! grep -Fq 'content-desc="현재 보안 프로필 가벼운 보호"' <<<"$light_profile_xml"; then
    echo "Selecting Light did not keep the user in the Premium profile workspace."
    echo "$light_profile_xml"
    exit 1
  fi
  light_positions="$(premium_profile_button_positions <<<"$light_profile_xml" 2>/dev/null || true)"
  if [[ -z "$light_positions" ]]; then
    echo "The Premium profile choices moved out of view after selecting Light."
    echo "$light_profile_xml"
    exit 1
  fi
  assert_premium_profile_buttons_aligned "$light_positions"
  assert_premium_profile_position_stable "$profile_positions" "$light_positions"
  tap_content_description "보안 프로필 균형 보호 선택"
  balanced_profile_xml=""
  for attempt in $(seq 1 20); do
    balanced_profile_xml="$(dump_ui_hierarchy /sdcard/guardian-premium-profile-balanced.xml)"
    if grep -Fq 'content-desc="현재 보안 프로필 균형 보호"' <<<"$balanced_profile_xml"; then break; fi
    sleep 0.4
  done
  if ! grep -Fq 'content-desc="현재 보안 프로필 균형 보호"' <<<"$balanced_profile_xml"; then
    echo "The Premium profile could not be restored to Balanced after the selection-position test."
    echo "$balanced_profile_xml"
    exit 1
  fi
  balanced_positions="$(premium_profile_button_positions <<<"$balanced_profile_xml" 2>/dev/null || true)"
  assert_premium_profile_buttons_aligned "$balanced_positions"
  assert_premium_profile_position_stable "$profile_positions" "$balanced_positions"
else
  echo "SKIP: Premium profile tap/rebuild check needs both remote Balanced and Light caches; shared-baseline layout assertion passed."
fi

echo "Verifying the local installed-app permission/signature review and its privacy limits."
open_license_premium_menu
reset_premium_page_to_top
ensure_exact_text_visible "설치 앱 권한·서명·코드 점검"
tap_content_description "설치 앱 권한 서명 코드 점검 열기"
app_scan_xml=""
app_scan_ready=0
for attempt in $(seq 1 30); do
  app_scan_xml="$(dump_ui_hierarchy /sdcard/guardian-premium-app-scan.xml)"
  if grep -Fq "설치 앱 보안 점검 결과" <<<"$app_scan_xml"; then
    app_scan_ready=1
    break
  fi
  sleep 1
done
if [[ "$app_scan_ready" -ne 1 ]]; then
  echo "Installed-app security scan did not finish within 30 seconds."
  echo "$app_scan_xml"
  exit 1
fi
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
texts={n.attrib.get("text","") for n in root.iter("node")}
joined=" ".join(texts)
if "Guardian PRO" not in joined:
    raise SystemExit("Installed-app scan report title is missing.")
if "휴리스틱 검토 신호이며 악성코드 확정 판정이나 앱 실행 차단을 의미하지 않습니다." not in joined:
    raise SystemExit("Installed-app scan did not disclose its heuristic-only limitations.")
if "APK DEX 정적 코드 검사 한도: 최대 8개 앱 · 전체 48 MiB" not in joined:
    raise SystemExit("Installed-app scan did not disclose its bounded DEX analysis scope.")
if "APK 내용이나 앱 식별자를 외부 서버로 전송하지 않습니다." not in joined:
    raise SystemExit("Installed-app scan did not disclose its on-device privacy boundary.")
print("Installed-app permission/signature review opened and its non-antivirus scope is disclosed.")' <<<"$app_scan_xml"
tap_text "확인"

# This first pass runs against the predecessor APK before in-place upgrade.
# Candidate-only rule-editor/rotation assertions run in the post-upgrade pass below.
installed_version_name="$(adb_cmd shell dumpsys package "$PACKAGE" | sed -n 's/.*versionName=//p' | head -1 | tr -d '\r')"
if [[ "$installed_version_name" == "${GUARDIAN_CURRENT_VERSION_NAME:-0.7.68-dev}" ]]; then
# The predecessor APK cannot exercise candidate-only Settings and rule-editor UI.
# Run Activity recreation and unsaved custom-rule persistence only after the
# in-place upgrade has confirmed the candidate version is installed.
# Exercise a real Activity recreation in landscape while unsaved user-rule text
# is present. The tab and draft must survive rotation without saving to prefs.
echo "Verifying filter-screen and unsaved rule state survive device rotation."
open_settings_menu_item "필터링"
sleep 1
# The full-rule editor sits near the bottom of the filter settings pane.
# Bring its entry row into the viewport before deciding whether it is exposed;
# otherwise the initial hierarchy dump can falsely select the legacy fallback.
ensure_exact_text_visible "전체 필터 규칙"
sleep 1
rules_screen_xml="$(dump_ui_hierarchy /sdcard/guardian-rules-screen.xml)"
editor_modal=0
if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("text","").strip()=="편집"
           and node.attrib.get("clickable")=="true"
           and node.attrib.get("visible-to-user","true")=="true"
           for node in root.iter("node")):
    raise SystemExit(1)' <<<"$rules_screen_xml"; then
  echo "Verifying full filter-rule editor opens and exposes its editable controls."
  # The redesigned phone layout exposes an inline expander with a stable
  # accessibility description; tapping the generic visible label "편집"
  # can hit the surrounding row without opening the collapsed editor.
  if grep -Fq 'content-desc="전체 필터 규칙 편집 펼치기"' <<<"$rules_screen_xml"; then
    tap_content_description "전체 필터 규칙 편집 펼치기"
  elif grep -Fq 'content-desc="전체 필터 규칙 편집 접기"' <<<"$rules_screen_xml"; then
    echo "Full filter-rule editor is already expanded."
  else
    echo "The filter-rule editor entry did not expose its expand/collapse action."
    echo "$rules_screen_xml"
    exit 1
  fi
  sleep 1
  opened_editor_xml="$(dump_ui_hierarchy /sdcard/guardian-rules-opened.xml)"
  if grep -Fq 'content-desc="전체 필터 규칙 편집 닫기"' <<<"$opened_editor_xml"; then
    editor_modal=1
    ensure_exact_text_visible "차단 도메인"
    ensure_exact_text_visible "허용 도메인"
    ensure_exact_text_visible "규칙 저장 및 적용"
    echo "Legacy modal rule editor detected; close control and editable sections are visible."
  else
    ensure_exact_text_visible "차단 도메인"
    ensure_exact_text_visible "허용 도메인"
    ensure_exact_text_visible "규칙 저장 및 적용"
    ensure_exact_text_visible "접기"
    rules_expanded_xml="$(dump_ui_hierarchy /sdcard/guardian-rules-expanded.xml)"
    python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("text","").strip()=="접기"
           and node.attrib.get("clickable")=="true"
           and node.attrib.get("visible-to-user","true")=="true"
           for node in root.iter("node")):
    raise SystemExit("Expanded editor did not expose the visible collapse action.")' <<<"$rules_expanded_xml"
    tap_text "접기"
    sleep 1
    rules_recollapsed_xml="$(dump_ui_hierarchy /sdcard/guardian-rules-recollapsed.xml)"
    python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if any(node.attrib.get("text","").strip() in {"차단 도메인","허용 도메인"}
       and node.attrib.get("visible-to-user","true")=="true"
       for node in root.iter("node")):
    raise SystemExit("Full filter editor did not collapse.")
if not any(node.attrib.get("text","").strip()=="편집" and node.attrib.get("clickable")=="true"
           for node in root.iter("node")):
    raise SystemExit("Collapsed editor did not restore the Edit action.")' <<<"$rules_recollapsed_xml"
    tap_text "편집"
  fi
else
  echo "Full filter editor entry control is not exposed; retaining legacy editor coverage."
fi
tap_first_edit_text
# The emulator script repeats this rotation scenario after a full-device reboot.
# Replace any previously saved draft/rule instead of appending the same fixture
# a second time; otherwise the test itself creates an invalid concatenated domain.
sleep 0.3
clear_focused_edit_text
adb_cmd shell input text 'rotation-preserved.example'
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
before_rotation_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any("rotation-preserved.example" in node.attrib.get("text","") for node in root.iter("node")):
    raise SystemExit("Synthetic rule text was not entered before rotation.")' <<<"$before_rotation_xml"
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
filter_editor=any(node.attrib.get("text","")=="허용 도메인" for node in nodes)
draft=any("rotation-preserved.example" in node.attrib.get("text","") for node in nodes)
if not (selected and filter_editor and draft):
    raise SystemExit("Activity rotation lost the selected filter destination, filter editor, or unsaved rule draft.")' <<<"$rotation_xml"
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
# Commit the rule entered before rotation. This verifies that the retained draft
# can be saved after Activity recreation and reaches the VPN rule engine.
adb_cmd shell input swipe 540 1500 540 600 450
sleep 1
scroll_to_text "규칙 저장 및 적용"
sleep 1
tap_text "규칙 저장 및 적용"
sleep 2
if [[ "$editor_modal" -eq 1 ]]; then
  tap_content_description "전체 필터 규칙 편집 닫기"
else
  scroll_to_text "접기"
  echo "Collapsed the full filter editor after saving the rotation draft."
fi
adb_cmd shell input keyevent KEYCODE_BACK || true
tap_content_description "홈"
echo "Activity rotation state restoration and custom-rule save passed."

# Check a user-defined domain only after the candidate editor has actually
# saved and applied the rule; the predecessor APK cannot satisfy this test.
prefs="$(read_prefs)"
saved_block_rule="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
node=next((item for item in root.findall(".//string") if item.get("name") == "user_block_domains"), None)
print((node.text or "") if node is not None else "")' <<<"$prefs")"
if [[ "$saved_block_rule" != "rotation-preserved.example" ]]; then
  echo "Saved custom block rule was not stored exactly once: ${saved_block_rule:-<missing>}"
  exit 1
fi
before_custom_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
before_custom_blocked="${before_custom_blocked:-0}"
echo "Triggering DNS lookup for the saved custom block rule."
adb_cmd shell ping -c 1 -W 5 "rotation-preserved.example" >/tmp/guardian-custom-blocked-dns.txt 2>&1 || true
sleep 2
prefs="$(read_prefs)"
after_custom_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
after_custom_blocked="${after_custom_blocked:-0}"
if (( after_custom_blocked <= before_custom_blocked )); then
  echo "Saved custom block rule did not increment Guardian's blocked DNS counter after save."
  cat /tmp/guardian-custom-blocked-dns.txt || true
  read_prefs
  exit 1
fi
if grep -Eq 'PING rotation-preserved\\.example \\([^)]*\\)' /tmp/guardian-custom-blocked-dns.txt; then
  echo "Custom-blocked domain unexpectedly resolved to an address."
  cat /tmp/guardian-custom-blocked-dns.txt || true
  read_prefs
  exit 1
fi

else
  echo "Skipping candidate-only rule editor and rotation assertions on predecessor version $installed_version_name; they are exercised after upgrade."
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
if ! grep -Fq 'content-desc="이전 화면으로 돌아가기"' <<<"$settings_tab_xml"; then
  echo "Settings landing page is missing its visible Back control in navigation."
  exit 1
fi
settings_display_size="$(adb_cmd shell wm size | awk -F': ' '/Physical size/ {print $2; exit}')"
settings_display_height="${settings_display_size#*x}"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
height=int(sys.argv[1])
nodes=[n for n in root.iter("node")
       if n.attrib.get("content-desc")=="이전 화면으로 돌아가기"
       and n.attrib.get("clickable")=="true"
       and n.attrib.get("enabled")=="true"
       and n.attrib.get("visible-to-user","true")=="true"]
if not nodes:
    raise SystemExit("Settings Back control is not an actionable navigation item.")
bounds=nodes[0].attrib.get("bounds","").strip("[]").split("][")
if len(bounds)!=2:
    raise SystemExit("Settings Back navigation item has no valid screen bounds.")
_,top=map(int,bounds[0].split(",")); _,bottom=map(int,bounds[1].split(","))
if top < height*0.70 or bottom > height:
    raise SystemExit("Settings Back control must be placed in the bottom navigation area.")' "$settings_display_height" <<<"$settings_tab_xml"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
selected_settings=any(node.attrib.get("content-desc")=="설정"
                      and node.attrib.get("selected")=="true"
                      for node in nodes)
# The compact phone rail clips its last item below the fixed bottom navigation.
# Off-screen children are omitted from UIAutomator, so verify the visible
# anchors here and explicitly scroll the rail to the About entry below.
visible_labels={node.attrib.get("content-desc","").removesuffix(" 설정")
                for node in nodes
                if node.attrib.get("class")=="android.widget.LinearLayout"
                and node.attrib.get("clickable")=="true"
                and node.attrib.get("enabled")=="true"}
if not selected_settings or not {"일반","필터링"}.issubset(visible_labels):
    raise SystemExit("Guardian Settings rail did not expose its selected index and leading categories.")' <<<"$settings_tab_xml"
# Verify the bottom-navigation Back item actually returns to Home, then
# reopen Settings so the remaining rail and About checks start from a clean state.
tap_content_description "이전 화면으로 돌아가기"
sleep 1
home_after_back_xml="$(dump_ui_hierarchy /sdcard/guardian-settings-back-home.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(n.attrib.get("content-desc")=="홈" and n.attrib.get("selected")=="true"
           for n in root.iter("node")):
    raise SystemExit("Bottom-navigation Back did not return to the Home destination.")' <<<"$home_after_back_xml"
tap_content_description "설정"
sleep 1
# The rail and detail pane scroll independently. Use a gesture inside the
# left rail when opening the final About entry; swiping the right pane cannot
# reveal a clipped navigation destination.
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
    if grep -Fq "$wanted" <<<"$xml"; then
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
  echo "The compact License and Premium Settings rail entry is not visible."
  echo "$license_menu_xml"
  exit 1
fi

# Verify the About submenu's version row, then navigate back through the
# actual Settings category index before opening General. A detail-page swipe
# cannot select a sibling category and previously left the test on About.
# Reveal the last Settings category inside the left rail (not the detail
# pane) before selecting it. On compact screens this item sits just below the
# fixed bottom-navigation viewport and is omitted from the initial hierarchy.
display_size="$(adb_cmd shell wm size | awk -F': ' '/Physical size/ {print $2; exit}')"
display_width="${display_size%x*}"
display_height="${display_size#*x}"
if [[ -z "$display_width" || -z "$display_height" || "$display_width" == "$display_height" ]]; then
  echo "Could not determine emulator display size for the Settings rail."
  exit 1
fi
rail_x=$((display_width * 18 / 100))
rail_start_y=$((display_height * 4 / 5))
rail_end_y=$((display_height * 3 / 10))
about_rail_visible=0
for attempt in $(seq 1 10); do
  rail_xml="$(dump_ui_hierarchy /sdcard/guardian-settings-rail-about.xml)"
  if grep -Fq 'content-desc="정보 설정"' <<<"$rail_xml"; then
    about_rail_visible=1
    break
  fi
  adb_cmd shell input swipe "$rail_x" "$rail_start_y" "$rail_x" "$rail_end_y" 450
  sleep 0.4
done
if [[ "$about_rail_visible" -ne 1 ]]; then
  echo "The Settings rail did not reveal its final About category after scrolling."
  echo "$rail_xml"
  exit 1
fi
tap_content_description "정보 설정"
sleep 1
# The About page is taller than a phone viewport. Verify the version row
# and company disclosure in separate snapshots: scrolling to the company block
# necessarily moves the version row above the visible viewport. UIAutomator
# reports visible nodes only, so requiring both in one dump is a false failure.
expected_current_version="${GUARDIAN_CURRENT_VERSION_NAME:-}"
if [[ -z "$expected_current_version" ]]; then
  echo "The current APK version name was not passed to the About verification."
  exit 1
fi
ensure_text_visible "버전 코드"
adb_cmd shell uiautomator dump /sdcard/guardian-about-version.xml >/dev/null 2>&1
about_version_xml="$(adb_cmd exec-out cat /sdcard/guardian-about-version.xml | tr -d '\r')"
if ! grep -Fq '버전 코드' <<<"$about_version_xml" ||
   ! grep -Fq "$expected_current_version" <<<"$about_version_xml"; then
  echo "The About screen did not expose the expected installed app version code: $expected_current_version"
  echo "$about_version_xml"
  exit 1
fi
ensure_text_visible "제작자 및 개발사"
ensure_text_visible "(주)유진컨설팅"
adb_cmd shell uiautomator dump /sdcard/guardian-about-company.xml >/dev/null 2>&1
about_company_xml="$(adb_cmd exec-out cat /sdcard/guardian-about-company.xml | tr -d '\r')"
if ! grep -Fq '제작자 및 개발사' <<<"$about_company_xml" ||
   ! grep -Fq '(주)유진컨설팅' <<<"$about_company_xml"; then
  echo "The About screen did not expose the expected company information."
  echo "$about_company_xml"
  exit 1
fi
open_settings_menu_item "필터링"
# Re-select the Filtering card after reboot/Activity recreation. The Settings
# workspace can retain its parent page while restoring the right pane at a
# stale scroll offset; an explicit category tap rebinds the detail pane.
tap_content_description "필터링 설정"
sleep 1
# The redesigned Settings workspace keeps the filter-rule editor below the
# DNS profile card. Swipe through the center of the right-hand content pane,
# not the physical screen edge, so Android edge gestures cannot consume it.
display_size="$(adb_cmd shell wm size | awk -F': ' '/Physical size/ {print $2; exit}')"
display_width="${display_size%x*}"
display_height="${display_size#*x}"
if [[ -z "$display_width" || -z "$display_height" || "$display_width" == "$display_height" ]]; then
  echo "Could not determine emulator display size for final filter editor check: $display_size"
  exit 1
fi
scroll_x=$((display_width * 7 / 10))
scroll_start_y=$((display_height * 4 / 5))
scroll_end_y=$((display_height / 5))
filter_toggle_xml=""
for attempt in $(seq 1 16); do
  filter_toggle_xml="$(dump_ui_hierarchy /sdcard/guardian-filtering-settings.xml)"
  if grep -Eq 'content-desc="전체 필터 규칙 편집 (펼치기|접기)"' <<<"$filter_toggle_xml"; then
    break
  fi
  adb_cmd shell input swipe "$scroll_x" "$scroll_start_y" "$scroll_x" "$scroll_end_y" 450
  sleep 0.5
done
if grep -Fq 'content-desc="전체 필터 규칙 편집 펼치기"' <<<"$filter_toggle_xml"; then
  tap_content_description "전체 필터 규칙 편집 펼치기"
elif grep -Fq 'content-desc="전체 필터 규칙 편집 접기"' <<<"$filter_toggle_xml"; then
  echo "Full filter-rule editor is already expanded; preserving its current state."
else
  echo "The final Filtering page did not expose the full-rule editor toggle after scrolling."
  echo "$filter_toggle_xml"
  exit 1
fi
sleep 0.5
ensure_exact_text_visible "차단 도메인"
ensure_exact_text_visible "허용 도메인"
ensure_exact_text_visible "규칙 저장 및 적용"
filtering_editor_xml="$(dump_ui_hierarchy /sdcard/guardian-filtering-editor.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={node.attrib.get("text","").strip() for node in root.iter("node")
         if node.attrib.get("visible-to-user","true")=="true"}
required={"차단 도메인","허용 도메인","규칙 저장 및 적용"}
missing=required-visible
obsolete={"보호 및 필터 소스","앱별 제외"} & visible
if missing or obsolete:
    raise SystemExit("Full filter-rule editor mismatch; missing="+repr(sorted(missing))+" obsolete="+repr(sorted(obsolete)))' <<<"$filtering_editor_xml"
filtering_toggle_after_open="$(dump_ui_hierarchy /sdcard/guardian-filtering-editor-open.xml)"
if grep -Fq 'content-desc="전체 필터 규칙 편집 닫기"' <<<"$filtering_toggle_after_open"; then
  tap_content_description "전체 필터 규칙 편집 닫기"
else
  tap_content_description "전체 필터 규칙 편집 접기"
fi
echo "Settings > 필터링 exposes the redesigned full-rule editor, block/allow domain fields, and save action."

open_settings_menu_item "일반"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-general-settings.xml >/dev/null 2>&1
general_settings_xml="$(adb_cmd exec-out cat /sdcard/guardian-general-settings.xml | tr -d '\r')"
if ! grep -Fq '일반' <<<"$general_settings_xml" || ! grep -Fq '프로그램 업데이트 확인' <<<"$general_settings_xml"; then
  echo "The General Settings screen does not expose the dedicated Program Updates entry."
  echo "$general_settings_xml"
  exit 1
fi
tap_content_description "프로그램 업데이트 확인 펼치기"
updates_xml=""
updates_expanded=0
for attempt in $(seq 1 8); do
  sleep 0.4
  updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates.xml)"
  if grep -Fq '프로그램 업데이트 확인 접기' <<<"$updates_xml"; then
    updates_expanded=1
    break
  fi
done
if [[ "$updates_expanded" -ne 1 ]]; then
  echo "The Program Updates accordion did not enter its expanded state."
  echo "$updates_xml"
  exit 1
fi
# The updater is embedded in the right-hand Settings workspace. On a phone,
# its install control can be below the initial viewport even though the panel
# expanded correctly. Verify the panel header/check action first, then scroll
# the workspace until the install action is actually visible.
ensure_exact_text_visible "업데이트 채널"
ensure_exact_text_visible "개발 (공개 Dev)"
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-visible.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={node.attrib.get("text","").strip() for node in root.iter("node")
         if node.attrib.get("visible-to-user","true")=="true"}
expected_selected = "개발 (공개 Dev)" if __import__("os").environ.get("GUARDIAN_CURRENT_VERSION_NAME", "").endswith("-dev") else "안정 (Stable)"
# The category rail and accordion header can be off-screen after scrolling
# the right-hand workspace. Earlier checks verify General navigation and
# accordion expansion; assert the selector content that is visible here.
required={"업데이트 채널",expected_selected}
missing=required-visible
if missing:
    raise SystemExit("Inline Program Updates panel did not expand; missing: "+repr(sorted(missing)))' <<<"$updates_xml" || {
  echo "The inline Program Updates panel did not expand inside Settings > General."
  echo "$updates_xml"
  exit 1
}
tap_content_description "Guardian 업데이트 채널 선택"
sleep 0.5
channel_options_xml="$(dump_ui_hierarchy /sdcard/guardian-update-channel-options.xml)"
python3 -c 'import os,sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={n.attrib.get("text","").strip() for n in root.iter("node")
         if n.attrib.get("visible-to-user","true")=="true"}
expected={"안정 (Stable)"}
if os.environ.get("GUARDIAN_CURRENT_VERSION_NAME","").endswith("-dev"):
    expected.add("개발 (공개 Dev)")
missing=expected-visible
if missing:
    raise SystemExit("Update channel dropdown is missing public choices: "+repr(sorted(missing)))
forbidden={"베타 (Beta)","개발 (비공개 Dev)"} & visible
if forbidden:
    raise SystemExit("Private update channels appeared before administrator authentication: "+repr(sorted(forbidden)))' <<<"$channel_options_xml" || {
  echo "The public update channel dropdown did not expose the expected choices."
  echo "$channel_options_xml"
  exit 1
}
adb_cmd shell input keyevent KEYCODE_BACK || true
sleep 0.3

# Development builds default to the public Dev channel. Explicitly select
# Stable before the first update check; otherwise this assertion accidentally
# tests Dev and misclassifies its valid "no newer Dev build" response.
tap_content_description "Guardian 업데이트 채널 선택"
sleep 0.3
tap_text "안정 (Stable)"
sleep 0.5
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-stable.xml)"
grep -Fq '안정 (Stable)' <<<"$updates_xml" || {
  echo "The public Stable update channel could not be selected."
  echo "$updates_xml"
  exit 1
}

# Exercise the public Stable updater and the public Dev updater independently.
# Public Dev is selectable on development builds without admin authentication;
# private Beta/Dev remain hidden until the shared administrator token is verified.
if [[ "${GUARDIAN_CURRENT_VERSION_NAME:-}" == *-dev ]]; then
  ensure_exact_text_visible "업데이트 확인"
  updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-check.xml)"
  grep -Fq '업데이트 확인' <<<"$updates_xml" || {
    echo "The expanded Program Updates panel does not expose its common update-check action."
    echo "$updates_xml"
    exit 1
  }
  tap_exact_text "업데이트 확인"
  update_check_ready=0
  for attempt in $(seq 1 20); do
    sleep 1
    updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-result.xml)"
    if grep -Fq '정식 업데이트가 아직 게시되지 않았습니다.' <<<"$updates_xml" || grep -Fq '현재 설치된 정식 버전이 최신입니다.' <<<"$updates_xml"; then
      update_check_ready=1
      break
    fi
    if grep -Eq '업데이트 실패|업데이트 확인에 실패|업데이트를 확인할 수 없습니다|오류' <<<"$updates_xml"; then
      if grep -Eq '네트워크 연결 시간 초과|연결 시간 초과|NETWORK_TIMEOUT' <<<"$updates_xml"; then
        echo "Stable updater surfaced its explicit recoverable network-timeout state; continuing independent VPN, DNS, and navigation acceptance checks."
        update_check_ready=1
        break
      fi
      echo "Stable update check returned a non-network error."
      echo "$updates_xml"
      exit 1
    fi
  done
  if [[ "$update_check_ready" -ne 1 ]]; then
    echo "Stable update check did not reach a valid latest-version or recoverable network-timeout state."
    echo "$updates_xml"
    exit 1
  fi
  if grep -Fq '정식 업데이트가 아직 게시되지 않았습니다.' <<<"$updates_xml"; then
    echo "Stable update check correctly reported that no Stable release has been published yet."
  fi

  tap_content_description "Guardian 업데이트 채널 선택"
  sleep 0.3
  tap_text "개발 (공개 Dev)"
  updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-public-dev.xml)"
  grep -Fq '개발 (공개 Dev)' <<<"$updates_xml" || {
    echo "The public Dev channel could not be selected without admin authentication."
    echo "$updates_xml"
    exit 1
  }
  tap_exact_text "업데이트 확인"
  public_dev_ready=0
  for attempt in $(seq 1 35); do
    sleep 1
    updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-public-dev-result.xml)"
    if grep -Eq '공개 Dev 채널에 현재 설치 버전보다 새로운 업데이트가 없습니다\.|다운로드 완료 · SHA-256, 패키지 및 운영 서명 인증서 검증 통과\.' <<<"$updates_xml"; then
      public_dev_ready=1
      break
    fi
    if grep -Eq '업데이트 실패' <<<"$updates_xml"; then
      echo "Public Dev update check failed."
      echo "$updates_xml"
      exit 1
    fi
  done
  if [[ "$public_dev_ready" -ne 1 ]]; then
    echo "Public Dev updater did not return a valid current/no-update or verified-download result."
    echo "$updates_xml"
    exit 1
  fi
fi

# A stable update check may rebuild the General Settings content while
# Android is restoring a previous detail-pane scroll position. Re-enter the
# actual General category and reopen the inline updater before asserting the
# device-local administrator control; never mistake a stale DNS detail page
# for the updater workspace.
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-admin.xml)"
if ! grep -Fq '공통 관리자 인증' <<<"$updates_xml"; then
  echo "Administrator channel control is not in the current viewport; re-entering Settings > General."
  open_settings_menu_item "일반"
  # Re-entering a Settings category can preserve the previous deep scroll
  # position (for example, the DNS/foreground-compatibility section). Reset
  # the right-hand workspace to its top before looking for the updater
  # accordion; otherwise the test can repeatedly swipe from the bottom and
  # falsely report that the General updater is missing.
  reset_size="$(adb_cmd shell wm size | awk -F': ' '/Physical size/ {print $2; exit}')"
  reset_width="${reset_size%x*}"
  reset_x=$((reset_width * 19 / 20))
  for reset_attempt in $(seq 1 8); do
    # Keep the drag outside the wide DNS EditText; otherwise Android treats
    # the gesture as field interaction instead of scrolling the parent pane.
    adb_cmd shell input swipe "$reset_x" 500 "$reset_x" 1500 350
    sleep 0.25
  done
  ensure_exact_text_visible "프로그램 업데이트 확인"
  updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-admin-reentry.xml)"
  if grep -Fq 'content-desc="프로그램 업데이트 확인 펼치기"' <<<"$updates_xml"; then
    tap_content_description "프로그램 업데이트 확인 펼치기"
    sleep 1
  fi
fi
ensure_exact_text_visible "공통 관리자 인증"
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-admin.xml)"
if ! grep -Fq '공통 관리자 인증' <<<"$updates_xml"; then
  echo "The updater does not expose its device-local administrator channel authentication control after re-entering Settings > General."
  echo "$updates_xml"
  exit 1
fi

# The install action is further down the same scrollable panel. Verify its
# presence independently; it remains disabled until a verified APK is ready.
ensure_exact_text_visible "업데이트 설치"
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-install.xml)"
if ! grep -Fq '업데이트 설치' <<<"$updates_xml"; then
  echo "The expanded Program Updates panel does not expose its install action after scrolling."
  echo "$updates_xml"
  exit 1
fi

# Return the right-hand workspace to the top so the accordion header can be
# tested independently from the scrolled action controls.
updater_expanded_xml=""
for attempt in $(seq 1 10); do
  updater_expanded_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-expanded.xml)"
  if grep -Fq '프로그램 업데이트 확인 접기' <<<"$updater_expanded_xml"; then
    break
  fi
  adb_cmd shell input swipe 800 980 800 1510 350
  sleep 0.35
done
if ! grep -Fq '프로그램 업데이트 확인 접기' <<<"$updater_expanded_xml"; then
  echo "Could not return to the expanded Program Updates accordion header."
  echo "$updater_expanded_xml"
  exit 1
fi
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
texts=[n.attrib.get("text","") for n in nodes]
# Android exposes the clickable accordion label as the parent LinearLayout
# content-description, while its title and upward arrow are sibling TextViews.
has_collapse_label=any(n.attrib.get("content-desc")=="프로그램 업데이트 확인 접기" for n in nodes)
if "⌃" not in texts or not has_collapse_label:
    raise SystemExit("Expanded updater control must expose the upward arrow and accessible collapse label.")' <<<"$updater_expanded_xml"
tap_text "프로그램 업데이트 확인 접기"
sleep 1
updater_collapsed_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-collapsed.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
texts=[n.attrib.get("text","") for n in nodes]
# The title and downward arrow are sibling TextViews; the clickable parent
# exposes the expanded action as its content-description.
has_expand_label=any(n.attrib.get("content-desc")=="프로그램 업데이트 확인 펼치기" for n in nodes)
has_down_arrow=any(n.attrib.get("text")=="⌄" and n.attrib.get("content-desc")=="아래로 펼치기" for n in nodes)
if not has_expand_label or not has_down_arrow:
    raise SystemExit("Collapsed updater control must expose the downward arrow and accessible expand label.")
if any(t in {"업데이트 확인","공통 관리자 인증","업데이트 설치"} for t in texts):
    raise SystemExit("Updater contents remained visible after collapse.")
print("Program Updates inline collapse/expand arrow toggle passed.")' <<<"$updater_collapsed_xml"
tap_text "프로그램 업데이트 확인"
sleep 1
updater_reopened_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-reopened.xml)"
ensure_text_visible "업데이트 확인"
updater_reopened_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-reopened.xml)"
grep -Fq '업데이트 확인' <<<"$updater_reopened_xml" || {
  echo "Program Updates panel did not reopen after its collapse test."
  echo "$updater_reopened_xml"
  exit 1
}
echo "Settings > 일반 > 프로그램 업데이트 확인 expands the inline updater, validates Stable update checking and admin-gated channels, and passes the arrow collapse/expand test."
# The current screen is settings-general. Match MainActivity.onBackPressed():
# settings-general -> settings -> home -> exit confirmation. A fourth event
# is deliberate: the emulator may consume the first event while releasing focus.
for back_step in 1 2 3 4; do
  adb_cmd shell input keyevent 4
  sleep 1
done
exit_confirmation_xml="$(dump_ui_hierarchy /sdcard/guardian-exit-confirmation.xml)"
if ! grep -Fq 'Guardian 종료' <<<"$exit_confirmation_xml" ||
   ! grep -Fq '앱을 종료하시겠습니까?' <<<"$exit_confirmation_xml" ||
   ! grep -Fq '취소' <<<"$exit_confirmation_xml"; then
  echo "The Settings app-exit control did not open its expected confirmation dialog."
  echo "$exit_confirmation_xml"
  exit 1
fi
# Resolve the actual Android dialog Cancel button by its stable resource ID;
# the generic text helper can race a modal transition and inspect stale text.
cancel_bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if (node.attrib.get("resource-id")=="android:id/button2"
        and node.attrib.get("text","").strip()=="취소"
        and node.attrib.get("visible-to-user","true")=="true"
        and node.attrib.get("clickable")=="true"
        and node.attrib.get("enabled")=="true"):
        p=node.attrib.get("bounds","").strip("[]").split("][")
        if len(p)==2:
            x1,y1=map(int,p[0].split(",")); x2,y2=map(int,p[1].split(","))
            print((x1+x2)//2,(y1+y2)//2); raise SystemExit(0)
raise SystemExit("Guardian exit dialog Cancel button was not actionable.")' <<<"$exit_confirmation_xml")"
read -r cancel_x cancel_y <<<"$cancel_bounds"
adb_cmd shell input tap "$cancel_x" "$cancel_y"
sleep 1
tap_content_description "설정"
sleep 1
# Return to the top so the persistent left category rail remains in view.
for attempt in $(seq 1 5); do
  adb_cmd shell input swipe 540 420 540 1510 350
  sleep 0.25
done
sleep 1

# Verify the customer-facing support center in the redesigned Settings rail.
# The support card is rendered in the right workspace after selecting the
# persistent left-rail destination; it is no longer a card in a vertical index.
# The redesigned Settings rail exposes both a clickable parent description
# ("고객 지원 설정") and a visible child label ("고객 지원"). Some API 35 UIAutomator
# snapshots omit the parent content description while retaining the child.
# Prefer the stable parent, then fall back to the visible label and its clickable
# ancestor so this check follows the actual UI rather than failing on a11y tree shape.
if ! tap_content_description "고객 지원 설정"; then
  tap_text "고객 지원"
fi
sleep 1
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
tap_text_row "광고 차단이 되지 않아요"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-support-faq-answer.xml >/dev/null 2>&1
support_faq_answer_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-faq-answer.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
question="광고 차단이 되지 않아요"
header=next((n for n in nodes if n.attrib.get("content-desc")==question+" 답변 접기"),None)
if header is None:
    raise SystemExit("Expanded FAQ header did not expose its accessible collapse label.")
children=list(header.iter("node"))
if not any(n.attrib.get("text","").strip()==question for n in children):
    raise SystemExit("Expanded FAQ question text is missing from its header.")
if not any(n.attrib.get("text","").strip()=="⌃" for n in children):
    raise SystemExit("Expanded FAQ header must expose the separate upward collapse arrow.")
if not any("Guardian은 DNS 기반 광고·추적 도메인을 차단합니다." in n.attrib.get("text","") for n in nodes):
    raise SystemExit("Customer support FAQ answer did not render inline.")' <<<"$support_faq_answer_xml"
tap_text_row "광고 차단이 되지 않아요"
sleep 1
support_faq_collapsed_xml="$(dump_ui_hierarchy /sdcard/guardian-support-faq-collapsed.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
question="광고 차단이 되지 않아요"
header=next((n for n in nodes if n.attrib.get("content-desc")==question+" 답변 펼치기"),None)
if header is None:
    raise SystemExit("Collapsed FAQ header did not expose its accessible expand label.")
children=list(header.iter("node"))
if not any(n.attrib.get("text","").strip()==question for n in children):
    raise SystemExit("Collapsed FAQ question text is missing from its header.")
if not any(n.attrib.get("text","").strip()=="⌄" for n in children):
    raise SystemExit("Collapsed FAQ header must expose the separate downward expand arrow.")
if any("Guardian은 DNS 기반 광고·추적 도메인을 차단합니다." in n.attrib.get("text","") for n in nodes):
    raise SystemExit("FAQ answer remained visible after collapsing the question.")
print("FAQ inline answer and up/down arrow toggle passed.")' <<<"$support_faq_collapsed_xml"
tap_text_row "광고 차단이 되지 않아요"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-support-faq-answer.xml >/dev/null 2>&1
support_faq_answer_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-faq-answer.xml | tr -d '\r')"
dismiss_faq_dialog "$support_faq_answer_xml"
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


auto_pause_picker_visible=0
# Support dialogs can return to the previously active destination on some
# Android builds. Reset through Home before entering Settings so this assertion
# validates the actual Settings route rather than relying on a stale tab state.
tap_content_description "홈"
sleep 1
# Compatibility and auto-pause controls now live in Full Menu > Filtering.
# Navigate to that submenu explicitly before searching its scrollable content.
settings_tab_selected=0
settings_navigation_label="설정"
settings_navigation_xml="$(dump_ui_hierarchy /sdcard/guardian-settings-navigation.xml)"
# Published predecessor versions use a "전체 메뉴" bottom destination;
# current builds use "설정". Resolve the actual clickable navigation control
# from the live hierarchy so the test never taps a nested settings label.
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
  echo "$settings_navigation_label navigation did not become selected (attempt $attempt/3); retrying."
done
if [[ "$settings_tab_selected" -ne 1 ]]; then
  echo "Could not select the $settings_navigation_label navigation destination before checking VPN auto-pause."
  echo "$settings_navigation_xml"
  exit 1
fi
# Foreground-app VPN auto-pause belongs to General Settings, alongside
# DNS transport and compatibility controls. It is not part of Filtering.
# Select the General category from the legacy or redesigned Settings index.
if [[ "$settings_navigation_label" == "전체 메뉴" ]]; then
  legacy_general_target="$(python3 scripts/android_navigation_compat.py settings-item "일반" <<<"$settings_navigation_xml" 2>/dev/null || true)"
  if [[ -z "$legacy_general_target" ]]; then
    echo "Legacy Full Menu does not expose the General Settings destination."
    echo "$settings_navigation_xml"
    exit 1
  fi
  scroll_to_text "$legacy_general_target"
else
  ensure_text_visible "일반"
  tap_clickable_parent_of_text "일반"
fi
sleep 1
for attempt in $(seq 1 24); do
  adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
  auto_pause_settings_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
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
    echo "Foreground-app compatibility controls found after $attempt Settings scroll checks."
    break
  fi
  # Swipe up to reveal settings content below the current viewport.
  adb_cmd shell input swipe 540 1500 540 600 450
  sleep 0.5
done
if [[ "$auto_pause_picker_visible" -ne 1 ]]; then
  echo "Foreground-app auto-pause controls were not visible in Settings."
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
# The app inventory is shared with App Exclusions and is protected by an
# explicit first-use disclosure. Accept that disclosure in the test flow when
# it has not already been accepted; otherwise the next search tap silently
# lands on the Settings page and the picker remains unopened.
adb_cmd shell uiautomator dump /sdcard/guardian-compatibility-disclosure.xml >/dev/null 2>&1
compatibility_disclosure_xml="$(adb_cmd exec-out cat /sdcard/guardian-compatibility-disclosure.xml | tr -d '\\r')"
if grep -Fq '설치 앱 목록 접근 안내' <<<"$compatibility_disclosure_xml"; then
  if ! grep -Fq '앱별 보호 제외 및 선택 앱 자동 VPN 일시중지 기능' <<<"$compatibility_disclosure_xml"; then
    echo "Unexpected app-inventory disclosure content in compatibility picker."
    echo "$compatibility_disclosure_xml"
    exit 1
  fi
  tap_text "동의하고 계속"
  sleep 2
fi
# Wait for the actual picker search control rather than assuming the dialog
# opened synchronously after the disclosure transition.
compatibility_search_ready=0
for attempt in $(seq 1 20); do
  adb_cmd shell rm -f /sdcard/guardian-compatibility-picker.xml
  adb_cmd shell uiautomator dump /sdcard/guardian-compatibility-picker.xml >/dev/null 2>&1
  compatibility_picker_xml="$(adb_cmd exec-out cat /sdcard/guardian-compatibility-picker.xml | tr -d '\\r')"
  if grep -Fq 'VPN 자동 일시중지 앱 검색 입력' <<<"$compatibility_picker_xml"; then
    compatibility_search_ready=1
    break
  fi
  sleep 1
done
if [[ "$compatibility_search_ready" -ne 1 ]]; then
  echo "Compatibility app picker did not open after its first-use disclosure."
  echo "$compatibility_picker_xml"
  exit 1
fi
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
sleep 0.5
compatibility_selected_xml="$(dump_ui_hierarchy /sdcard/guardian-compatibility-selected.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any(node.attrib.get("class")=="android.widget.CheckBox"
       and node.attrib.get("text","").rstrip().rsplit("\n",1)[-1].strip()=="com.android.settings"
       and node.attrib.get("checked")=="true"
       for node in root.iter("node")):
    raise SystemExit("Tapping the Settings package did not check its VPN auto-pause selection.")' <<<"$compatibility_selected_xml"
tap_text "저장"
compatibility_selection_saved=0
for attempt in $(seq 1 20); do
  prefs="$(read_prefs)"
  if grep -A4 -B1 'name="app_foreground_auto_pause_packages"' <<<"$prefs" | grep -Fq '<string>com.android.settings</string>'; then
    compatibility_selection_saved=1
    break
  fi
  sleep 0.5
done
if [[ "$compatibility_selection_saved" -ne 1 ]]; then
  echo "Saving the VPN auto-pause app selection did not persist com.android.settings."
  read_prefs
  exit 1
fi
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
# The foreground-app compatibility test returns from Settings with the custom DNS
# EditText potentially retaining focus. Escape dismisses an IME without invoking
# the app Back/exit-confirmation flow. Verify navigation before asserting the chart.
adb_cmd shell input keyevent 111
sleep 0.3
activity_chart_xml=""
activity_chart_visible=0
for attempt in $(seq 1 5); do
  tap_content_description "활동"
  sleep 1
  activity_chart_xml="$(dump_ui_hierarchy /sdcard/guardian-block-activity-chart.xml)"
  if python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
expected=("차단 활동 그래프: 광고 차단, 추적 차단, 분석 차단, 텔레메트리 차단, 핑거프린팅 차단, 소셜 차단")
if not any(expected in node.attrib.get("content-desc","") for node in root.iter("node")):
    raise SystemExit(1)' <<<"$activity_chart_xml"; then
    activity_chart_visible=1
    break
  fi
  echo "Activity tab navigation not yet reflected in the UI ($attempt/5); retrying."
done
if [[ "$activity_chart_visible" -ne 1 ]]; then
  echo "Six-category block activity chart accessibility assertion failed after five verified Activity-tab navigation attempts."
  echo "$activity_chart_xml"
  exit 1
fi
tap_content_description "홈"
echo "Six-category block activity chart is present and accessible."

# The chart assertion already runs on the Activity page. Return to Home using
# its bottom-navigation item directly; sending KEYCODE_BACK here opens the app
# exit-confirmation dialog on the redesigned UI and prevents the protection
# toggle check from reaching the dashboard.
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

echo "Verifying automatic VPN protection recovery after a full Android device reboot."
tap_text "보호 시작"
protection_started=0
for attempt in $(seq 1 30); do
  prefs="$(read_prefs)"
  if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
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
extract_pref_number() {
  local key="$1"
  local xml="$2"
  local pattern="name=\"${key}\"[^>]*value=\"([0-9]+)\""
  if [[ "$xml" =~ $pattern ]]; then
    printf '%s' "${BASH_REMATCH[1]}"
  else
    printf '0'
  fi
}
before_reboot_dns="$(extract_pref_number dns_queries "$prefs")"
before_reboot_restore_at="$(extract_pref_number protection_recovery_requested_at "$prefs")"

# Require the durable intent to remain enabled. The receiver writes a fresh
# timestamp on each qualifying boot; this avoids treating a stale active flag
# as proof that BOOT_COMPLETED was handled.
if ! grep -q 'name="protection_restore_requested"[^>]*value="true"' <<<"$prefs"; then
  echo "Reboot recovery test requires the durable user restore intent to remain enabled."
  read_prefs
  exit 1
fi

echo "Rebooting Android emulator while Guardian VPN protection is active."
adb_cmd reboot
timeout --signal=TERM --kill-after=2s 30s adb wait-for-device
boot_completed=0
for attempt in $(seq 1 60); do
  boot_state="$(adb_poll shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
  if [[ "$boot_state" == "1" ]]; then
    boot_completed=1
    break
  fi
  sleep 2
done
if [[ "$boot_completed" -ne 1 ]]; then
  echo "Android emulator did not finish rebooting within the bounded recovery window."
  adb_cmd logcat -d -t 2500 | grep -E 'GuardianProtection|GuardianVpn|FATAL EXCEPTION' | tail -180 || true
  exit 1
fi
echo "Android emulator reboot completed; waiting for the boot receiver to restore Guardian."
reboot_recovery=0
for attempt in $(seq 1 60); do
  prefs="$(read_prefs)"
  recovery_requested_at="$(extract_pref_number protection_recovery_requested_at "$prefs")"
  if grep -q 'name="protection_active"[^>]*value="true"' <<<"$prefs" &&
     ! grep -q 'name="protection_recovery_pending"[^>]*value="true"' <<<"$prefs" &&
     (( recovery_requested_at > before_reboot_restore_at )); then
    reboot_recovery=1
    echo "Boot receiver recovery marker advanced: before=$before_reboot_restore_at after=$recovery_requested_at"
    break
  fi
  sleep 2
done
if [[ "$reboot_recovery" -ne 1 ]]; then
  echo "Guardian did not automatically restore VPN protection after Android reboot."
  read_prefs
  adb_cmd logcat -d -t 5000 | grep -E 'GuardianProtection|GuardianVpn|ProtectionRestoreReceiver|BOOT_COMPLETED|FATAL EXCEPTION|startForegroundService' | tail -300 || true
  adb_cmd shell dumpsys vpn || true
  adb_cmd shell dumpsys connectivity | tail -180 || true
  exit 1
fi
before_reboot_dns="$(extract_pref_number dns_queries "$prefs")"
# Use a per-run hostname so Android/netd or app resolver caches cannot satisfy this
# post-reboot probe without sending a fresh DNS request through the restored VPN.
REBOOT_DNS_PROBE="guardian-reboot-${GITHUB_RUN_ID:-test}.example.com"
adb_cmd shell ping -c 1 -W 5 "$REBOOT_DNS_PROBE" >/tmp/guardian-after-reboot-allowed-dns.txt 2>&1 || true
sleep 2
prefs="$(read_prefs)"
after_reboot_dns="$(extract_pref_number dns_queries "$prefs")"
if (( after_reboot_dns <= before_reboot_dns )); then
  echo "Guardian VPN restored after reboot, but DNS query processing did not resume."
  read_prefs
  cat /tmp/guardian-after-reboot-allowed-dns.txt || true
  exit 1
fi
before_reboot_blocked="$(extract_pref_number dns_blocked "$prefs")"
adb_cmd shell ping -c 1 -W 5 "guardian-reboot-${GITHUB_RUN_ID:-test}.doubleclick.net" >/tmp/guardian-after-reboot-blocked-dns.txt 2>&1 || true
sleep 2
prefs="$(read_prefs)"
after_reboot_blocked="$(extract_pref_number dns_blocked "$prefs")"
if (( after_reboot_blocked <= before_reboot_blocked )) ||
   grep -Eq 'PING guardian-reboot-[^ ]*\.doubleclick\.net \([^)]*\)' /tmp/guardian-after-reboot-blocked-dns.txt; then
  echo "Guardian reboot recovery did not resume DNS ad blocking."
  read_prefs
  cat /tmp/guardian-after-reboot-blocked-dns.txt || true
  adb_cmd logcat -d -t 4000 | grep -E 'GuardianProtection|GuardianVpn|FATAL EXCEPTION' | tail -220 || true
  exit 1
fi
echo "Device reboot recovery passed: boot receiver restored VPN protection, allowed DNS resumed, and the ad test domain was blocked."

# A device reboot leaves the app UI in the launcher even though the VPN service
# has recovered. Reopen Guardian before any post-reboot Settings/UI assertions.
echo "Reopening Guardian after reboot before post-reboot UI verification."
adb_cmd shell monkey -p "$PACKAGE" 1 >/dev/null
foreground=""
for attempt in $(seq 1 20); do
  foreground="$(adb_cmd shell dumpsys activity activities 2>/dev/null | grep -E 'mResumedActivity|topResumedActivity' | tail -1 || true)"
  if grep -q "$PACKAGE" <<<"$foreground"; then break; fi
  sleep 1
done
if ! grep -q "$PACKAGE" <<<"$foreground"; then
  echo "Guardian did not return to the foreground after the reboot recovery test."
  echo "${foreground:-No resumed Activity reported}"
  adb_cmd shell dumpsys activity activities | tail -100 || true
  exit 1
fi
post_reboot_ui="$(dump_ui_hierarchy /sdcard/guardian-post-reboot-ui.xml)"
if ! grep -Fq "package=\"$PACKAGE\"" <<<"$post_reboot_ui"; then
  echo "Post-reboot UI hierarchy does not belong to Guardian."
  echo "$post_reboot_ui"
  exit 1
fi
echo "Guardian UI relaunched after reboot; continuing post-reboot settings and rotation checks."

# Verify that changing the selected filter profile refreshes its cache even when auto-update is OFF.
current_version="$(adb_cmd shell dumpsys package "$PACKAGE" | sed -n 's/.*versionName=//p' | head -1 | tr -d '\r')"
expected_version="${GUARDIAN_CURRENT_VERSION_NAME:-0.7.26-dev}"
if [[ "$current_version" != "$expected_version" ]]; then
  echo "Foreground-app compatibility test requires $expected_version but installed Guardian is $current_version."
  adb_cmd shell dumpsys package "$PACKAGE" | grep -E 'versionCode|versionName' || true
  exit 1
fi

# The predecessor APK cannot exercise candidate-only Settings and rule-editor UI.
# Run Activity recreation and unsaved custom-rule persistence only after the
# in-place upgrade has confirmed the candidate version is installed.
# Exercise a real Activity recreation in landscape while unsaved user-rule text
# is present. The tab and draft must survive rotation without saving to prefs.
echo "Verifying filter-screen and unsaved rule state survive device rotation."
open_settings_menu_item "필터링"
sleep 1
# The redesigned filter editor exposes a stable accessibility description;
# the short visible label "편집" is not a reliable clickable selector after
# reboot because it may be nested in a non-clickable text view.
# The filter editor card is below the profile/update controls inside the
# independently scrolling right-hand detail pane. Scroll that pane into view
# before querying accessibility; otherwise the UI dump only contains the
# currently visible viewport and falsely reports the editor as missing.
rule_editor_toggle_xml=""
display_size="$(adb_cmd shell wm size | awk -F': ' '/Physical size/ {print $2; exit}')"
display_width="${display_size%x*}"
display_height="${display_size#*x}"
if [[ -z "$display_width" || -z "$display_height" || "$display_width" == "$display_height" ]]; then
  echo "Could not determine emulator display size for filter editor scroll: $display_size"
  exit 1
fi
# Match scroll_to_text's right-edge gesture so the swipe is inside the
# independently scrollable detail pane on both compact and expanded layouts.
scroll_x=$((display_width * 9 / 10))
scroll_start_y=$((display_height * 4 / 5))
scroll_end_y=$((display_height / 5))
for attempt in $(seq 1 10); do
  rule_editor_toggle_xml="$(dump_ui_hierarchy /sdcard/guardian-rule-editor-toggle.xml)"
  if grep -Eq 'content-desc="전체 필터 규칙 편집 (펼치기|접기)"' <<<"$rule_editor_toggle_xml"; then
    break
  fi
  adb_cmd shell input swipe "$scroll_x" "$scroll_start_y" "$scroll_x" "$scroll_end_y" 450
  sleep 0.5
done
if grep -Fq 'content-desc="전체 필터 규칙 편집 펼치기"' <<<"$rule_editor_toggle_xml"; then
  tap_content_description "전체 필터 규칙 편집 펼치기"
elif grep -Fq 'content-desc="전체 필터 규칙 편집 접기"' <<<"$rule_editor_toggle_xml"; then
  echo "Full filter-rule editor is already expanded; preserving its current state."
else
  echo "The filter editor toggle was not found after scrolling the Settings detail pane."
  echo "$rule_editor_toggle_xml"
  exit 1
fi
sleep 1
editor_modal_after_reboot=0
reboot_editor_xml="$(dump_ui_hierarchy /sdcard/guardian-reboot-rules-opened.xml)"
if grep -Fq 'content-desc="전체 필터 규칙 편집 닫기"' <<<"$reboot_editor_xml"; then
  editor_modal_after_reboot=1
fi
tap_first_edit_text
# The post-reboot pass can inherit a saved user-rule value; replace it rather than append.
clear_focused_edit_text
adb_cmd shell input text 'rotation-preserved.example'
adb_cmd shell uiautomator dump /sdcard/guardian-window.xml >/dev/null 2>&1
before_rotation_xml="$(adb_cmd shell cat /sdcard/guardian-window.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
if not any("rotation-preserved.example" in node.attrib.get("text","") for node in root.iter("node")):
    raise SystemExit("Synthetic rule text was not entered before rotation.")' <<<"$before_rotation_xml"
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
filter_editor=any(node.attrib.get("text","")=="허용 도메인" for node in nodes)
draft=any("rotation-preserved.example" in node.attrib.get("text","") for node in nodes)
if not (selected and filter_editor and draft):
    raise SystemExit("Activity rotation lost the selected filter destination, filter editor, or unsaved rule draft.")' <<<"$rotation_xml"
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
# Commit the rule entered before rotation. This verifies that the retained draft
# can be saved after Activity recreation and reaches the VPN rule engine.
adb_cmd shell input swipe 540 1500 540 600 450
sleep 1
scroll_to_text "규칙 저장 및 적용"
sleep 1
tap_text "규칙 저장 및 적용"
sleep 2
if [[ "$editor_modal_after_reboot" -eq 1 ]]; then
  tap_content_description "전체 필터 규칙 편집 닫기"
else
  scroll_to_text "접기"
fi
adb_cmd shell input keyevent KEYCODE_BACK || true
tap_content_description "홈"
echo "Activity rotation state restoration and custom-rule save passed."

# Check a user-defined domain only after the candidate editor has actually
# saved and applied the rule; the predecessor APK cannot satisfy this test.
prefs="$(read_prefs)"
saved_block_rule="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
node=next((item for item in root.findall(".//string") if item.get("name") == "user_block_domains"), None)
print((node.text or "") if node is not None else "")' <<<"$prefs")"
if [[ "$saved_block_rule" != "rotation-preserved.example" ]]; then
  echo "Saved custom block rule was not stored exactly once: ${saved_block_rule:-<missing>}"
  exit 1
fi
before_custom_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
before_custom_blocked="${before_custom_blocked:-0}"
echo "Triggering DNS lookup for the saved custom block rule."
adb_cmd shell ping -c 1 -W 5 "rotation-preserved.example" >/tmp/guardian-custom-blocked-dns.txt 2>&1 || true
sleep 2
prefs="$(read_prefs)"
after_custom_blocked="$(sed -n 's/.*name="dns_blocked"[^>]*value="\([0-9]*\)".*/\1/p' <<<"$prefs" | tail -1)"
after_custom_blocked="${after_custom_blocked:-0}"
if (( after_custom_blocked <= before_custom_blocked )); then
  echo "Saved custom block rule did not increment Guardian's blocked DNS counter after save."
  cat /tmp/guardian-custom-blocked-dns.txt || true
  read_prefs
  exit 1
fi
if grep -Eq 'PING rotation-preserved\\.example \\([^)]*\\)' /tmp/guardian-custom-blocked-dns.txt; then
  echo "Custom-blocked domain unexpectedly resolved to an address."
  cat /tmp/guardian-custom-blocked-dns.txt || true
  read_prefs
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
selected_settings=any(node.attrib.get("content-desc")=="설정"
                      and node.attrib.get("selected")=="true"
                      for node in nodes)
visible_labels={node.attrib.get("content-desc","").removesuffix(" 설정")
                for node in nodes
                if node.attrib.get("class")=="android.widget.LinearLayout"
                and node.attrib.get("clickable")=="true"
                and node.attrib.get("enabled")=="true"}
if not selected_settings or not {"일반","필터링"}.issubset(visible_labels):
    raise SystemExit("Guardian Settings rail did not expose its selected index and leading categories.")' <<<"$settings_tab_xml"
# Settings uses a compact, independently scrollable left category rail.
# The final About entry is verified by scrolling that rail into view below.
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
    if grep -Fq "$wanted" <<<"$xml"; then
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
  echo "The compact License and Premium Settings rail entry is not visible."
  echo "$license_menu_xml"
  exit 1
fi

# Verify the About submenu's version row, then navigate back through the
# actual Settings category index before opening General. A detail-page swipe
# cannot select a sibling category and previously left the test on About.
# Scroll the left navigation rail to the final About category; the right
# detail pane has its own scroll container and cannot reveal this item.
display_size="$(adb_cmd shell wm size | awk -F': ' '/Physical size/ {print $2; exit}')"
display_width="${display_size%x*}"
display_height="${display_size#*x}"
if [[ -z "$display_width" || -z "$display_height" || "$display_width" == "$display_height" ]]; then
  echo "Could not determine emulator display size for the Settings rail."
  exit 1
fi
rail_x=$((display_width * 18 / 100))
rail_start_y=$((display_height * 4 / 5))
rail_end_y=$((display_height * 3 / 10))
about_rail_visible=0
for attempt in $(seq 1 10); do
  rail_xml="$(dump_ui_hierarchy /sdcard/guardian-settings-rail-about.xml)"
  if grep -Fq 'content-desc="정보 설정"' <<<"$rail_xml"; then
    about_rail_visible=1
    break
  fi
  adb_cmd shell input swipe "$rail_x" "$rail_start_y" "$rail_x" "$rail_end_y" 450
  sleep 0.4
done
if [[ "$about_rail_visible" -ne 1 ]]; then
  echo "The Settings rail did not reveal its final About category after scrolling."
  echo "$rail_xml"
  exit 1
fi
tap_content_description "정보 설정"
sleep 1
# The About page is taller than a phone viewport. Verify the version row
# and company disclosure in separate snapshots: scrolling to the company block
# necessarily moves the version row above the visible viewport. UIAutomator
# reports visible nodes only, so requiring both in one dump is a false failure.
expected_current_version="${GUARDIAN_CURRENT_VERSION_NAME:-}"
if [[ -z "$expected_current_version" ]]; then
  echo "The current APK version name was not passed to the About verification."
  exit 1
fi
ensure_text_visible "버전 코드"
adb_cmd shell uiautomator dump /sdcard/guardian-about-version.xml >/dev/null 2>&1
about_version_xml="$(adb_cmd exec-out cat /sdcard/guardian-about-version.xml | tr -d '\r')"
if ! grep -Fq '버전 코드' <<<"$about_version_xml" ||
   ! grep -Fq "$expected_current_version" <<<"$about_version_xml"; then
  echo "The About screen did not expose the expected installed app version code: $expected_current_version"
  echo "$about_version_xml"
  exit 1
fi
ensure_text_visible "제작자 및 개발사"
ensure_text_visible "(주)유진컨설팅"
adb_cmd shell uiautomator dump /sdcard/guardian-about-company.xml >/dev/null 2>&1
about_company_xml="$(adb_cmd exec-out cat /sdcard/guardian-about-company.xml | tr -d '\r')"
if ! grep -Fq '제작자 및 개발사' <<<"$about_company_xml" ||
   ! grep -Fq '(주)유진컨설팅' <<<"$about_company_xml"; then
  echo "The About screen did not expose the expected company information."
  echo "$about_company_xml"
  exit 1
fi
open_settings_menu_item "필터링"
sleep 1
# The redesigned Settings workspace must give the detail pane its own
# independently scrollable viewport. A nested viewport that reports
# scrollable=false makes lower controls unreachable after Activity recreation.
settings_detail_viewport_xml="$(dump_ui_hierarchy /sdcard/guardian-settings-detail-viewport.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
matches=[n for n in root.iter("node")
         if n.attrib.get("class")=="android.widget.ScrollView"
         and n.attrib.get("content-desc")=="설정 세부 항목 스크롤 영역"]
if not matches or matches[0].attrib.get("scrollable")!="true":
    raise SystemExit("Settings detail pane is missing or not independently scrollable after Activity recreation.")
print("Settings detail pane is independently scrollable after Activity recreation.")' <<<"$settings_detail_viewport_xml"
# The device reboot can restore Settings with the full-rule editor collapsed.
# Re-open it explicitly before searching for its child block/allow fields;
# scrolling cannot reveal controls that are hidden by the collapsed editor.
post_reboot_filtering_xml="$(dump_ui_hierarchy /sdcard/guardian-filtering-settings-post-reboot.xml)"
if grep -Fq '전체 필터 규칙 편집 펼치기' <<<"$post_reboot_filtering_xml"; then
  tap_content_description "전체 필터 규칙 편집 펼치기"
  sleep 1
fi
# The filter editor is a long right-pane document. Its block/allow inputs and
# full-rule expander are not simultaneously in the phone viewport; verify each
# control after scrolling the detail pane to that exact item instead of treating
# off-screen UIAutomator nodes as missing product features.
# The expander is below the DNS profile card in the right-hand pane.
# Bring its row into the viewport before inspecting accessibility actions:
# UIAutomator omits off-screen nodes, so an initial dump falsely reports that
# the editor has no expand/collapse control.
ensure_exact_text_visible "전체 필터 규칙"
precheck_filtering_xml="$(dump_ui_hierarchy /sdcard/guardian-filtering-precheck.xml)"
if grep -Fq 'content-desc="전체 필터 규칙 편집 펼치기"' <<<"$precheck_filtering_xml"; then
  tap_content_description "전체 필터 규칙 편집 펼치기"
  sleep 1
elif ! grep -Fq 'content-desc="전체 필터 규칙 편집 접기"' <<<"$precheck_filtering_xml"; then
  echo "Filtering page did not expose a recognized full-rule editor state."
  echo "$precheck_filtering_xml"
  exit 1
fi
for filtering_target in "차단 도메인" "허용 도메인" "전체 필터 규칙"; do
  ensure_exact_text_visible "$filtering_target"
  filtering_settings_xml="$(dump_ui_hierarchy /sdcard/guardian-filtering-settings.xml)"
  grep -Fq "$filtering_target" <<<"$filtering_settings_xml" || {
    echo "Filtering Settings did not expose the visible control: $filtering_target"
    echo "$filtering_settings_xml"
    exit 1
  }
done
filtering_settings_xml="$(dump_ui_hierarchy /sdcard/guardian-filtering-settings.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={node.attrib.get("text","").strip() for node in root.iter("node")
         if node.attrib.get("visible-to-user","true")=="true"}
obsolete={"보호 및 필터 소스","앱별 제외","사용자 차단 규칙","사용자 허용 규칙"} & visible
if obsolete:
    raise SystemExit("Filtering Settings contains obsolete duplicate entries: "+repr(sorted(obsolete)))' <<<"$filtering_settings_xml"
echo "Settings > 필터링 exposes block/allow editors and full filter rules in their respective scroll positions, without duplicate protection-source or app-exclusion entries."

open_settings_menu_item "일반"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-general-settings.xml >/dev/null 2>&1
general_settings_xml="$(adb_cmd exec-out cat /sdcard/guardian-general-settings.xml | tr -d '\r')"
if ! grep -Fq '일반' <<<"$general_settings_xml" || ! grep -Fq '프로그램 업데이트 확인' <<<"$general_settings_xml"; then
  echo "The General Settings screen does not expose the dedicated Program Updates entry."
  echo "$general_settings_xml"
  exit 1
fi
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates.xml)"
if grep -Fq '프로그램 업데이트 확인 펼치기' <<<"$updates_xml"; then
  tap_content_description "프로그램 업데이트 확인 펼치기"
  sleep 1
elif grep -Fq '프로그램 업데이트 확인 접기' <<<"$updates_xml"; then
  echo "Program Updates panel is already expanded; preserving the saved accordion state."
else
  echo "Program Updates accordion header is neither collapsed nor expanded."
  echo "$updates_xml"
  exit 1
fi
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates.xml)"
# The updater is embedded in the right-hand Settings workspace. On a phone,
# its channel selector can be below the initial viewport even though the
# accordion header is already expanded. Scroll the right-hand workspace to
# the selector and selected channel before asserting the expanded contents.
expected_selected="안정 (Stable)"
if [[ "${GUARDIAN_CURRENT_VERSION_NAME:-}" == *-dev ]]; then
  expected_selected="개발 (공개 Dev)"
fi
ensure_exact_text_visible "업데이트 채널"
ensure_exact_text_visible "$expected_selected"
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates.xml)"
# The install control can be farther down the same scrollable workspace.
# Verify the panel contents only after the relevant selector has been brought
# into the visible viewport.
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={node.attrib.get("text","").strip() for node in root.iter("node")
         if node.attrib.get("visible-to-user","true")=="true"}
expected_selected = "개발 (공개 Dev)" if __import__("os").environ.get("GUARDIAN_CURRENT_VERSION_NAME", "").endswith("-dev") else "안정 (Stable)"
# The category rail and accordion header can be off-screen after scrolling
# the right-hand workspace. Earlier checks verify General navigation and
# accordion expansion; assert the selector content that is visible here.
required={"업데이트 채널",expected_selected}
missing=required-visible
if missing:
    raise SystemExit("Inline Program Updates panel did not expand; missing: "+repr(sorted(missing)))' <<<"$updates_xml" || {
  echo "The inline Program Updates panel did not expand inside Settings > General."
  echo "$updates_xml"
  exit 1
}
tap_content_description "Guardian 업데이트 채널 선택"
sleep 0.5
channel_options_xml="$(dump_ui_hierarchy /sdcard/guardian-update-channel-options.xml)"
python3 -c 'import os,sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
visible={n.attrib.get("text","").strip() for n in root.iter("node")
         if n.attrib.get("visible-to-user","true")=="true"}
expected={"안정 (Stable)"}
if os.environ.get("GUARDIAN_CURRENT_VERSION_NAME","").endswith("-dev"):
    expected.add("개발 (공개 Dev)")
missing=expected-visible
if missing:
    raise SystemExit("Update channel dropdown is missing public choices: "+repr(sorted(missing)))
forbidden={"베타 (Beta)","개발 (비공개 Dev)"} & visible
if forbidden:
    raise SystemExit("Private update channels appeared before administrator authentication: "+repr(sorted(forbidden)))' <<<"$channel_options_xml" || {
  echo "The public update channel dropdown did not expose the expected choices."
  echo "$channel_options_xml"
  exit 1
}
adb_cmd shell input keyevent KEYCODE_BACK || true
sleep 0.3
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates.xml)"

# Stable and public Dev network checks already ran before the reboot above.
# After reboot, verify only that the selected Dev channel and updater action
# survived Settings restoration. Do not repeat the same network requests: the
# duplicate check ran while the persisted channel was Dev but asserted a Stable response.
if [[ "${GUARDIAN_CURRENT_VERSION_NAME:-}" == *-dev ]]; then
  ensure_exact_text_visible "업데이트 확인"
  updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-post-reboot.xml)"
  grep -Fq '개발 (공개 Dev)' <<<"$updates_xml" || {
    echo "The selected public Dev update channel did not survive the reboot."
    echo "$updates_xml"
    exit 1
  }
  grep -Fq '업데이트 확인' <<<"$updates_xml" || {
    echo "The updater check action did not survive the reboot."
    echo "$updates_xml"
    exit 1
  }
  echo "Post-reboot updater state passed: public Dev channel and update-check action persisted; network checks were not repeated."
fi

ensure_exact_text_visible "공통 관리자 인증"
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-admin.xml)"
if ! grep -Fq '공통 관리자 인증' <<<"$updates_xml"; then
  echo "The updater does not expose its device-local administrator channel authentication control."
  echo "$updates_xml"
  exit 1
fi

# The install action is further down the same scrollable panel. Verify its
# presence independently; it remains disabled until a verified APK is ready.
ensure_exact_text_visible "업데이트 설치"
updates_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-install.xml)"
if ! grep -Fq '업데이트 설치' <<<"$updates_xml"; then
  echo "The expanded Program Updates panel does not expose its install action after scrolling."
  echo "$updates_xml"
  exit 1
fi

# Return the right-hand workspace to the top so the accordion header can be
# tested independently from the scrolled action controls.
updater_expanded_xml=""
for attempt in $(seq 1 10); do
  updater_expanded_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-expanded.xml)"
  if grep -Fq '프로그램 업데이트 확인 접기' <<<"$updater_expanded_xml"; then
    break
  fi
  adb_cmd shell input swipe 800 980 800 1510 350
  sleep 0.35
done
if ! grep -Fq '프로그램 업데이트 확인 접기' <<<"$updater_expanded_xml"; then
  echo "Could not return to the expanded Program Updates accordion header."
  echo "$updater_expanded_xml"
  exit 1
fi
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
header=any(n.attrib.get("content-desc")=="프로그램 업데이트 확인 접기"
    and n.attrib.get("clickable")=="true" for n in nodes)
arrow=any(n.attrib.get("text","").strip()=="⌃" for n in nodes)
if not header or not arrow:
    raise SystemExit("Expanded updater control must expose its collapse accessibility label and separate upward arrow.")' <<<"$updater_expanded_xml"
tap_text "프로그램 업데이트 확인 접기"
sleep 1
updater_collapsed_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-collapsed.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
nodes=list(root.iter("node"))
header=any(n.attrib.get("content-desc")=="프로그램 업데이트 확인 펼치기"
    and n.attrib.get("clickable")=="true" for n in nodes)
arrow=any(n.attrib.get("text","").strip()=="⌄" for n in nodes)
texts=[n.attrib.get("text","").strip() for n in nodes]
if not header or not arrow:
    raise SystemExit("Collapsed updater control must expose its expand accessibility label and separate downward arrow.")
if any(t in {"업데이트 확인","공통 관리자 인증","업데이트 설치"} for t in texts):
    raise SystemExit("Updater contents remained visible after collapse.")
print("Program Updates inline collapse/expand arrow toggle passed.")' <<<"$updater_collapsed_xml"
tap_text "프로그램 업데이트 확인"
sleep 1
updater_reopened_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-reopened.xml)"
ensure_text_visible "업데이트 확인"
updater_reopened_xml="$(dump_ui_hierarchy /sdcard/guardian-program-updates-reopened.xml)"
grep -Fq '업데이트 확인' <<<"$updater_reopened_xml" || {
  echo "Program Updates panel did not reopen after its collapse test."
  echo "$updater_reopened_xml"
  exit 1
}
echo "Settings > 일반 > 프로그램 업데이트 확인 expands the inline updater, validates Stable update checking and admin-gated channels, and passes the arrow collapse/expand test."
sleep 1
# The redesigned app removed the global header exit action. Exit is now
# a dedicated Settings rail category; tap its clickable parent description.
tap_content_description "종료 설정"
sleep 1
exit_confirmation_xml="$(dump_ui_hierarchy /sdcard/guardian-exit-confirmation.xml)"
if ! grep -Fq 'Guardian 종료' <<<"$exit_confirmation_xml" ||
   ! grep -Fq '앱을 종료하시겠습니까?' <<<"$exit_confirmation_xml" ||
   ! grep -Fq '취소' <<<"$exit_confirmation_xml"; then
  echo "The Settings app-exit control did not open its expected confirmation dialog."
  echo "$exit_confirmation_xml"
  exit 1
fi
# Resolve the actual Android dialog Cancel button by its stable resource ID;
# the generic text helper can race a modal transition and inspect stale text.
cancel_bounds="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
for node in root.iter("node"):
    if (node.attrib.get("resource-id")=="android:id/button2"
        and node.attrib.get("text","").strip()=="취소"
        and node.attrib.get("visible-to-user","true")=="true"
        and node.attrib.get("clickable")=="true"
        and node.attrib.get("enabled")=="true"):
        p=node.attrib.get("bounds","").strip("[]").split("][")
        if len(p)==2:
            x1,y1=map(int,p[0].split(",")); x2,y2=map(int,p[1].split(","))
            print((x1+x2)//2,(y1+y2)//2); raise SystemExit(0)
raise SystemExit("Guardian exit dialog Cancel button was not actionable.")' <<<"$exit_confirmation_xml")"
read -r cancel_x cancel_y <<<"$cancel_bounds"
adb_cmd shell input tap "$cancel_x" "$cancel_y"
sleep 1
tap_content_description "설정"
sleep 1
# Return to the top so the persistent left category rail remains in view.
for attempt in $(seq 1 5); do
  adb_cmd shell input swipe 540 420 540 1510 350
  sleep 0.25
done
sleep 1

# Verify the customer-facing support center in the redesigned Settings rail.
# The support card is rendered in the right workspace after selecting the
# persistent left-rail destination; it is no longer a card in a vertical index.
# The redesigned Settings rail exposes both a clickable parent description
# ("고객 지원 설정") and a visible child label ("고객 지원"). Some API 35 UIAutomator
# snapshots omit the parent content description while retaining the child.
# Prefer the stable parent, then fall back to the visible label and its clickable
# ancestor so this check follows the actual UI rather than failing on a11y tree shape.
if ! tap_content_description "고객 지원 설정"; then
  tap_text "고객 지원"
fi
sleep 1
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
tap_text_row "광고 차단이 되지 않아요"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-support-faq-answer.xml >/dev/null 2>&1
support_faq_answer_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-faq-answer.xml | tr -d '\r')"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
texts=[n.attrib.get("text","") for n in root.iter("node")]
if not any(t.startswith("⌃") and "광고 차단이 되지 않아요" in t for t in texts):
    raise SystemExit("Expanded FAQ question must show the upward collapse arrow.")
if not any("Guardian은 DNS 기반 광고·추적 도메인을 차단합니다." in t for t in texts):
    raise SystemExit("Customer support FAQ answer did not render inline.")' <<<"$support_faq_answer_xml"
tap_text_row "광고 차단이 되지 않아요"
sleep 1
support_faq_collapsed_xml="$(dump_ui_hierarchy /sdcard/guardian-support-faq-collapsed.xml)"
python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
texts=[n.attrib.get("text","") for n in root.iter("node")]
if not any(t.startswith("⌄") and "광고 차단이 되지 않아요" in t for t in texts):
    raise SystemExit("Collapsed FAQ question must show the downward expand arrow.")
if any("Guardian은 DNS 기반 광고·추적 도메인을 차단합니다." in t for t in texts):
    raise SystemExit("FAQ answer remained visible after collapsing the question.")
print("FAQ inline answer and up/down arrow toggle passed.")' <<<"$support_faq_collapsed_xml"
tap_text_row "광고 차단이 되지 않아요"
sleep 1
adb_cmd shell uiautomator dump /sdcard/guardian-support-faq-answer.xml >/dev/null 2>&1
support_faq_answer_xml="$(adb_cmd exec-out cat /sdcard/guardian-support-faq-answer.xml | tr -d '\r')"
dismiss_faq_dialog "$support_faq_answer_xml"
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

current_version="$(adb_cmd shell dumpsys package "$PACKAGE" | sed -n 's/.*versionName=//p' | head -1 | tr -d '\r')"
expected_version="${GUARDIAN_VERSION_NAME:-0.7.62-dev}"
if [[ "$current_version" != "$expected_version" ]]; then
  echo "Selected-profile refresh test requires the current APK $expected_version; found $current_version."
  exit 1
fi

echo "Waiting for Android boot completion and a real Guardian system-event restore callback before the selected-profile refresh scenario after installing the current APK."
boot_completed=0
for attempt in $(seq 1 60); do
  boot_state="$(adb_poll shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
  if [[ "$boot_state" == "1" ]]; then
    boot_completed=1
    break
  fi
  sleep 2
done
if [[ "$boot_completed" -ne 1 ]]; then
  echo "Android emulator did not finish booting before the selected-profile refresh scenario."
  exit 1
fi
# The candidate APK is installed before this point, and the full-device reboot
# scenario above must deliver a genuine BOOT_COMPLETED restore callback. Accept
# the package-replacement callback as well for runners that reboot during upgrade;
# never fabricate either protected system broadcast in the test.
restore_receiver_seen=0
for attempt in $(seq 1 60); do
  restore_logs="$(adb_poll shell logcat -d -s GuardianProtection:I 2>/dev/null || true)"
  if grep -Eq 'action=android.intent.action.(BOOT_COMPLETED|MY_PACKAGE_REPLACED)' <<<"$restore_logs"; then
    restore_receiver_seen=1
    break
  fi
  sleep 2
done
if [[ "$restore_receiver_seen" -ne 1 ]]; then
  echo "Guardian system-event restore receiver did not run after the installed-app upgrade."
  adb_poll shell logcat -d -s GuardianProtection:I | tail -80 || true
  exit 1
fi
# The receiver's diagnostic is emitted before teardown; allow it to return
# before force-stopping Guardian and replacing its SharedPreferences fixture.
sleep 3

echo "Verifying a changed filter profile is refreshed even when automatic updates are disabled."
adb_cmd shell am force-stop "$PACKAGE"
app_stopped=0
for attempt in $(seq 1 20); do
  app_pid="$(adb_poll shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r' || true)"
  if [[ -z "$app_pid" ]]; then
    app_stopped=1
    break
  fi
  sleep 1
done
if [[ "$app_stopped" -ne 1 ]]; then
  echo "Guardian process did not stop before updating its SharedPreferences fixture."
  adb_poll shell pidof "$PACKAGE" || true
  exit 1
fi
profile_prefs="$(read_prefs)"
cached_profile="$(python3 -c 'import sys,xml.etree.ElementTree as ET
root=ET.fromstring(sys.stdin.read())
node=root.find(".//string[@name=\"filter_cached_profile\"]")
print((node.text or "").strip() if node is not None else "")' <<<"$profile_prefs")"
if [[ -z "$cached_profile" || ! "$cached_profile" =~ ^[a-z0-9_]+$ ]]; then
  echo "Profile-refresh test requires a valid existing cached-profile marker."
  read_prefs
  exit 1
fi
# Earlier Premium acceptance intentionally selects hagezi_pro. Use the actual
# cached profile as the old state and choose a different supported target,
# instead of assuming every preceding scenario leaves the legacy AdGuard cache.
target_profile="1hosts_lite"
if [[ "$cached_profile" == "$target_profile" ]]; then
  target_profile="adguard"
fi
if [[ "$cached_profile" == "$target_profile" ]]; then
  echo "Profile-refresh test could not construct a distinct selected/cached profile pair."
  exit 1
fi
echo "Using profile mismatch fixture: cached=$cached_profile selected=$target_profile; recurring updates remain disabled."
profile_fixture="$(sed -E \
  -e 's#<string name="filter_profile">[^<]*</string>##g' \
  -e 's#<boolean name="filter_auto_update" value="[^"]*" />##g' \
  -e "s#</map>#<boolean name=\"filter_auto_update\" value=\"false\" /><string name=\"filter_profile\">${target_profile}</string></map>#" \
  <<<"$profile_prefs")"
printf '%s' "$profile_fixture" | adb_cmd shell run-as "$PACKAGE" tee shared_prefs/guardian_settings.xml >/dev/null
adb_cmd logcat -c
launch_result="$(adb_cmd shell am start -W -n "$PACKAGE/.MainActivity" 2>&1 || true)"
if ! grep -q 'Status: ok' <<<"$launch_result"; then
  echo "Guardian did not launch after the selected-profile mismatch fixture."
  echo "$launch_result"
  exit 1
fi
profile_refresh=0
for attempt in $(seq 1 120); do
  prefs="$(read_prefs)"
  guardian_logs="$(adb_poll shell logcat -d -s Guardian:I 2>/dev/null || true)"
  if grep -Fq "name=\"filter_cached_profile\">${target_profile}</string>" <<<"$prefs" &&
     grep -q 'name="filter_auto_update"[^>]*value="false"' <<<"$prefs" &&
     grep -q 'name="filter_list_block_count"[^>]*value="[1-9][0-9]*"' <<<"$prefs" &&
     grep -Fq "profileChanged=true selectedProfile=${target_profile} cachedProfile=${cached_profile}" <<<"$guardian_logs" &&
     grep -Fq "Starting filter update for ${target_profile}" <<<"$guardian_logs"; then
    profile_refresh=1
    break
  fi
  if (( attempt % 15 == 0 )); then
    echo "Waiting for the selected profile cache to refresh while recurring updates remain disabled ($attempt/120)."
    read_prefs | grep -E 'filter_profile|filter_cached_profile|filter_auto_update|filter_list_' || true
    printf '%s\n' "$guardian_logs" | tail -35 || true
  fi
  sleep 2
done
if [[ "$profile_refresh" -ne 1 ]]; then
  echo "A selected-profile cache mismatch did not trigger the required first-party refresh with auto-update disabled."
  read_prefs
  adb_cmd logcat -d -t 6000 | grep -E 'Guardian|Filter|FATAL EXCEPTION' | tail -220 || true
  exit 1
fi
echo "Selected filter profile refresh passed while automatic filter updates remained disabled."
else
  echo "SKIP: selected-profile cache refresh needs a remote filter feed; the offline bundled baseline path was verified instead."
fi
