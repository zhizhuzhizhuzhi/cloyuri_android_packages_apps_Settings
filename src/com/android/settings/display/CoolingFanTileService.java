// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.app.AlertDialog;
import android.content.Context;
import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemProperties;
import android.os.UserManager;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.util.Log;
import com.android.settings.R;

/** Quick access to the same fan target used by Display Settings. */
public final class CoolingFanTileService extends TileService {
    /** Manifest resources are resolved before device overlays are available. */
    public static void updateComponentAvailability(Context context) {
        boolean supported = context.getResources().getBoolean(R.bool.config_cloyuri_show_fan_control)
                && context.getSystemService(UserManager.class).isAdminUser();
        int desired = supported ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        ComponentName component = new ComponentName(context, CoolingFanTileService.class);
        PackageManager pm = context.getPackageManager();
        if (pm.getComponentEnabledSetting(component) != desired) {
            pm.setComponentEnabledSetting(component, desired, PackageManager.DONT_KILL_APP);
        }
    }

    private static final String TARGET = "persist.sys.cloyuri.fan.target";
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRefresh = new Runnable() {
        @Override public void run() {
            refresh();
            mHandler.postDelayed(this, 2000);
        }
    };
    private boolean available() {
        return getResources().getBoolean(R.bool.config_cloyuri_show_fan_control)
                && getSystemService(UserManager.class).isAdminUser()
                && "running".equals(SystemProperties.get("init.svc.cloyuri_honor_fan"))
                && SystemProperties.getInt("sys.cloyuri.fan.min", 0) > 0
                && SystemProperties.getInt("sys.cloyuri.fan.max", 0)
                        >= SystemProperties.getInt("sys.cloyuri.fan.min", 0);
    }
    @Override public void onStartListening() {
        mHandler.removeCallbacks(mRefresh);
        mHandler.post(mRefresh);
    }
    @Override public void onStopListening() { mHandler.removeCallbacks(mRefresh); }
    @Override public void onDestroy() {
        mHandler.removeCallbacks(mRefresh);
        super.onDestroy();
    }
    private void refresh() {
        Tile tile = getQsTile();
        if (tile == null) return;
        int target = SystemProperties.getInt(TARGET, -1);
        boolean ready = available();
        tile.setState(!ready ? Tile.STATE_UNAVAILABLE
                : target == 0 ? Tile.STATE_INACTIVE : Tile.STATE_ACTIVE);
        tile.setLabel(getString(R.string.cloyuri_fan_mode));
        String mode = getString(target < 0 ? R.string.cloyuri_fan_auto
                : target == 0 ? R.string.cloyuri_fan_off : R.string.cloyuri_fan_manual);
        String status = SystemProperties.get("sys.cloyuri.fan.status");
        int rpm = SystemProperties.getInt("sys.cloyuri.fan.rpm", -1);
        tile.setSubtitle(!ready ? getString(R.string.cloyuri_fan_unavailable)
                : "write_failed".equals(status) ? getString(R.string.cloyuri_fan_write_failed)
                : "sensor_failed".equals(status) ? getString(R.string.cloyuri_fan_sensor_failed)
                : !"ready".equals(status) || rpm < 0 ? getString(R.string.cloyuri_fan_pending)
                : getString(R.string.cooling_fan_tile_status, mode, rpm));
        tile.setContentDescription(tile.getLabel() + ", " + tile.getSubtitle());
        tile.updateTile();
    }
    @Override public void onClick() {
        super.onClick();
        if (!available()) { refresh(); return; }
        unlockAndRun(() -> {
            if (!available()) return;
            int target = SystemProperties.getInt(TARGET, -1);
            showDialog(new AlertDialog.Builder(this)
                    .setTitle(R.string.cloyuri_fan_mode)
                    .setSingleChoiceItems(R.array.cloyuri_fan_mode_entries,
                            target < 0 ? 0 : target == 0 ? 2 : 1, (dialog, which) -> {
                        if (available()) {
                            int min = (SystemProperties.getInt("sys.cloyuri.fan.min", 0) + 999) / 1000;
                            int max = SystemProperties.getInt("sys.cloyuri.fan.max", 0) / 1000;
                            int saved = getSharedPreferences("honor_fan", MODE_PRIVATE)
                                    .getInt("honor_fan_manual_speed", min);
                            if (min > 0 && max >= min) {
                                int next = which == 0 ? -1 : which == 2 ? 0
                                        : Math.clamp(saved, min, max) * 1000;
                                try { SystemProperties.set(TARGET, Integer.toString(next)); }
                                catch (RuntimeException e) { Log.e("CoolingFanTile", "Set target failed", e); }
                            }
                        }
                        dialog.dismiss();
                        refresh();
                    }).setNegativeButton(android.R.string.cancel, null).create());
        });
    }
}
