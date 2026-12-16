package com.guardian.adblock

import org.junit.Assert.*
import org.junit.Test

class DnsQueryPolicyTest {
    private fun query(domain: String): ByteArray = DnsProbe.buildQuery(domain)

    @Test fun blockedDomainReturnsNxdomainWithoutCallingUpstream() {
        DomainFilter.loadRules(listOf("block=ads.example"))
        var calls = 0
        val result = DnsQueryPolicy.resolve(query("sub.ads.example")) { calls++; null }
        assertNotNull(result)
        assertEquals("sub.ads.example", result!!.domain)
        assertTrue(result.blocked)
        assertFalse(result.forwarded)
        assertEquals(0, calls)
        assertEquals(3, result.response[3].toInt() and 0x0f)
    }

    @Test fun explicitAllowRuleOverridesOrdinaryBlockForDomainAndChildren() {
        DomainFilter.loadRules(listOf(
            "block=ads.example",
            "allow=trusted.ads.example"
        ))
        var calls = 0
        val result = DnsQueryPolicy.resolve(query("cdn.trusted.ads.example")) {
            calls++
            DomainFilter.makeServfail(it)
        }
        assertNotNull(result)
        assertFalse(result!!.blocked)
        assertTrue(result.forwarded)
        assertEquals(1, calls)
    }

    @Test fun importantBlockOverridesAllowRule() {
        DomainFilter.loadRules(listOf(
            "allow=trusted.ads.example",
            "block-important=trusted.ads.example"
        ))
        var calls = 0
        val result = DnsQueryPolicy.resolve(query("trusted.ads.example")) { calls++; null }
        assertNotNull(result)
        assertTrue(result!!.blocked)
        assertEquals(0, calls)
    }

    @Test fun upstreamNullReturnsServfailAndMarksFailure() {
        DomainFilter.loadRules(listOf("block=ads.example"))
        val result = DnsQueryPolicy.resolve(query("news.example")) { null }
        assertNotNull(result)
        assertFalse(result!!.blocked)
        assertFalse(result.forwarded)
        assertEquals(2, result.response[3].toInt() and 0x0f)
    }

    @Test fun upstreamExceptionReturnsServfailWithoutEscapingPacketHandler() {
        DomainFilter.loadRules(listOf("block=ads.example"))
        val result = DnsQueryPolicy.resolve(query("news.example")) {
            throw IllegalStateException("simulated upstream failure")
        }
        assertNotNull(result)
        assertFalse(result!!.blocked)
        assertFalse(result.forwarded)
        assertEquals(2, result.response[3].toInt() and 0x0f)
    }

    @Test fun validUpstreamResponseIsForwarded() {
        DomainFilter.loadRules(listOf("block=ads.example"))
        val request = query("news.example")
        val expected = successfulAResponse(request)
        val result = DnsQueryPolicy.resolve(request) { expected }
        assertNotNull(result)
        assertTrue(result!!.forwarded)
        assertArrayEquals(expected, result.response)
    }

    @Test fun upstreamServfailIsNotMarkedForwardedAndReturnsLocalServfail() {
        DomainFilter.loadRules(listOf("block=ads.example"))
        val request = query("news.example")
        val upstreamServfail = DomainFilter.makeServfail(request)!!
        val result = DnsQueryPolicy.resolve(request) { upstreamServfail }
        assertNotNull(result)
        assertFalse(result!!.forwarded)
        assertEquals(2, DnsUpstreamProbe.responseCode(result.response))
    }

    private fun successfulAResponse(request: ByteArray): ByteArray {
        val response = request.copyOf(request.size + 16)
        response[2] = 0x81.toByte()
        response[3] = 0x80.toByte()
        response[6] = 0
        response[7] = 1
        response[8] = 0
        response[9] = 0
        response[10] = 0
        response[11] = 0
        val answer = byteArrayOf(
            0xc0.toByte(), 0x0c, // name pointer to the question
            0x00, 0x01,           // A
            0x00, 0x01,           // IN
            0x00, 0x00, 0x00, 0x3c, // TTL 60
            0x00, 0x04,           // RDLENGTH 4
            0x5d, 0xb8.toByte(), 0xd8.toByte(), 0x22 // 93.184.216.34
        )
        return response.copyOf(request.size + answer.size).also {
            answer.copyInto(it, request.size)
        }
    }

    @Test fun mismatchedUpstreamTransactionReturnsServfailInsteadOfForwarding() {
        DomainFilter.loadRules(listOf("block=ads.example"))
        val request = query("news.example")
        val mismatched = DomainFilter.makeServfail(request)!!.also {
            it[1] = (it[1].toInt() xor 0x01).toByte()
        }
        val result = DnsQueryPolicy.resolve(request) { mismatched }
        assertNotNull(result)
        assertFalse(result!!.forwarded)
        assertEquals(2, result.response[3].toInt() and 0x0f)
        assertEquals(request[1].toInt() and 0xff, result.response[1].toInt() and 0xff)
    }

    @Test fun truncatedUpstreamUdpReplyIsNotForwardedAsFinalAnswer() {
        DomainFilter.loadRules(listOf("block=ads.example"))
        val request = query("news.example")
        val truncated = DomainFilter.makeServfail(request)!!.also {
            it[2] = (it[2].toInt() or 0x02).toByte()
        }
        val result = DnsQueryPolicy.resolve(request) { truncated }
        assertNotNull(result)
        assertFalse(result!!.forwarded)
        assertEquals(2, result.response[3].toInt() and 0x0f)
        assertEquals(0, result.response[2].toInt() and 0x02)
    }

    @Test fun malformedQueryIsRejectedWithoutCallingUpstream() {
        DomainFilter.loadRules(listOf("block=ads.example"))
        var calls = 0
        assertNull(DnsQueryPolicy.resolve(byteArrayOf(1, 2, 3)) { calls++; null })
        assertEquals(0, calls)
    }
}
