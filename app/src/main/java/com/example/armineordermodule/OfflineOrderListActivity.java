package com.example.armineordermodule;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;

import java.util.List;

/** Barkodla alinan siparisler (offline veya online): gonderilmeyenler ustte, gonderilenler altta. */
public class OfflineOrderListActivity extends AppCompatActivity {

    private static final String EXTRA_ONLINE = "extra_online";

    private final OfflineOrderListAdapter adapter =
            new OfflineOrderListAdapter(new OfflineOrderListAdapter.Listener() {
                @Override
                public void onOpen(OfflineOrder order) {
                    startActivity(OfflineOrderScanActivity.intent(
                            OfflineOrderListActivity.this, order));
                }

                @Override
                public void onSend(OfflineOrder order) {
                    send(order.localId);
                }

                @Override
                public void onDelete(OfflineOrder order) {
                    confirmDelete(order);
                }
            });

    private MaterialButton btnSendAll;
    private View tvEmpty;
    private SendingDialog sendingDialog;
    private boolean online;

    static Intent intent(Context context, boolean online) {
        return new Intent(context, OfflineOrderListActivity.class).putExtra(EXTRA_ONLINE, online);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        online = getIntent().getBooleanExtra(EXTRA_ONLINE, false);
        setContentView(R.layout.activity_offline_order_list);
        if (online) {
            ((TextView) findViewById(R.id.tvTitle)).setText(R.string.menu_wholesale_order);
        }
        btnSendAll = findViewById(R.id.btnSendAll);
        tvEmpty = findViewById(R.id.tvOrdersEmpty);
        sendingDialog = new SendingDialog(this);
        RecyclerView list = findViewById(R.id.rvOfflineOrders);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());
        findViewById(R.id.fabNewOrder).setOnClickListener(v -> startNewOrder());
        btnSendAll.setOnClickListener(v -> send(null));
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    @Override
    protected void onDestroy() {
        sendingDialog.dismiss();
        super.onDestroy();
    }

    private void reload() {
        OfflineDatabase.io().execute(() -> {
            List<OfflineOrderSummary> orders = OfflineDatabase.dao(this)
                    .getOrders(AuthPreferences.getOwnerKey(this), online);
            int pending = 0;
            for (OfflineOrderSummary summary : orders) {
                if (OfflineOrder.STATUS_PENDING.equals(summary.order.status)) {
                    pending++;
                }
            }
            int pendingCount = pending;
            runOnUiThread(() -> {
                adapter.submitList(orders);
                tvEmpty.setVisibility(orders.isEmpty() ? View.VISIBLE : View.GONE);
                btnSendAll.setVisibility(pendingCount > 0 ? View.VISIBLE : View.GONE);
                btnSendAll.setText(getString(R.string.offline_orders_send_all, pendingCount));
            });
        });
    }

    private void startNewOrder() {
        if (online) {
            if (NetworkStatus.isOnline(this)) {
                startActivity(new Intent(this, CustomersActivity.class)
                        .putExtra(CustomersActivity.EXTRA_SELECT_MODE, true)
                        .putExtra(CustomersActivity.EXTRA_BARCODE_ORDER, true));
            } else {
                Toast.makeText(this, R.string.offline_error_connection, Toast.LENGTH_LONG).show();
            }
            return;
        }
        OfflineDatabase.io().execute(() -> {
            OfflineDataInfo info = OfflineDatabase.dao(this).getInfo();
            runOnUiThread(() -> {
                String database = AuthPreferences.getDefaultDatabase(this).trim();
                if (info == null) {
                    showNeedData(getString(R.string.offline_need_data));
                } else if (!info.databaseName.equalsIgnoreCase(database)) {
                    showNeedData(getString(R.string.offline_need_data_database, info.databaseName));
                } else {
                    startActivity(new Intent(this, OfflineCustomerSelectActivity.class));
                }
            });
        });
    }

    private void showNeedData(String message) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        new AlertDialog.Builder(this)
                .setMessage(message)
                .setPositiveButton(R.string.menu_offline_settings, (dialog, which) ->
                        startActivity(new Intent(this, OfflineSettingsActivity.class)))
                .setNegativeButton(R.string.offline_cancel, null)
                .show();
    }

    /** @param localId null ise bekleyenlerin tamami. */
    private void send(String localId) {
        if (!NetworkStatus.isOnline(this)) {
            Toast.makeText(this, R.string.offline_orders_no_network, Toast.LENGTH_LONG).show();
            return;
        }
        sendingDialog.show(R.string.offline_orders_sending);
        OfflineOrderSender.Callback callback = summary -> {
            if (isDestroyed()) {
                return;
            }
            sendingDialog.dismiss();
            reload();
            if (summary.sent == summary.total) {
                Toast.makeText(this, getString(R.string.offline_orders_sent_all, summary.sent),
                        Toast.LENGTH_LONG).show();
            } else {
                new AlertDialog.Builder(this)
                        .setMessage(getString(R.string.offline_orders_sent_partial,
                                summary.sent, summary.total,
                                summary.error != null ? summary.error : ""))
                        .setPositiveButton(R.string.offline_ok, null)
                        .show();
            }
        };
        if (localId != null) {
            OfflineOrderSender.send(this, localId, callback);
        } else {
            OfflineOrderSender.sendAllPending(this, online, callback);
        }
    }

    private void confirmDelete(OfflineOrder order) {
        int message = order.isSent() ? R.string.offline_orders_delete_sent
                : order.sendUncertain || order.isInReview() ? R.string.offline_orders_delete_uncertain
                : R.string.offline_orders_delete_message;
        new AlertDialog.Builder(this)
                .setTitle(R.string.offline_orders_delete_title)
                .setMessage(message)
                .setPositiveButton(R.string.offline_delete, (dialog, which) -> {
                    OfflineDatabase.io().execute(() ->
                            OfflineDatabase.dao(this).deleteOrder(order.localId));
                    reload();
                })
                .setNegativeButton(R.string.offline_cancel, null)
                .show();
    }
}
