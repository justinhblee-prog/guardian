#!/usr/bin/env python3
"""Regression contract for Android admin license-key reissue UX and API wiring."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
client = (ROOT / "android/app/src/main/java/com/guardian/adblock/GuardianAdminApiClient.kt").read_text()
activity = (ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text()

def require(pattern: str, source: str, description: str) -> None:
    if not re.search(pattern, source, re.MULTILINE | re.DOTALL):
        raise SystemExit(f"FAIL: {description}")

require(r"fun reissueLicense\(context: Context, licenseId: String\): JSONObject", client,
        "admin API exposes license reissue")
require(r"licenseId\.matches\(Regex\(", client,
        "license ID is validated before request")
require(r'"/v1/admin/licenses/\$licenseId/reissue"', client,
        "API calls the scoped reissue endpoint")
require(r"라이선스 재발급 및 이메일 전송", activity, "admin UI exposes reissue action")
require(r"새 키를 고객 이메일로 전송하고 기존 키를 정지합니다", activity,
        "reissue action explains key rotation")
require(r'issuedKey\.text = key', activity,
        "initially issued plaintext key is shown to the administrator")
require(r'val emailSent = result\.optBoolean\("emailSent"\)', activity,
        "initial issue UI reads the server email-delivery result")
require(r'val emailDeliveryError = result\.optString\("emailDeliveryError"\)', activity,
        "initial issue UI distinguishes SMTP delivery failure")
require(r'emailSent -> "발급 완료 · 고객 이메일 전송 완료', activity,
        "initial issue UI confirms email only when the server reports success")
require(r'emailDeliveryError == "email_delivery_failed"', activity,
        "initial issue UI reports failed delivery without hiding the key")
require(r'발급 완료 · 이메일 전송 상태를 서버에서 확인하지 못했습니다', activity,
        "initial issue UI avoids claiming delivery when the result is missing")
require(r'ClipData\.newPlainText\("Guardian license key", key\)', activity,
        "new key can be copied")
require(r"loadAdminLicenses\(container, feedback, statusMessage\)", activity,
        "license list refreshes after reissue")
require(r'val emailSent = result\.optBoolean\("emailSent"\)', activity,
        "email delivery result is handled without hiding the replacement key")
require(r'재발급 완료 · 이메일 전송 실패', activity,
        "replacement key remains visible when email delivery fails")
require(r'아래 키를 복사해 고객에게 안전하게 전달', activity,
        "admin has a manual delivery fallback")
require(r'val planOptions = listOf\("7일", "30일", "90일", "365일", "영구", "직접 입력"\)', activity,
        "Android admin license form exposes lifetime duration")
require(r'4 -> "lifetime"', activity,
        "lifetime preset is sent with its own plan code")
require(r'val lifetime = planSpinner\.selectedItemPosition == 4', activity,
        "lifetime selection uses the no-expiry value")
require(r'val days = if \(lifetime\) 0', activity,
        "lifetime selection sends zero days rather than a fabricated expiry")
require(r'entitlement\.licenseExpiresAt >= 253402300799L', activity,
        "Premium page uses the signed perpetual expiry sentinel instead of the 24-hour token expiry")
require(r'if \(expiry == "영구"\) "라이선스 유효 기간 · 영구"', activity,
        "Premium page displays the perpetual license as lifetime")
require(r'item\.isNull\("expires_at"\)', activity,
        "Android admin license list displays a NULL database expiry as 영구")
print("PASS: Android admin license reissue contract")
