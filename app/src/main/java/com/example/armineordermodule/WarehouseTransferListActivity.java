package com.example.armineordermodule;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.floatingactionbutton.FloatingActionButton;

import java.util.List;

/** Kaydedilmis depo transferleri. Yeni transfer + ile acilir. */
public class WarehouseTransferListActivity extends AppCompatActivity
        implements WarehouseTransferListAdapter.Listener {

    private TextView tvEmptyHint;
    private WarehouseTransferListAdapter adapter;
    private boolean sending;
    /** Gonderim surerken ekrani kilitleyen, kapatilamayan spinner'li dialog. */
    private SendingDialog sendingDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_warehouse_transfer_list);

        ImageButton btnBack = findViewById(R.id.btnBack);
        tvEmptyHint = findViewById(R.id.tvEmptyHint);
        RecyclerView rvTransfers = findViewById(R.id.rvTransfers);
        FloatingActionButton fabNewTransfer = findViewById(R.id.fabNewTransfer);

        sendingDialog = new SendingDialog(this);
        adapter = new WarehouseTransferListAdapter(this);
        rvTransfers.setLayoutManager(new LinearLayoutManager(this));
        rvTransfers.setAdapter(adapter);

        btnBack.setOnClickListener(v -> finish());
        fabNewTransfer.setOnClickListener(v ->
                startActivity(new Intent(this, WarehouseTransferActivity.class)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshTransfers();
    }

    @Override
    protected void onDestroy() {
        if (sendingDialog != null) {
            sendingDialog.dismiss();
        }
        super.onDestroy();
    }

    private void refreshTransfers() {
        adapter.setDeveloperMode(DeveloperModePreferences.isEnabled(this));
        List<WarehouseTransfer> transfers = WarehouseTransferStore.getAll(this);
        adapter.submitList(transfers);
        tvEmptyHint.setVisibility(transfers.isEmpty() ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onOpenTransfer(WarehouseTransfer transfer) {
        if (transfer == null || TextUtils.isEmpty(transfer.transferGuid) || sending) {
            return;
        }
        if (transfer.isNebimSend) {
            Toast.makeText(this, R.string.warehouse_transfer_sent_locked, Toast.LENGTH_LONG).show();
            return;
        }
        if (transfer.isEditLocked()) {
            Toast.makeText(this, R.string.warehouse_transfer_failed_locked, Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent = new Intent(this, WarehouseTransferScanActivity.class);
        intent.putExtra(WarehouseTransferScanActivity.EXTRA_TRANSFER_GUID, transfer.transferGuid);
        startActivity(intent);
    }

    @Override
    public void onSendTransfer(WarehouseTransfer transfer) {
        if (transfer == null || TextUtils.isEmpty(transfer.transferGuid) || sending) {
            return;
        }
        if (transfer.isNebimSend) {
            Toast.makeText(this, R.string.warehouse_transfer_sent_locked, Toast.LENGTH_LONG).show();
            return;
        }
        // Liste ekrani acikken kayit degismis olabilir; en guncel hali gonderilir.
        WarehouseTransfer latest = WarehouseTransferStore.findByGuid(this, transfer.transferGuid);
        if (latest == null) {
            refreshTransfers();
            return;
        }

        sending = true;
        adapter.setSendingEnabled(false);
        sendingDialog.show(R.string.warehouse_transfer_sending);
        WarehouseTransferSender.send(this, latest, new WarehouseTransferSender.Callback() {
            @Override
            public void onSuccess(WarehouseTransferCreateApiClient.CreateResult result,
                                  WarehouseTransfer saved) {
                finishSending();
                String message = result != null && !TextUtils.isEmpty(result.message)
                        ? result.message
                        : getString(R.string.warehouse_transfer_sent_fallback);
                Toast.makeText(WarehouseTransferListActivity.this, message, Toast.LENGTH_LONG).show();
            }

            @Override
            public void onError(String message, WarehouseTransfer saved) {
                finishSending();
                Toast.makeText(WarehouseTransferListActivity.this,
                        !TextUtils.isEmpty(message)
                                ? message
                                : getString(R.string.warehouse_transfer_send_failed),
                        Toast.LENGTH_LONG).show();
            }

            @Override
            public void onProgress(int chunkIndex, int chunkCount, int retryAttempt) {
                if (chunkCount <= 1 && retryAttempt == 0) {
                    return;
                }
                sendingDialog.setMessage(retryAttempt > 0
                        ? getString(R.string.warehouse_transfer_sending_retry,
                                chunkIndex, chunkCount, retryAttempt)
                        : getString(R.string.warehouse_transfer_sending_progress,
                                chunkIndex, chunkCount));
            }
        });
    }

    private void finishSending() {
        sending = false;
        sendingDialog.dismiss();
        if (isFinishing() || isDestroyed()) {
            return;
        }
        adapter.setSendingEnabled(true);
        refreshTransfers();
    }

    @Override
    public void onDeleteTransfer(WarehouseTransfer transfer) {
        if (transfer == null || TextUtils.isEmpty(transfer.transferGuid) || sending) {
            return;
        }
        boolean developerDelete = transfer.isNebimSend && DeveloperModePreferences.isEnabled(this);
        if (transfer.isNebimSend && !developerDelete) {
            Toast.makeText(this, R.string.warehouse_transfer_sent_locked, Toast.LENGTH_LONG).show();
            return;
        }
        String source = !TextUtils.isEmpty(transfer.sourceDescription)
                ? transfer.sourceDescription : transfer.warehouseCode;
        String target = !TextUtils.isEmpty(transfer.targetDescription)
                ? transfer.targetDescription : transfer.toWarehouseCode;
        String route = getString(R.string.warehouse_transfer_scan_route, source, target);
        new AlertDialog.Builder(this)
                .setTitle(R.string.warehouse_transfer_list_delete_title)
                .setMessage(getString(developerDelete
                        ? R.string.warehouse_transfer_list_delete_sent_message
                        : R.string.warehouse_transfer_list_delete_message, route))
                .setPositiveButton(R.string.warehouse_transfer_list_delete, (dialog, which) -> {
                    WarehouseTransferStore.delete(this, transfer.transferGuid, developerDelete);
                    Toast.makeText(this, R.string.warehouse_transfer_list_deleted, Toast.LENGTH_SHORT).show();
                    refreshTransfers();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
