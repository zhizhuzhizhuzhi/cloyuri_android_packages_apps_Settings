// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.content.Context;
import android.provider.Settings;
import android.view.CrossWindowBlurListeners;

import com.android.settings.R;
import com.android.settings.core.TogglePreferenceController;

/** Optional display shortcut for the system-wide background blur setting. */
public final class CloyuriGlobalBlurPreferenceController extends TogglePreferenceController {
    public CloyuriGlobalBlurPreferenceController(Context context, String key) {
        super(context, key);
    }

    @Override
    public int getAvailabilityStatus() {
        boolean enabled = mContext.getResources().getBoolean(
                com.android.internal.R.bool.config_cloyuriGlobalBlurPreferenceEnabled);
        return enabled && CrossWindowBlurListeners.CROSS_WINDOW_BLUR_SUPPORTED
                ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
    }

    @Override
    public boolean isChecked() {
        return Settings.Global.getInt(
                mContext.getContentResolver(), Settings.Global.DISABLE_WINDOW_BLURS, 0) == 0;
    }

    @Override
    public boolean setChecked(boolean enabled) {
        return Settings.Global.putInt(
                mContext.getContentResolver(), Settings.Global.DISABLE_WINDOW_BLURS, enabled ? 0 : 1);
    }

    @Override
    public int getSliceHighlightMenuRes() {
        return R.string.menu_key_display;
    }
}
