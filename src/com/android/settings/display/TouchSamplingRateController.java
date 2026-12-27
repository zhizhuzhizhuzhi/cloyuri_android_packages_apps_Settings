// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.Manifest;
import android.content.Context;
import android.content.pm.ProviderInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemProperties;
import android.os.UserHandle;
import android.os.UserManager;
import android.util.Log;

import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.preference.ListPreference;
import androidx.preference.PreferenceScreen;

import com.android.settings.R;
import com.android.settings.core.BasePreferenceController;
import com.android.settingslib.utils.ThreadUtils;

import org.cloyuri.hardware.TouchPollingProvider;

import java.util.ArrayList;
import java.util.TreeSet;

/** One preference for hardware reporting either two polling modes or discrete scan rates. */
public class TouchSamplingRateController extends BasePreferenceController
        implements DefaultLifecycleObserver {
    private static final String TAG = "TouchSamplingRate";
    private static final long REFRESH_MS = 2000;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRefresh = this::refresh;
    private final String mControlProperty;
    private final String mStatusPrefix;
    private final String mService;
    private boolean mPolling;
    private boolean mStarted;
    private boolean mRequestPending;
    private int mGeneration;
    private ListPreference mPreference;

    public TouchSamplingRateController(Context context, String key) {
        super(context, key);
        mControlProperty = context.getString(R.string.config_touch_sampling_control_property);
        mStatusPrefix = context.getString(R.string.config_touch_sampling_status_prefix);
        mService = context.getString(R.string.config_touch_sampling_service);
    }

    private boolean hasPollingProvider() {
        ProviderInfo provider = mContext.getPackageManager().resolveContentProvider(
                TouchPollingProvider.AUTHORITY, 0);
        return provider != null && provider.exported && provider.applicationInfo != null
                && provider.applicationInfo.isSystemApp()
                && UserHandle.getAppId(provider.applicationInfo.uid) == Process.SYSTEM_UID
                && Manifest.permission.WRITE_SECURE_SETTINGS.equals(provider.readPermission)
                && Manifest.permission.WRITE_SECURE_SETTINGS.equals(provider.writePermission);
    }

    private boolean hasScanRateControl() {
        return mContext.getResources().getBoolean(R.bool.config_show_touch_sampling_rate)
                && mControlProperty.matches("persist[.]sys[.][a-zA-Z0-9_.-]+")
                && mStatusPrefix.matches("sys[.][a-zA-Z0-9_.-]+[.]")
                && mService.matches("[a-zA-Z0-9_.-]+");
    }

    @Override
    public int getAvailabilityStatus() {
        mPolling = hasPollingProvider();
        return (mPolling || hasScanRateControl())
                && mContext.getSystemService(UserManager.class).isAdminUser()
                ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
    }

    @Override
    public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        resetRequests();
        mPreference = isAvailable() ? screen.findPreference(getPreferenceKey()) : null;
        if (mPreference == null) return;
        mPreference.setOnPreferenceChangeListener((preference, value) -> {
            String selected = String.valueOf(value);
            if (preference != mPreference || mPreference.findIndexOfValue(selected) < 0) return false;
            if (mPolling) {
                requestPollingMode(selected);
                return false; // Only display a value confirmed by the controller.
            }
            try {
                SystemProperties.set(mControlProperty, selected);
                mPreference.setSummary(R.string.touch_sampling_pending);
                mHandler.removeCallbacks(mRefresh);
                mHandler.post(mRefresh);
                return true;
            } catch (RuntimeException error) {
                Log.e(TAG, "Unable to save sampling mode", error);
                mPreference.setSummary(R.string.touch_sampling_failed);
                return false;
            }
        });
        refresh();
    }

    @Override
    public void onStart(LifecycleOwner owner) {
        mStarted = true;
        refresh();
    }

    @Override
    public void onStop(LifecycleOwner owner) {
        mStarted = false;
        resetRequests();
    }

    private void resetRequests() {
        mHandler.removeCallbacks(mRefresh);
        mGeneration++;
        mRequestPending = false;
    }

    private String pollingMode(String selected) {
        try {
            Bundle result = mContext.getContentResolver().call(
                    TouchPollingProvider.AUTHORITY, TouchPollingProvider.METHOD, selected, null);
            String mode = result == null ? null : result.getString(TouchPollingProvider.KEY_MODE);
            return TouchPollingProvider.isMode(mode) ? mode : null;
        } catch (RuntimeException error) {
            Log.w(TAG, "Polling provider unavailable", error);
            return null;
        }
    }

    private void requestPollingMode(String selected) {
        if (mRequestPending) return;
        mRequestPending = true;
        int generation = mGeneration;
        mPreference.setEnabled(false);
        mPreference.setSummary(R.string.touch_sampling_pending);
        ThreadUtils.postOnBackgroundThread(() -> {
            String mode = pollingMode(selected);
            mHandler.post(() -> {
                if (generation != mGeneration) return;
                mRequestPending = false;
                mPreference.setEnabled(mode != null);
                if (mode != null) mPreference.setValue(mode);
                if (selected != null && !selected.equals(mode)) {
                    mPreference.setSummary(R.string.touch_sampling_failed);
                } else if (mode == null) {
                    mPreference.setSummary(R.string.touch_sampling_unavailable);
                } else {
                    mPreference.setSummary(TouchPollingProvider.HIGH.equals(mode)
                            ? R.string.touch_sampling_high : R.string.touch_sampling_auto_summary);
                }
                if (mode == null && mStarted) mHandler.postDelayed(mRefresh, REFRESH_MS);
            });
        });
    }

    private void refresh() {
        mHandler.removeCallbacks(mRefresh);
        if (mPreference == null) return;
        if (mPolling) {
            mPreference.setEntries(new String[] {mContext.getString(R.string.touch_sampling_auto),
                    mContext.getString(R.string.touch_sampling_high)});
            mPreference.setEntryValues(new String[] {
                    TouchPollingProvider.AUTO, TouchPollingProvider.HIGH});
            requestPollingMode(null);
            return;
        }
        if (mStarted) mHandler.postDelayed(mRefresh, REFRESH_MS);
        TreeSet<Integer> rates = new TreeSet<>();
        for (String entry : SystemProperties.get(mStatusPrefix + "rates").split(",")) {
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
        int target = SystemProperties.getInt(mControlProperty, 0);
        int applied = SystemProperties.getInt(mStatusPrefix + "applied", -1);
        int current = SystemProperties.getInt(mStatusPrefix + "current", -1);
        String status = SystemProperties.get(mStatusPrefix + "status");
        boolean running = "running".equals(SystemProperties.get("init.svc." + mService));
        mPreference.setEnabled(running && !rates.isEmpty() && !"unavailable".equals(status));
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
