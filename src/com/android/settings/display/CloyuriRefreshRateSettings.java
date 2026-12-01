// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.app.settings.SettingsEnums;
import android.content.Context;
import android.graphics.drawable.Drawable;

import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.android.settings.R;
import com.android.settings.widget.RadioButtonPickerFragment;
import com.android.settingslib.widget.CandidateInfo;
import com.android.settingslib.widget.FooterPreference;

import java.util.ArrayList;
import java.util.List;

/** AOSPA-style Refresh rate picker screen (radio rates + Adaptive switch + Footer). */
public final class CloyuriRefreshRateSettings extends RadioButtonPickerFragment {
    private static final String KEY_VRR_PREF = "cloyuri_refresh_rate_vrr";

    private SwitchPreferenceCompat mVrrSwitchPref;

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.DISPLAY;
    }

    @Override
    protected int getPreferenceScreenResId() {
        return R.xml.cloyuri_refresh_rate_settings;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() != null) {
            getActivity().setTitle(R.string.cloyuri_refresh_rate);
        }
        updateVrrPref();
    }

    @Override
    protected void addStaticPreferences(PreferenceScreen screen) {
        mVrrSwitchPref = new SwitchPreferenceCompat(screen.getContext());
        mVrrSwitchPref.setKey(KEY_VRR_PREF);
        mVrrSwitchPref.setPersistent(false);
        mVrrSwitchPref.setTitle(R.string.cloyuri_refresh_adaptive);
        mVrrSwitchPref.setSummary(R.string.cloyuri_refresh_adaptive_summary);
        mVrrSwitchPref.setOnPreferenceChangeListener((pref, newValue) -> {
            boolean ok = CloyuriRefreshRateController.setAdaptiveEnabled(
                    requireContext(), (Boolean) newValue);
            updateVrrPref();
            return ok;
        });
        screen.addPreference(mVrrSwitchPref);
        updateVrrPref();

        FooterPreference footer = new FooterPreference(screen.getContext());
        footer.setTitle(R.string.cloyuri_refresh_footer);
        footer.setSelectable(false);
        screen.addPreference(footer);
    }

    private void updateVrrPref() {
        if (mVrrSwitchPref == null || getContext() == null) return;
        float current = CloyuriRefreshRateController.getEffectiveRate(getContext());
        boolean possible = CloyuriRefreshRateController.isAdaptivePossible(current);
        mVrrSwitchPref.setEnabled(possible);
        mVrrSwitchPref.setChecked(possible && CloyuriRefreshRateController.isAdaptiveEnabled(getContext()));
    }

    @Override
    protected List<? extends CandidateInfo> getCandidates() {
        Context ctx = requireContext();
        List<CandidateInfo> list = new ArrayList<>();
        for (float rate : CloyuriRefreshRateController.getSupportedRates(ctx)) {
            String key = Float.toString(rate);
            String label = getString(R.string.cloyuri_refresh_hz,
                    CloyuriRefreshRateController.formatRateNumber(rate));
            list.add(new RateCandidateInfo(key, label));
        }
        return list;
    }

    @Override
    protected String getDefaultKey() {
        return Float.toString(CloyuriRefreshRateController.getEffectiveRate(requireContext()));
    }

    @Override
    protected boolean setDefaultKey(String key) {
        try {
            float target = Float.parseFloat(key);
            boolean ok = CloyuriRefreshRateController.setRefreshRate(requireContext(), target);
            updateVrrPref();
            return ok;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static final class RateCandidateInfo extends CandidateInfo {
        private final String mKey;
        private final CharSequence mLabel;

        RateCandidateInfo(String key, CharSequence label) {
            super(true);
            mKey = key;
            mLabel = label;
        }

        @Override public CharSequence loadLabel() { return mLabel; }
        @Override public Drawable loadIcon() { return null; }
        @Override public String getKey() { return mKey; }
    }
}
