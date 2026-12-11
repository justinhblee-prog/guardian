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
            ("val trackSelector = Spinner(this).apply", 10),
            ("val channelSelector = Spinner(this).apply", 10),
            ("val versionSelector = Spinner(this).apply", 10),
            ("val transportSpinner = Spinner(this).apply", 12),
            ("val category = Spinner(this).apply", 10),
        ):
            with self.subTest(selector=selector):
                block = extract_apply_block(self.source, selector)
                self.assertIn(f"background = shape(inputSurface, {radius})", block)
                self.assertNotIn("background = shape(panel2", block)

    def test_filter_auto_update_settings_use_the_fixed_daily_schedule(self):
        self.assertIn("매일 오전 5시부터", self.source)
        self.assertNotIn("필터 업데이트 주기", self.source)
        self.assertNotIn("intervalSpinner", self.source)

    def test_dark_spinner_selected_value_uses_the_same_input_surface(self):
        block = extract_apply_block(self.source, "private fun darkSpinnerAdapter")
        self.assertIn("background = shape(inputSurface, 10).apply { setStroke(dp(1), inputStroke) }", block)
        self.assertNotIn("background = shape(panel2", block)

    def test_app_exclusion_search_keeps_its_surface_when_focus_changes(self):
        self.assertIn("view.background = shape(inputSurface, 12).apply {\n                setStroke(dp(if (focused) 2 else 1), if (focused) accent else inputStroke)", self.source)


if __name__ == "__main__":
    unittest.main()
