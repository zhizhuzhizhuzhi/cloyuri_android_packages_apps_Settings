/* SPDX-License-Identifier: Apache-2.0 */
package com.android.settings.security;

import android.app.settings.SettingsEnums;
import android.content.Context;
import android.text.TextUtils;

import androidx.preference.Preference;

import com.android.settings.R;
import com.android.settings.core.BasePreferenceController;
import com.android.settings.core.SubSettingLauncher;

/** Opens Cloyuri Security Center from Security & privacy. */
public class CloyuriSecurityEntryPreferenceController extends BasePreferenceController {
    public CloyuriSecurityEntryPreferenceController(Context context, String preferenceKey) {
        super(context, preferenceKey);
    }

    @Override
    public int getAvailabilityStatus() {
        return AVAILABLE;
    }

    @Override
    public boolean handlePreferenceTreeClick(Preference preference) {
        if (!TextUtils.equals(preference.getKey(), getPreferenceKey())) {
            return false;
        }
        new SubSettingLauncher(mContext)
                .setDestination(CloyuriSecurityCenter.class.getName())
                .setTitleRes(R.string.cloyuri_security_center)
                .setSourceMetricsCategory(SettingsEnums.SECURITY)
                .launch();
        return true;
    }
}
