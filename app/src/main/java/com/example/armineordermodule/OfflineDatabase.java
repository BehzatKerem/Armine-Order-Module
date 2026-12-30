package com.example.armineordermodule;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Barkodlu terminalin (Zebra) offline verisi ve siparisleri. RFID modulleri bunu kullanmaz.
 *
 * Tablo degisince {@code version} artirilir ve Migration yazilir. fallbackToDestructiveMigration
 * KULLANILMAZ: gonderilmemis siparisler silinirdi.
 */
@Database(version = 4, entities = {
        OfflineCustomer.class, OfflineBarcode.class, OfflineWarehouse.class,
        OfflineDataInfo.class, OfflineOrder.class, OfflineOrderLine.class})
public abstract class OfflineDatabase extends RoomDatabase {

    /** res/xml yedekleme kurallarindaki adla ayni olmali. */
    private static final String FILE_NAME = "armine_offline.db";

    private static final ExecutorService IO = Executors.newSingleThreadExecutor(
            runnable -> new Thread(runnable, "offline-db"));

    private static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE data_info ADD COLUMN barcodeSince TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE data_info ADD COLUMN barcodesUpdatedAtMillis"
                    + " INTEGER NOT NULL DEFAULT 0");
            db.execSQL("UPDATE data_info SET barcodesUpdatedAtMillis = completedAtMillis");
        }
    };

    private static final Migration MIGRATION_2_3 = new Migration(2, 3) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE orders ADD COLUMN online INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE orders ADD COLUMN stockControl INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE order_lines ADD COLUMN availableQty REAL");
        }
    };

    private static final Migration MIGRATION_3_4 = new Migration(3, 4) {
        @Override
        public void migrate(@NonNull SupportSQLiteDatabase db) {
            db.execSQL("ALTER TABLE orders ADD COLUMN transfer INTEGER NOT NULL DEFAULT 0");
            db.execSQL("ALTER TABLE orders ADD COLUMN toOfficeCode TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE orders ADD COLUMN toWarehouseCode TEXT NOT NULL DEFAULT ''");
            db.execSQL("ALTER TABLE orders ADD COLUMN toWarehouseDescription TEXT NOT NULL DEFAULT ''");
        }
    };

    private static volatile OfflineDatabase instance;

    public abstract OfflineDao dao();

    static OfflineDao dao(Context context) {
        OfflineDatabase current = instance;
        if (current == null) {
            synchronized (OfflineDatabase.class) {
                current = instance;
                if (current == null) {
                    current = Room.databaseBuilder(context.getApplicationContext(),
                            OfflineDatabase.class, FILE_NAME)
                            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
                            .build();
                    instance = current;
                }
            }
        }
        return current.dao();
    }

    /** Ekranlarin veritabani isleri; tek thread oldugu icin okutmalar sirasiyla islenir. */
    static Executor io() {
        return IO;
    }
}
