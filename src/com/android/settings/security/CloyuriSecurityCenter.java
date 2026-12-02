// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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

        mCountJump = root.findViewById(R.id.sec_count_jump);

        root.findViewById(R.id.sec_btn_jump_log).setOnClickListener(v -> showJumpLogDialog());

        root.findViewById(R.id.sec_card_jump).setOnClickListener(v ->
                new SubSettingLauncher(requireContext())
                        .setDestination(CloyuriAppJumpRulesFragment.class.getName())
                        .setTitleRes(R.string.cloyuri_sec_app_jump_title)
                        .setSourceMetricsCategory(getMetricsCategory())
                        .launch());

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

    private void refreshStats() {
        final Context ctx = getContext();
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        sExecutor.execute(() -> {
            final int jumpRules = CloyuriSecurityStore.readJumpRules(appCtx).size();
            final boolean jumpGuardOn = CloyuriSecurityStore.isJumpGuardEnabled(appCtx);

            mMainHandler.post(() -> {
                if (!isAdded()) return;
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
