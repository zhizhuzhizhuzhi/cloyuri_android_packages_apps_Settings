/* SPDX-License-Identifier: Apache-2.0 */
package com.android.settings.security;

import android.app.settings.SettingsEnums;
import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;

import androidx.preference.Preference;

import com.android.settings.R;
import com.android.settings.core.BasePreferenceController;
import com.android.settings.core.SubSettingLauncher;

/**
 * Integrates Cloyuri Security Center features directly into Settings -> Security & privacy.
 */
public class CloyuriSecurityEntryPreferenceController extends BasePreferenceController {

    public static final String KEY_APP_JUMP = "cloyuri_sec_app_jump";
    public static final String KEY_SENSORS = "cloyuri_sec_sensors";
    public static final String KEY_APP_LIST = "cloyuri_sec_app_list";
    public static final String KEY_CLIPBOARD = "cloyuri_sec_clipboard";
    public static final String KEY_BY_APP = "cloyuri_sec_by_app";
    public static final String KEY_OVERVIEW = "cloyuri_sec_overview";

    public CloyuriSecurityEntryPreferenceController(Context context, String preferenceKey) {
        super(context, preferenceKey);
    }

    @Override
    public int getAvailabilityStatus() {
        return AVAILABLE;
    }

    @Override
    public CharSequence getSummary() {
        final String key = getPreferenceKey();
        if (KEY_APP_JUMP.equals(key)) {
            final int rules = CloyuriSecurityStore.readJumpRules(mContext).size();
            final boolean on = CloyuriSecurityStore.isJumpGuardEnabled(mContext);
            if (rules > 0) {
                return mContext.getString(R.string.cloyuri_sec_jump_rule_count, rules);
            }
            return mContext.getString(on
                    ? R.string.cloyuri_sec_jump_status_on
                    : R.string.cloyuri_sec_jump_status_off);
        } else if (KEY_SENSORS.equals(key)) {
            return formatDeniedSummary(CloyuriSecurityStore.MODE_SENSORS);
        } else if (KEY_APP_LIST.equals(key)) {
            return formatDeniedSummary(CloyuriSecurityStore.MODE_APP_LIST);
        } else if (KEY_CLIPBOARD.equals(key)) {
            return formatDeniedSummary(CloyuriSecurityStore.MODE_CLIPBOARD);
        } else if (KEY_BY_APP.equals(key)) {
            return mContext.getString(R.string.cloyuri_sec_by_app_summary);
        } else if (KEY_OVERVIEW.equals(key)) {
            final int jumpRules = CloyuriSecurityStore.readJumpRules(mContext).size();
            final int sensors = CloyuriSecurityStore.readDeniedPackages(
                    mContext, CloyuriSecurityStore.MODE_SENSORS).size();
            final int appList = CloyuriSecurityStore.readDeniedPackages(
                    mContext, CloyuriSecurityStore.MODE_APP_LIST).size();
            final int clipboard = CloyuriSecurityStore.readDeniedPackages(
                    mContext, CloyuriSecurityStore.MODE_CLIPBOARD).size();
            final int logs = CloyuriSecurityStore.readJumpLogs(mContext).size();
            return mContext.getString(
                    R.string.cloyuri_sec_hero_summary,
                    jumpRules + sensors + appList + clipboard,
                    logs);
        }
        return super.getSummary();
    }

    private CharSequence formatDeniedSummary(String mode) {
        final int count = CloyuriSecurityStore.readDeniedPackages(mContext, mode).size();
        if (count == 0) {
            return mContext.getString(R.string.cloyuri_sec_all_allowed);
        }
        return mContext.getString(R.string.cloyuri_sec_denied_count, count);
    }

    @Override
    public boolean handlePreferenceTreeClick(Preference preference) {
        if (!TextUtils.equals(preference.getKey(), getPreferenceKey())) {
            return false;
        }
        final String key = getPreferenceKey();
        if (KEY_APP_JUMP.equals(key)) {
            new SubSettingLauncher(mContext)
                    .setDestination(CloyuriAppJumpRulesFragment.class.getName())
                    .setTitleRes(R.string.cloyuri_sec_app_jump_title)
                    .setSourceMetricsCategory(SettingsEnums.SECURITY)
                    .launch();
            return true;
        } else if (KEY_SENSORS.equals(key)) {
            launchPermList(CloyuriSecurityStore.MODE_SENSORS, R.string.cloyuri_sec_sensors_title);
            return true;
        } else if (KEY_APP_LIST.equals(key)) {
            launchPermList(CloyuriSecurityStore.MODE_APP_LIST, R.string.cloyuri_sec_app_list_title);
            return true;
        } else if (KEY_CLIPBOARD.equals(key)) {
            launchPermList(CloyuriSecurityStore.MODE_CLIPBOARD, R.string.cloyuri_sec_clipboard_title);
            return true;
        } else if (KEY_BY_APP.equals(key)) {
            new SubSettingLauncher(mContext)
                    .setDestination(CloyuriPerAppSecurityFragment.class.getName())
                    .setTitleRes(R.string.cloyuri_sec_by_app_title)
                    .setSourceMetricsCategory(SettingsEnums.SECURITY)
                    .launch();
            return true;
        } else if (KEY_OVERVIEW.equals(key)) {
            new SubSettingLauncher(mContext)
                    .setDestination(CloyuriSecurityCenter.class.getName())
                    .setTitleRes(R.string.cloyuri_security_center)
                    .setSourceMetricsCategory(SettingsEnums.SECURITY)
                    .launch();
            return true;
        }
        return false;
    }

    private void launchPermList(String mode, int titleRes) {
        final Bundle args = new Bundle();
        args.putString(CloyuriAppPermissionListFragment.ARG_MODE, mode);
        args.putInt(CloyuriAppPermissionListFragment.ARG_TITLE_RES, titleRes);
        new SubSettingLauncher(mContext)
                .setDestination(CloyuriAppPermissionListFragment.class.getName())
                .setArguments(args)
                .setTitleRes(titleRes)
                .setSourceMetricsCategory(SettingsEnums.SECURITY)
                .launch();
    }
}
