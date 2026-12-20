package com.mca.rho

import org.junit.Assert.*
import org.junit.Test
import java.time.YearMonth

class CardDataTest {
    @Test fun validatesVariableLengthPanAndExpiry() {
        assertTrue(CardValidation.validNumber("4111 1111 1111 1111"))
        assertTrue(CardValidation.validNumber("378282246310005"))
        assertTrue(CardValidation.validNumber("4000000000000000006"))
        assertFalse(CardValidation.validNumber("4111111111111112"))
        assertFalse(CardValidation.validNumber("0000000000000000"))
        assertFalse(CardValidation.validNumber("411111111111111a"))
        val now = YearMonth.of(2026, 11)
        assertTrue(CardValidation.validExpiry("11", "26", now))
        assertTrue(CardValidation.validExpiry("12", "2026", now))
        assertFalse(CardValidation.validExpiry("10", "26", now))
        assertFalse(CardValidation.validExpiry("13", "30", now))
        assertFalse(CardValidation.validExpiry("01", "2025", now))
    }

    @Test fun extractsOnlyCardNumberAndExpiryFromPhotoText() {
        val result = CardTextParser.parse("MY BANK\n4111 1111 1111 1111\nVALID THRU 12/29\nCVV 123\nA SAMPLE")
        assertEquals(CardScan("4111111111111111", "12", "29"), result)
        assertEquals("", CardTextParser.parse("Receipt 1234\nCVV 123").number)
        assertEquals(CardScan("378282246310005", "01", "30"), CardTextParser.parse("3782 822463 10005\n01 / 2030"))
        assertEquals("4111111111111111", CardTextParser.parse("4111 1111 1111 1111 12/29").number)
    }

    @Test fun infersNetworksIncludingMastercardNewRange() {
        assertEquals("Visa", CardValidation.network("4111111111111111"))
        assertEquals("Mastercard", CardValidation.network("2221000000000009"))
        assertEquals("American Express", CardValidation.network("378282246310005"))
        assertEquals("Other", CardValidation.network("6011111111111117"))
    }
}
