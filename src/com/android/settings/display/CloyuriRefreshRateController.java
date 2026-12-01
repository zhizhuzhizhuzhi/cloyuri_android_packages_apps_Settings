// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.display.DisplayManager;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Display;

import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;

import com.android.settings.R;
import com.android.settings.core.BasePreferenceController;
import com.android.settingslib.core.lifecycle.LifecycleObserver;
import com.android.settingslib.core.lifecycle.events.OnStart;
import com.android.settingslib.core.lifecycle.events.OnStop;

import java.text.NumberFormat;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;

/** AOSPA-style Refresh rate entry controller + shared refresh-rate helpers. */
public final class CloyuriRefreshRateController extends BasePreferenceController
        implements LifecycleObserver, OnStart, OnStop {
    static final int STANDARD_RATE = 60;

    private final PowerManager mPowerManager;
    private Preference mPreference;

    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (mPreference != null) {
                updateState(mPreference);
            }
        }
    };

    public CloyuriRefreshRateController(Context context, String key) {
        super(context, key);
        mPowerManager = context.getSystemService(PowerManager.class);
    }

    public static SortedSet<Float> getSupportedRates(Context context) {
        TreeMap<Integer, Float> rates = new TreeMap<>();
        DisplayManager dm = context.getSystemService(DisplayManager.class);
        Display display = dm != null ? dm.getDisplay(Display.DEFAULT_DISPLAY) : null;
        if (display == null) return new TreeSet<>();
        Display.Mode active = display.getMode();
        for (Display.Mode mode : display.getSupportedModes()) {
            float rate = mode.getRefreshRate();
            int rounded = Math.round(rate);
            if (mode.getPhysicalWidth() == active.getPhysicalWidth()
                    && mode.getPhysicalHeight() == active.getPhysicalHeight()
                    && Float.isFinite(rate) && rounded >= STANDARD_RATE) {
                rates.merge(rounded, rate, (existing, candidate) ->
                        Math.abs(existing - rounded) <= Math.abs(candidate - rounded)
                                ? existing : candidate);
            }
        }
        return new TreeSet<>(rates.values());
    }

    public static float getEffectiveRate(Context context) {
        SortedSet<Float> rates = getSupportedRates(context);
        if (rates.isEmpty()) return STANDARD_RATE;
        float stored = Settings.System.getFloat(context.getContentResolver(),
                Settings.System.PEAK_REFRESH_RATE, Float.NaN);
        if (Float.isFinite(stored)) {
            for (float rate : rates) {
                if (Math.abs(stored - rate) < 0.5f) return rate;
            }
        }
        return rates.last();
    }

    public static boolean isAdaptivePossible(float rate) {
        return Float.isFinite(rate) && Math.round(rate) > STANDARD_RATE;
    }

    public static boolean isAdaptiveEnabled(Context context) {
        float peak = getEffectiveRate(context);
        if (!isAdaptivePossible(peak)) return false;
        float min = Settings.System.getFloat(context.getContentResolver(),
                Settings.System.MIN_REFRESH_RATE, 0f);
        return min <= 0f || min + 0.01f < peak;
    }

    public static boolean setRefreshRate(Context context, float targetRate) {
        float min = isAdaptivePossible(targetRate) && isAdaptiveEnabled(context) ? 0f : targetRate;
        float prevMin = Settings.System.getFloat(context.getContentResolver(),
                Settings.System.MIN_REFRESH_RATE, 0f);
        return writeRange(context, Float.toString(targetRate), Float.toString(min),
                prevMin > targetRate);
    }

    public static boolean setAdaptiveEnabled(Context context, boolean enabled) {
        float peak = getEffectiveRate(context);
        if (!isAdaptivePossible(peak)) return false;
        float min = enabled ? 0f : peak;
        return writeRange(context, Float.toString(peak), Float.toString(min), false);
    }

    private static boolean writeRange(Context context, String peak, String min, boolean minFirst) {
        ContentResolver resolver = context.getContentResolver();
        String first = minFirst ? Settings.System.MIN_REFRESH_RATE : Settings.System.PEAK_REFRESH_RATE;
        String second = minFirst ? Settings.System.PEAK_REFRESH_RATE : Settings.System.MIN_REFRESH_RATE;
        String prior = Settings.System.getString(resolver, first);
        if (!Settings.System.putString(resolver, first, minFirst ? min : peak)) return false;
        if (Settings.System.putString(resolver, second, minFirst ? peak : min)) return true;
        Settings.System.putString(resolver, first, prior);
        return false;
    }

    public static String formatRateNumber(float rate) {
        NumberFormat format = NumberFormat.getNumberInstance();
        format.setMaximumFractionDigits(0);
        return format.format(Math.round(rate));
    }

    @Override
    public void onStart() {
        mContext.registerReceiver(mReceiver,
                new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED));
    }

    @Override
    public void onStop() {
        mContext.unregisterReceiver(mReceiver);
    }

    @Override
    public void displayPreference(PreferenceScreen screen) {
        super.displayPreference(screen);
        mPreference = screen.findPreference(getPreferenceKey());
    }

    @Override
    public int getAvailabilityStatus() {
        return getSupportedRates(mContext).size() > 1 ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
    }

    @Override
    public CharSequence getSummary() {
        if (mPowerManager != null && mPowerManager.isPowerSaveMode()) {
            return mContext.getString(R.string.dark_ui_mode_disabled_summary_dark_theme_on);
        }
        float rate = getEffectiveRate(mContext);
        String num = formatRateNumber(rate);
        return mContext.getString(
                isAdaptiveEnabled(mContext)
                        ? R.string.cloyuri_refresh_hz_adaptive
                        : R.string.cloyuri_refresh_hz,
                num);
    }

    @Override
    public void updateState(Preference preference) {
        super.updateState(preference);
        preference.setEnabled(mPowerManager == null || !mPowerManager.isPowerSaveMode());
    }
}
