// SPDX-License-Identifier: Apache-2.0
package com.android.settings.gestures;

import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;

import com.android.settings.R;
import com.android.settings.core.TogglePreferenceController;

/** User-scoped controls for power-key and gesture-navigation behaviour. */
public final class CloyuriGesturePreferenceController extends TogglePreferenceController {
    private static final String TORCH = "torch_power_button_gesture";
    private static final String HINT = "navigation_bar_hint";

    public CloyuriGesturePreferenceController(Context context, String key) {
        super(context, key);
    }

    @Override
    public boolean isChecked() {
        return Settings.Secure.getInt(mContext.getContentResolver(), getPreferenceKey(), 0) != 0;
    }

    @Override
    public boolean setChecked(boolean checked) {
        return getAvailabilityStatus() == AVAILABLE && Settings.Secure.putInt(
                mContext.getContentResolver(), getPreferenceKey(), checked ? 1 : 0);
    }

    @Override
    public int getAvailabilityStatus() {
        if (TORCH.equals(getPreferenceKey())) {
            return mContext.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
                    ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
        }
        return HINT.equals(getPreferenceKey())
                && SystemNavigationPreferenceController.isGestureAvailable(mContext)
                ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
    }

    @Override
    public int getSliceHighlightMenuRes() {
        return R.string.menu_key_system;
    }
}
