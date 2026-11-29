# Guardian Android owner-delivered APK upgrade acceptance

This acceptance lane exists because the public GitHub Release list can lag behind APKs already delivered directly to the owner.

## Immutable predecessor

- Workflow run: https://github.com/justinhblee-prog/guardian/actions/runs/46165001998
- Artifact: `guardian-android-debug`
- Package: `com.guardian.adblock`
- Version: `0.7.62-dev`
- versionCode: `75`
- SHA-256: `f94399aa15b75db9c89d59ff4d6866791f5034030a85bfa75be00f0acce034f3`
- Signer SHA-256: `edaeecc9e4a27e64f07d92643fb85140725083abed553f912a0dee0387fbd82c`

## Candidate

- Package: `com.guardian.adblock`
- Version: `0.7.63-dev`
- versionCode: `76`
- SHA-256: `892c567a1286951f842a0a2668326bb5d488d61cf508317b58f5bf44e41103d9`
- Signer SHA-256: `edaeecc9e4a27e64f07d92643fb85140725083abed553f912a0dee0387fbd82c`

## Required acceptance

1. Download the immutable predecessor artifact from the recorded run; do not substitute a rebuilt APK or the older public release.
2. Verify predecessor package, version, checksum and signer independently.
3. Install versionCode 75, then install versionCode 76 over it without uninstalling or clearing app data.
4. Confirm Guardian's VPN protection recovers after package replacement and DNS blocking resumes.
5. Verify the Stable update screen, admin-gated Beta/Dev visibility, premium entitlement gate and local report/URL analysis UI.
6. Record emulator acceptance separately from physical-device acceptance.

The 2026-11-29 PR #343 emulator suite passed its predecessor upgrade and VPN/DNS scenarios using the then-selected public predecessor (0.7.49-dev / versionCode 62). The workflow has since been corrected to use the owner-delivered 0.7.62-dev artifact. That exact 75-to-76 rerun remains pending until a workflow run for the corrected head completes. Do not treat the older 62-to-76 run as proof of the exact owner-installed upgrade.
