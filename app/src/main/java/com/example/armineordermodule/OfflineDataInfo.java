package com.example.armineordermodule;

import androidx.annotation.NonNull;
import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

/** Son basarili indirme. Tek satirdir ({@link #ROW_ID}). */
@Entity(tableName = "data_info")
public class OfflineDataInfo {
    static final int ROW_ID = 1;

    @PrimaryKey
    public int id = ROW_ID;
    /** Verinin indirildigi Nebim veritabani; siparis de buraya gonderilir. */
    @NonNull
    public String databaseName = "";
    public int customerCount;
    public int barcodeCount;
    public int warehouseCount;
    public long completedAtMillis;
    /**
     * Sunucunun verdigi zaman; sonraki "Yeni Barkodlari Al" isteginde aynen gonderilir. Cihaz
     * saati degildir. Bos ise once tam indirme gerekir.
     */
    @NonNull
    @ColumnInfo(defaultValue = "")
    public String barcodeSince = "";
    /** Barkodlarin son guncellendigi an (tam veya yalnizca yeniler); ekranda gosterilir. */
    @ColumnInfo(defaultValue = "0")
    public long barcodesUpdatedAtMillis;
}
