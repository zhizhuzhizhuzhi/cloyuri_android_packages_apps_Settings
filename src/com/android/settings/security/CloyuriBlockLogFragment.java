// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.settings.SettingsEnums;
import android.content.Context;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.android.settings.R;
import com.android.settings.core.InstrumentedFragment;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Settings-owned history. A current rule is not the historical reason for an event. */
public final class CloyuriBlockLogFragment extends InstrumentedFragment {
    private Context themed;
    private TextView summary;
    private TextView empty;
    private LogAdapter adapter;
    private String query = "";
    private int period;
    private final List<Row> all = new ArrayList<>();
    private final List<Row> visible = new ArrayList<>();
    private static final class Row {
        CloyuriSecurityStore.JumpLogEntry event;
        String source, target, rule;
    }
    @Override public int getMetricsCategory() { return SettingsEnums.SECURITY; }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    @Override public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        setHasOptionsMenu(true);
        if (state != null) { query = state.getString("query", ""); period = state.getInt("period", 0); }
        themed = new ContextThemeWrapper(requireContext(),
                com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
        LinearLayout root = new LinearLayout(themed);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(8), dp(16), 0);
        summary = new TextView(themed);
        summary.setPadding(0, dp(8), 0, dp(16));
        root.addView(summary);
        TextInputLayout searchBox = new TextInputLayout(themed);
        searchBox.setHint(getString(R.string.cloyuri_log_search));
        TextInputEditText search = new TextInputEditText(themed);
        search.setSingleLine(true);
        search.setText(query);
        searchBox.addView(search, new LinearLayout.LayoutParams(-1, -2));
        root.addView(searchBox, new LinearLayout.LayoutParams(-1, -2));
        ChipGroup filters = new ChipGroup(themed);
        filters.setSingleSelection(true); filters.setSelectionRequired(true);
        int[] labels = {R.string.cloyuri_log_all, R.string.cloyuri_log_today, R.string.cloyuri_log_week};
        for (int i = 0; i < labels.length; i++) {
            final int selection = i;
            Chip chip = new Chip(themed);
            chip.setId(View.generateViewId()); chip.setText(labels[i]); chip.setCheckable(true);
            filters.addView(chip); chip.setChecked(period == i);
            chip.setOnCheckedChangeListener((button, checked) -> {
                if (checked) { period = selection; filter(); }
            });
        }
        root.addView(filters);
        empty = new TextView(themed);
        empty.setPadding(dp(8), dp(32), dp(8), dp(32));
        root.addView(empty);
        RecyclerView list = new RecyclerView(themed);
        list.setLayoutManager(new LinearLayoutManager(themed));
        adapter = new LogAdapter(); list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString(); filter();
            }
            public void afterTextChanged(Editable s) {}
        });
        return root;
    }
    @Override public void onResume() {
        super.onResume(); requireActivity().setTitle(R.string.cloyuri_sec_jump_log_title); reload();
    }
    @Override public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state); state.putString("query", query); state.putInt("period", period);
    }
    private void reload() {
        all.clear();
        List<CloyuriSecurityStore.JumpRule> rules = CloyuriSecurityStore.readJumpRules(requireContext());
        for (CloyuriSecurityStore.JumpLogEntry event : CloyuriSecurityStore.readJumpLogs(requireContext())) {
            Row row = new Row(); row.event = event;
            row.source = CloyuriSecurityStore.resolveAppLabel(requireContext().getPackageManager(), event.srcPackage);
            row.target = CloyuriSecurityStore.resolveAppLabel(requireContext().getPackageManager(), event.dstPackage);
            if (row.source.equals(event.srcPackage)) row.source = getString(R.string.cloyuri_log_missing_app);
            if (row.target.equals(event.dstPackage)) row.target = getString(R.string.cloyuri_log_missing_app);
            row.rule = getString(R.string.cloyuri_log_rule_default);
            for (CloyuriSecurityStore.JumpRule rule : rules) {
                if (rule.srcPackage.equals(event.srcPackage) && rule.dstPackage.equals(event.dstPackage)) {
                    row.rule = getString(rule.allowed ? R.string.cloyuri_log_allow : R.string.cloyuri_log_deny);
                    break;
                }
            }
            all.add(row);
        }
        all.sort((a, b) -> Long.compare(b.event.timestampMs, a.event.timestampMs));
        filter();
    }
    private String time(Row row) {
        Date date = new Date(row.event.timestampMs);
        return DateFormat.getMediumDateFormat(requireContext()).format(date) + "  "
                + DateFormat.getTimeFormat(requireContext()).format(date);
    }
    private void filter() {
        if (adapter == null) return;
        long since = 0;
        if (period == 1) {
            Calendar c = Calendar.getInstance(); c.set(Calendar.HOUR_OF_DAY, 0);
            c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0); since = c.getTimeInMillis();
        } else if (period == 2) since = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000;
        visible.clear(); String needle = query.trim().toLowerCase(Locale.ROOT);
        for (Row row : all) {
            String text = row.source + " " + row.target + " " + row.event.srcPackage + " " + row.event.dstPackage;
            if (row.event.timestampMs >= since && text.toLowerCase(Locale.ROOT).contains(needle)) visible.add(row);
        }
        summary.setText(getString(R.string.cloyuri_log_summary, visible.size(), all.size()));
        empty.setText(all.isEmpty() ? R.string.cloyuri_sec_jump_log_empty : R.string.cloyuri_log_no_match);
        empty.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
        requireActivity().invalidateOptionsMenu();
    }
    private void details(Row row) {
        String message = getString(R.string.cloyuri_log_details, row.source, row.event.srcPackage,
                row.target, row.event.dstPackage, time(row), row.rule);
        new MaterialAlertDialogBuilder(themed).setTitle(R.string.cloyuri_log_event)
                .setMessage(message).setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.cloyuri_log_edit_rule, (d, w) -> editRule(row)).show();
    }
    private void editRule(Row row) {
        String[] choices = {getString(R.string.cloyuri_log_allow),
                getString(R.string.cloyuri_log_deny), getString(R.string.cloyuri_log_rule_default)};
        new MaterialAlertDialogBuilder(themed).setTitle(row.source + " → " + row.target)
                .setItems(choices, (d, which) -> {
                    if (which == 2) CloyuriSecurityStore.removeJumpRule(requireContext(), row.event.srcPackage, row.event.dstPackage);
                    else CloyuriSecurityStore.setJumpRule(requireContext(), row.event.srcPackage, row.event.dstPackage, which == 0);
                    reload();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }
    @Override public void onCreateOptionsMenu(Menu menu, MenuInflater inflater) {
        super.onCreateOptionsMenu(menu, inflater);
        menu.add(0, 1001, 0, R.string.cloyuri_log_refresh);
        menu.add(0, 1002, 1, R.string.cloyuri_sec_clear);
    }
    @Override public void onPrepareOptionsMenu(Menu menu) {
        super.onPrepareOptionsMenu(menu);
        MenuItem item = menu.findItem(1002); if (item != null) item.setEnabled(!all.isEmpty());
    }
    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == 1001) { reload(); return true; }
        if (item.getItemId() == 1002) {
            new MaterialAlertDialogBuilder(themed).setTitle(R.string.cloyuri_sec_clear)
                    .setMessage(R.string.cloyuri_log_clear_confirm)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.cloyuri_sec_clear, (d, w) -> {
                        CloyuriSecurityStore.clearJumpLogs(requireContext()); reload();
                    }).show(); return true;
        }
        return super.onOptionsItemSelected(item);
    }
    private final class LogAdapter extends RecyclerView.Adapter<LogHolder> {
        @Override public LogHolder onCreateViewHolder(ViewGroup parent, int type) {
            TextView text = new TextView(themed);
            text.setTextSize(16); text.setPadding(dp(8), dp(18), dp(8), dp(18));
            text.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
            return new LogHolder(text);
        }
        @Override public void onBindViewHolder(LogHolder holder, int position) {
            Row row = visible.get(position);
            holder.text.setText(getString(R.string.cloyuri_log_pair, row.source, row.target) + "\n" + time(row)
                    + "\n" + getString(R.string.cloyuri_log_current_rule, row.rule));
            holder.text.setOnClickListener(v -> details(row));
        }
        @Override public int getItemCount() { return visible.size(); }
    }
    private static final class LogHolder extends RecyclerView.ViewHolder {
        final TextView text;
        LogHolder(TextView view) { super(view); text = view; }
    }
}
