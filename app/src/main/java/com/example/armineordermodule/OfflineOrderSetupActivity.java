package com.example.armineordermodule;

import android.os.Bundle;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

/** Offline siparisin 2. adimi: depo ve aciklama. Siparis kaydi burada olusturulur. */
public class OfflineOrderSetupActivity extends AppCompatActivity {

    static final String EXTRA_CUSTOMER = "extra_customer";
    private static final int MAX_DESCRIPTION = 500;

    private CustomerItem customer;
    private WarehouseSelectAdapter adapter;
    private EditText etDescription;
    private TextView tvError;
    private View btnContinue;
    private String databaseName = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Object extra = getIntent().getSerializableExtra(EXTRA_CUSTOMER);
        if (!(extra instanceof CustomerItem)) {
            finish();
            return;
        }
        customer = (CustomerItem) extra;

        // RFID siparisiyle ayni gorunum; stok kontrolu offline sipariste yoktur.
        setContentView(R.layout.activity_wholesale_order_setup);
        findViewById(R.id.cardStockControl).setVisibility(View.GONE);
        ((TextView) findViewById(R.id.tvSetupCustomer)).setText(customer.displayName());
        ((TextView) findViewById(R.id.tvSetupCustomerCode)).setText(customer.currAccCode);
        ((TextView) findViewById(R.id.tvSetupWarehouseHint))
                .setText(R.string.offline_setup_warehouse_hint);
        tvError = findViewById(R.id.tvSetupError);
        etDescription = findViewById(R.id.etSetupDescription);
        etDescription.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_DESCRIPTION)});
        if (savedInstanceState == null) {
            etDescription.setText(AuthPreferences.getUserName(this) + " - " + customer.displayName());
        }

        adapter = new WarehouseSelectAdapter(warehouse -> tvError.setVisibility(View.GONE));
        RecyclerView list = findViewById(R.id.rvSetupWarehouses);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);

        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        btnContinue = findViewById(R.id.btnSetupContinue);
        btnContinue.setEnabled(false);
        btnContinue.setOnClickListener(v -> createOrder());
        loadWarehouses();
    }

    private void loadWarehouses() {
        OfflineDatabase.io().execute(() -> {
            OfflineDataInfo info = OfflineDatabase.dao(this).getInfo();
            // Diger ekranlarla ayni liste: her giriste yenilenir, cikista silinir. Offline
            // veritabanindaki kopya yalnizca indirme aninin halidir, burada kullanilmaz.
            WarehousesResult saved = WarehousePreferences.get(this);
            runOnUiThread(() -> {
                if (info == null) {
                    showError(getString(R.string.offline_need_data));
                    return;
                }
                if (saved.warehouses.isEmpty()
                        || !saved.databaseName.trim().equalsIgnoreCase(info.databaseName)) {
                    showError(getString(R.string.offline_need_warehouses));
                    return;
                }
                databaseName = info.databaseName;
                List<WarehouseItem> sorted = WarehouseItem.sortedForDisplay(saved.warehouses);
                adapter.submitList(sorted);
                adapter.setSelected(sorted.get(0)); // Varsayilan depo en ustte.
                btnContinue.setEnabled(true);
            });
        });
    }

    private void createOrder() {
        WarehouseItem warehouse = adapter.getSelected();
        if (warehouse == null || TextUtils.isEmpty(warehouse.warehouseCode)
                || TextUtils.isEmpty(warehouse.officeCode)) {
            showError(getString(R.string.wholesale_order_warehouse_required));
            return;
        }
        btnContinue.setEnabled(false); // Cift dokunma ikinci siparis acmasin.

        OfflineOrder order = OfflineOrder.create(System.currentTimeMillis());
        order.ownerKey = AuthPreferences.getOwnerKey(this);
        order.databaseName = databaseName;
        order.companyCode = AuthPreferences.getCompanyCode(this);
        order.customerCode = customer.currAccCode;
        order.customerDescription = customer.currAccDescription;
        order.officeCode = warehouse.officeCode;
        order.warehouseCode = warehouse.warehouseCode;
        order.warehouseDescription = warehouse.warehouseDescription;
        order.description = etDescription.getText().toString().trim();

        OfflineDatabase.io().execute(() -> {
            OfflineDatabase.dao(this).insertOrder(order);
            runOnUiThread(() -> {
                startActivity(OfflineOrderScanActivity.intent(this, order.localId));
                finish();
            });
        });
    }

    private void showError(String message) {
        tvError.setText(message);
        tvError.setVisibility(View.VISIBLE);
    }
}
