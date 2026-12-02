// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.SearchView;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.android.settings.R;
import com.android.settings.core.InstrumentedFragment;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Application jumps blocked by Cloyuri Security Center. */
public final class CloyuriBlockLogFragment extends InstrumentedFragment {
    private static final int MENU_SEARCH = 1000;
    private static final int MENU_REFRESH = 1001;
    private static final int MENU_CLEAR = 1002;
    private static final int WEEK_DAYS = 7;

    private enum Period { ALL, TODAY, WEEK }

    private record Row(CloyuriSecurityStore.JumpLogEntry event, String source, String target,
            String rule, Drawable icon, LocalDate day) {}

    private final List<Row> all = new ArrayList<>();
    private final List<Row> visible = new ArrayList<>();
    private Context themed;
    private TextView todayCount;
    private TextView weekCount;
    private LinearLayout chart;
    private TextView empty;
    private LogAdapter adapter;
    private MenuItem clearMenu;
    private String query = "";
    private Period period = Period.ALL;
    private LocalDate today;

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.SECURITY;
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup parent, Bundle state) {
        setHasOptionsMenu(true);
        if (state != null) {
            query = state.getString("query", "");
            period = Period.values()[state.getInt("period")];
        }
        themed = new ContextThemeWrapper(requireContext(),
                com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
        LinearLayout root = new LinearLayout(themed);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPaddingRelative(dp(16), dp(8), dp(16), 0);
        View stats = inflater.cloneInContext(themed)
                .inflate(R.layout.cloyuri_block_log_stats, root, false);
        todayCount = stats.findViewById(R.id.cloyuri_log_today_count);
        weekCount = stats.findViewById(R.id.cloyuri_log_week_count);
        chart = stats.findViewById(R.id.cloyuri_log_chart);
        root.addView(stats);

        ChipGroup filters = new ChipGroup(themed);
        filters.setSingleSelection(true);
        filters.setSelectionRequired(true);
        addFilter(filters, Period.ALL, R.string.cloyuri_log_all);
        addFilter(filters, Period.TODAY, R.string.cloyuri_log_today);
        addFilter(filters, Period.WEEK, R.string.cloyuri_log_week);
        root.addView(filters);

        empty = new TextView(themed);
        empty.setPadding(dp(8), dp(32), dp(8), dp(32));
        root.addView(empty);
        RecyclerView list = new RecyclerView(themed);
        list.setLayoutManager(new LinearLayoutManager(themed));
        adapter = new LogAdapter();
        list.setAdapter(adapter);
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return root;
    }

    private void addFilter(ChipGroup group, Period value, int label) {
        Chip chip = new Chip(themed);
        chip.setId(View.generateViewId());
        chip.setText(label);
        chip.setCheckable(true);
        group.addView(chip);
        chip.setChecked(period == value);
        chip.setOnCheckedChangeListener((button, checked) -> {
            if (checked) {
                period = value;
                filter();
            }
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        requireActivity().setTitle(R.string.cloyuri_sec_jump_log_title);
        reload();
    }

    @Override
    public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("query", query);
        state.putInt("period", period.ordinal());
    }

    private void reload() {
        all.clear();
        ZoneId zone = ZoneId.systemDefault();
        today = LocalDate.now(zone);
        PackageManager pm = requireContext().getPackageManager();
        List<CloyuriSecurityStore.JumpRule> rules =
                CloyuriSecurityStore.readJumpRules(requireContext());
        for (CloyuriSecurityStore.JumpLogEntry event :
                CloyuriSecurityStore.readJumpLogs(requireContext())) {
            Drawable icon;
            try {
                icon = pm.getApplicationIcon(event.srcPackage);
            } catch (PackageManager.NameNotFoundException e) {
                icon = pm.getDefaultActivityIcon();
            }
            String currentRule = getString(R.string.cloyuri_log_rule_default);
            for (CloyuriSecurityStore.JumpRule rule : rules) {
                if (rule.srcPackage.equals(event.srcPackage)
                        && rule.dstPackage.equals(event.dstPackage)) {
                    currentRule = getString(rule.allowed
                            ? R.string.cloyuri_log_allow : R.string.cloyuri_log_deny);
                    break;
                }
            }
            all.add(new Row(event, appLabel(pm, event.srcPackage), appLabel(pm, event.dstPackage),
                    currentRule, icon, Instant.ofEpochMilli(event.timestampMs)
                            .atZone(zone).toLocalDate()));
        }
        all.sort(Comparator.comparingLong((Row row) -> row.event().timestampMs).reversed());
        updateStats();
        filter();
        if (clearMenu != null) {
            clearMenu.setEnabled(!all.isEmpty());
        }
    }

    private String appLabel(PackageManager pm, String packageName) {
        String label = CloyuriSecurityStore.resolveAppLabel(pm, packageName);
        return label.equals(packageName) ? getString(R.string.cloyuri_log_missing_app) : label;
    }

    private void updateStats() {
        int[] days = new int[WEEK_DAYS];
        LocalDate first = today.minusDays(WEEK_DAYS - 1);
        for (Row row : all) {
            long index = row.day().toEpochDay() - first.toEpochDay();
            if (index >= 0 && index < days.length) {
                days[(int) index]++;
            }
        }
        todayCount.setText(formatCount(days[days.length - 1]));
        weekCount.setText(formatCount(Arrays.stream(days).sum()));
        chart.removeAllViews();
        int peak = Math.max(1, Arrays.stream(days).max().orElse(0));
        int color = MaterialColors.getColor(chart,
                com.google.android.material.R.attr.colorOnSecondaryContainer);
        for (int i = 0; i < days.length; i++) {
            View bar = new View(themed);
            GradientDrawable fill = new GradientDrawable();
            fill.setColor(color);
            fill.setCornerRadius(dp(2));
            bar.setBackground(fill);
            bar.setAlpha(i == days.length - 1 ? 1f : 0.5f);
            int height = days[i] == 0 ? 0 : Math.max(dp(3), dp(38) * days[i] / peak);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, height, 1);
            layout.setMarginStart(dp(2));
            chart.addView(bar, layout);
        }
    }

    private String formatCount(int count) {
        return getResources().getQuantityString(R.plurals.cloyuri_log_blocked_times, count, count);
    }

    private void filter() {
        if (today == null || adapter == null) {
            return;
        }
        LocalDate start = switch (period) {
            case ALL -> LocalDate.MIN;
            case TODAY -> today;
            case WEEK -> today.minusDays(WEEK_DAYS - 1);
        };
        String needle = query.strip().toLowerCase(Locale.ROOT);
        visible.clear();
        for (Row row : all) {
            String searchable = row.source() + " " + row.target() + " " + row.event().srcPackage
                    + " " + row.event().dstPackage;
            boolean inPeriod = period == Period.ALL
                    || (!row.day().isBefore(start) && !row.day().isAfter(today));
            if (inPeriod && searchable.toLowerCase(Locale.ROOT).contains(needle)) {
                visible.add(row);
            }
        }
        empty.setText(all.isEmpty()
                ? R.string.cloyuri_sec_jump_log_empty : R.string.cloyuri_log_no_match);
        empty.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
        adapter.notifyDataSetChanged();
    }

    private Date timestamp(Row row) {
        return new Date(row.event().timestampMs);
    }

    private String dateHeading(Row row) {
        String date = DateFormat.getMediumDateFormat(requireContext()).format(timestamp(row));
        if (row.day().equals(today)) {
            return getString(R.string.cloyuri_log_today_date, date);
        }
        if (row.day().equals(today.minusDays(1))) {
            return getString(R.string.cloyuri_log_yesterday_date, date);
        }
        return date;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void details(Row row) {
        String time = DateFormat.getMediumDateFormat(requireContext()).format(timestamp(row))
                + "  " + DateFormat.getTimeFormat(requireContext()).format(timestamp(row));
        String message = getString(R.string.cloyuri_log_details, row.source(), row.event().srcPackage,
                row.target(), row.event().dstPackage, time, row.rule());
        new MaterialAlertDialogBuilder(themed).setTitle(R.string.cloyuri_log_event)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.cloyuri_log_edit_rule, (dialog, which) -> editRule(row))
                .show();
    }

    private void editRule(Row row) {
        String[] choices = {getString(R.string.cloyuri_log_allow),
                getString(R.string.cloyuri_log_deny), getString(R.string.cloyuri_log_rule_default)};
        new MaterialAlertDialogBuilder(themed).setTitle(row.source() + " → " + row.target())
                .setItems(choices, (dialog, which) -> {
                    if (which == 2) {
                        CloyuriSecurityStore.removeJumpRule(requireContext(),
                                row.event().srcPackage, row.event().dstPackage);
                    } else {
                        CloyuriSecurityStore.setJumpRule(requireContext(),
                                row.event().srcPackage, row.event().dstPackage, which == 0);
                    }
                    reload();
                }).setNegativeButton(android.R.string.cancel, null).show();
    }

    @Override
    public void onCreateOptionsMenu(Menu menu, MenuInflater inflater) {
        super.onCreateOptionsMenu(menu, inflater);
        SearchView searchView = new SearchView(requireContext());
        searchView.setQueryHint(getString(R.string.cloyuri_log_search));
        MenuItem search = menu.add(0, MENU_SEARCH, 0, R.string.cloyuri_log_search)
                .setIcon(android.R.drawable.ic_menu_search).setActionView(searchView);
        search.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM
                | MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW);
        if (!query.isEmpty()) {
            search.expandActionView();
            searchView.setQuery(query, false);
            searchView.clearFocus();
        }
        searchView.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextChange(String text) {
                query = text;
                filter();
                return true;
            }

            @Override
            public boolean onQueryTextSubmit(String text) {
                searchView.clearFocus();
                return true;
            }
        });
        menu.add(0, MENU_REFRESH, 1, R.string.cloyuri_log_refresh);
        clearMenu = menu.add(0, MENU_CLEAR, 2, R.string.cloyuri_sec_clear);
        clearMenu.setEnabled(!all.isEmpty());
    }

    @Override
    public void onDestroyOptionsMenu() {
        clearMenu = null;
        super.onDestroyOptionsMenu();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_REFRESH) {
            reload();
            return true;
        }
        if (item.getItemId() == MENU_CLEAR) {
            new MaterialAlertDialogBuilder(themed).setTitle(R.string.cloyuri_sec_clear)
                    .setMessage(R.string.cloyuri_log_clear_confirm)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.cloyuri_sec_clear, (dialog, which) -> {
                        CloyuriSecurityStore.clearJumpLogs(requireContext());
                        reload();
                    }).show();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private final class LogAdapter extends RecyclerView.Adapter<LogHolder> {
        @Override
        public LogHolder onCreateViewHolder(ViewGroup parent, int type) {
            return new LogHolder(LayoutInflater.from(themed)
                    .inflate(R.layout.cloyuri_block_log_row, parent, false));
        }

        @Override
        public void onBindViewHolder(LogHolder holder, int position) {
            Row row = visible.get(position);
            boolean showDate = position == 0 || !row.day().equals(visible.get(position - 1).day());
            holder.date.setVisibility(showDate ? View.VISIBLE : View.GONE);
            if (showDate) {
                holder.date.setText(dateHeading(row));
            }
            holder.icon.setImageDrawable(row.icon());
            holder.app.setText(row.source());
            holder.reason.setText(getString(R.string.cloyuri_log_blocked_launch, row.target()));
            holder.time.setText(DateFormat.getTimeFormat(themed).format(timestamp(row)));
            holder.card.setOnClickListener(view -> details(row));
            holder.more.setOnClickListener(view -> {
                PopupMenu menu = new PopupMenu(themed, view);
                menu.getMenu().add(R.string.cloyuri_log_view_details)
                        .setOnMenuItemClickListener(item -> {
                            details(row);
                            return true;
                        });
                menu.getMenu().add(R.string.cloyuri_log_edit_rule)
                        .setOnMenuItemClickListener(item -> {
                            editRule(row);
                            return true;
                        });
                menu.show();
            });
        }

        @Override
        public int getItemCount() {
            return visible.size();
        }
    }

    private static final class LogHolder extends RecyclerView.ViewHolder {
        final TextView date;
        final ImageView icon;
        final TextView app;
        final TextView reason;
        final TextView time;
        final View card;
        final View more;

        LogHolder(View view) {
            super(view);
            date = view.findViewById(R.id.cloyuri_log_date);
            icon = view.findViewById(R.id.cloyuri_log_icon);
            app = view.findViewById(R.id.cloyuri_log_app);
            reason = view.findViewById(R.id.cloyuri_log_reason);
            time = view.findViewById(R.id.cloyuri_log_time);
            card = view.findViewById(R.id.cloyuri_log_card);
            more = view.findViewById(R.id.cloyuri_log_more);
        }
    }
}
