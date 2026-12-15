#!/usr/bin/env bash
set -euo pipefail

set_verification_stage() {
  local stage="$1"
  echo "Android emulator verification stage: $stage"
  if [[ -n "${GITHUB_OUTPUT:-}" ]]; then
    printf 'stage=%s\n' "$stage" >> "$GITHUB_OUTPUT"
  fi
}

set_verification_stage emulator_readiness

# Bound every ADB call so an offline emulator cannot stall the whole CI job.
adb_cmd() {
  timeout --signal=TERM --kill-after=2s 30s adb "$@"
}

# The emulator can keep rendering the foreground Activity while adbd's host
# transport drops offline under the first-boot system workload. Recover that
# transport once before treating a failed log capture as an app failure.
recover_adb_transport() {
  echo "Android emulator ADB transport is offline; attempting bounded reconnect."
  adb_cmd reconnect offline || true
  for attempt in $(seq 1 10); do
    local state
    state="$(timeout --signal=TERM --kill-after=2s 3s adb get-state 2>/dev/null || true)"
    if [[ "$state" == "device" ]]; then
      echo "Android emulator ADB transport recovered without restarting the emulator."
      return 0
    fi
    sleep 1
  done

  echo "ADB reconnect did not restore the emulator; restarting the host ADB server once."
  adb_cmd kill-server || true
  adb_cmd start-server
  timeout --signal=TERM --kill-after=2s 30s adb wait-for-device
  wait_for_boot
}

adb_cmd start-server
adb_cmd wait-for-device

wait_for_boot() {
  local ready=0
  for attempt in $(seq 1 180); do
    local state boot
    state="$(adb_cmd get-state 2>/dev/null || true)"
    boot="$(adb_cmd shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)"
    if [[ "$state" == "device" && "$boot" == "1" ]]; then
      ready=1
      break
    fi
    sleep 2
  done
  test "$ready" -eq 1
}

wait_for_package_service() {
  local ready=0
  for attempt in $(seq 1 90); do
    if adb_cmd shell service check package 2>/dev/null | grep -q 'found' &&
       adb_cmd shell pm list packages 2>/dev/null | grep -q 'com.android.settings'; then
      ready=1
      break
    fi
    sleep 2
  done
  test "$ready" -eq 1
}

recover_emulator_framework() {
  echo "Android package service unavailable; rebooting emulator framework."
  adb_cmd reboot || true
  adb_cmd wait-for-device
  wait_for_boot
  wait_for_package_service
}

wait_for_boot
wait_for_package_service

wait_for_network() {
  local last_probe=""
  for attempt in $(seq 1 30); do
    last_probe="$(adb_cmd shell ping -c 1 -W 3 adguardteam.github.io 2>&1 || true)"
    if grep -Eq 'PING adguardteam\.github\.io \([^)]*\)' <<<"$last_probe"; then
      echo "Emulator DNS resolution ready: $last_probe"
      return 0
    fi
    if (( attempt % 10 == 0 && attempt < 30 )); then
      echo "Emulator network is not routed yet; recycling virtual Wi-Fi (attempt $attempt/30)."
      adb_cmd shell svc wifi disable || true
      sleep 2
      adb_cmd shell svc wifi enable || true
      sleep 5
    else
      sleep 2
    fi
  done
  echo "Emulator DNS/network preflight failed before APK installation."
  echo "Last Android DNS probe: $last_probe"
  echo "=== Android routes ==="
  adb_cmd shell ip route || true
  echo "=== Android gateway probe ==="
  adb_cmd shell ping -c 1 -W 2 10.0.2.2 || true
  echo "=== Android DNS proxy probe ==="
  adb_cmd shell ping -c 1 -W 2 10.0.2.3 || true
  echo "=== Android connectivity ==="
  adb_cmd shell dumpsys connectivity || true
  adb_cmd shell ip addr show || true
  adb_cmd shell getprop | grep -E 'net\.dns|dhcp' || true
  return 1
}
set_verification_stage network_preflight
wait_for_network
adb_cmd logcat -c

