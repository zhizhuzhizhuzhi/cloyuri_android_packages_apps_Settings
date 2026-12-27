// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.Activity;
import android.app.settings.SettingsEnums;
import android.os.Bundle;

import com.android.settings.R;
import com.android.settings.core.SubSettingLauncher;

/** A fixed destination. No fragments, arguments or package names are taken from the caller. */
public final class CloyuriCenterEntryActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState == null) {
            new SubSettingLauncher(this)
                    .setDestination(CloyuriSecurityCenter.class.getName())
                    .setTitleRes(R.string.cloyuri_security_center)
                    .setSourceMetricsCategory(SettingsEnums.SECURITY)
                    .launch();
        }
        finish();
    }
}
