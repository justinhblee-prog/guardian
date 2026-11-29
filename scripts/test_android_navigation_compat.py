import unittest

from scripts.android_navigation_compat import (
    resolve_premium_category,
    resolve_premium_entry,
    resolve_primary_navigation,
    resolve_settings_item,
    resolve_dialog_dismiss_label,
)


class PremiumNavigationCompatibilityTests(unittest.TestCase):
    def test_legacy_english_premium_tab_is_selected_directly(self):
        xml = '<hierarchy><node content-desc="Premium" clickable="true" enabled="true" /></hierarchy>'
        self.assertEqual(resolve_premium_entry(xml), "direct:Premium")

    def test_legacy_korean_premium_tab_is_selected_directly(self):
        xml = '<hierarchy><node content-desc="프리미엄" clickable="true" enabled="true" /></hierarchy>'
        self.assertEqual(resolve_premium_entry(xml), "direct:프리미엄")

    def test_current_settings_navigation_is_selected(self):
        xml = '<hierarchy><node content-desc="설정" clickable="true" enabled="true" /></hierarchy>'
        self.assertEqual(resolve_premium_entry(xml), "settings")

    def test_intermediate_all_menu_navigation_is_supported(self):
        xml = '<hierarchy><node content-desc="전체 메뉴" clickable="true" enabled="true" /></hierarchy>'
        self.assertEqual(resolve_premium_entry(xml), "all-menu")

    def test_non_clickable_nested_settings_label_is_not_a_navigation_route(self):
        xml = '<hierarchy><node content-desc="설정" clickable="false" enabled="true" /></hierarchy>'
        with self.assertRaises(ValueError):
            resolve_premium_entry(xml)

    def test_disabled_settings_navigation_item_is_not_a_route(self):
        xml = '<hierarchy><node content-desc="설정" clickable="true" enabled="false" /></hierarchy>'
        with self.assertRaises(ValueError):
            resolve_premium_entry(xml)

    def test_hidden_settings_navigation_item_is_not_a_route(self):
        xml = '<hierarchy><node content-desc="설정" clickable="true" enabled="true" visible-to-user="false" /></hierarchy>'
        with self.assertRaises(ValueError):
            resolve_premium_entry(xml)

    def test_non_clickable_legacy_premium_label_is_not_a_navigation_route(self):
        xml = '<hierarchy><node content-desc="Premium" clickable="false" enabled="true" /></hierarchy>'
        with self.assertRaises(ValueError):
            resolve_premium_entry(xml)

    def test_hidden_legacy_premium_tab_is_not_a_navigation_route(self):
        xml = '<hierarchy><node content-desc="Premium" clickable="true" enabled="true" visible-to-user="false" /></hierarchy>'
        with self.assertRaises(ValueError):
            resolve_premium_entry(xml)

    def test_current_pro_category_label_requires_visible_clickable_parent(self):
        xml = '<hierarchy><node clickable="true" enabled="true"><node text="PRO" visible-to-user="true" /></node></hierarchy>'
        self.assertEqual(resolve_premium_category(xml), "PRO")

    def test_clickable_category_label_itself_is_a_valid_navigation_target(self):
        xml = '<hierarchy><node text="라이선스 및 프리미엄" visible-to-user="true" clickable="true" enabled="true" /></hierarchy>'
        self.assertEqual(resolve_premium_category(xml), "라이선스 및 프리미엄")

    def test_english_premium_category_label_requires_visible_clickable_parent(self):
        xml = '<hierarchy><node clickable="true" enabled="true"><node text="라이선스 및 Premium" visible-to-user="true" /></node></hierarchy>'
        self.assertEqual(resolve_premium_category(xml), "라이선스 및 Premium")

    def test_current_full_premium_category_wins_over_pro_feature_copy(self):
        xml = '<hierarchy><node text="PRO 전용 기능으로 분류" /><node clickable="true" enabled="true"><node text="라이선스 및 프리미엄" visible-to-user="true" /></node></hierarchy>'
        self.assertEqual(resolve_premium_category(xml), "라이선스 및 프리미엄")

    def test_korean_premium_category_label_requires_visible_clickable_parent(self):
        xml = '<hierarchy><node clickable="true" enabled="true"><node text="라이선스 및 프리미엄" visible-to-user="true" /></node></hierarchy>'
        self.assertEqual(resolve_premium_category(xml), "라이선스 및 프리미엄")

    def test_hidden_legacy_pro_feature_copy_is_not_a_category(self):
        xml = '<hierarchy><node text="PRO" visible-to-user="false" /><node text="PRO 전용 기능으로 분류" visible-to-user="true" /></hierarchy>'
        with self.assertRaises(ValueError):
            resolve_premium_category(xml)

    def test_visible_but_non_clickable_pro_feature_copy_is_not_a_category(self):
        xml = '<hierarchy><node text="PRO" visible-to-user="true" clickable="false" /></hierarchy>'
        with self.assertRaises(ValueError):
            resolve_premium_category(xml)

    def test_filtering_settings_category_is_supported(self):
        xml = '<hierarchy><node text="필터링" visible-to-user="true" /></hierarchy>'
        self.assertEqual(resolve_settings_item(xml, "필터링"), "필터링")

    def test_legacy_filter_management_label_is_supported_for_filtering_category(self):
        xml = '<hierarchy><node text="필터 관리" visible-to-user="true" /></hierarchy>'
        self.assertEqual(resolve_settings_item(xml, "필터링"), "필터 관리")

    def test_legacy_filter_rules_label_is_supported_for_filtering_category(self):
        xml = '<hierarchy><node content-desc="필터 규칙" visible-to-user="true" /></hierarchy>'
        self.assertEqual(resolve_settings_item(xml, "필터링"), "필터 규칙")

    def test_current_app_exclusion_settings_label_is_supported(self):
        xml = '<hierarchy><node text="앱 제외 관리" visible-to-user="true" /></hierarchy>'
        self.assertEqual(resolve_settings_item(xml, "앱 제외 관리"), "앱 제외 관리")

    def test_legacy_app_exclusion_settings_label_is_supported(self):
        xml = '<hierarchy><node text="앱 제외" visible-to-user="true" /></hierarchy>'
        self.assertEqual(resolve_settings_item(xml, "앱 제외 관리"), "앱 제외")

    def test_legacy_filter_settings_label_is_supported(self):
        xml = '<hierarchy><node content-desc="필터 규칙" visible-to-user="true" /></hierarchy>'
        self.assertEqual(resolve_settings_item(xml, "필터 관리"), "필터 규칙")

    def test_missing_filtering_settings_item_fails_closed(self):
        with self.assertRaises(ValueError):
            resolve_settings_item('<hierarchy><node text="일반" /></hierarchy>', "필터링")

    def test_missing_settings_item_fails_closed(self):
        with self.assertRaises(ValueError):
            resolve_settings_item('<hierarchy><node text="일반" /></hierarchy>', "앱 제외 관리")

    def test_missing_navigation_fails_closed(self):
        with self.assertRaises(ValueError):
            resolve_premium_entry('<hierarchy><node content-desc="홈" /></hierarchy>')

    def test_missing_settings_category_fails_closed(self):
        with self.assertRaises(ValueError):
            resolve_premium_category('<hierarchy><node text="일반" /></hierarchy>')



