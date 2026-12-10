package com.voluene.monobrowser.handoff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NsdRecordsTest {
    private val id = "0123456789abcdef0123456789abcdef"

    private fun attrs(v: String? = "1", id: String? = this.id, pair: String? = "0", cb: String? = null): Map<String, ByteArray?> = buildMap {
        cb?.let { put("cb", it.toByteArray()) }
        v?.let { put("v", it.toByteArray()) }
        id?.let { put("id", it.toByteArray()) }
        pair?.let { put("pair", it.toByteArray()) }
    }

    @Test fun theServiceIsNamedAfterTheStartOfTheId() {
        assertEquals("mb-0123456789ab", NsdRecords.serviceName(id))
    }

    @Test fun theTxtRecordCarriesVersionIdAndPairingFlag() {
        assertEquals(mapOf("v" to "1", "id" to id, "pair" to "0"), NsdRecords.txt(id, false))
        assertEquals("1", NsdRecords.txt(id, true)["pair"])
        assertTrue("the device name is never advertised", "name" !in NsdRecords.txt(id, true))
    }

    @Test fun aWellFormedServiceIsAccepted() {
        val service = NsdRecords.parse(attrs(pair = "1"), listOf("192.168.1.20"), 40123)!!
        assertEquals(DiscoveredService(id, listOf("192.168.1.20"), 40123, true), service)
    }

    @Test fun badRecordsAreIgnored() {
        val host = listOf("192.168.1.20")
        assertNull(NsdRecords.parse(attrs(v = "2"), host, 40123))
        assertNull(NsdRecords.parse(attrs(v = null), host, 40123))
        assertNull(NsdRecords.parse(attrs(id = "short"), host, 40123))
        assertNull(NsdRecords.parse(attrs(id = null), host, 40123))
        assertNull(NsdRecords.parse(attrs(id = id.uppercase()), host, 40123))
        assertNull(NsdRecords.parse(attrs(pair = "2"), host, 40123))
        assertNull(NsdRecords.parse(attrs(pair = null), host, 40123))
        assertNull(NsdRecords.parse(attrs(), host, 0))
        assertNull(NsdRecords.parse(attrs(), host, 70000))
    }

    @Test fun onlyUsableAddressesCountAndIpv4ComesFirst() {
        val hosts = listOf("fe80::1%wlan0", "fd00::7", "127.0.0.1", "239.1.1.1", "192.168.1.20", "192.168.1.20", "10.0.0.2")
        val service = NsdRecords.parse(attrs(), hosts, 5000)!!
        assertEquals(listOf("192.168.1.20", "10.0.0.2", "fd00::7"), service.addrs)
        assertNull(NsdRecords.parse(attrs(), listOf("127.0.0.1", "239.1.1.1", "0.0.0.0", "fe80::1"), 5000))
        assertNull(NsdRecords.parse(attrs(), emptyList(), 5000))
    }

    @Test fun atMostFourAddressesAreKept() {
        val hosts = (1..9).map { "192.168.1.$it" }
        assertEquals(4, NsdRecords.parse(attrs(), hosts, 5000)!!.addrs.size)
    }

    @Test fun theCallbackTagIsPublishedOnlyWhenPresent() {
        val tag = "8332f7143f30cf1a"
        assertEquals(mapOf("v" to "1", "id" to id, "pair" to "0", "cb" to tag), NsdRecords.txt(id, false, tag))
        assertTrue("cb" !in NsdRecords.txt(id, false))
        assertTrue("cb" !in NsdRecords.txt(id, false, null))
        assertTrue("cb" !in NsdRecords.txt(id, false, ""))
    }

    @Test fun theCallbackTagIsParsedOnlyAsSixteenLowercaseHexCharacters() {
        val host = listOf("192.168.1.20")
        assertEquals("8332f7143f30cf1a", NsdRecords.parse(attrs(cb = "8332f7143f30cf1a"), host, 5000)!!.callback)
        assertNull(NsdRecords.parse(attrs(), host, 5000)!!.callback)
        assertNull(NsdRecords.parse(attrs(cb = ""), host, 5000)!!.callback)
        assertNull(NsdRecords.parse(attrs(cb = "8332f7143f30cf1"), host, 5000)!!.callback)
        assertNull(NsdRecords.parse(attrs(cb = "8332f7143f30cf1a0"), host, 5000)!!.callback)
        assertNull(NsdRecords.parse(attrs(cb = "8332F7143F30CF1A"), host, 5000)!!.callback)
        assertNull(NsdRecords.parse(attrs(cb = "8332f7143f30cf1g"), host, 5000)!!.callback)
        // a bad cb never invalidates the service itself
        assertEquals(DiscoveredService(id, host, 5000, false, null), NsdRecords.parse(attrs(cb = "zz"), host, 5000))
    }
}
