from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
MAIN_ACTIVITY = ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt"


class AndroidThemeDiscreteSliderContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = MAIN_ACTIVITY.read_text(encoding="utf-8")
        cls.selector = cls.source.split("private fun buildThemeSelector(): View", 1)[1].split(
            "private fun buildSettingsGeneral", 1
        )[0]

    def test_theme_selector_uses_one_integer_stop_per_existing_theme(self):
        self.assertIn("val options = GuardianTheme.values()", self.selector)
        self.assertIn("max = options.lastIndex", self.selector)
        self.assertIn("progress = selectedIndex", self.selector)
        self.assertIn('contentDescription = "앱 테마 단계별 선택 슬라이더"', self.selector)

    def test_theme_is_applied_when_slider_reaches_a_step(self):
        self.assertIn("override fun onStopTrackingTouch(seekBar: SeekBar?)", self.selector)
        self.assertIn("applyThemeAt(seekBar?.progress ?: selectedIndex)", self.selector)
        self.assertIn("putString(GuardianTheme.KEY_SELECTED, option.storageName)", self.selector)
        self.assertIn("applyWindowTheme()", self.selector)
        self.assertIn("showTab(currentTab)", self.selector)

    def test_each_theme_label_selects_the_matching_discrete_step(self):
        self.assertIn("options.forEachIndexed { index, option ->", self.selector)
        self.assertIn("setOnClickListener {", self.selector)
        self.assertIn("slider.progress = index", self.selector)
        self.assertIn("applyThemeAt(index)", self.selector)

    def test_current_step_label_and_accessibility_state_follow_slider(self):
        self.assertIn("selectedLabel.text = option.label", self.selector)
        self.assertIn('selectedLabel.contentDescription = "현재 선택된 앱 테마:', self.selector)
        self.assertIn("if (index == progress) accent else muted", self.selector)

    def test_theme_selector_no_longer_uses_three_large_circular_choices(self):
        self.assertNotIn("dp(76), dp(76)", self.selector)
        self.assertNotIn('text = if (selected) "✓" else "Aa"', self.selector)


if __name__ == "__main__":
    unittest.main()
