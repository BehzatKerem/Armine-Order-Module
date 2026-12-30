package com.example.armineordermodule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlineOrderLogicTest {

    private fun line(barcode: String, item: String, qty: Int, stock: Double?) = OfflineOrderLine().apply {
        this.barcode = barcode
        itemCode = item
        colorCode = "001"
        itemDim1Code = "90"
        this.qty = qty
        availableQty = stock
    }

    @Test
    fun barcodesOfSameProductShareStock() {
        val lines = listOf(line("1", "A", 2, 3.0), line("2", "a", 2, 3.0), line("3", "B", 3, 3.0))
        assertEquals(setOf(lines[0].variantKey()), OfflineOrderLineAdapter.findOverStock(lines))
        assertNotEquals(lines[0].variantKey(), lines[2].variantKey())
    }

    @Test
    fun offlineLinesHaveNoStockLimit() {
        assertTrue(OfflineOrderLineAdapter.findOverStock(listOf(line("1", "A", 500, null))).isEmpty())
    }

    @Test
    fun stockIsWrittenWithoutTrailingZero() {
        assertEquals("12", OfflineOrderLineAdapter.formatStock(12.0))
        assertEquals("-2", OfflineOrderLineAdapter.formatStock(-2.0))
        assertEquals("2.5", OfflineOrderLineAdapter.formatStock(2.5))
    }
}
