// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.content.Context;
import android.os.SystemProperties;
import android.os.Handler;
import android.os.Looper;
import android.os.UserManager;
import android.util.Log;

import androidx.preference.ListPreference;
import androidx.preference.PreferenceScreen;
import com.android.settings.widget.SeekBarPreference;

import com.android.settings.R;
import com.android.settings.core.BasePreferenceController;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;

/** Settings entry for the device's privileged fan controller. */
public class HonorFanController extends BasePreferenceController implements DefaultLifecycleObserver {
    private static final String TARGET = "persist.sys.cloyuri.fan.target";
    private static final String MANUAL_SPEED = "honor_fan_manual_speed";
    private static final String PREFS = "honor_fan";
    private static final int AUTO = -1;
    private static final int OFF = 0;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private ListPreference mMode;
    private SeekBarPreference mSpeed;
    private int mMinSpeed;
    private int mMaxSpeed;
    private final Runnable mRefresh = new Runnable() {
        @Override public void run() {
            refresh();
            mHandler.postDelayed(this, 2000);
        }
    };

    @Override public void onStart(LifecycleOwner owner) {
        mHandler.removeCallbacks(mRefresh);
        mHandler.post(mRefresh);
    }
    @Override public void onStop(LifecycleOwner owner) { mHandler.removeCallbacks(mRefresh); }

    private void refresh() {
        if (mMode == null || mSpeed == null) return;
        mMinSpeed = (SystemProperties.getInt("sys.cloyuri.fan.min", 0) + 999) / 1000;
        mMaxSpeed = SystemProperties.getInt("sys.cloyuri.fan.max", 0) / 1000;
        final boolean available = mMinSpeed > 0 && mMaxSpeed >= mMinSpeed
                && "running".equals(SystemProperties.get("init.svc.cloyuri_honor_fan"));
        mMode.setEnabled(available);
        final int target = SystemProperties.getInt(TARGET, AUTO);
        mMode.setValue(target > 0 ? "manual" : target == OFF ? "off" : "auto");
        mSpeed.setEnabled(available && target > 0);
        if (available) {
            mSpeed.setMin(mMinSpeed);
            mSpeed.setMax(mMaxSpeed);
            mSpeed.setProgress(Math.clamp(target > 0 ? target / 1000 : savedSpeed(),
                    mMinSpeed, mMaxSpeed));
        }
        if (available) {
            mSpeed.setSummary(mContext.getString(R.string.cloyuri_fan_selected_speed,
                    mSpeed.getProgress() * 1000));
        }
        final String status = SystemProperties.get("sys.cloyuri.fan.status");
        final int rpm = SystemProperties.getInt("sys.cloyuri.fan.rpm", -1);
        final int applied = SystemProperties.getInt("sys.cloyuri.fan.applied", -1);
        final int message = !available ? R.string.cloyuri_fan_unavailable
                : "write_failed".equals(status) ? R.string.cloyuri_fan_write_failed
                : "sensor_failed".equals(status) ? R.string.cloyuri_fan_sensor_failed
                : !"ready".equals(status) || rpm < 0 ? R.string.cloyuri_fan_pending : 0;
        mMode.setSummary(message != 0 ? mContext.getString(message)
                : mContext.getString(R.string.cloyuri_fan_status, applied, rpm));
    }

    public HonorFanController(Context context, String key) {
        super(context, key);
    }

    @Override
    public int getAvailabilityStatus() {
        return mContext.getResources().getBoolean(R.bool.config_cloyuri_show_fan_control)
                && mContext.getSystemService(UserManager.class).isAdminUser()
                ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
    }

    @Override
    public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        if (!isAvailable()) return;
        final ListPreference mode = screen.findPreference(getPreferenceKey());
        final SeekBarPreference speed = screen.findPreference(MANUAL_SPEED);
        mMode = mode;
        mSpeed = speed;
        speed.setContinuousUpdates(false);
        refresh();
        speed.setOnPreferenceChangeListener((preference, value) -> {
            final int selected = (Integer) value;
            if (selected < mMinSpeed || selected > mMaxSpeed
                    || !setTarget(selected * 1000)) return false;
            mContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putInt(MANUAL_SPEED, selected).apply();
            return true;
        });
        mode.setOnPreferenceChangeListener((preference, value) -> {
            final String selected = (String) value;
            final int next = switch (selected) {
                case "auto" -> AUTO;
                case "off" -> OFF;
                case "manual" -> speed.getProgress() * 1000;
                default -> Integer.MIN_VALUE;
            };
            if (next == Integer.MIN_VALUE || !setTarget(next)) return false;
            speed.setEnabled(next > 0);
            mode.setSummary(R.string.cloyuri_fan_pending);
            return true;
        });
    }

    private int savedSpeed() {
        final int speed = mContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getInt(MANUAL_SPEED, mMinSpeed);
        return Math.clamp(speed, mMinSpeed, mMaxSpeed);
    }

    private static boolean setTarget(int target) {
        try {
            SystemProperties.set(TARGET, Integer.toString(target));
            return true;
        } catch (RuntimeException error) {
            Log.e("HonorFanController", "Unable to update fan target", error);
            return false;
        }
    }

    /** Keeps search indexing and visibility consistent with the mode preference. */
    public static final class SpeedController extends BasePreferenceController {
        public SpeedController(Context context, String key) {
            super(context, key);
        }

        @Override
        public int getAvailabilityStatus() {
            return mContext.getResources().getBoolean(R.bool.config_cloyuri_show_fan_control)
                    && mContext.getSystemService(UserManager.class).isAdminUser()
                    ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
        }
    }
}
