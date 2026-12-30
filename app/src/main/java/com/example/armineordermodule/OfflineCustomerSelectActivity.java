package com.example.armineordermodule;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/** Offline siparisin 1. adimi: cihazdaki musterilerde arama. Sunucuya gitmez. */
public class OfflineCustomerSelectActivity extends AppCompatActivity {

    private static final int MAX_RESULTS = 200;

    private CustomerListAdapter adapter;
    private TextView tvStatus;
    /** Son yazilan aramadan eski kalan sonuclar gosterilmez. */
    private int searchId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_customers);
        ((TextView) findViewById(R.id.tvCustomersTitle)).setText(R.string.offline_customer_title);
        tvStatus = findViewById(R.id.tvCustomersStatus);
        findViewById(R.id.btnBack).setOnClickListener(v -> finish());

        adapter = new CustomerListAdapter(customer -> {
            startActivity(new Intent(this, OfflineOrderSetupActivity.class)
                    .putExtra(OfflineOrderSetupActivity.EXTRA_CUSTOMER, customer));
            finish();
        });
        RecyclerView list = findViewById(R.id.rvCustomers);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setAdapter(adapter);

        EditText etSearch = findViewById(R.id.etCustomerSearch);
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                search(s.toString());
            }
        });
        search("");
    }

    private void search(String query) {
        int id = ++searchId;
        OfflineDatabase.io().execute(() -> {
            String[] p = OfflineSearchText.likePatterns(query);
            List<CustomerItem> items = new ArrayList<>();
            for (OfflineCustomer customer : OfflineDatabase.dao(this)
                    .searchCustomers(p[0], p[1], p[2], MAX_RESULTS)) {
                items.add(customer.toItem());
            }
            runOnUiThread(() -> {
                if (id != searchId) {
                    return;
                }
                adapter.submitList(items);
                if (items.isEmpty()) {
                    tvStatus.setText(R.string.offline_customer_none);
                } else {
                    tvStatus.setText(getString(items.size() == MAX_RESULTS
                            ? R.string.offline_customer_limit
                            : R.string.offline_customer_count, items.size()));
                }
            });
        });
    }
}
