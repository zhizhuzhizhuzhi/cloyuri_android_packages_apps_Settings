// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.util.Log;

import com.android.settings.R;

import java.util.Arrays;

/** Quick access to the same fan mode used by Display Settings. */
public final class CoolingFanTileService extends TileService {
    private static final long REFRESH_MS = 2000;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final Runnable mRefresh = new Runnable() {
        @Override
        public void run() {
            refresh();
            mHandler.postDelayed(this, REFRESH_MS);
        }
    };

    /** Manifest resources are resolved before device overlays are available. */
    public static void updateComponentAvailability(Context context) {
        boolean supported = CoolingFanControl.isSupported(context);
        int desired = supported ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                : PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        ComponentName component = new ComponentName(context, CoolingFanTileService.class);
        PackageManager pm = context.getPackageManager();
        try {
            int current = pm.getComponentEnabledSetting(component);
            if (current == desired || (!supported
                    && current == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)) {
                return;
            }
            pm.setComponentEnabledSetting(component, desired, PackageManager.DONT_KILL_APP);
        } catch (IllegalArgumentException e) {
            Log.w("CoolingFanTile", "Optional fan tile unavailable in PackageManager", e);
        }
    }

    @Override
    public void onStartListening() {
        mHandler.removeCallbacks(mRefresh);
        mHandler.post(mRefresh);
    }

    @Override
    public void onStopListening() {
        mHandler.removeCallbacks(mRefresh);
    }

    @Override
    public void onDestroy() {
        mHandler.removeCallbacks(mRefresh);
        super.onDestroy();
    }

    private void refresh() {
        Tile tile = getQsTile();
        if (tile == null) return;
        CoolingFanControl.State state = CoolingFanControl.read(this);
        tile.setState(!state.available() ? Tile.STATE_UNAVAILABLE
                : state.target() == 0 ? Tile.STATE_INACTIVE : Tile.STATE_ACTIVE);
        tile.setLabel(getString(R.string.cloyuri_fan_mode));
        int message = state.message();
        tile.setSubtitle(message != 0 ? getString(message)
                : getString(R.string.cooling_fan_tile_status, getString(state.modeLabel()),
                        state.rpm()));
        tile.setContentDescription(tile.getLabel() + ", " + tile.getSubtitle());
        tile.updateTile();
    }

    @Override
    public void onClick() {
        super.onClick();
        if (!CoolingFanControl.read(this).available()) {
            refresh();
            return;
        }
        unlockAndRun(() -> {
            CoolingFanControl.State state = CoolingFanControl.read(this);
            if (!state.available()) return;
            String[] modes = getResources().getStringArray(R.array.cloyuri_fan_mode_values);
            showDialog(new AlertDialog.Builder(this)
                    .setTitle(R.string.cloyuri_fan_mode)
                    .setSingleChoiceItems(R.array.cloyuri_fan_mode_entries,
                            Arrays.asList(modes).indexOf(state.mode()), (dialog, which) -> {
                                if (which >= 0 && which < modes.length) {
                                    CoolingFanControl.selectMode(this, modes[which]);
                                }
                                dialog.dismiss();
                                refresh();
                            })
                    .setNegativeButton(android.R.string.cancel, null)
                    .create());
        });
    }
}
