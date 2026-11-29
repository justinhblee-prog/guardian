# Guardian Neon-connected Android acceptance trigger

Temporary acceptance PR for the 0.7.65-dev / versionCode 78 Android build and in-place upgrade from 0.7.64-dev / 77.

The acceptance run must cover:
- Live private update API readiness (read-only; no manifest publication).
- Android VPN tunnel startup and allowed DNS resolution.
- Built-in, custom, and expanded ad-network DNS blocking.
- Per-app VPN exclusions and automatic VPN recovery after app update.
- Settings category navigation reset when the active Settings tab is selected again.
- Premium security preset selection (Balanced, Strict, Lightweight) and persistence.
- Filter editor draft and selected tab restoration after Activity rotation.

This PR is test-only. Do not merge it into main or publish a release from it.

Acceptance suite refresh: 2026-11-29. The Settings assertions now match the approved redesigned category labels (라이선스 및 프리미엄, 고객 지원) and the dedicated 소스 삭제 rail item. The VPN DNS, update-recovery, Premium preset, rotation, and navigation checks remain mandatory.


Acceptance base refreshed to the latest integration branch after the production PRO signer and verification-key checks were added. This PR remains test-only; do not merge it into main.

Settings acceptance labels were synchronized with the localized Settings rail (`라이선스 및 프리미엄`, `고객 지원`) for the rerun against the current integration branch.
