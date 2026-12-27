// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.AppOpsManager;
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
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.android.settings.R;
import com.android.settings.core.InstrumentedFragment;
import com.android.settings.core.SubSettingLauncher;
import com.google.android.material.chip.Chip;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Search by app label or package name and open the current user's operations. */
public final class CloyuriPerAppSecurityFragment extends InstrumentedFragment {
    private static final ExecutorService sExecutor = Executors.newSingleThreadExecutor();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());

    private String mQuery = "";
    private boolean mOnlyDenied = false;
    private boolean mShowSystem = false;
    static final String ARG_OPERATION = "operation";
    private int mOperation = AppOpsManager.OP_NONE;
    private int mGeneration;
    private boolean mLoaded;

    @Override
    public void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        if (getArguments() != null) {
            int op = getArguments().getInt(ARG_OPERATION, AppOpsManager.OP_NONE);
            if (CloyuriAppOpControls.EDITABLE.containsKey(op)) mOperation = op;
        }
        if (state != null) {
            mOnlyDenied = state.getBoolean("onlyDenied");
            mShowSystem = state.getBoolean("showSystem");
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("onlyDenied", mOnlyDenied);
        state.putBoolean("showSystem", mShowSystem);
    }

    private final List<AppEntry> mAll = new ArrayList<>();
    private final List<AppEntry> mFiltered = new ArrayList<>();
    private PerAppAdapter mAdapter;

    private static final class AppEntry {
        final ApplicationInfo ai;
        final String label;
        final String labelLower;
        final boolean isSystem;
        final int denied;
        final int mode;

        AppEntry(ApplicationInfo ai, String label, boolean isSystem,
                int denied, int mode) {
            this.ai = ai;
            this.label = label;
            this.labelLower = label.toLowerCase(Locale.ROOT);
            this.isSystem = isSystem;
            this.denied = denied;
            this.mode = mode;
        }

        int deniedCount() {
            return denied;
        }
    }

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.SECURITY;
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
                .inflate(R.layout.cloyuri_sec_app_list, container, false);

        final TextInputEditText searchInput = root.findViewById(R.id.sec_search_input);
        final Chip chipAll = root.findViewById(R.id.sec_chip_all);
        final Chip chipDenied = root.findViewById(R.id.sec_chip_denied);
        final Chip chipSystem = root.findViewById(R.id.sec_chip_system);
        chipSystem.setVisibility(mOperation == AppOpsManager.OP_NONE ? View.VISIBLE : View.GONE);
        chipSystem.setChecked(mShowSystem);
        chipAll.setChecked(!mOnlyDenied);
        chipDenied.setChecked(mOnlyDenied);
        final RecyclerView recycler = root.findViewById(R.id.sec_recycler);

        recycler.setLayoutManager(new LinearLayoutManager(themed));
        mAdapter = new PerAppAdapter();
        recycler.setAdapter(mAdapter);

        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                mQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                applyFilter();
            }
        });

        chipAll.setOnClickListener(v -> {
            mOnlyDenied = false;
            chipAll.setChecked(true);
            chipDenied.setChecked(false);
            applyFilter();
        });
        chipDenied.setOnClickListener(v -> {
            mOnlyDenied = true;
            chipAll.setChecked(false);
            chipDenied.setChecked(true);
            applyFilter();
        });
        chipSystem.setOnCheckedChangeListener((btn, checked) -> {
            mShowSystem = checked;
            applyFilter();
            if (isResumed()) loadApps();
        });

        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() != null) {
            getActivity().setTitle(CloyuriAppOpControls.EDITABLE.getOrDefault(
                    mOperation, R.string.cloyuri_sec_by_app_title).intValue());
        }
        loadApps();
    }

    @Override
    public void onPause() {
        ++mGeneration;
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        mAll.clear();
        mFiltered.clear();
        mAdapter = null;
        mLoaded = false;
        super.onDestroyView();
    }

    private static Map<String, Integer> deniedCounts(Context context) {
        Map<String, Integer> counts = CloyuriAppOpControls.deniedOperationCounts(context);
        Set<String> blockedSources = new java.util.HashSet<>();
        for (CloyuriSecurityStore.JumpRule rule : CloyuriSecurityStore.readJumpRules(context)) {
            if (!rule.allowed) blockedSources.add(rule.srcPackage);
        }
        for (String pkg : blockedSources) counts.merge(pkg, 1, Integer::sum);
        for (String type : new String[] {CloyuriSecurityStore.MODE_SENSORS,
                CloyuriSecurityStore.MODE_APP_LIST, CloyuriSecurityStore.MODE_CLIPBOARD,
                CloyuriSecurityStore.MODE_AUTOSTART}) {
            for (String pkg : CloyuriSecurityStore.readDeniedPackages(context, type)) {
                counts.merge(pkg, 1, Integer::sum);
            }
        }
        return counts;
    }

    private void loadApps() {
        if (!isResumed()) return;
        final int generation = ++mGeneration;
        final Context ctx = requireContext().getApplicationContext();
        final int operation = mOperation;
        final boolean showSystem = mShowSystem && operation == AppOpsManager.OP_NONE;
        sExecutor.execute(() -> {
            final PackageManager pm = ctx.getPackageManager();
            final AppOpsManager manager = ctx.getSystemService(AppOpsManager.class);
            final boolean byApp = operation == AppOpsManager.OP_NONE;
            final Map<String, Integer> counts = byApp ? deniedCounts(ctx) : Map.of();
            final List<AppEntry> rows = new ArrayList<>();
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                if (ai == null || TextUtils.isEmpty(ai.packageName)) continue;
                boolean system = CloyuriSecurityStore.isAlwaysAllowed(ai);
                if (!showSystem && system) continue;
                int mode = AppOpsManager.MODE_DEFAULT;
                int denied = system ? 0 : counts.getOrDefault(ai.packageName, 0);
                if (!byApp) {
                    try {
                        mode = manager.unsafeCheckOpRawNoThrow(operation, ai.uid, ai.packageName);
                    } catch (IllegalArgumentException | SecurityException removed) {
                        continue;
                    }
                    denied = CloyuriAppOpControls.denied(mode) ? 1 : 0;
                }
                CharSequence name = ai.loadLabel(pm);
                String label = TextUtils.isEmpty(name) ? ai.packageName : name.toString();
                rows.add(new AppEntry(ai, label, system, denied, mode));
            }
            final Collator collator = Collator.getInstance();
            rows.sort((a, b) -> {
                int group = Integer.compare(b.deniedCount(), a.deniedCount());
                return group != 0 ? group : collator.compare(a.label, b.label);
            });
            mMainHandler.post(() -> {
                if (generation != mGeneration || !isResumed() || getView() == null) return;
                mLoaded = true;
                mAll.clear();
                mAll.addAll(rows);
                applyFilter();
            });
        });
    }

    private void applyFilter() {
        mFiltered.clear();
        for (AppEntry e : mAll) {
            if (!mShowSystem && e.isSystem && e.deniedCount() == 0) continue;
            if (mOnlyDenied && e.deniedCount() == 0) continue;
            if (!mQuery.isEmpty()
                    && !e.labelLower.contains(mQuery)
                    && !e.ai.packageName.toLowerCase(Locale.ROOT).contains(mQuery)) {
                continue;
            }
            mFiltered.add(e);
        }
        if (mAdapter != null) mAdapter.notifyDataSetChanged();
        View root = getView();
        if (root != null) {
            root.findViewById(R.id.pc_app_empty).setVisibility(
                    mLoaded && mFiltered.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private void openAppOps(@NonNull AppEntry entry) {
        Bundle args = new Bundle();
        args.putString(android.content.Intent.EXTRA_PACKAGE_NAME, entry.ai.packageName);
        new SubSettingLauncher(requireContext())
                .setDestination(CloyuriAppOpsFragment.class.getName())
                .setArguments(args)
                .setTitleRes(R.string.pc_operations)
                .setSourceMetricsCategory(getMetricsCategory())
                .launch();
    }

    private final class PerAppAdapter extends RecyclerView.Adapter<PerAppHolder> {
        @NonNull
        @Override
        public PerAppHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            final View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.cloyuri_sec_app_row, parent, false);
            return new PerAppHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull PerAppHolder h, int pos) {
            final AppEntry e = mFiltered.get(pos);
            h.icon.bind(e.ai);
            h.title.setText(e.label);
            h.sw.setVisibility(View.GONE);
            if (mOperation != AppOpsManager.OP_NONE) {
                h.badge.setVisibility(View.VISIBLE);
                h.badge.setText(getString(R.string.pc_operation_status,
                        getString(CloyuriAppOpControls.modeText(e.mode)), e.ai.packageName));
                h.itemView.setOnClickListener(v -> CloyuriAppOpControls.edit(
                        requireContext(), e.ai, mOperation, e.mode,
                        getString(R.string.pc_choose_mode, e.label,
                                getString(CloyuriAppOpControls.EDITABLE.get(mOperation))),
                        CloyuriPerAppSecurityFragment.this::loadApps));
                return;
            }
            h.badge.setVisibility(e.deniedCount() == 0 ? View.GONE : View.VISIBLE);
            final int cnt = e.deniedCount();
            h.badge.setText(cnt == 0
                    ? getString(R.string.cloyuri_sec_all_allowed)
                    : getString(R.string.cloyuri_sec_denied_count, cnt));
            h.itemView.setOnClickListener(v -> openAppOps(e));
        }

        @Override
        public void onViewRecycled(@NonNull PerAppHolder holder) {
            holder.icon.clear();
            super.onViewRecycled(holder);
        }

        @Override
        public int getItemCount() {
            return mFiltered.size();
        }
    }

    private static final class PerAppHolder extends RecyclerView.ViewHolder {
        final PermissionAppIcon icon;
        final TextView title;
        final TextView badge;
        final MaterialSwitch sw;

        PerAppHolder(@NonNull View itemView) {
            super(itemView);
            icon = new PermissionAppIcon(itemView.findViewById(R.id.sec_row_icon));
            title = itemView.findViewById(R.id.sec_row_title);
            badge = itemView.findViewById(R.id.sec_row_badge);
            sw = itemView.findViewById(R.id.sec_row_switch);
        }
    }
}
