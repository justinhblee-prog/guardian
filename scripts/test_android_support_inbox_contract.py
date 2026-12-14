from pathlib import Path
import unittest

SOURCE = Path("android/app/src/main/java/com/guardian/adblock/MainActivity.kt").read_text(encoding="utf-8")


class AndroidSupportInboxContractTest(unittest.TestCase):
    def test_empty_inbox_has_explanation_and_direct_submission_action(self):
        self.assertIn('text("아직 접수한 문의가 없습니다."', SOURCE)
        self.assertIn('.setPositiveButton("문의 작성하기") { _, _ -> showSupportSubmitDialog() }', SOURCE)

    def test_conversation_displays_customer_question_and_guardian_reply_separately(self):
        self.assertIn('addConversationCard("내가 보낸 질문", ticket.optString("message")', SOURCE)
        self.assertIn('"Guardian 고객지원 답변"', SOURCE)
        self.assertIn('ticket.optString("admin_reply")', SOURCE)

    def test_unanswered_ticket_explains_where_reply_will_appear(self):
        self.assertIn("아직 답변이 등록되지 않았습니다.", SOURCE)
        self.assertIn("이 화면에서 질문 아래에 확인하실 수 있습니다.", SOURCE)

    def test_customer_can_refresh_reply_without_reentering_credentials(self):
        self.assertIn('.setNeutralButton("새로고침") { _, _ -> showSupportTicketConversation(receipt) }', SOURCE)
        self.assertIn("SupportTicketStore.all(this)", SOURCE)
        self.assertIn("LicenseApiClient.lookupSupportTicket(this@MainActivity, receipt.ticketRef, receipt.accessToken)", SOURCE)


if __name__ == "__main__":
    unittest.main()
