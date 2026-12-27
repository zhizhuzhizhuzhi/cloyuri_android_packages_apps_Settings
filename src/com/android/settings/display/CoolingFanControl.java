// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.SystemProperties;
import android.os.UserManager;
import android.util.Log;

import com.android.settings.R;

/** Shared control contract for the display preference and Quick Settings tile. */
final class CoolingFanControl {
    private static final String TARGET = "persist.sys.cloyuri.fan.target";
    private static final int AUTO = -1;
    private static final int OFF = 0;
    private static final int STEP = 1000;

    static boolean isSupported(Context context) {
        return context.getResources().getBoolean(R.bool.config_cloyuri_show_fan_control)
                && !context.getString(R.string.config_cloyuri_fan_service).isEmpty()
                && context.getSystemService(UserManager.class).isAdminUser();
    }

    /** The slider uses whole thousands of RPM. Never round outside the hardware range. */
    record State(int min, int max, int target, int rpm, int applied, String status) {
        boolean available() {
            return min > 0 && max >= min && !"unavailable".equals(status);
        }

        String mode() {
            return target > 0 ? "manual" : target == OFF ? "off" : "auto";
        }

        int modeLabel() {
            return target > 0 ? R.string.cloyuri_fan_manual
                    : target == OFF ? R.string.cloyuri_fan_off : R.string.cloyuri_fan_auto;
        }

        int message() {
            if (!available()) return R.string.cloyuri_fan_unavailable;
            if ("write_failed".equals(status)) return R.string.cloyuri_fan_write_failed;
            if ("sensor_failed".equals(status)) return R.string.cloyuri_fan_sensor_failed;
            if (!"ready".equals(status) || rpm < 0 || applied < 0) {
                return R.string.cloyuri_fan_pending;
            }
            return 0;
        }

        int speed(Context context) {
            if (!available()) return 0;
            int speed = target > 0 ? target / STEP : prefs(context).getInt(speedKey(context), min);
            return Math.clamp(speed, min, max);
        }
    }

    private static final State UNAVAILABLE = new State(0, 0, AUTO, -1, -1, "unavailable");

    static State read(Context context) {
        if (!isSupported(context)) return UNAVAILABLE;
        String service = context.getString(R.string.config_cloyuri_fan_service);
        if (!"running".equals(SystemProperties.get("init.svc." + service))) return UNAVAILABLE;
        int minRpm = SystemProperties.getInt("sys.cloyuri.fan.min", 0);
        int maxRpm = SystemProperties.getInt("sys.cloyuri.fan.max", 0);
        if (minRpm <= 0 || maxRpm < minRpm) return UNAVAILABLE;
        return new State(1 + (minRpm - 1) / STEP, maxRpm / STEP,
                SystemProperties.getInt(TARGET, AUTO),
                SystemProperties.getInt("sys.cloyuri.fan.rpm", -1),
                SystemProperties.getInt("sys.cloyuri.fan.applied", -1),
                SystemProperties.get("sys.cloyuri.fan.status"));
    }

    /** Re-read the live range and authorization after the user has made a selection. */
    static boolean selectMode(Context context, String mode) {
        State state = read(context);
        if (!state.available()) return false;
        return switch (mode) {
            case "auto" -> setTarget(AUTO);
            case "off" -> setTarget(OFF);
            case "manual" -> setTarget(state.speed(context) * STEP);
            default -> false;
        };
    }

    static boolean selectSpeed(Context context, int speed) {
        State state = read(context);
        if (!state.available() || state.target() <= 0 || speed < state.min()
                || speed > state.max() || !setTarget(speed * STEP)) {
            return false;
        }
        prefs(context).edit().putInt(speedKey(context), speed).apply();
        return true;
    }

    private static String speedKey(Context context) {
        return context.getString(R.string.config_cloyuri_fan_speed_key);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(context.getString(
                R.string.config_cloyuri_fan_preferences), Context.MODE_PRIVATE);
    }

    private static boolean setTarget(int target) {
        try {
            SystemProperties.set(TARGET, Integer.toString(target));
            return true;
        } catch (RuntimeException error) {
            Log.e("CoolingFanControl", "Unable to update fan target", error);
            return false;
        }
    }

    private CoolingFanControl() {}
}
