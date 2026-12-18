// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import java.net.InetAddress
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DohDnsTest {
    private val a = InetAddress.getByName("1.2.3.4")
    private val b = InetAddress.getByName("5.6.7.8")

    @Test fun systemResultWinsAndDohIsNotCalled() {
        var dohCalls = 0
        val dns = DohDns(system = { listOf(a) }, doh = { dohCalls++; listOf(b) }, clock = { 1000L })
        assertEquals(listOf(a), dns.lookup("api.example.test"))
        assertEquals(0, dohCalls)
    }

    @Test fun systemFailureFallsBackToDohAndCachesResult() {
        var systemCalls = 0
        var dohCalls = 0
        val dns = DohDns(
            system = { systemCalls++; throw UnknownHostException("blocked") },
            doh = { dohCalls++; listOf(b) },
            clock = { 1000L },
        )
        assertEquals(listOf(b), dns.lookup("api.example.test"))
        assertEquals(listOf(b), dns.lookup("api.example.test"))
        assertEquals(1, systemCalls)
        assertEquals(1, dohCalls)
    }

    @Test fun bothFailuresThrowUnknownHostAndAreNotCached() {
        var calls = 0
        val dns = DohDns(
            system = { calls++; throw UnknownHostException("blocked") },
            doh = { calls++; emptyList() },
            clock = { 1000L },
        )
        repeat(2) {
            try {
                dns.lookup("api.example.test")
                fail("expected UnknownHostException")
            } catch (_: UnknownHostException) {
            }
        }
        assertEquals(4, calls)
    }

    @Test fun ipLiteralsAndLocalhostBypassDoh() {
        var dohCalls = 0
        val dns = DohDns(system = { listOf(a) }, doh = { dohCalls++; listOf(b) })
        dns.lookup("127.0.0.1")
        assertEquals(0, dohCalls)
    }

    @Test fun parsesDohPubAnswerAndIgnoresOtherTypes() {
        val raw = """{"Status":0,"Answer":[
            {"name":"api.example.test","type":5,"TTL":60,"data":"cname.example.test."},
            {"name":"api.example.test","type":1,"TTL":60,"data":"1.2.3.4"},
            {"name":"api.example.test","type":28,"TTL":60,"data":"2001:db8::1"}
        ]}"""
        val parsed = DohDns.parseDohJson(raw)
        assertEquals(2, parsed.size)
        assertEquals("1.2.3.4", parsed[0].hostAddress)
        assertEquals("2001:db8:0:0:0:0:0:1", parsed[1].hostAddress)
    }

    @Test fun dohQueriesBothAAndAaaaRecords() {
        val urls = DohDns.dohQueryUrls("doh.pub")
        assertEquals(2, urls.size)
        assertTrue(urls[0].endsWith("&type=A"))
        assertTrue(urls[1].endsWith("&type=AAAA"))
    }

    @Test fun fixedIpSeedsTakeOverWhenSystemAndDohBothFail() {
        var dohCalls = 0
        val dns = DohDns(
            system = { throw UnknownHostException("blocked") },
            doh = { dohCalls++; emptyList() },
            clock = { 1000L },
        )
        val result = dns.lookup("github.com")
        assertTrue(result.any { it.hostAddress == "140.82.112.3" })
        assertTrue(DohDns.seedAddresses("doh.pub").any { it.hostAddress == "1.12.12.12" })
        // 命中种子缓存后不再重复走 DoH。
        dns.lookup("github.com")
        assertEquals(1, dohCalls)
    }
}
