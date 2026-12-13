// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.android.settings.R;
import com.android.settings.core.InstrumentedFragment;
import com.android.settings.core.SubSettingLauncher;
import com.google.android.material.chip.Chip;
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
 * By-app unified view: tap any app to toggle App Jump, Sensors, App List, and Clipboard in one dialog.
 */
public final class CloyuriPerAppSecurityFragment extends InstrumentedFragment {
    private static final ExecutorService sExecutor = Executors.newSingleThreadExecutor();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());

    private String mQuery = "";
    private boolean mOnlyDenied = false;
    private boolean mShowSystem = false;
    private String mPendingPackage;

    @Override
    public void onCreate(@Nullable Bundle state) {
        super.onCreate(state);
        if (state == null && getArguments() != null) {
            mPendingPackage = getArguments().getString(android.content.Intent.EXTRA_PACKAGE_NAME);
        }
    }

    private final List<AppEntry> mAll = new ArrayList<>();
    private final List<AppEntry> mFiltered = new ArrayList<>();
    private PerAppAdapter mAdapter;

    private static final class AppEntry {
        final ApplicationInfo ai;
        final String label;
        final String labelLower;
        final Drawable icon;
        final boolean isSystem;
        boolean denyJump;
        boolean denySensors;
        boolean denyAppList;
        boolean denyClipboard;

        AppEntry(ApplicationInfo ai, String label, Drawable icon, boolean isSystem,
                boolean dj, boolean ds, boolean da, boolean dc) {
            this.ai = ai;
            this.label = label;
            this.labelLower = label.toLowerCase(Locale.ROOT);
            this.icon = icon;
            this.isSystem = isSystem;
            this.denyJump = dj;
            this.denySensors = ds;
            this.denyAppList = da;
            this.denyClipboard = dc;
        }

        int deniedCount() {
            return (denyJump ? 1 : 0) + (denySensors ? 1 : 0)
                    + (denyAppList ? 1 : 0) + (denyClipboard ? 1 : 0);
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
        chipSystem.setVisibility(View.VISIBLE);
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
        });

        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() != null) {
            getActivity().setTitle(R.string.cloyuri_sec_by_app_title);
        }
        loadApps();
    }

    private void loadApps() {
        final Context ctx = getContext();
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        sExecutor.execute(() -> {
            final PackageManager pm = appCtx.getPackageManager();
            final Set<String> dj = new java.util.HashSet<>();
            for (CloyuriSecurityStore.JumpRule jr : CloyuriSecurityStore.readJumpRules(appCtx)) {
                if (!jr.allowed) dj.add(jr.srcPackage);
            }
            final Set<String> ds = CloyuriSecurityStore.readDeniedPackages(
                    appCtx, CloyuriSecurityStore.MODE_SENSORS);
            final Set<String> da = CloyuriSecurityStore.readDeniedPackages(
                    appCtx, CloyuriSecurityStore.MODE_APP_LIST);
            final Set<String> dc = CloyuriSecurityStore.readDeniedPackages(
                    appCtx, CloyuriSecurityStore.MODE_CLIPBOARD);

            final List<AppEntry> rows = new ArrayList<>();
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                if (ai == null || TextUtils.isEmpty(ai.packageName)) continue;

                final boolean isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                final CharSequence cs = ai.loadLabel(pm);
                final String label = TextUtils.isEmpty(cs) ? ai.packageName : cs.toString();
                rows.add(new AppEntry(ai, label, ai.loadIcon(pm), isSystem,
                        dj.contains(ai.packageName), ds.contains(ai.packageName),
                        da.contains(ai.packageName), dc.contains(ai.packageName)));
            }
            final Collator collator = Collator.getInstance();
            rows.sort((a, b) -> {
                if (a.deniedCount() != b.deniedCount()) {
                    return Integer.compare(b.deniedCount(), a.deniedCount());
                }
                return collator.compare(a.label, b.label);
            });
            mMainHandler.post(() -> {
                if (!isAdded() || getView() == null) return;
                mAll.clear();
                mAll.addAll(rows);
                applyFilter();
                if (mPendingPackage != null && isResumed()) {
                    String target = mPendingPackage;
                    mPendingPackage = null;
                    for (AppEntry entry : rows) {
                        if (entry.ai.packageName.equals(target)) {
                            showAppSheet(entry);
                            break;
                        }
                    }
                }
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
    }

    private void showAppSheet(@NonNull AppEntry entry) {
        final Context ctx = requireContext();
        if (CloyuriSecurityStore.isAlwaysAllowed(entry.ai)) {
            openAndroidPermissions(entry);
            return;
        }
        final Context themed = new ContextThemeWrapper(
                ctx, com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
        final int padH = dp(themed, 24);
        final int padV = dp(themed, 8);

        final LinearLayout container = new LinearLayout(themed);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(padH, padV, padH, padV);

        final LinearLayout jumpRow = new LinearLayout(themed);
        jumpRow.setOrientation(LinearLayout.HORIZONTAL);
        jumpRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        jumpRow.setPadding(0, dp(themed, 12), 0, dp(themed, 12));
        final TextView jTitle = new TextView(themed);
        jTitle.setText(R.string.cloyuri_sec_app_jump_title);
        jTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        jumpRow.addView(jTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView jAction = new TextView(themed);
        int ruleCnt = 0;
        for (CloyuriSecurityStore.JumpRule jr : CloyuriSecurityStore.readJumpRules(ctx)) {
            if (entry.ai.packageName.equals(jr.srcPackage)) ruleCnt++;
        }
        jAction.setText(ruleCnt > 0
                ? getString(R.string.cloyuri_sec_jump_rule_count, ruleCnt)
                : getString(R.string.cloyuri_sec_jump_add_rule));
        jAction.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        jumpRow.addView(jAction);
        jumpRow.setOnClickListener(v -> {
            final Bundle args = new Bundle();
            args.putString(CloyuriAppJumpRulesFragment.ARG_FILTER_SRC_PKG, entry.ai.packageName);
            new SubSettingLauncher(ctx)
                    .setDestination(CloyuriAppJumpRulesFragment.class.getName())
                    .setArguments(args)
                    .setTitleRes(R.string.cloyuri_sec_app_jump_title)
                    .setSourceMetricsCategory(getMetricsCategory())
                    .launch();
        });
        container.addView(jumpRow);
        addToggleRow(themed, container, R.string.cloyuri_sec_sensors_title, !entry.denySensors,
                allow -> {
                    CloyuriSecurityStore.setAllowed(
                            ctx, CloyuriSecurityStore.MODE_SENSORS, entry.ai.packageName, entry.ai.uid, allow);
                    entry.denySensors = CloyuriSecurityStore.isDenied(ctx,
                            CloyuriSecurityStore.MODE_SENSORS, entry.ai.packageName, entry.ai.uid);
                    if (entry.denySensors == allow) return false;
                    applyFilter();
                    return true;
                });
        addToggleRow(themed, container, R.string.cloyuri_sec_app_list_title, !entry.denyAppList,
                allow -> {
                    CloyuriSecurityStore.setAllowed(
                            ctx, CloyuriSecurityStore.MODE_APP_LIST, entry.ai.packageName, entry.ai.uid, allow);
                    entry.denyAppList = CloyuriSecurityStore.isDenied(ctx,
                            CloyuriSecurityStore.MODE_APP_LIST, entry.ai.packageName, entry.ai.uid);
                    if (entry.denyAppList == allow) return false;
                    applyFilter();
                    return true;
                });
        addToggleRow(themed, container, R.string.cloyuri_sec_clipboard_title, !entry.denyClipboard,
                allow -> {
                    CloyuriSecurityStore.setAllowed(
                            ctx, CloyuriSecurityStore.MODE_CLIPBOARD, entry.ai.packageName, entry.ai.uid, allow);
                    entry.denyClipboard = CloyuriSecurityStore.isDenied(ctx,
                            CloyuriSecurityStore.MODE_CLIPBOARD, entry.ai.packageName, entry.ai.uid);
                    if (entry.denyClipboard == allow) return false;
                    applyFilter();
                    return true;
                });

        new MaterialAlertDialogBuilder(themed)
                .setIcon(entry.icon)
                .setTitle(entry.label)
                .setView(container)
                .setNeutralButton(R.string.app_permissions, (dialog, which) ->
                        openAndroidPermissions(entry))
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    private void openAndroidPermissions(AppEntry entry) {
        startActivity(new android.content.Intent(android.content.Intent.ACTION_MANAGE_APP_PERMISSIONS)
                .setPackage(requireContext().getPackageManager().getPermissionControllerPackageName())
                .putExtra(android.content.Intent.EXTRA_PACKAGE_NAME, entry.ai.packageName)
                .putExtra("hideInfoButton", true));
    }

    private interface BoolCallback {
        boolean onChanged(boolean allow);
    }

    private void addToggleRow(Context ctx, LinearLayout parent, int titleRes, boolean checked,
            BoolCallback cb) {
        final LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, 52));

        final TextView tv = new TextView(ctx);
        tv.setText(titleRes);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final MaterialSwitch sw = new MaterialSwitch(ctx);
        sw.setChecked(checked);
        sw.setContentDescription(ctx.getText(titleRes));
        sw.setOnClickListener(v -> {
            if (!cb.onChanged(sw.isChecked())) sw.toggle();
        });
        row.addView(sw);
        row.setOnClickListener(v -> sw.performClick());
        parent.addView(row);
    }

    private static int dp(Context ctx, int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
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
            h.icon.setImageDrawable(e.icon);
            h.title.setText(e.label);
            h.sw.setVisibility(View.GONE);
            h.badge.setVisibility(e.deniedCount() == 0 ? View.GONE : View.VISIBLE);
            final int cnt = e.deniedCount();
            h.badge.setText(cnt == 0
                    ? getString(R.string.cloyuri_sec_all_allowed)
                    : getString(R.string.cloyuri_sec_denied_count, cnt));
            h.itemView.setOnClickListener(v -> showAppSheet(e));
        }

        @Override
        public int getItemCount() {
            return mFiltered.size();
        }
    }

    private static final class PerAppHolder extends RecyclerView.ViewHolder {
        final ImageView icon;
        final TextView title;
        final TextView badge;
        final MaterialSwitch sw;

        PerAppHolder(@NonNull View itemView) {
            super(itemView);
            icon = itemView.findViewById(R.id.sec_row_icon);
            title = itemView.findViewById(R.id.sec_row_title);
            badge = itemView.findViewById(R.id.sec_row_badge);
            sw = itemView.findViewById(R.id.sec_row_switch);
        }
    }
}
