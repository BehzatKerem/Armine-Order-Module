package com.example.armineordermodule

import org.junit.Assert.assertEquals
import org.junit.Test

class BarcodeTransferTest {

    @Test
    fun routeFallsBackToCodes() {
        val order = OfflineOrder().apply {
            warehouseCode = "M01"
            toWarehouseCode = "M02"
        }
        assertEquals("M01", order.warehouseLabel())
        assertEquals("M02", order.toWarehouseLabel())
        order.toWarehouseDescription = "Merkez Depo"
        assertEquals("Merkez Depo", order.toWarehouseLabel())
    }
}
