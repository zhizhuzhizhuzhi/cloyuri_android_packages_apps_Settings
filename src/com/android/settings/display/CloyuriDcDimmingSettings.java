// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.app.settings.SettingsEnums;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.CompoundButton;

import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settingslib.widget.MainSwitchPreference;

/** DC dimming for displays with a registered controller. */
public final class CloyuriDcDimmingSettings extends SettingsPreferenceFragment
        implements CompoundButton.OnCheckedChangeListener {
    private static final String KEY_MAIN_SWITCH = "cloyuri_dc_dimming_activated";

    private MainSwitchPreference mMainSwitch;
    private boolean mUpdating;

    private final ContentObserver mObserver = new ContentObserver(
            new Handler(Looper.getMainLooper())) {
        @Override
        public void onChange(boolean selfChange) {
            refresh();
        }
    };

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.DISPLAY;
    }

    @Override
    protected int getPreferenceScreenResId() {
        return R.xml.cloyuri_dc_dimming_settings;
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mMainSwitch = findPreference(KEY_MAIN_SWITCH);
        if (mMainSwitch != null) {
            mMainSwitch.addOnSwitchChangeListener(this);
        }
        refresh();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() != null) {
            getActivity().setTitle(R.string.cloyuri_dc_dimming_title);
        }
        getContentResolver().registerContentObserver(
                Settings.System.getUriFor(CloyuriDcDimmingPreferenceController.SETTING),
                false, mObserver);
        refresh();
    }

    @Override
    public void onPause() {
        getContentResolver().unregisterContentObserver(mObserver);
        super.onPause();
    }

    private void refresh() {
        if (mMainSwitch == null || getContext() == null) return;
        mUpdating = true;
        try {
            mMainSwitch.setChecked(CloyuriDcDimmingPreferenceController.isEnabled(getContext()));
        } finally {
            mUpdating = false;
        }
    }

    @Override
    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
        if (mUpdating || getContext() == null) return;
        if (!CloyuriDcDimmingPreferenceController.setEnabled(getContext(), isChecked)) {
            refresh();
        }
    }
}
