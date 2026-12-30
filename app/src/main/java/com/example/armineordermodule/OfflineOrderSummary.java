package com.example.armineordermodule;

import androidx.room.Embedded;

/** Siparis listesi satiri. */
public class OfflineOrderSummary {
    @Embedded
    public OfflineOrder order;
    public int lineCount;
    public int totalQty;
}
