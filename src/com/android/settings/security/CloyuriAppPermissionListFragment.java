// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.android.settings.R;
import com.android.settings.core.InstrumentedFragment;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Searchable, filterable Material 3 per-app permission list for a single permission mode.
 */
public final class CloyuriAppPermissionListFragment extends InstrumentedFragment {
    public static final String ARG_MODE = "cloyuri_sec_mode";
    public static final String ARG_TITLE_RES = "cloyuri_sec_title_res";

    private static final int MENU_ALLOW_ALL = 1;
    private static final int MENU_DENY_ALL = 2;

    private static final ExecutorService sExecutor = Executors.newSingleThreadExecutor();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());

    private String mMode = CloyuriSecurityStore.MODE_APP_JUMP;
    private String mQuery = "";
    private int mFilter = R.id.sec_chip_all;
    private boolean mLoaded;
    private boolean mApplying;
    private int mGeneration;

    private final List<AppRow> mAllRows = new ArrayList<>();
    private final List<AppRow> mFilteredRows = new ArrayList<>();
    private AppAdapter mAdapter;

    private static final class AppRow {
        final ApplicationInfo appInfo;
        final String packageName;
        final String label;
        final String labelLower;
        boolean denied;

        AppRow(ApplicationInfo ai, String label, boolean denied) {
            this.appInfo = ai;
            this.packageName = ai.packageName;
            this.label = label;
            this.labelLower = label.toLowerCase(Locale.ROOT);
            this.denied = denied;
        }
    }

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.SECURITY;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(true);
        final Bundle args = getArguments();
        if (args != null) {
            final String mode = args.getString(ARG_MODE);
            if (!TextUtils.isEmpty(mode)) mMode = mode;
            final int titleRes = args.getInt(ARG_TITLE_RES, 0);
            if (titleRes != 0 && getActivity() != null) {
                getActivity().setTitle(titleRes);
            }
        }
    }

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        final Context themed = new ContextThemeWrapper(
                requireContext(), com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
        final View root = inflater.cloneInContext(themed)
                .inflate(R.layout.cloyuri_sec_permission_list, container, false);

        if (CloyuriSecurityStore.MODE_AUTOSTART.equals(mMode)) {
            root.findViewById(R.id.pc_autostart_explanation).setVisibility(View.VISIBLE);
        }
        final TextInputEditText searchInput = root.findViewById(R.id.sec_search_input);
        final ChipGroup filters = root.findViewById(R.id.sec_filter_chips);
        mLoaded = false;
        final RecyclerView recycler = root.findViewById(R.id.sec_recycler);

        recycler.setLayoutManager(new LinearLayoutManager(themed));
        mAdapter = new AppAdapter();
        recycler.setAdapter(mAdapter);

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                mQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                applyFilter();
            }
        });

        filters.check(mFilter);
        filters.setOnCheckedStateChangeListener((group, ids) -> {
            mFilter = ids.isEmpty() ? R.id.sec_chip_all : ids.get(0);
            applyFilter();
        });

        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        loadApps();
    }

    @Override
    public void onPause() {
        ++mGeneration;
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        mAllRows.clear();
        mFilteredRows.clear();
        mAdapter = null;
        super.onDestroyView();
    }

    @Override
    public void onCreateOptionsMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
        super.onCreateOptionsMenu(menu, inflater);
        menu.add(0, MENU_ALLOW_ALL, 0, R.string.cloyuri_sec_allow_all);
        menu.add(0, MENU_DENY_ALL, 1, R.string.cloyuri_sec_deny_all);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == MENU_ALLOW_ALL || item.getItemId() == MENU_DENY_ALL) {
            final boolean allow = item.getItemId() == MENU_ALLOW_ALL;
            final List<ApplicationInfo> targets = new ArrayList<>();
            for (AppRow row : mFilteredRows) {
                targets.add(row.appInfo);
            }
            if (targets.isEmpty() || mApplying) return true;
            final int action = allow ? R.string.cloyuri_sec_allow_all
                    : R.string.cloyuri_sec_deny_all;
            new MaterialAlertDialogBuilder(CloyuriAppOpControls.dialogContext(requireContext()))
                    .setTitle(action)
                    .setMessage(getString(R.string.pc_batch_filter, targets.size()))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(action, (d, which) -> applyBatch(targets, allow))
                    .show();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void applyBatch(List<ApplicationInfo> targets, boolean allow) {
        if (!isResumed() || mApplying) return;
        final Context app = requireContext().getApplicationContext();
        final String mode = mMode;
        ++mGeneration;
        mApplying = true;
        applyFilter();
        sExecutor.execute(() -> {
            boolean failed = false;
            try {
                // Only apply to the installations shown when the dialog opened.
                final java.util.Map<String, Integer> seen = new java.util.HashMap<>();
                for (ApplicationInfo ai : app.getPackageManager().getInstalledApplications(0)) {
                    if (!CloyuriSecurityStore.isAlwaysAllowed(ai)) seen.put(ai.packageName, ai.uid);
                }
                targets.removeIf(ai -> seen.getOrDefault(ai.packageName, -1) != ai.uid);
                CloyuriSecurityStore.setAllAllowed(app, mode, targets, allow);
                Set<String> denied = CloyuriSecurityStore.readDeniedPackages(app, mode);
                failed = targets.stream().anyMatch(ai -> denied.contains(ai.packageName) == allow);
            } catch (RuntimeException e) {
                failed = true;
            }
            final boolean error = failed;
            mMainHandler.post(() -> {
                mApplying = false;
                if (!isResumed()) return;
                if (error) {
                    android.widget.Toast.makeText(app, R.string.pc_overridden,
                            android.widget.Toast.LENGTH_LONG).show();
                }
                loadApps();
            });
        });
    }

    private void loadApps() {
        final Context ctx = getContext();
        if (ctx == null || mApplying) return;
        final int generation = ++mGeneration;
        final Context appCtx = ctx.getApplicationContext();
        final String mode = mMode;
        sExecutor.execute(() -> {
            final PackageManager pm = appCtx.getPackageManager();
            final Set<String> denied = CloyuriSecurityStore.readDeniedPackages(appCtx, mode);
            final Set<String> candidates = CloyuriSecurityStore.MODE_AUTOSTART.equals(mode)
                    ? AutostartStore.candidates(pm) : null;
            final List<ApplicationInfo> installed = pm.getInstalledApplications(0);
            final List<AppRow> rows = new ArrayList<>();
            for (ApplicationInfo ai : installed) {
                if (ai == null || TextUtils.isEmpty(ai.packageName)) continue;
                if (CloyuriSecurityStore.isAlwaysAllowed(ai)) continue;
                if (candidates != null && !candidates.contains(ai.packageName)
                        && !denied.contains(ai.packageName)) continue;
                final CharSequence cs = ai.loadLabel(pm);
                final String label = TextUtils.isEmpty(cs) ? ai.packageName : cs.toString();
                rows.add(new AppRow(ai, label, denied.contains(ai.packageName)));
            }
            final Collator collator = Collator.getInstance();
            rows.sort((a, b) -> {
                if (a.denied != b.denied) return a.denied ? -1 : 1;
                return collator.compare(a.label, b.label);
            });
            mMainHandler.post(() -> {
                if (mGeneration != generation || !isResumed() || getView() == null) return;
                mLoaded = true;
                mAllRows.clear();
                mAllRows.addAll(rows);
                applyFilter();
            });
        });
    }

    private void applyFilter() {
        mFilteredRows.clear();
        for (AppRow r : mAllRows) {
            if (mFilter == R.id.sec_chip_denied && !r.denied) continue;
            if (mFilter == R.id.sec_chip_allowed && r.denied) continue;
            if (!mQuery.isEmpty()
                    && !r.labelLower.contains(mQuery)
                    && !r.packageName.toLowerCase(Locale.ROOT).contains(mQuery)) {
                continue;
            }
            mFilteredRows.add(r);
        }
        if (mAdapter != null) mAdapter.notifyDataSetChanged();
        View root = getView();
        if (root != null) {
            root.findViewById(R.id.sec_apps_empty).setVisibility(
                    mLoaded && mFilteredRows.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private final class AppAdapter extends RecyclerView.Adapter<AppHolder> {
        @NonNull
        @Override
        public AppHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            final View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.cloyuri_sec_permission_row, parent, false);
            return new AppHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull AppHolder h, int pos) {
            final AppRow row = mFilteredRows.get(pos);
            h.icon.bind(row.appInfo);
            h.title.setText(row.label);
            h.badge.setVisibility(View.VISIBLE);
            h.badge.setText(row.denied ? R.string.cloyuri_sec_filter_denied
                    : R.string.cloyuri_sec_filter_allowed);
            h.sw.setOnCheckedChangeListener(null);
            h.sw.setChecked(!row.denied);
            h.sw.setEnabled(!mApplying);
            h.itemView.setEnabled(!mApplying);
            h.sw.setOnCheckedChangeListener((btn, checked) -> {
                if (mApplying) return;
                CloyuriSecurityStore.setAllowed(
                        requireContext(), mMode, row.packageName, row.appInfo.uid, checked);
                row.denied = CloyuriSecurityStore.isDenied(
                        requireContext(), mMode, row.packageName, row.appInfo.uid);
                if (row.denied == checked) {
                    android.widget.Toast.makeText(requireContext(), R.string.pc_overridden,
                            android.widget.Toast.LENGTH_SHORT).show();
                }
                h.itemView.post(() -> {
                    if (getView() != null) applyFilter();
                });
            });
            h.itemView.setOnClickListener(v -> {
                if (!mApplying) h.sw.toggle();
            });
        }

        @Override
        public void onViewRecycled(@NonNull AppHolder holder) {
            holder.icon.clear();
            super.onViewRecycled(holder);
        }

        @Override
        public int getItemCount() {
            return mFilteredRows.size();
        }
    }

    private static final class AppHolder extends RecyclerView.ViewHolder {
        final PermissionAppIcon icon;
        final TextView title;
        final TextView badge;
        final MaterialSwitch sw;

        AppHolder(@NonNull View itemView) {
            super(itemView);
            icon = new PermissionAppIcon(itemView.findViewById(R.id.sec_row_icon));
            title = itemView.findViewById(R.id.sec_row_title);
            badge = itemView.findViewById(R.id.sec_row_badge);
            sw = itemView.findViewById(R.id.sec_row_switch);
        }
    }
}
