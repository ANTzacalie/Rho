package com.mca.rho

import org.junit.Assert.*
import org.junit.Test

class EmvReaderTest {
    @Test fun parsesNestedAndLongLengthTlv() {
        val nested = BerTlv.all("700A5A084111111111111111".hexBytes(), 0x5a)
        assertEquals("4111111111111111", nested.single().hex())
        val long = byteArrayOf(0x50, 0x81.toByte(), 0x80.toByte()) + ByteArray(128)
        assertEquals(128, BerTlv.all(long, 0x50).single().size)
    }

    @Test fun rejectsTruncatedOrIndefiniteTlv() {
        listOf("5A084111", "5A80", "9F", "5A82010001").forEach { malformed ->
            assertThrows(IllegalArgumentException::class.java) { BerTlv.parse(malformed.hexBytes()) }
        }
    }

    @Test fun extractsPanAndExpiryWithoutPersistingTrackData() {
        val result = EmvReader.extract(listOf("57134111111111111111D29122010000000000000F".hexBytes()))
        assertEquals(CardScan("4111111111111111", "12", "29"), result)
    }

    @Test fun validatesAflAndBuildsPdolOfRequestedLength() {
        assertEquals(listOf(Triple(2, 1, 3)), EmvReader.recordRanges("10010300".hexBytes()))
        assertThrows(IllegalArgumentException::class.java) { EmvReader.recordRanges("10030000".hexBytes()) }
        assertThrows(IllegalArgumentException::class.java) { EmvReader.recordRanges("11010300".hexBytes()) }
        val pdol = EmvReader.pdolData("9F66049F02069F3704".hexBytes())
        assertEquals(14, pdol.size)
        assertEquals("26000000", pdol.take(4).toByteArray().hex())
        assertEquals("000000000000", pdol.copyOfRange(4, 10).hex())
    }

    @Test fun followsDirectoryGpoAndAflUsingOnlyReadCommands() {
        val sent = mutableListOf<String>()
        val reader = EmvReader { request ->
            sent += request.hex()
            when (sent.size) {
                1 -> "4F07A00000000310109000".hexBytes()
                2 -> "6F009000".hexBytes()
                3 -> "80061234100101009000".hexBytes()
                4 -> "70105A0841111111111111115F24032912319000".hexBytes()
                else -> error("Unexpected APDU")
            }
        }
        assertEquals(CardScan("4111111111111111", "12", "29"), reader.read())
        assertEquals(listOf("A4", "A4", "A8", "B2"), sent.map { it.substring(2, 4) })
        assertEquals("00B2011400", sent.last())
    }

    @Test fun unsupportedCardReturnsFailureWithoutProbingRecords() {
        val sent = mutableListOf<String>()
        val reader = EmvReader { sent += it.hex(); "6A82".hexBytes() }
        assertThrows(java.io.IOException::class.java) { reader.read() }
        assertTrue(sent.all { it.substring(2, 4) == "A4" })
    }

    @Test fun handlesWrongLengthAndChainedResponses() {
        val sent = mutableListOf<String>()
        val reader = EmvReader { request ->
            sent += request.hex()
            when (sent.size) {
                1 -> "6C10".hexBytes()
                2 -> "4F076107".hexBytes()
                3 -> "A00000000310109000".hexBytes()
                4 -> "6F009000".hexBytes()
                5 -> "80061234100101009000".hexBytes()
                6 -> "70105A0841111111111111115F24032912319000".hexBytes()
                else -> error("Unexpected APDU")
            }
        }
        assertEquals("4111111111111111", reader.read().number)
        assertTrue(sent[1].endsWith("10"))
        assertEquals("00C0000007", sent[2])
    }

    @Test fun capsBrokenResponseChains() {
        var calls = 0
        val reader = EmvReader { calls++; "6101".hexBytes() }
        assertThrows(java.io.IOException::class.java) { reader.read() }
        assertTrue(calls <= 32)
    }
}
