package com.example.armineordermodule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EpcBarcodeGroupingTest {

    @Test
    fun acceptsTurkishProductEpc() {
        val epc = "868472656594800000000400"
        assertTrue(EpcBarcodeGrouping.isProductEpc(epc))
        assertEquals("8684726565948", EpcBarcodeGrouping.extractProductBarcode(epc))
    }

    @Test
    fun acceptsForeignProductEpcWithoutCountryPrefixCheck() {
        // Almanya (40...) ve Italya (80...) onekli barkodlar
        assertTrue(EpcBarcodeGrouping.isProductEpc("400638133393200000000001"))
        assertEquals("8001234567890",
            EpcBarcodeGrouping.extractProductBarcode("800123456789000000000007"))
    }

    @Test
    fun rejectsUnencodedFactoryTag() {
        val epc = "E28068940000501234567890"
        assertFalse(EpcBarcodeGrouping.isProductEpc(epc))
        assertNull(EpcBarcodeGrouping.extractProductBarcode(epc))
    }

    @Test
    fun rejectsWrongLengthOrNonDigits() {
        assertFalse(EpcBarcodeGrouping.isProductEpc("86847265659480000000040"))   // 23 hane
        assertFalse(EpcBarcodeGrouping.isProductEpc("8684726565948000000004000")) // 25 hane
        assertFalse(EpcBarcodeGrouping.isProductEpc("8684726565948000000004A0"))
        assertFalse(EpcBarcodeGrouping.isProductEpc(""))
        assertFalse(EpcBarcodeGrouping.isProductEpc(null))
    }

    @Test
    fun countingUsesSameRuleAndTrims() {
        assertTrue(RfidHandheldCountingLocation.isCountableEpc(" 400638133393200000000001 "))
        assertFalse(RfidHandheldCountingLocation.isCountableEpc("E28068940000501234567890"))
    }
}
