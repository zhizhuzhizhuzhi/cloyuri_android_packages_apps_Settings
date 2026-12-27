// SPDX-License-Identifier: Apache-2.0
package com.android.settings.fuelgauge;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemProperties;
import android.os.UserManager;
import android.util.Log;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;
import com.android.settings.R;
import com.android.settings.core.BasePreferenceController;

/** UI for the device charging backend; it never writes hardware nodes itself. */
public class ChargingProtectionController extends BasePreferenceController
        implements DefaultLifecycleObserver {
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private Preference mPreference;
    private final Runnable mRefresh = new Runnable() {
        @Override public void run() { refresh(); mHandler.postDelayed(this, 2000); }
    };
    public ChargingProtectionController(Context context, String key) { super(context, key); }
    @Override public int getAvailabilityStatus() {
        // A stale overlay alone cannot enable a missing or unvalidated backend.
        return mContext.getResources().getBoolean(R.bool.config_show_charging_protection)
                && SystemProperties.getBoolean("sys.charging_control.available", false)
                && "running".equals(SystemProperties.get("init.svc.charging_control"))
                && mContext.getSystemService(UserManager.class).isAdminUser()
                ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
    }
    @Override public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        if (!isAvailable()) return;
        mPreference = screen.findPreference(getPreferenceKey());
        mPreference.setOnPreferenceChangeListener((preference, value) -> {
            if (!SystemProperties.getBoolean("sys.charging_control.available", false)) return false;
            boolean bypass = preference instanceof SwitchPreferenceCompat;
            if (bypass && (Boolean) value
                    && SystemProperties.getInt("sys.charging_control.online", 0) != 1) return false;
            try {
                if (bypass) {
                    SystemProperties.set("sys.charging_control.bypass", (Boolean) value ? "1" : "0");
                } else {
                    int limit = Integer.parseInt((String) value);
                    if (limit != 80 && limit != 85 && limit != 90 && limit != 95 && limit != 100) return false;
                    SystemProperties.set("persist.sys.charging_control.limit", Integer.toString(limit));
                }
                mHandler.postDelayed(this::refresh, 250);
                return true;
            } catch (RuntimeException e) {
                Log.e("ChargingProtection", "Unable to update charging policy", e);
                return false;
            }
        });
        refresh();
    }
    private void refresh() {
        if (mPreference == null) return;
        String state = SystemProperties.get("sys.charging_control.status");
        boolean available = SystemProperties.getBoolean("sys.charging_control.available", false)
                && "running".equals(SystemProperties.get("init.svc.charging_control"));
        boolean bypass = mPreference instanceof SwitchPreferenceCompat;
        boolean online = SystemProperties.getInt("sys.charging_control.online", 0) == 1;
        mPreference.setEnabled(available && (!bypass || online));
        if (bypass) {
            ((SwitchPreferenceCompat) mPreference).setChecked(
                    SystemProperties.getBoolean("sys.charging_control.bypass", false));
        } else {
            ((ListPreference) mPreference).setValue(Integer.toString(
                    SystemProperties.getInt("persist.sys.charging_control.limit", 100)));
        }
        int message = "validation_required".equals(state) ? R.string.charging_validation_required
                : "write_failed".equals(state) ? R.string.charging_write_failed
                : !available ? R.string.charging_unavailable
                : !online && bypass ? R.string.charging_connect_wired
                : "bypass_requested".equals(state) ? R.string.charging_bypass_requested
                : "limit".equals(state) ? R.string.charging_limit_requested
                : bypass ? R.string.charging_bypass_summary : R.string.charging_limit_summary;
        mPreference.setSummary(message);
    }
    @Override public void onStart(LifecycleOwner owner) {
        if (!isAvailable()) return;
        mHandler.removeCallbacks(mRefresh);
        mHandler.post(mRefresh);
    }
    @Override public void onStop(LifecycleOwner owner) { mHandler.removeCallbacksAndMessages(null); }
}
