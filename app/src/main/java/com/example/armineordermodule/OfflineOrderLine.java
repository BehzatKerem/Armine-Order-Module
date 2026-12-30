package com.example.armineordermodule;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/**
 * Siparis satiri. Urun bilgisi okutma anindaki haliyle kopyalanir; veriler yeniden
 * indirildiginde eski siparisin gorunumu bozulmaz.
 */
@Entity(tableName = "order_lines",
        foreignKeys = @ForeignKey(entity = OfflineOrder.class, parentColumns = "localId",
                childColumns = "orderId", onDelete = ForeignKey.CASCADE),
        indices = {@Index(value = {"orderId", "barcode"}, unique = true)})
public class OfflineOrderLine {
    @PrimaryKey(autoGenerate = true)
    public long id;
    @NonNull
    public String orderId = "";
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
    public int qty;
    /** Buyuk olan son okutulandir; listede ustte durur. */
    public long scanOrder;
}
