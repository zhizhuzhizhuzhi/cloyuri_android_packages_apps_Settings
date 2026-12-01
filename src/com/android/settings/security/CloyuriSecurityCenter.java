// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateFormat;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.settings.R;
import com.android.settings.core.InstrumentedFragment;
import com.android.settings.core.SubSettingLauncher;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CloyuriSecurityCenter extends InstrumentedFragment {
    private static final ExecutorService sExecutor = Executors.newSingleThreadExecutor();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());

    private TextView mHeroSummary;
    private TextView mCountJump;
    private TextView mCountSensors;
    private TextView mCountAppList;
    private TextView mCountClipboard;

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

        mHeroSummary = root.findViewById(R.id.sec_hero_summary);
        mCountJump = root.findViewById(R.id.sec_count_jump);
        mCountSensors = root.findViewById(R.id.sec_count_sensors);
        mCountAppList = root.findViewById(R.id.sec_count_applist);
        mCountClipboard = root.findViewById(R.id.sec_count_clipboard);



        root.findViewById(R.id.sec_btn_jump_log).setOnClickListener(v -> showJumpLogDialog());

        root.findViewById(R.id.sec_card_jump).setOnClickListener(v ->
                new SubSettingLauncher(requireContext())
                        .setDestination(CloyuriAppJumpRulesFragment.class.getName())
                        .setTitleRes(R.string.cloyuri_sec_app_jump_title)
                        .setSourceMetricsCategory(getMetricsCategory())
                        .launch());
        root.findViewById(R.id.sec_card_sensors).setOnClickListener(v ->
                launchPermissionList(CloyuriSecurityStore.MODE_SENSORS, R.string.cloyuri_sec_sensors_title));
        root.findViewById(R.id.sec_card_applist).setOnClickListener(v ->
                launchPermissionList(CloyuriSecurityStore.MODE_APP_LIST, R.string.cloyuri_sec_app_list_title));
        root.findViewById(R.id.sec_card_clipboard).setOnClickListener(v ->
                launchPermissionList(CloyuriSecurityStore.MODE_CLIPBOARD, R.string.cloyuri_sec_clipboard_title));

        root.findViewById(R.id.sec_row_permissions).setOnClickListener(v ->
                startActivitySafely(new Intent(Intent.ACTION_MANAGE_PERMISSIONS)));
        root.findViewById(R.id.sec_row_privacy).setOnClickListener(v ->
                startActivitySafely(new Intent(Intent.ACTION_REVIEW_PERMISSION_USAGE)));

        return root;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() != null) {
            getActivity().setTitle(R.string.cloyuri_security_center);
        }
        CloyuriSecurityStore.restoreSystemApps(requireContext());
        refreshStats();
    }

    private void launchPermissionList(String mode, int titleRes) {
        final Bundle args = new Bundle();
        args.putString(CloyuriAppPermissionListFragment.ARG_MODE, mode);
        args.putInt(CloyuriAppPermissionListFragment.ARG_TITLE_RES, titleRes);
        new SubSettingLauncher(requireContext())
                .setDestination(CloyuriAppPermissionListFragment.class.getName())
                .setArguments(args)
                .setTitleRes(titleRes)
                .setSourceMetricsCategory(getMetricsCategory())
                .launch();
    }

    private void startActivitySafely(Intent intent) {
        try {
            startActivity(intent);
        } catch (Exception ignored) {
        }
    }

    private void refreshStats() {
        final Context ctx = getContext();
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        sExecutor.execute(() -> {
            final int jumpRules = CloyuriSecurityStore.readJumpRules(appCtx).size();
            final boolean jumpGuardOn = CloyuriSecurityStore.isJumpGuardEnabled(appCtx);
            final int sensors = CloyuriSecurityStore.readDeniedPackages(
                    appCtx, CloyuriSecurityStore.MODE_SENSORS).size();
            final int appList = CloyuriSecurityStore.readDeniedPackages(
                    appCtx, CloyuriSecurityStore.MODE_APP_LIST).size();
            final int clip = CloyuriSecurityStore.readDeniedPackages(
                    appCtx, CloyuriSecurityStore.MODE_CLIPBOARD).size();
            final int blockedEvents = CloyuriSecurityStore.readJumpLogs(appCtx).size();

            mMainHandler.post(() -> {
                if (!isAdded()) return;
                final int totalRules = jumpRules + sensors + appList + clip;
                mHeroSummary.setText(getString(
                        R.string.cloyuri_sec_hero_summary, totalRules, blockedEvents));
                if (jumpRules > 0) {
                    mCountJump.setText(getString(R.string.cloyuri_sec_jump_rule_count, jumpRules));
                } else {
                    mCountJump.setText(jumpGuardOn
                            ? R.string.cloyuri_sec_jump_status_on
                            : R.string.cloyuri_sec_jump_status_off);
                }
                mCountSensors.setText(formatCount(sensors));
                mCountAppList.setText(formatCount(appList));
                mCountClipboard.setText(formatCount(clip));
            });
        });
    }

    private String formatCount(int count) {
        return count <= 0
                ? getString(R.string.cloyuri_sec_all_allowed)
                : getString(R.string.cloyuri_sec_denied_count, count);
    }

    private void showJumpLogDialog() {
        new SubSettingLauncher(requireContext())
                .setDestination(CloyuriBlockLogFragment.class.getName())
                .setTitleRes(R.string.cloyuri_sec_jump_log_title)
                .setSourceMetricsCategory(getMetricsCategory())
                .launch();
    }
}
