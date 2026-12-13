// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemProperties;
import android.os.UserManager;
import android.util.Log;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.preference.ListPreference;
import androidx.preference.PreferenceScreen;
import com.android.settings.R;
import com.android.settings.core.BasePreferenceController;
import com.android.settingslib.utils.ThreadUtils;
import java.util.ArrayList;
import java.util.TreeSet;

/** Device-independent UI for the optional touch sampling backend. */
public class TouchSamplingRateController extends BasePreferenceController
        implements DefaultLifecycleObserver {
    private static final String POLLING_PROVIDER = "org.cloyuri.device.touch.settings";
    private boolean mPolling;
    private boolean mRequestPending;
    private static final String TARGET = "persist.sys.touch_sampling_rate";
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private ListPreference mPreference;
    private final Runnable mRefresh = new Runnable() {
        @Override public void run() { refresh(); if (!mPolling) mHandler.postDelayed(this, 2000); }
    };
    public TouchSamplingRateController(Context context, String key) { super(context, key); }
    @Override public int getAvailabilityStatus() {
        android.content.pm.ProviderInfo provider =
                mContext.getPackageManager().resolveContentProvider(POLLING_PROVIDER, 0);
        mPolling = provider != null && provider.applicationInfo.isSystemApp()
                && provider.applicationInfo.uid == android.os.Process.SYSTEM_UID;
        return (mPolling || mContext.getResources().getBoolean(R.bool.config_show_touch_sampling_rate))
                && mContext.getSystemService(UserManager.class).isAdminUser()
                ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
    }
    @Override public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        if (!isAvailable()) return;
        mPreference = screen.findPreference(getPreferenceKey());
        mPreference.setOnPreferenceChangeListener((preference, value) -> {
            String selected = String.valueOf(value);
            if (mPreference.findIndexOfValue(selected) < 0) return false;
            if (mPolling) {
                requestPollingMode(selected);
                return false; // Reflect only the mode the hardware confirms.
            }
            try {
                SystemProperties.set(TARGET, selected);
                mPreference.setSummary(R.string.touch_sampling_pending);
                mHandler.post(this::refresh);
                return true;
            } catch (RuntimeException error) {
                Log.e("TouchSamplingRate", "Unable to save sampling mode", error);
                mPreference.setSummary(R.string.touch_sampling_failed);
                return false;
            }
        });
        refresh();
    }
    @Override public void onStart(LifecycleOwner owner) {
        mHandler.removeCallbacks(mRefresh);
        mHandler.post(mRefresh);
    }
    @Override public void onStop(LifecycleOwner owner) { mHandler.removeCallbacks(mRefresh); }
    private String pollingMode(String selected) {
        try {
            Bundle result = mContext.getContentResolver().call(
                    POLLING_PROVIDER, "pollingMode", selected, null);
            return result == null ? null : result.getString("mode");
        } catch (RuntimeException e) {
            Log.w("TouchSamplingRate", "Polling provider unavailable", e);
            return null;
        }
    }

    private void requestPollingMode(String selected) {
        if (mRequestPending) return;
        mRequestPending = true;
        mPreference.setEnabled(false);
        mPreference.setSummary(R.string.touch_sampling_pending);
        ThreadUtils.postOnBackgroundThread(() -> {
            String mode = pollingMode(selected);
            mHandler.post(() -> {
                mRequestPending = false;
                mPreference.setEnabled(mode != null || selected != null);
                if (selected != null && !selected.equals(mode)) {
                    mPreference.setSummary(R.string.touch_sampling_failed);
                } else if (mode == null) {
                    mPreference.setSummary(R.string.touch_sampling_unavailable);
                } else {
                    mPreference.setValue(mode);
                    mPreference.setSummary("1".equals(mode)
                            ? R.string.touch_sampling_high : R.string.touch_sampling_auto_summary);
                }
            });
        });
    }

    private void refresh() {
        if (mPreference == null) return;
        if (mPolling) {
            if (mPreference.getEntries() == null) {
                mPreference.setEntries(new String[] {mContext.getString(R.string.touch_sampling_auto),
                        mContext.getString(R.string.touch_sampling_high)});
                mPreference.setEntryValues(new String[] {"0", "1"});
            }
            requestPollingMode(null);
            return;
        }
        TreeSet<Integer> rates = new TreeSet<>();
        for (String entry : SystemProperties.get("sys.touch_sampling.rates").split(",")) {
            try {
                int rate = Integer.parseInt(entry);
                if (rate > 0 && rate <= 10000) rates.add(rate);
            } catch (NumberFormatException ignored) { }
        }
        ArrayList<String> labels = new ArrayList<>(), values = new ArrayList<>();
        labels.add(mContext.getString(R.string.touch_sampling_auto));
        values.add("0");
        for (int rate : rates) {
            labels.add(mContext.getString(R.string.touch_sampling_hz, rate));
            values.add(Integer.toString(rate));
        }
        mPreference.setEntries(labels.toArray(new String[0]));
        mPreference.setEntryValues(values.toArray(new String[0]));
        int target = SystemProperties.getInt(TARGET, 0);
        int applied = SystemProperties.getInt("sys.touch_sampling.applied", -1);
        int current = SystemProperties.getInt("sys.touch_sampling.current", -1);
        String status = SystemProperties.get("sys.touch_sampling.status");
        boolean running = "running".equals(SystemProperties.get("init.svc.touch_sampling"));
        mPreference.setEnabled(running && !rates.isEmpty());
        mPreference.setValue(values.contains(Integer.toString(target)) ? Integer.toString(target) : "0");
        if (!running || rates.isEmpty() || "unavailable".equals(status)) {
            mPreference.setSummary(R.string.touch_sampling_unavailable);
        } else if ("suspended".equals(status)) {
            mPreference.setSummary(R.string.touch_sampling_suspended);
        } else if ("unsupported".equals(status)) {
            mPreference.setSummary(R.string.touch_sampling_unsupported);
        } else if (!"ready".equals(status) || applied != target || (target != 0 && current != target)) {
            mPreference.setSummary(R.string.touch_sampling_pending);
        } else if (target == 0) {
            mPreference.setSummary(R.string.touch_sampling_auto_summary);
        } else {
            mPreference.setSummary(mContext.getString(R.string.touch_sampling_active_summary, current));
        }
    }
}
