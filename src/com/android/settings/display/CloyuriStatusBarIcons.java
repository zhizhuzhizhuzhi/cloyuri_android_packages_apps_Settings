// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.app.settings.SettingsEnums;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceGroup;
import androidx.preference.SwitchPreferenceCompat;

import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

public final class CloyuriStatusBarIcons extends SettingsPreferenceFragment {
    private static final String HIDE_LIST = "icon_blacklist";
    private static final String NETWORK_SPEED_SLOT = "network_speed";
    private static final String HIDE_SPEED_WHEN_IDLE = "cloyuri_network_speed_hide_when_idle";
    private static final String NETWORK_SPEED_MODE_KEY = "cloyuri_network_speed_mode";
    private static final String NETWORK_SPEED_THRESHOLD = "cloyuri_network_speed_hide_threshold";
    private static final int MIN_THRESHOLD_KB_PER_SECOND = 1;
    private static final int MAX_THRESHOLD_KB_PER_SECOND = 10;
    private static final String MODE_OFF = "off";
    private static final String MODE_ALWAYS = "always";
    private static final String MODE_HIDE_WHEN_IDLE = "hide_when_idle";

    private static final String QS_LAYOUT = "cloyuri_qs_layout";
    private static final String NOTIFICATION_ICON_STYLE = "cloyuri_notification_icon_style";
    private ListPreference mNetworkSpeedThreshold;

    private final ContentObserver mObserver = new ContentObserver(new Handler(Looper.getMainLooper())) {
        @Override public void onChange(boolean selfChange) { refresh(); }
    };