class PrimaryNavigationCompatibilityTests(unittest.TestCase):
    def test_redesigned_five_destination_navigation_is_detected(self):
        xml = '<hierarchy>' + ''.join(
            f'<node class="android.widget.LinearLayout" content-desc="{label}" clickable="true" enabled="true" />'
            for label in ("홈", "보호", "앱 제외", "활동", "설정")
        ) + '</hierarchy>'
        self.assertEqual(resolve_primary_navigation(xml), "redesigned")

    def test_legacy_english_premium_navigation_is_detected(self):
        xml = '<hierarchy>' + ''.join(
            f'<node class="android.widget.LinearLayout" content-desc="{label}" clickable="true" enabled="true" />'
            for label in ("홈", "보호", "활동", "Premium", "전체 메뉴")
        ) + '</hierarchy>'
        self.assertEqual(resolve_primary_navigation(xml), "legacy:Premium")

    def test_legacy_korean_premium_navigation_is_detected(self):
        xml = '<hierarchy>' + ''.join(
            f'<node class="android.widget.LinearLayout" content-desc="{label}" clickable="true" enabled="true" />'
            for label in ("홈", "보호", "활동", "프리미엄", "전체 메뉴")
        ) + '</hierarchy>'
        self.assertEqual(resolve_primary_navigation(xml), "legacy:프리미엄")

    def test_incomplete_navigation_is_rejected(self):
        xml = '<hierarchy><node class="android.widget.LinearLayout" content-desc="홈" clickable="true" enabled="true" /></hierarchy>'
        with self.assertRaises(ValueError):
            resolve_primary_navigation(xml)


class DialogDismissCompatibilityTests(unittest.TestCase):
    def test_confirmation_button_is_supported(self):
        xml = '<hierarchy><node class="android.widget.Button" text="확인" clickable="true" enabled="true" visible-to-user="true" /></hierarchy>'
        self.assertEqual(resolve_dialog_dismiss_label(xml), "확인")

    def test_close_button_is_supported_when_dialog_uses_close_label(self):
        xml = '<hierarchy><node class="android.widget.Button" text="닫기" clickable="true" enabled="true" visible-to-user="true" /></hierarchy>'
        self.assertEqual(resolve_dialog_dismiss_label(xml), "닫기")

    def test_hidden_or_disabled_dismiss_button_is_rejected(self):
        for xml in (
            '<hierarchy><node class="android.widget.Button" text="닫기" clickable="true" enabled="false" visible-to-user="true" /></hierarchy>',
            '<hierarchy><node class="android.widget.Button" text="닫기" clickable="true" enabled="true" visible-to-user="false" /></hierarchy>',
        ):
            with self.subTest(xml=xml), self.assertRaises(ValueError):
                resolve_dialog_dismiss_label(xml)

    def test_missing_dismiss_button_fails_closed(self):
        with self.assertRaises(ValueError):
            resolve_dialog_dismiss_label('<hierarchy><node text="닫기" clickable="false" /></hierarchy>')


if __name__ == "__main__":
    unittest.main()
