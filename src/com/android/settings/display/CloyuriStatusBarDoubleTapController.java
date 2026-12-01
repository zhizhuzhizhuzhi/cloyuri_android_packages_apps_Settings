// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.content.Context;
import android.provider.Settings;
import com.android.settings.core.TogglePreferenceController;

public final class CloyuriStatusBarDoubleTapController extends TogglePreferenceController {
    private static final String SETTING = "cloyuri_status_bar_double_tap_sleep";
    public CloyuriStatusBarDoubleTapController(Context context, String key) {
        super(context, key);
    }
    @Override public int getAvailabilityStatus() { return AVAILABLE; }
    @Override public boolean isChecked() {
        return Settings.Secure.getInt(mContext.getContentResolver(), SETTING, 0) == 1;
    }
    @Override public boolean setChecked(boolean enabled) {
        return Settings.Secure.putInt(mContext.getContentResolver(), SETTING, enabled ? 1 : 0);
    }
    @Override public int getSliceHighlightMenuRes() { return 0; }
}
