// SPDX-License-Identifier: Apache-2.0
package com.android.settings.gestures;

import android.content.Context;
import android.provider.Settings;
import com.android.settings.core.TogglePreferenceController;

public final class PocketJudgePreferenceController extends TogglePreferenceController {
    public PocketJudgePreferenceController(Context context, String key) { super(context, key); }
    @Override public int getAvailabilityStatus() {
        return android.content.ComponentName.unflattenFromString(mContext.getString(
                com.android.internal.R.string.config_cloyuriPocketMotionService)) != null
                ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
    }
    @Override public boolean isChecked() {
        return Settings.Secure.getInt(mContext.getContentResolver(), "pocket_judge", 1) != 0;
    }
    @Override public boolean setChecked(boolean checked) {
        return Settings.Secure.putInt(mContext.getContentResolver(), "pocket_judge", checked ? 1 : 0);
    }
    @Override public int getSliceHighlightMenuRes() {
        return com.android.settings.R.string.menu_key_system;
    }
}