    @Override public int getMetricsCategory() { return SettingsEnums.SETTINGS_SYSTEM_CATEGORY; }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        addPreferencesFromResource(R.xml.cloyuri_status_bar_icons);
        bindGroup(getPreferenceScreen());
        final ListPreference layout = findPreference(QS_LAYOUT);
        layout.setEntries(new CharSequence[] {
                getText(R.string.cloyuri_qs_standard), getText(R.string.cloyuri_qs_continuous)});
        layout.setEntryValues(new String[] {"0", "1"});
        layout.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
        layout.setOnPreferenceChangeListener((p, value) -> Settings.Secure.putInt(
                getContentResolver(), QS_LAYOUT, "1".equals(value) ? 1 : 0));
        final ListPreference style = findPreference(NOTIFICATION_ICON_STYLE);
        style.setEntries(new CharSequence[] {
                getText(R.string.cloyuri_notification_icon_default),
                getText(R.string.cloyuri_notification_icon_color)});
        style.setEntryValues(new String[] {"0", "1"});
        style.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
        style.setOnPreferenceChangeListener((p, value) -> Settings.Secure.putInt(
                getContentResolver(), NOTIFICATION_ICON_STYLE, "1".equals(value) ? 1 : 0));
        mNetworkSpeedThreshold = findPreference(NETWORK_SPEED_THRESHOLD);
        int count = MAX_THRESHOLD_KB_PER_SECOND - MIN_THRESHOLD_KB_PER_SECOND + 1;
        CharSequence[] entries = new CharSequence[count];
        CharSequence[] values = new CharSequence[count];
        for (int i = 0; i < count; i++) {
            int threshold = MIN_THRESHOLD_KB_PER_SECOND + i;
            entries[i] = getString(R.string.cloyuri_network_speed_threshold_value, threshold);
            values[i] = Integer.toString(threshold);
        }
        mNetworkSpeedThreshold.setEntries(entries);
        mNetworkSpeedThreshold.setEntryValues(values);
        mNetworkSpeedThreshold.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
        mNetworkSpeedThreshold.setOnPreferenceChangeListener((pref, value) ->
                Settings.Secure.putInt(getContentResolver(), NETWORK_SPEED_THRESHOLD,
                        Integer.parseInt(value.toString())));
        refresh();
    }

    private void bindGroup(PreferenceGroup group) {
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference pref = group.getPreference(i);
            if (pref instanceof PreferenceGroup) {
                bindGroup((PreferenceGroup) pref);
                continue;
            }
            pref.setPersistent(false);
            if (pref instanceof ListPreference && NETWORK_SPEED_MODE_KEY.equals(pref.getKey())) {
                pref.setOnPreferenceChangeListener((p, value) -> {
                    String mode = String.valueOf(value);
                    Set<String> hidden = readHiddenSlots();
                    boolean hideWhenIdle = false;
                    if (MODE_OFF.equals(mode)) {
                        hidden.add(NETWORK_SPEED_SLOT);
                    } else if (MODE_HIDE_WHEN_IDLE.equals(mode)) {
                        hidden.remove(NETWORK_SPEED_SLOT);
                        hideWhenIdle = true;
                    } else {
                        hidden.remove(NETWORK_SPEED_SLOT);
                    }
                    boolean ok1 = Settings.Secure.putInt(getContentResolver(),
                            HIDE_SPEED_WHEN_IDLE, hideWhenIdle ? 1 : 0);
                    boolean ok2 = Settings.Secure.putString(getContentResolver(), HIDE_LIST,
                            TextUtils.join(",", hidden));
                    refresh();
                    return ok1 && ok2;
                });
            } else if (pref instanceof SwitchPreferenceCompat) {
                pref.setOnPreferenceChangeListener((p, value) -> {
                    Set<String> hidden = readHiddenSlots();
                    if ((boolean) value) hidden.remove(p.getKey());
                    else hidden.add(p.getKey());
                    return Settings.Secure.putString(getContentResolver(), HIDE_LIST,
                            TextUtils.join(",", hidden));
                });
            }
        }
    }

    private Set<String> readHiddenSlots() {
        String saved = Settings.Secure.getString(getContentResolver(), HIDE_LIST);
        if (saved != null) {
            Set<String> hidden = new LinkedHashSet<>(Arrays.asList(saved.split(",")));
            hidden.remove("");
            return hidden;
        }
        String pkg = getString(com.android.internal.R.string.config_systemUIServiceComponent)
                .split("/", 2)[0];
        try {
            Resources res = requireContext().getPackageManager().getResourcesForApplication(pkg);
            int id = res.getIdentifier("config_statusBarIconsToExclude", "array", pkg);
            if (id != 0) return new LinkedHashSet<>(Arrays.asList(res.getStringArray(id)));
        } catch (PackageManager.NameNotFoundException ignored) { }
        return new LinkedHashSet<>();
    }

    private void refresh() {
        if (getPreferenceScreen() == null) return;
        final ListPreference layout = findPreference(QS_LAYOUT);
        layout.setValue(Settings.Secure.getInt(getContentResolver(), QS_LAYOUT, 0)
                == 1 ? "1" : "0");
        final ListPreference style = findPreference(NOTIFICATION_ICON_STYLE);
        style.setValue(Settings.Secure.getInt(getContentResolver(), NOTIFICATION_ICON_STYLE, 0)
                == 1 ? "1" : "0");
        refreshGroup(getPreferenceScreen(), readHiddenSlots());
    }

    private void refreshGroup(PreferenceGroup group, Set<String> hidden) {
        for (int i = 0; i < group.getPreferenceCount(); i++) {
            Preference pref = group.getPreference(i);
            if (pref instanceof PreferenceGroup) {
                refreshGroup((PreferenceGroup) pref, hidden);
            } else if (pref instanceof ListPreference && NETWORK_SPEED_MODE_KEY.equals(pref.getKey())) {
                ListPreference listPref = (ListPreference) pref;
                String mode;
                if (hidden.contains(NETWORK_SPEED_SLOT)) {
                    mode = MODE_OFF;
                } else if (Settings.Secure.getInt(getContentResolver(),
                        HIDE_SPEED_WHEN_IDLE, 0) != 0) {
                    mode = MODE_HIDE_WHEN_IDLE;
                } else {
                    mode = MODE_ALWAYS;
                }
                mNetworkSpeedThreshold.setVisible(MODE_HIDE_WHEN_IDLE.equals(mode));
                int threshold = Settings.Secure.getInt(getContentResolver(),
                        NETWORK_SPEED_THRESHOLD, MIN_THRESHOLD_KB_PER_SECOND);
                mNetworkSpeedThreshold.setValue(Integer.toString(
                        Math.clamp(threshold, MIN_THRESHOLD_KB_PER_SECOND, MAX_THRESHOLD_KB_PER_SECOND)));
                listPref.setValue(mode);
                int idx = listPref.findIndexOfValue(mode);
                if (idx >= 0 && listPref.getEntries() != null) {
                    listPref.setSummary(listPref.getEntries()[idx]);
                }
            } else if (pref instanceof SwitchPreferenceCompat) {
                ((SwitchPreferenceCompat) pref).setChecked(!hidden.contains(pref.getKey()));
            }
        }
    }

    @Override public void onResume() {
        super.onResume();
        if (getActivity() != null) {
            getActivity().setTitle(R.string.cloyuri_status_icons);
        }
        getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor(NOTIFICATION_ICON_STYLE), false, mObserver);
        getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor(QS_LAYOUT), false, mObserver);
        getContentResolver().registerContentObserver(Settings.Secure.getUriFor(HIDE_LIST),
                false, mObserver);
        getContentResolver().registerContentObserver(Settings.Secure.getUriFor(HIDE_SPEED_WHEN_IDLE),
                false, mObserver);
        getContentResolver().registerContentObserver(
                Settings.Secure.getUriFor(NETWORK_SPEED_THRESHOLD), false, mObserver);
        refresh();
    }

    @Override public void onPause() {
        getContentResolver().unregisterContentObserver(mObserver);
        super.onPause();
    }
}
