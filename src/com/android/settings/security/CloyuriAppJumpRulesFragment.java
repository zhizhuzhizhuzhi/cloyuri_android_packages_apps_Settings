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
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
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

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CloyuriAppJumpRulesFragment extends InstrumentedFragment {
    public static final String ARG_FILTER_SRC_PKG = "filter_src_pkg";

    private static final int MENU_CLEAR_ALL = 1;
    private static final int FILTER_ALL = 0;
    private static final int FILTER_ALLOW = 1;
    private static final int FILTER_DENY = 2;

    private static final ExecutorService sExecutor = Executors.newSingleThreadExecutor();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());

    private String mFilterSrcPkg;
    private int mFilter = FILTER_ALL;
    private final List<RuleRow> mAll = new ArrayList<>();
    private final List<RuleRow> mVisible = new ArrayList<>();

    private MaterialSwitch mGuardSwitch;
    private RuleAdapter mAdapter;
    private TextView mEmptyView;

    private static final class RuleRow {
        final String srcPkg;
        final String dstPkg;
        final String srcLabel;
        final String dstLabel;
        final Drawable srcIcon;
        final Drawable dstIcon;
        boolean allowed;

        RuleRow(String srcPkg, String dstPkg, String srcLabel, String dstLabel,
                Drawable srcIcon, Drawable dstIcon, boolean allowed) {
            this.srcPkg = srcPkg;
            this.dstPkg = dstPkg;
            this.srcLabel = srcLabel;
            this.dstLabel = dstLabel;
            this.srcIcon = srcIcon;
            this.dstIcon = dstIcon;
            this.allowed = allowed;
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
        if (getArguments() != null) {
            mFilterSrcPkg = getArguments().getString(ARG_FILTER_SRC_PKG);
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
                .inflate(R.layout.cloyuri_sec_jump_rules, container, false);

        mGuardSwitch = root.findViewById(R.id.jump_guard_switch);
        mEmptyView = root.findViewById(R.id.jump_rules_empty);
        final RecyclerView recycler = root.findViewById(R.id.jump_rules_recycler);
        recycler.setLayoutManager(new LinearLayoutManager(themed));
        mAdapter = new RuleAdapter(themed);
        recycler.setAdapter(mAdapter);

        final boolean enabled = CloyuriSecurityStore.isJumpGuardEnabled(requireContext());
        mGuardSwitch.setChecked(enabled);
        mGuardSwitch.setOnCheckedChangeListener((btn, checked) ->
                CloyuriSecurityStore.setJumpGuardEnabled(requireContext(), checked));
        root.findViewById(R.id.jump_guard_card).setOnClickListener(v -> mGuardSwitch.toggle());

        final ChipGroup chips = root.findViewById(R.id.jump_filter_group);
        chips.setOnCheckedStateChangeListener((group, ids) -> {
            final int id = ids.isEmpty() ? R.id.jump_chip_all : ids.get(0);
            if (id == R.id.jump_chip_allow) mFilter = FILTER_ALLOW;
            else if (id == R.id.jump_chip_deny) mFilter = FILTER_DENY;
            else mFilter = FILTER_ALL;
            applyFilter();
        });


        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() != null) {
            getActivity().setTitle(R.string.cloyuri_sec_app_jump_title);
        }
        if (mGuardSwitch != null) {
            mGuardSwitch.setChecked(CloyuriSecurityStore.isJumpGuardEnabled(requireContext()));
        }
        loadRules();
    }

    @Override
    public void onCreateOptionsMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
        menu.add(Menu.NONE, R.id.jump_btn_add, 0, R.string.cloyuri_sec_jump_add_rule)
                .setIcon(R.drawable.cloyuri_md_add)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        menu.add(Menu.NONE, MENU_CLEAR_ALL, Menu.NONE, R.string.cloyuri_sec_clear);
        super.onCreateOptionsMenu(menu, inflater);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (item.getItemId() == R.id.jump_btn_add) {
            startAddRuleFlow();
            return true;
        }
        if (item.getItemId() == MENU_CLEAR_ALL) {
            CloyuriSecurityStore.clearJumpRules(requireContext());
            loadRules();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void loadRules() {
        final Context ctx = getContext();
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        sExecutor.execute(() -> {
            final PackageManager pm = appCtx.getPackageManager();
            final List<CloyuriSecurityStore.JumpRule> raw =
                    CloyuriSecurityStore.readJumpRules(appCtx);
            final List<RuleRow> rows = new ArrayList<>();
            for (CloyuriSecurityStore.JumpRule r : raw) {
                if (!TextUtils.isEmpty(mFilterSrcPkg) && !mFilterSrcPkg.equals(r.srcPackage)) {
                    continue;
                }
                rows.add(new RuleRow(
                        r.srcPackage,
                        r.dstPackage,
                        CloyuriSecurityStore.resolveAppLabel(pm, r.srcPackage),
                        CloyuriSecurityStore.resolveAppLabel(pm, r.dstPackage),
                        loadIcon(pm, r.srcPackage),
                        loadIcon(pm, r.dstPackage),
                        r.allowed));
            }
            final Collator collator = Collator.getInstance();
            rows.sort((a, b) -> {
                int c = collator.compare(a.srcLabel, b.srcLabel);
                return c != 0 ? c : collator.compare(a.dstLabel, b.dstLabel);
            });
            mMainHandler.post(() -> {
                if (!isAdded()) return;
                mAll.clear();
                mAll.addAll(rows);
                applyFilter();
            });
        });
    }

    private void applyFilter() {
        mVisible.clear();
        for (RuleRow r : mAll) {
            if (mFilter == FILTER_ALLOW && !r.allowed) continue;
            if (mFilter == FILTER_DENY && r.allowed) continue;
            mVisible.add(r);
        }
        if (mAdapter != null) mAdapter.notifyDataSetChanged();
        if (mEmptyView != null) {
            mEmptyView.setVisibility(mVisible.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private void showEditRuleDialog(RuleRow row) {
        final Context ctx = getContext();
        if (ctx == null) return;
        final Context themed = new ContextThemeWrapper(
                ctx, com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
        final CharSequence[] choices = new CharSequence[]{
                getString(R.string.cloyuri_sec_jump_always_allow),
                getString(R.string.cloyuri_sec_jump_always_deny),
                getString(R.string.cloyuri_sec_jump_delete_rule)
        };
        new MaterialAlertDialogBuilder(themed)
                .setTitle(row.srcLabel + " → " + row.dstLabel)
                .setItems(choices, (d, which) -> {
                    if (which == 0) {
                        CloyuriSecurityStore.setJumpRule(ctx, row.srcPkg, row.dstPkg, true);
                    } else if (which == 1) {
                        CloyuriSecurityStore.setJumpRule(ctx, row.srcPkg, row.dstPkg, false);
                    } else {
                        CloyuriSecurityStore.removeJumpRule(ctx, row.srcPkg, row.dstPkg);
                    }
                    loadRules();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void startAddRuleFlow() {
        final Context ctx = getContext();
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        sExecutor.execute(() -> {
            final PackageManager pm = appCtx.getPackageManager();
            final List<ApplicationInfo> apps = new ArrayList<>();
            for (ApplicationInfo ai : pm.getInstalledApplications(0)) {
                if (ai == null || TextUtils.isEmpty(ai.packageName)) continue;
                if (CloyuriSecurityStore.isAlwaysAllowed(ai)) continue;
                if (pm.getLaunchIntentForPackage(ai.packageName) == null) continue;
                apps.add(ai);
            }
            final Collator collator = Collator.getInstance();
            apps.sort((a, b) -> collator.compare(
                    CloyuriSecurityStore.resolveAppLabel(pm, a.packageName),
                    CloyuriSecurityStore.resolveAppLabel(pm, b.packageName)));
            final String[] labels = new String[apps.size()];
            final String[] pkgs = new String[apps.size()];
            for (int i = 0; i < apps.size(); i++) {
                pkgs[i] = apps.get(i).packageName;
                labels[i] = CloyuriSecurityStore.resolveAppLabel(pm, pkgs[i]);
            }
            mMainHandler.post(() -> {
                if (!isAdded() || pkgs.length == 0) return;
                if (!TextUtils.isEmpty(mFilterSrcPkg)) {
                    pickTargetApp(mFilterSrcPkg,
                            CloyuriSecurityStore.resolveAppLabel(
                                    requireContext().getPackageManager(), mFilterSrcPkg),
                            pkgs, labels);
                } else {
                    pickSourceApp(pkgs, labels);
                }
            });
        });
    }

    private void pickSourceApp(String[] pkgs, String[] labels) {
        final Context ctx = getContext();
        if (ctx == null) return;
        final Context themed = new ContextThemeWrapper(
                ctx, com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
        new MaterialAlertDialogBuilder(themed)
                .setTitle(R.string.cloyuri_sec_jump_pick_src)
                .setItems(labels, (d, which) ->
                        pickTargetApp(pkgs[which], labels[which], pkgs, labels))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void pickTargetApp(String srcPkg, String srcLabel, String[] pkgs, String[] labels) {
        final Context ctx = getContext();
        if (ctx == null) return;
        final Context themed = new ContextThemeWrapper(
                ctx, com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
        new MaterialAlertDialogBuilder(themed)
                .setTitle(R.string.cloyuri_sec_jump_pick_dst)
                .setItems(labels, (d, which) -> {
                    final String dstPkg = pkgs[which];
                    if (srcPkg.equals(dstPkg)) return;
                    final String dstLabel = labels[which];
                    new MaterialAlertDialogBuilder(themed)
                            .setTitle(srcLabel + " → " + dstLabel)
                            .setPositiveButton(R.string.cloyuri_sec_jump_always_allow, (dd, w) -> {
                                CloyuriSecurityStore.setJumpRule(ctx, srcPkg, dstPkg, true);
                                loadRules();
                            })
                            .setNegativeButton(R.string.cloyuri_sec_jump_always_deny, (dd, w) -> {
                                CloyuriSecurityStore.setJumpRule(ctx, srcPkg, dstPkg, false);
                                loadRules();
                            })
                            .show();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static Drawable loadIcon(PackageManager pm, String pkg) {
        try {
            return pm.getApplicationIcon(pkg);
        } catch (Exception e) {
            return pm.getDefaultActivityIcon();
        }
    }

    private final class RuleAdapter extends RecyclerView.Adapter<RuleHolder> {
        private final int mColorAllow;
        private final int mColorDeny;

        RuleAdapter(Context themed) {
            mColorAllow = resolveColor(themed, android.R.attr.colorPrimary);
            mColorDeny = resolveColor(themed, android.R.attr.colorError);
        }

        private int resolveColor(Context ctx, int attr) {
            final TypedValue tv = new TypedValue();
            return ctx.getTheme().resolveAttribute(attr, tv, true) ? tv.data : 0xFF6750A4;
        }

        @NonNull
        @Override
        public RuleHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            final View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.cloyuri_sec_jump_rule_row, parent, false);
            return new RuleHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull RuleHolder h, int pos) {
            final RuleRow r = mVisible.get(pos);
            h.srcIcon.setImageDrawable(r.srcIcon);
            h.dstIcon.setImageDrawable(r.dstIcon);
            h.label.setText(r.srcLabel + " → " + r.dstLabel);
            h.status.setText(r.allowed
                    ? R.string.cloyuri_sec_jump_always_allow
                    : R.string.cloyuri_sec_jump_always_deny);
            h.status.setTextColor(r.allowed ? mColorAllow : mColorDeny);
            h.itemView.setOnClickListener(v -> showEditRuleDialog(r));
        }

        @Override
        public int getItemCount() {
            return mVisible.size();
        }
    }

    private static final class RuleHolder extends RecyclerView.ViewHolder {
        final ImageView srcIcon;
        final ImageView dstIcon;
        final TextView label;
        final TextView status;

        RuleHolder(@NonNull View itemView) {
            super(itemView);
            srcIcon = itemView.findViewById(R.id.rule_src_icon);
            dstIcon = itemView.findViewById(R.id.rule_dst_icon);
            label = itemView.findViewById(R.id.rule_label);
            status = itemView.findViewById(R.id.rule_status);
        }
    }
}
