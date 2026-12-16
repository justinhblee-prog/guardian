package com.guardian.adblock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class DnsResponseCacheTest {
    private fun query(domain: String, id: Int = 0x1234, qtype: Int = 1, qclass: Int = 1): ByteArray {
        val query = DnsProbe.buildQuery(domain)
        query[0] = (id ushr 8).toByte()
        query[1] = id.toByte()
        query[query.size - 4] = (qtype ushr 8).toByte()
        query[query.size - 3] = qtype.toByte()
        query[query.size - 2] = (qclass ushr 8).toByte()
        query[query.size - 1] = qclass.toByte()
        return query
    }

    private fun successfulResponse(request: ByteArray, ttl: Int = 60, rcode: Int = 0): ByteArray {
        val answer = byteArrayOf(
            0xc0.toByte(), 0x0c, // name pointer to the question
            0x00, 0x01,           // A
            0x00, 0x01,           // IN
            (ttl ushr 24).toByte(), (ttl ushr 16).toByte(),
            (ttl ushr 8).toByte(), ttl.toByte(),
            0x00, 0x04,           // RDLENGTH 4
            0x5d, 0xb8.toByte(), 0xd8.toByte(), 0x22 // 93.184.216.34
        )
        val response = request.copyOf(request.size + answer.size)
        response[2] = 0x81.toByte()
        response[3] = (0x80 or rcode).toByte()
        response[6] = 0; response[7] = 1
        response[8] = 0; response[9] = 0
        response[10] = 0; response[11] = 0
        answer.copyInto(response, request.size)
        return response
    }

    private fun nxdomainWithAuthority(request: ByteArray, ttl: Int = 30): ByteArray {
        val soa = byteArrayOf(
            0xc0.toByte(), 0x0c, // MNAME
            0xc0.toByte(), 0x0c, // RNAME
            0, 0, 0, 1, 0, 0, 0, 2, 0, 0, 0, 3, 0, 0, 0, 4, 0, 0, 0, 5
        )
        val record = ByteArray(12 + soa.size)
        record[0] = 0xc0.toByte(); record[1] = 0x0c
        record[2] = 0; record[3] = 6 // SOA
        record[4] = 0; record[5] = 1 // IN
        record[6] = (ttl ushr 24).toByte(); record[7] = (ttl ushr 16).toByte()
        record[8] = (ttl ushr 8).toByte(); record[9] = ttl.toByte()
        record[10] = 0; record[11] = soa.size.toByte()
        soa.copyInto(record, 12)
        val response = request.copyOf(request.size + record.size)
        response[2] = 0x81.toByte()
        response[3] = 0x83.toByte() // NXDOMAIN
        response[6] = 0; response[7] = 0
        response[8] = 0; response[9] = 1
        response[10] = 0; response[11] = 0
        record.copyInto(response, request.size)
        return response
    }

    @Test
    fun cacheHitReplacesTheTwoByteTransactionId() {
        val cache = DnsResponseCache()
        val stored = query("news.example", 0x1234)
        cache.put(stored, successfulResponse(stored, ttl = 60))
        val hit = cache.get(query("news.example", 0xabcd))
        assertNotNull(hit)
        assertEquals(0xab, hit!![0].toInt() and 0xff)
        assertEquals(0xcd, hit[1].toInt() and 0xff)
        assertTrue(DomainFilter.isMatchingResponse(query("news.example", 0xabcd), hit))
        assertEquals(1, cache.size())
    }

    @Test
    fun cacheHitDecrementsRecordTtlAndExpiresAtZero() {
        var now = 1_000L
        val cache = DnsResponseCache(maxEntries = 8, maxTtlSeconds = 300L, clock = { now })
        val stored = query("news.example", 0x1111)
        cache.put(stored, successfulResponse(stored, ttl = 60))
        now += 25_000L
        val hit = cache.get(query("news.example", 0x2222))
        assertNotNull(hit)
        val ttlOffset = stored.size + 6
        val ttl = ((hit!![ttlOffset].toInt() and 0xff) shl 24) or
            ((hit[ttlOffset + 1].toInt() and 0xff) shl 16) or
            ((hit[ttlOffset + 2].toInt() and 0xff) shl 8) or
            (hit[ttlOffset + 3].toInt() and 0xff)
        assertEquals(35, ttl)
        now += 35_000L
        assertNull(cache.get(query("news.example", 0x3333)))
        assertEquals(0, cache.size())
    }

    @Test
    fun clearDropsEveryCachedEntry() {
        val cache = DnsResponseCache()
        val request = query("news.example", 0x1234)
        cache.put(request, successfulResponse(request))
        assertNotNull(cache.get(request))
        cache.clear()
        assertNull(cache.get(request))
        assertEquals(0, cache.size())
    }

    @Test
    fun lruEvictionRemovesTheLeastRecentlyUsedEntry() {
        val cache = DnsResponseCache(maxEntries = 2, maxTtlSeconds = 300L)
        val a = query("a.example", 1)
        val b = query("b.example", 2)
        val c = query("c.example", 3)
        cache.put(a, successfulResponse(a))
        cache.put(b, successfulResponse(b))
        assertNotNull(cache.get(a))
        cache.put(c, successfulResponse(c))
        assertEquals(2, cache.size())
        assertNull(cache.get(b))
        assertNotNull(cache.get(a))
        assertNotNull(cache.get(c))
    }

    @Test
    fun cacheKeySeparatesQnameQtypeAndQclass() {
        val cache = DnsResponseCache()
        val a = query("example.com", 0x1111, qtype = 1, qclass = 1)
        cache.put(a, successfulResponse(a, ttl = 60))
        assertNull(cache.get(query("example.com", 0x2222, qtype = 28, qclass = 1)))
        assertNull(cache.get(query("example.com", 0x3333, qtype = 1, qclass = 3)))
        assertNull(cache.get(query("other.example", 0x4444, qtype = 1, qclass = 1)))
        assertNotNull(cache.get(query("EXAMPLE.com", 0x5555, qtype = 1, qclass = 1)))
        assertEquals(1, cache.size())
    }

    @Test
    fun servfailAndRefusedResponsesAreNeverCached() {
        val cache = DnsResponseCache()
        val request = query("news.example", 0x1234)
        cache.put(request, successfulResponse(request, rcode = 2))
        cache.put(request, successfulResponse(request, rcode = 5))
        assertEquals(0, cache.size())
        assertNull(cache.get(request))
    }

    @Test
    fun nxdomainWithAuthorityTtlIsCachedUntilItsTtlExpires() {
        var now = 5_000L
        val cache = DnsResponseCache(maxEntries = 8, maxTtlSeconds = 300L, clock = { now })
        val request = query("missing.example", 0x1234)
        cache.put(request, nxdomainWithAuthority(request, ttl = 30))
        val hit = cache.get(query("missing.example", 0x9999))
        assertNotNull(hit)
        assertEquals(3, hit!![3].toInt() and 0x0f)
        assertEquals(0x99, hit[0].toInt() and 0xff)
        now += 30_000L
        assertNull(cache.get(query("missing.example", 0x9999)))
    }

    @Test
    fun policyCachesForwardedAnswerAndReusesItWithTheNewTransactionId() {
        DomainFilter.loadRules(listOf("block=ads.example"))
        val cache = DnsResponseCache()
        var upstreamCalls = 0
        val first = query("news.example", 0x1234)
        val firstResult = DnsQueryPolicy.resolve(first, cache) {
            upstreamCalls++
            successfulResponse(it, ttl = 60)
        }
        assertNotNull(firstResult)
        assertTrue(firstResult!!.forwarded)
        assertEquals(1, upstreamCalls)

        val second = query("news.example", 0xbeef)
        val secondResult = DnsQueryPolicy.resolve(second, cache) {
            upstreamCalls++
            error("cached answer should not reach the upstream")
        }
        assertNotNull(secondResult)
        assertTrue(secondResult!!.forwarded)
        assertFalse(secondResult.blocked)
        assertEquals("news.example", secondResult.domain)
        assertEquals(1, upstreamCalls)
        assertEquals(0xbe, secondResult.response[0].toInt() and 0xff)
        assertEquals(0xef, secondResult.response[1].toInt() and 0xff)
        assertTrue(DomainFilter.isMatchingResponse(second, secondResult.response))
    }

    @Test
    fun expiredEntryAndReloadInvalidationFallBackToUpstream() {
        DomainFilter.loadRules(listOf("block=ads.example"))
        var now = 10_000L
        val cache = DnsResponseCache(maxEntries = 8, maxTtlSeconds = 300L, clock = { now })
        var upstreamCalls = 0
        val request = query("news.example", 0x2222)
        DnsQueryPolicy.resolve(request, cache) {
            upstreamCalls++
            successfulResponse(it, ttl = 30)
        }
        now += 29_000L
        DnsQueryPolicy.resolve(request, cache) {
            upstreamCalls++
            successfulResponse(it, ttl = 30)
        }
        assertEquals(1, upstreamCalls)

        now += 2_000L // now past the 30s TTL
        DnsQueryPolicy.resolve(request, cache) {
            upstreamCalls++
            successfulResponse(it, ttl = 30)
        }
        assertEquals(2, upstreamCalls)

        // ACTION_RELOAD_RULES clears the cache immediately.
        cache.clear()
        DnsQueryPolicy.resolve(request, cache) {
            upstreamCalls++
            successfulResponse(it, ttl = 30)
        }
        assertEquals(3, upstreamCalls)
    }

    @Test
    fun blockedDomainsAndResolverErrorsNeverReachTheCache() {
        DomainFilter.loadRules(listOf("block=ads.example"))
        val cache = DnsResponseCache()
        var upstreamCalls = 0
        val blocked = DnsQueryPolicy.resolve(query("cdn.ads.example", 0x1111), cache) {
            upstreamCalls++
            successfulResponse(it)
        }
        assertNotNull(blocked)
        assertTrue(blocked!!.blocked)
        assertFalse(blocked.forwarded)
        assertEquals(0, upstreamCalls)
        assertEquals(0, cache.size())

        val failed = DnsQueryPolicy.resolve(query("news.example", 0x2222), cache) {
            upstreamCalls++
            successfulResponse(it, rcode = 2)
        }
        assertNotNull(failed)
        assertFalse(failed!!.forwarded)
        assertEquals(2, DnsUpstreamProbe.responseCode(failed.response))
        assertEquals(0, cache.size())

        val refused = DnsQueryPolicy.resolve(query("news.example", 0x3333), cache) {
            upstreamCalls++
            successfulResponse(it, rcode = 5)
        }
        assertNotNull(refused)
        assertFalse(refused!!.forwarded)
        assertEquals(0, cache.size())
        assertEquals(2, upstreamCalls)
    }

    @Test
    fun concurrentGetsPutsAndClearsAreThreadSafe() {
        DomainFilter.loadRules(listOf("block=ads.example"))
        val cache = DnsResponseCache(maxEntries = 64, maxTtlSeconds = 300L)
        val workers = 8
        val pool = Executors.newFixedThreadPool(workers)
        val start = CountDownLatch(1)
        val done = CountDownLatch(workers)
        val failure = AtomicReference<Throwable?>(null)
        for (worker in 0 until workers) {
            pool.execute {
                try {
                    start.await()
                    for (i in 0 until 300) {
                        val id = (worker * 1000 + i) and 0xffff
                        val domain = "host${(worker + i) % 16}.example"
                        val request = query(domain, id)
                        val hit = cache.get(request)
                        if (hit != null) {
                            if ((hit[0].toInt() and 0xff) != (id ushr 8) ||
                                (hit[1].toInt() and 0xff) != (id and 0xff)
                            ) {
                                throw AssertionError("cached transaction ID was not rewritten")
                            }
                            if (!DomainFilter.isMatchingResponse(request, hit)) {
                                throw AssertionError("cached response does not match its query")
                            }
                        } else {
                            cache.put(request, successfulResponse(request, ttl = 60))
                        }
                        if (worker == 0 && i % 50 == 0) cache.clear()
                    }
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                } finally {
                    done.countDown()
                }
            }
        }
        start.countDown()
        assertTrue(done.await(20, TimeUnit.SECONDS))
        pool.shutdownNow()
        failure.get()?.let { throw it }
    }
}
