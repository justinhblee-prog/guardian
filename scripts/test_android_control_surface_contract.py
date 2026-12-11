from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
MAIN_ACTIVITY = ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt"


def extract_apply_block(source: str, marker: str) -> str:
    start = source.index(marker)
    opening = source.index("{", start)
    depth = 0
    for index in range(opening, len(source)):
        if source[index] == "{":
            depth += 1
        elif source[index] == "}":
            depth -= 1
            if depth == 0:
                return source[opening:index + 1]
    raise AssertionError(f"Unclosed Kotlin apply block: {marker}")


class AndroidControlSurfaceContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = MAIN_ACTIVITY.read_text(encoding="utf-8")

    def test_all_settings_spinners_use_the_distinct_input_surface(self):
        for selector in ("dnsSpinner", "profileSpinner"):
            with self.subTest(selector=selector):
                self.assertIn(f"{selector}.background = shape(inputSurface", self.source)
                self.assertNotIn(f"{selector}.background = shape(panel2", self.source)

        for selector, radius in (
            ("val channelSelector = Spinner(this).apply", 10),
            ("val versionSelector = Spinner(this).apply", 10),
            ("val transportSpinner = Spinner(this).apply", 12),
            ("val category = Spinner(this).apply", 10),
        ):
            with self.subTest(selector=selector):
                block = extract_apply_block(self.source, selector)
                self.assertIn(f"background = shape(inputSurface, {radius})", block)
                self.assertNotIn("background = shape(panel2", block)

    def test_product_update_track_is_derived_from_verified_license(self):
        self.assertNotIn("제품 권한", self.source)
        self.assertNotIn("trackSelector", self.source)
        self.assertIn("LicenseEntitlementStore.current(this) != null", self.source)
        self.assertIn("GuardianUpdateTrack.PAID", self.source)
        self.assertIn("GuardianUpdateTrack.FREE", self.source)

    def test_filter_profile_spinner_uses_only_one_visible_outline(self):
        self.assertIn("profileSpinner.background = shape(inputSurface, 12)", self.source)
        profile_block = self.source.split("private fun buildFilterProfileSelector()", 1)[1].split(
            "private fun buildCompatibilityPauseSection", 1
        )[0]
        self.assertIn("background = null", profile_block)
        self.assertIn("The Spinner owns the single visible outline", profile_block)

    def test_activity_chart_has_no_duplicate_category_stat_cards(self):
        activity_block = self.source.split("private fun buildActivity", 1)[1].split(
            "private fun buildRules", 1
        )[0]
        for label in ('metricCard("광고"', 'metricCard("추적"', 'metricCard("분석"', 'metricCard("기타"'):
            self.assertNotIn(label, activity_block)
        self.assertIn("차단 활동 그래프", activity_block)
        self.assertIn("예상 절약 데이터", activity_block)

    def test_filter_rule_accordion_uses_the_shared_plain_triangle(self):
        rules_block = self.source.split("private fun buildRules", 1)[1].split(
            "private fun buildUpdates", 1
        )[0]
        self.assertIn("val editorToggle = accordionArrow(ruleEditorExpandedOnBuild)", rules_block)
        self.assertNotIn("GradientDrawable.Orientation.TOP_BOTTOM", rules_block)
        self.assertIn("PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP", rules_block)

    def test_pro_license_management_is_expanded_and_focused_when_requested(self):
        self.assertIn("focusLicenseManagement = true", self.source)
        self.assertIn("PremiumLicenseManagementUiPolicy.shouldExpandManagement(", self.source)
        self.assertIn("premiumLicenseManagementSection?.let { section ->", self.source)
        self.assertIn("section.post {", self.source)
        self.assertIn("smoothScrollTo(0, section.top)", self.source)


    def test_support_ticket_list_shows_subject_not_internal_reference(self):
        lookup = self.source.split("private fun showSupportLookupDialog()", 1)[1].split(
            "private fun defaultTlsHostForDns", 1
        )[0]
        self.assertIn("receipt.subject.isNotBlank()", lookup)
        self.assertIn("문의 제목을 불러오는 중입니다", lookup)
        self.assertIn('titledReceipts.map { it.subject.ifBlank { "문의 제목을 확인할 수 없습니다" } }', lookup)
        self.assertNotIn("receipts.map { it.ticketRef }.toTypedArray()", lookup)
        self.assertIn("SupportTicketStore.save(this@MainActivity, ticketRef, accessToken, title)", self.source)

    def test_support_category_spinner_has_no_nested_selected_item_box(self):
        submit = self.source.split("private fun showSupportSubmitDialog()", 1)[1].split(
            "private fun showSupportLookupDialog()", 1
        )[0]
        self.assertIn("selectedItemOutline = false", submit)
        adapter = self.source.split("private fun darkSpinnerAdapter(", 1)[1].split(
            "private fun estimatedSavedDataLabel", 1
        )[0]
        self.assertIn("background = if (selectedItemOutline)", adapter)
        self.assertIn("else {\n                        null\n                    }", adapter)

    def test_home_protection_action_has_high_contrast_start_and_stop_states(self):
        self.assertIn('text = "▶  보호 시작"', self.source)
        self.assertIn('active -> "■  보호 중지"', self.source)
        self.assertIn("protectionActionBackground(active || compatibilityPaused)", self.source)
        self.assertIn("setStroke(dp(2), outline)", self.source)
        self.assertIn("startButton?.elevation = dp(7).toFloat()", self.source)

    def test_filter_auto_update_settings_use_the_fixed_daily_schedule(self):
        self.assertIn("매일 오전 5시부터", self.source)
        self.assertNotIn("필터 업데이트 주기", self.source)
        self.assertNotIn("intervalSpinner", self.source)

    def test_dark_spinner_selected_value_uses_the_same_input_surface(self):
        block = extract_apply_block(self.source, "private fun darkSpinnerAdapter")
        self.assertIn("selectedItemOutline: Boolean = true", block)
        self.assertIn("shape(inputSurface, 10).apply { setStroke(dp(1), inputStroke) }", block)
        self.assertIn("background = if (selectedItemOutline)", block)
        self.assertNotIn("background = shape(panel2", block)

    def test_app_exclusion_search_keeps_its_surface_when_focus_changes(self):
        self.assertIn("view.background = shape(inputSurface, 12).apply {\n                setStroke(dp(if (focused) 2 else 1), if (focused) accent else inputStroke)", self.source)


if __name__ == "__main__":
    unittest.main()
