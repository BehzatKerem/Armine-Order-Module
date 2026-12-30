package com.example.armineordermodule;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

/** Cihaza indirilen barkod. Fiyat ve stok bilerek yoktur. */
@Entity(tableName = "barcodes")
public class OfflineBarcode {
    @PrimaryKey
    @NonNull
    public String barcode = "";
    @NonNull
    public String itemCode = "";
    @NonNull
    public String itemDescription = "";
    @NonNull
    public String colorCode = "";
    @NonNull
    public String colorDescription = "";
    @NonNull
    public String itemDim1Code = "";
}
