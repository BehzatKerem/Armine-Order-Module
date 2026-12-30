package com.example.armineordermodule;

import androidx.annotation.NonNull;
import androidx.room.Entity;

/**
 * Indirme anindaki depo kopyasi. Ekranlar bunu okumaz, {@link WarehousePreferences} kullanir;
 * tablo yalnizca sema degismesin diye durur.
 */
@Entity(tableName = "warehouses", primaryKeys = {"officeCode", "warehouseCode"})
public class OfflineWarehouse {
    @NonNull
    public String officeCode = "";
    @NonNull
    public String warehouseCode = "";
    @NonNull
    public String description = "";
    public boolean isDefault;
}
