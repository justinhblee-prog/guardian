package com.guardian.adblock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SupportTicketStoreTest {
    @Test
    fun acceptsServerIssuedTicketReferenceAndThirtyTwoByteBase64UrlToken() {
        assertTrue(
            SupportTicketStore.isValidReceipt(
                "GDN-0123456789AB",
                "A".repeat(43)
            )
        )
    }


    @Test
    fun receiptCarriesHumanReadableSubjectSeparatelyFromInternalReference() {
        val receipt = SupportTicketStore.Receipt(
            "GDN-0123456789AB",
            "A".repeat(43),
            "광고 차단 오류 문의"
        )
        assertTrue(receipt.subject == "광고 차단 오류 문의")
        assertTrue(receipt.ticketRef != receipt.subject)
    }

    @Test
    fun rejectsMalformedReferencesAndShortOrUnsafeTokens() {
        assertFalse(SupportTicketStore.isValidReceipt("GDN-123", "A".repeat(43)))
        assertFalse(SupportTicketStore.isValidReceipt("GDN-0123456789AB", "short"))
        assertFalse(SupportTicketStore.isValidReceipt("GDN-0123456789AB", "A".repeat(42) + "+"))
    }
}
