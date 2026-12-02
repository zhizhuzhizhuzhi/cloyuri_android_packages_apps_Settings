// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.Activity;
import android.app.settings.SettingsEnums;
import android.os.Bundle;

import com.android.settings.R;
import com.android.settings.core.SubSettingLauncher;

/** Opens one of the permission lists from PermissionController. */
public final class CloyuriPermissionEntryActivity extends Activity {
    private static final String EXTRA_PERMISSION_MODE = "org.cloyuri.extra.PERMISSION_MODE";

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state == null) {
            String mode = getIntent().getStringExtra(EXTRA_PERMISSION_MODE);
            if (mode != null) {
                int title = switch (mode) {
                    case CloyuriSecurityStore.MODE_SENSORS -> R.string.cloyuri_sec_sensors_title;
                    case CloyuriSecurityStore.MODE_APP_LIST -> R.string.cloyuri_sec_app_list_title;
                    case CloyuriSecurityStore.MODE_CLIPBOARD -> R.string.cloyuri_sec_clipboard_title;
                    default -> 0;
                };
                if (title != 0) {
                    CloyuriSecurityStore.restoreSystemApps(this);
                    Bundle args = new Bundle();
                    args.putString(CloyuriAppPermissionListFragment.ARG_MODE, mode);
                    args.putInt(CloyuriAppPermissionListFragment.ARG_TITLE_RES, title);
                    new SubSettingLauncher(this)
                            .setDestination(CloyuriAppPermissionListFragment.class.getName())
                            .setArguments(args)
                            .setTitleRes(title)
                            .setSourceMetricsCategory(SettingsEnums.SECURITY)
                            .launch();
                }
            }
        }
        finish();
    }
}
