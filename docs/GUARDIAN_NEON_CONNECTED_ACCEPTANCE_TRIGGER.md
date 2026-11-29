# Guardian Android API 35 integration acceptance

This is a test-only trigger branch based on the current premium integration head.

Candidate under test:
- Package: com.guardian.adblock
- Version: 0.7.65-dev / versionCode 78
- Integration base: integration/guardian-updater-premium-neon-0.7.63-20261129

Required acceptance coverage:
1. Install previous dev APK and update in place without losing VPN protection.
2. Start VPN tunnel; verify allowed DNS resolves.
3. Verify built-in ad domains and a saved custom rule are blocked.
4. Enable/disable app exclusions and verify VPN reconfiguration.
5. Verify VPN automatically recovers after an in-place APK update and continues blocking DNS.
6. Verify expanded offline ad-network rules are blocked and counted.
7. Verify the current redesigned Settings workspace categories exactly: 일반, 필터링, 소스 삭제, 라이선스 및 프리미엄, 고객 지원, 정보.
8. Verify PRO license activation controls and the three manual protection presets (균형 보호, 강화 보호, 가벼운 보호), including persisted profile policy and preservation of malware/phishing and Android app-ad protection.
9. Verify activity rotation preserves the active Settings category, filter editor, and unsaved rule draft.
10. Verify responsive layouts and five primary navigation destinations.

The previous acceptance run passed VPN startup, allowed DNS, built-in/custom DNS blocking, app-exclusion reconfiguration, in-place update recovery, and expanded PubMatic blocking. It failed because its stale Settings assertion expected the removed labels "PRO" and "지원". The current integration source uses "라이선스 및 프리미엄" and "고객 지원"; this branch deliberately inherits the current integration test suite and must not reintroduce the stale assertions.

This PR is test-only. Do not merge it into main or publish a release from it.


Latest base synchronization: the integration branch now includes the opt-in network-aware profile switch and VPN service callback. The acceptance run must be regenerated against the current integration tip before interpreting the automation assertion; an older synthetic merge may not contain the updated UI.
