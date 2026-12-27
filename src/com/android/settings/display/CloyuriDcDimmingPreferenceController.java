// SPDX-License-Identifier: Apache-2.0
package com.android.settings.display;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.util.Log;

import com.android.internal.display.DcDimming;
import com.android.settings.R;
import com.android.settings.core.BasePreferenceController;

/** Entry controller for AOSPA-style DC Dimming page on supported devices. */
public final class CloyuriDcDimmingPreferenceController extends BasePreferenceController {
    static final String SETTING = DcDimming.SETTING;

    public CloyuriDcDimmingPreferenceController(Context context, String key) {
        super(context, key);
    }

    public static boolean isSupported(Context context) {
        final ComponentName service = ComponentName.unflattenFromString(context.getString(
                com.android.internal.R.string.config_cloyuriDcDimmingService));
        if (service == null) {
            return DcDimming.getPolicyDefault() >= 0;
        }
        try {
            final var parts = context.getPackageManager().getServiceInfo(
                    service, PackageManager.MATCH_SYSTEM_ONLY);
            return parts.enabled && parts.applicationInfo.enabled;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    public static boolean isEnabled(Context context) {
        return Settings.System.getIntForUser(context.getContentResolver(), SETTING,
                Math.max(0, DcDimming.getPolicyDefault()), context.getUserId()) == 1;
    }

    public static boolean setEnabled(Context context, boolean enabled) {
        if (!isSupported(context)) {
            return false;
        }
        try {
            return Settings.System.putIntForUser(context.getContentResolver(), SETTING,
                    enabled ? 1 : 0, context.getUserId());
        } catch (SecurityException error) {
            Log.w("DcDimming", "Cannot update the current user's mode", error);
            return false;
        }
    }

    @Override
    public int getAvailabilityStatus() {
        return isSupported(mContext) ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
    }

    @Override
    public CharSequence getSummary() {
        return mContext.getText(isEnabled(mContext)
                ? R.string.switch_on_text
                : R.string.switch_off_text);
    }
}
