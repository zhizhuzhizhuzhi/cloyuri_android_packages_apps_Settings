// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.preference.ListPreference;
import androidx.preference.PreferenceScreen;

import com.android.settings.R;
import com.android.settings.core.BasePreferenceController;
import com.android.settings.widget.SeekBarPreference;

/** Settings entry for a device's privileged fan controller. */
public class CoolingFanController extends BasePreferenceController implements DefaultLifecycleObserver {
    public static final String KEY_MODE = "cooling_fan_mode";
    private static final String MANUAL_SPEED = "cooling_fan_manual_speed";
    private static final long REFRESH_MS = 2000;

    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRefresh = this::refresh;
    private ListPreference mMode;
    private SeekBarPreference mSpeed;
    private boolean mStarted;

    public CoolingFanController(Context context, String key) {
        super(context, key);
    }

    @Override
    public int getAvailabilityStatus() {
        return CoolingFanControl.isSupported(mContext) ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
    }

    @Override
    public void onStart(LifecycleOwner owner) {
        mStarted = true;
        refresh();
    }

    @Override
    public void onStop(LifecycleOwner owner) {
        mStarted = false;
        mHandler.removeCallbacks(mRefresh);
    }

    @Override
    public void onDestroy(LifecycleOwner owner) {
        mStarted = false;
        mHandler.removeCallbacks(mRefresh);
        detach();
    }

    private void detach() {
        if (mMode != null) mMode.setOnPreferenceChangeListener(null);
        if (mSpeed != null) mSpeed.setOnPreferenceChangeListener(null);
        mMode = null;
        mSpeed = null;
    }

    @Override
    public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        mHandler.removeCallbacks(mRefresh);
        detach();
        if (!isAvailable()) return;
        mMode = screen.findPreference(getPreferenceKey());
        mSpeed = screen.findPreference(MANUAL_SPEED);
        if (mMode == null || mSpeed == null) return;
        mSpeed.setContinuousUpdates(false);
        mSpeed.setOnPreferenceChangeListener((preference, value) -> {
            if (preference != mSpeed || !(value instanceof Integer speed)) return false;
            boolean ok = CoolingFanControl.selectSpeed(mContext, speed);
            mMode.setSummary(ok ? R.string.cloyuri_fan_pending : R.string.cloyuri_fan_write_failed);
            return ok;
        });
        mMode.setOnPreferenceChangeListener((preference, value) -> {
            if (preference != mMode || !(value instanceof String mode)) return false;
            boolean ok = CoolingFanControl.selectMode(mContext, mode);
            if (ok) mSpeed.setEnabled("manual".equals(mode));
            mMode.setSummary(ok ? R.string.cloyuri_fan_pending : R.string.cloyuri_fan_write_failed);
            return ok;
        });
        refresh();
    }

    private void refresh() {
        mHandler.removeCallbacks(mRefresh);
        if (mMode == null || mSpeed == null) return;
        CoolingFanControl.State state = CoolingFanControl.read(mContext);
        mMode.setEnabled(state.available());
        mMode.setValue(state.mode());
        mSpeed.setEnabled(state.available() && state.target() > 0);
        if (state.available()) {
            mSpeed.setMin(state.min());
            mSpeed.setMax(state.max());
            int speed = state.speed(mContext);
            mSpeed.setProgress(speed);
            mSpeed.setSummary(mContext.getString(R.string.cloyuri_fan_selected_speed, speed * 1000));
        } else {
            mSpeed.setSummary(R.string.cloyuri_fan_unavailable);
        }
        int message = state.message();
        mMode.setSummary(message != 0 ? mContext.getString(message)
                : mContext.getString(R.string.cloyuri_fan_status, state.applied(), state.rpm()));
        if (mStarted && isAvailable()) mHandler.postDelayed(mRefresh, REFRESH_MS);
    }

    /** Keeps search indexing and visibility consistent with the mode preference. */
    public static final class SpeedController extends BasePreferenceController {
        public SpeedController(Context context, String key) {
            super(context, key);
        }

        @Override
        public int getAvailabilityStatus() {
            return CoolingFanControl.isSupported(mContext) ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
        }
    }
}
