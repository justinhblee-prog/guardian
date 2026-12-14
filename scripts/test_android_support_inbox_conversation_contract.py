from pathlib import Path
import unittest


ROOT = Path(__file__).resolve().parents[1]
MAIN_ACTIVITY = ROOT / "android/app/src/main/java/com/guardian/adblock/MainActivity.kt"


class AndroidSupportInboxConversationContractTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = MAIN_ACTIVITY.read_text(encoding="utf-8")
        cls.lookup = cls.source.split("private fun showSupportLookupDialog()", 1)[1].split(
            "private fun defaultTlsHostForDns", 1
        )[0]

    def test_empty_inbox_offers_to_start_a_new_inquiry(self):
        self.assertIn("아직 접수한 문의가 없습니다.", self.lookup)
        self.assertIn("문의 작성하기", self.lookup)
        self.assertIn("showSupportSubmitDialog()", self.lookup)

    def test_inbox_lists_human_readable_subjects_and_fetches_missing_titles(self):
        self.assertIn("SupportTicketStore.all(this)", self.lookup)
        self.assertIn("receipt.subject.isNotBlank()", self.lookup)
        self.assertIn("LicenseApiClient.lookupSupportTicket", self.lookup)
        self.assertIn("SupportTicketStore.updateSubject", self.lookup)
        self.assertIn("titledReceipts.map { it.subject", self.lookup)

    def test_conversation_displays_customer_question_and_admin_reply(self):
        self.assertIn("private fun showSupportTicketConversation", self.lookup)
        self.assertIn('addConversationCard("내가 보낸 질문"', self.lookup)
        self.assertIn('"Guardian 고객지원 답변"', self.lookup)
        self.assertIn("ticket.optString(\"message\")", self.lookup)
        self.assertIn("ticket.optString(\"admin_reply\")", self.lookup)

    def test_status_and_reply_pending_state_are_visible(self):
        for label in ("접수 완료", "답변 준비 중", "답변 완료", "문의 종료"):
            with self.subTest(label=label):
                self.assertIn(label, self.lookup)
        self.assertIn("아직 답변이 등록되지 않았습니다.", self.lookup)

    def test_user_can_refresh_conversation_and_remove_local_receipt(self):
        self.assertIn('setNeutralButton("새로고침")', self.lookup)
        self.assertIn('setNegativeButton("목록에서 삭제")', self.lookup)
        self.assertIn("SupportTicketStore.remove", self.lookup)

    def test_lookup_credentials_are_not_shown_in_the_conversation(self):
        self.assertIn("receipt.accessToken", self.lookup)  # Sent only to the authenticated lookup API.
        self.assertNotIn("조회 코드:", self.lookup)
    def test_emulator_lookup_accepts_the_new_empty_inbox_and_close_action(self):
        script = (ROOT / "scripts/verify_android_vpn_emulator.sh").read_text(encoding="utf-8")
        self.assertIn("아직 접수한 문의가 없습니다", script)
        self.assertIn("이 기기에 저장된 문의가 없습니다", script)
        self.assertIn('tap_text "닫기"', script)


    def test_inquiry_inbox_rows_have_a_dedicated_right_chevron(self):
        self.assertIn('text("▸", PremiumLicenseManagementUiPolicy.TRIANGLE_TEXT_SP, accent, true)', self.lookup)
        self.assertIn('.setAdapter(adapter)', self.lookup)
        self.assertIn('contentDescription = "문의 내용 열기"', self.lookup)
        self.assertIn('LinearLayout.LayoutParams(dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP), dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP))', self.lookup)

    def test_faq_and_inquiry_chevrons_share_the_compact_unboxed_settings_policy(self):
        faq = self.source.split("private fun showSupportFaq()", 1)[1].split(
            "private fun showSupportSubmitDialog()", 1
        )[0]
        self.assertIn('text(label, PremiumLicenseManagementUiPolicy.TRIANGLE_TEXT_SP, faqArrow, true)', faq)
        self.assertIn('background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)', faq)
        self.assertIn('dp(PremiumLicenseManagementUiPolicy.TRIANGLE_SIZE_DP)', faq)
        self.assertNotIn('intArrayOf(Color.rgb(65, 205, 244)', faq)


if __name__ == "__main__":
    unittest.main()

