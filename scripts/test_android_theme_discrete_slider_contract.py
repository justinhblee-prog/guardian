from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
MAIN_ACTIVITY = ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt"


class AndroidThemeComposerSelectorContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = MAIN_ACTIVITY.read_text(encoding="utf-8")
        cls.selector = cls.source.split("private fun buildThemeSelector(): View", 1)[1].split(
            "private fun buildSettingsGeneral", 1
        )[0]

    def test_theme_choices_live_inside_one_rounded_input_surface(self):
        self.assertIn('background = shape(inputSurface, 26)', self.selector)
        self.assertIn("setStroke(dp(1), inputStroke)", self.selector)
        self.assertIn("composer.addView(choices", self.selector)
        self.assertNotIn('text("Aa"', self.selector)
        self.assertIn('text("앱 테마", 15f, white, true)', self.selector)
        self.assertNotIn("SeekBar", self.selector)

    def test_existing_theme_options_are_rendered_as_inline_choices(self):
        self.assertIn("val options = GuardianTheme.values()", self.selector)
        self.assertIn("options.forEach { option ->", self.selector)
        self.assertIn("choices.addView(choice", self.selector)
        self.assertIn("renderSelection(guardianTheme)", self.selector)

    def test_selecting_a_theme_persists_and_applies_it_immediately(self):
        self.assertIn("putString(GuardianTheme.KEY_SELECTED, option.storageName)", self.selector)
        self.assertIn("applyWindowTheme()", self.selector)
        self.assertIn("showTab(currentTab)", self.selector)
        self.assertIn("contentScrollView?.scrollTo(0, previousScroll)", self.selector)

    def test_selected_theme_is_visually_and_accessibly_distinguished(self):
        self.assertIn("view.setTextColor(if (option == GuardianTheme.WHITE || isSelected) Color.WHITE else muted)", self.selector)
        self.assertIn("shape(selectionSurface, 18)", self.selector)
        self.assertIn('if (isSelected) ", 선택됨" else ""', self.selector)
        self.assertIn("view.isSelected = isSelected", self.selector)


if __name__ == "__main__":
    unittest.main()
