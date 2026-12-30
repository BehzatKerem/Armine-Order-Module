package com.example.armineordermodule;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

/** Cihaza indirilen musteri. */
@Entity(tableName = "customers")
public class OfflineCustomer {
    @PrimaryKey
    @NonNull
    public String currAccCode = "";
    @NonNull
    public String description = "";
    @NonNull
    public String district = "";
    @NonNull
    public String city = "";
    @NonNull
    public String identityNum = "";
    @NonNull
    public String taxNumber = "";
    /** {@link OfflineSearchText#fold} ile sadelestirilmis kod + unvan + sehir + vergi no. */
    @NonNull
    public String searchText = "";

    CustomerItem toItem() {
        return new CustomerItem(currAccCode, description, district, city, identityNum, taxNumber);
    }
}
