// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.settings.R;
import com.android.settings.core.InstrumentedFragment;
import com.android.settings.core.SubSettingLauncher;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CloyuriSecurityCenter extends InstrumentedFragment {
    private static final ExecutorService sExecutor = Executors.newSingleThreadExecutor();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());

    private TextView mCountJump;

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
                .inflate(R.layout.cloyuri_security_center, container, false);

        View jump = bindCard(root, R.id.sec_card_jump, R.string.cloyuri_sec_app_jump_title,
                R.drawable.ic_settings_security);
        mCountJump = jump.findViewById(R.id.sec_control_summary);

        root.findViewById(R.id.sec_btn_jump_log).setOnClickListener(v -> showJumpLogDialog());

        jump.setOnClickListener(v ->
                new SubSettingLauncher(requireContext())
                        .setDestination(CloyuriAppJumpRulesFragment.class.getName())
                        .setTitleRes(R.string.cloyuri_sec_app_jump_title)
                        .setSourceMetricsCategory(getMetricsCategory())
                        .launch());

        root.findViewById(R.id.sec_open_by_app).setOnClickListener(v ->
                new SubSettingLauncher(requireContext())
                        .setDestination(CloyuriPerAppSecurityFragment.class.getName())
                        .setTitleRes(R.string.cloyuri_sec_by_app_title)
                        .setSourceMetricsCategory(getMetricsCategory()).launch());
        root.findViewById(R.id.sec_open_permissions).setOnClickListener(v ->
                openController(Intent.ACTION_MANAGE_PERMISSIONS));
        root.findViewById(R.id.sec_open_privacy).setOnClickListener(v ->
                openController(Intent.ACTION_REVIEW_PERMISSION_USAGE));
        root.findViewById(R.id.sec_open_special).setOnClickListener(v ->
                startActivity(new Intent("android.settings.SPECIAL_ACCESS_SETTINGS")
                        .setPackage(requireContext().getPackageName())));
        bindControl(root, R.id.sec_open_sensors, R.string.cloyuri_sec_sensors_title,
                R.drawable.tile_icon_sensors_off, CloyuriSecurityStore.MODE_SENSORS);
        bindControl(root, R.id.sec_open_app_list, R.string.cloyuri_sec_app_list_title,
                R.drawable.ic_apps, CloyuriSecurityStore.MODE_APP_LIST);
        bindControl(root, R.id.sec_open_clipboard, R.string.cloyuri_sec_clipboard_title,
                R.drawable.ic_check_list_24dp, CloyuriSecurityStore.MODE_CLIPBOARD);
        return root;
    }

    private void openController(String action) {
        startActivity(new Intent(action).setPackage(
                requireContext().getPackageManager().getPermissionControllerPackageName()));
    }

    private void showCount(View root, int id, int count) {
        TextView summary = root.findViewById(id).findViewById(R.id.sec_control_summary);
        summary.setText(count == 0 ? getString(R.string.cloyuri_sec_all_allowed)
                : getString(R.string.cloyuri_sec_denied_count, count));
    }

    private View bindCard(View root, int id, int title, int icon) {
        View card = root.findViewById(id);
        ImageView image = card.findViewById(R.id.sec_control_icon);
        TextView label = card.findViewById(R.id.sec_control_title);
        image.setImageResource(icon);
        label.setText(title);
        return card;
    }

    private void bindControl(View root, int id, int title, int icon, String mode) {
        View row = bindCard(root, id, title, icon);
        row.setOnClickListener(v -> {
            Bundle args = new Bundle();
            args.putString(CloyuriAppPermissionListFragment.ARG_MODE, mode);
            args.putInt(CloyuriAppPermissionListFragment.ARG_TITLE_RES, title);
            new SubSettingLauncher(requireContext())
                    .setDestination(CloyuriAppPermissionListFragment.class.getName())
                    .setArguments(args).setTitleRes(title)
                    .setSourceMetricsCategory(getMetricsCategory()).launch();
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() != null) {
            getActivity().setTitle(R.string.cloyuri_security_center);
        }
        refreshStats();
    }

    private void refreshStats() {
        final Context ctx = getContext();
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        sExecutor.execute(() -> {
            final int sensors = CloyuriSecurityStore.readDeniedPackages(appCtx,
                    CloyuriSecurityStore.MODE_SENSORS).size();
            final int apps = CloyuriSecurityStore.readDeniedPackages(appCtx,
                    CloyuriSecurityStore.MODE_APP_LIST).size();
            final int clipboard = CloyuriSecurityStore.readDeniedPackages(appCtx,
                    CloyuriSecurityStore.MODE_CLIPBOARD).size();
            final int jumpRules = CloyuriSecurityStore.readJumpRules(appCtx).size();
            final boolean jumpGuardOn = CloyuriSecurityStore.isJumpGuardEnabled(appCtx);

            mMainHandler.post(() -> {
                View root = getView();
                if (!isAdded() || root == null) return;
                showCount(root, R.id.sec_open_sensors, sensors);
                showCount(root, R.id.sec_open_app_list, apps);
                showCount(root, R.id.sec_open_clipboard, clipboard);
                if (jumpRules > 0) {
                    mCountJump.setText(getString(R.string.cloyuri_sec_jump_rule_count, jumpRules));
                } else {
                    mCountJump.setText(jumpGuardOn
                            ? R.string.cloyuri_sec_jump_status_on
                            : R.string.cloyuri_sec_jump_status_off);
                }
            });
        });
    }

    private void showJumpLogDialog() {
        new SubSettingLauncher(requireContext())
                .setDestination(CloyuriBlockLogFragment.class.getName())
                .setTitleRes(R.string.cloyuri_sec_jump_log_title)
                .setSourceMetricsCategory(getMetricsCategory())
                .launch();
    }
}