PREVIOUS_APK="${GUARDIAN_PREVIOUS_APK:-/tmp/guardian-0.7.25-dev.apk}"
PREVIOUS_VERSION_CODE="${GUARDIAN_PREVIOUS_VERSION_CODE:-38}"
PREVIOUS_VERSION_NAME="${GUARDIAN_PREVIOUS_VERSION_NAME:-0.7.25-dev}"
CURRENT_VERSION_CODE="${GUARDIAN_CURRENT_VERSION_CODE:-39}"
CURRENT_VERSION_NAME="${GUARDIAN_CURRENT_VERSION_NAME:-0.7.26-dev}"
set_verification_stage apk_metadata
python3 scripts/verify_apk_metadata.py "$PREVIOUS_APK" "$PREVIOUS_VERSION_CODE" "$PREVIOUS_VERSION_NAME" android/app/build/outputs/apk/debug/app-debug.apk "$CURRENT_VERSION_CODE" "$CURRENT_VERSION_NAME"

set_verification_stage apk_install
previous_installed=0
for attempt in 1 2 3; do
  if adb_cmd shell service check package 2>/dev/null | grep -q 'found' &&
     adb_cmd install -r -t "$PREVIOUS_APK"; then
    previous_installed=1
    break
  fi
  echo "Previous APK install attempt ${attempt} failed."
  if ! adb_cmd shell service check package 2>/dev/null | grep -q 'found'; then
    recover_emulator_framework
  else
    sleep 5
  fi
done
test "$previous_installed" -eq 1
adb_cmd shell pm path com.guardian.adblock | grep -F 'package:'

# Keep the previous APK installed for the full VPN E2E scenario. The following
# script starts protection on this version, then replaces it with the new APK
# while the tunnel is active to verify MY_PACKAGE_REPLACED auto-recovery.
CURRENT_APK='android/app/build/outputs/apk/debug/app-debug.apk'
test -s "$CURRENT_APK"
echo "Previous development version is installed; the new APK is ready for the live-VPN update test."
adb_cmd shell pm path com.guardian.adblock | grep -F 'package:'

# The first launch requests Android 13+ notification permission. Grant it in the
# test fixture so the permission controller cannot cover the app during startup.
adb_cmd shell pm grant com.guardian.adblock android.permission.POST_NOTIFICATIONS

# Keep unapproved third-party threat-intelligence and Android ad feeds disabled.
# The signed publisher deliberately excludes them until redistribution evidence
# is approved. The emulator uses its own DNS proxy for the first-party/core
# download path; encrypted DoT/DoH are exercised separately in the VPN E2E.
adb_cmd shell run-as com.guardian.adblock mkdir -p shared_prefs
# Keep recurring updates disabled in the fixture. Initial filter population
# must still run because a missing first-run cache is setup, not a scheduled
# refresh. Mark the migration as complete so the explicit OFF choice survives
# the in-place update verification.
printf '%s' '<map><boolean name="security_filter_enabled" value="true" /><boolean name="filter_auto_update" value="false" /><boolean name="filter_auto_update_default_off_v1" value="true" /><string name="upstream_dns">10.0.2.3</string><string name="upstream_transport">udp</string><string name="upstream_tls_host">cloudflare-dns.com</string></map>' |
  adb_cmd shell run-as com.guardian.adblock tee shared_prefs/guardian_settings.xml >/dev/null

set_verification_stage app_launch
adb_cmd shell am start -n com.guardian.adblock/.MainActivity
sleep 8
adb_cmd shell dumpsys activity activities | tee /tmp/guardian-activities.txt
grep -F 'com.guardian.adblock' /tmp/guardian-activities.txt
set_verification_stage log_capture
logcat_file="/tmp/guardian-logcat.txt"
logcat_captured=0
for attempt in 1 2; do
  # The crash detector only needs AndroidRuntime fatal exceptions and
  # ActivityManager process-death records; avoid pulling thousands of noisy
  # first-boot Google/system log lines over the emulator's fragile ADB link.
  if adb_cmd logcat -d -t 1500 -s AndroidRuntime:E ActivityManager:I > "$logcat_file"; then
    logcat_captured=1
    break
  fi
  echo "Filtered Guardian crash-log capture attempt $attempt failed."
  if (( attempt == 1 )); then
    recover_adb_transport
  fi
done
if [[ "$logcat_captured" -ne 1 ]]; then
  echo "Could not capture Guardian crash evidence after one bounded ADB recovery."
  adb_cmd devices -l || true
  exit 1
fi
python3 scripts/verify_guardian_crash_log.py "$logcat_file"
set_verification_stage complete
