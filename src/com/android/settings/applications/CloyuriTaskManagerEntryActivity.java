/* SPDX-License-Identifier: Apache-2.0 */
package com.android.settings.applications;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import com.android.settings.R;
import com.android.settings.SettingsActivity;
import com.android.settings.SubSettings;

/** Narrow entry point. The caller's Intent is never forwarded to SubSettings. */
public final class CloyuriTaskManagerEntryActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state == null) {
            Intent open = new Intent(this, SubSettings.class)
                    .putExtra(SettingsActivity.EXTRA_SHOW_FRAGMENT,
                            CloyuriTaskManager.class.getName())
                    .putExtra(SettingsActivity.EXTRA_SHOW_FRAGMENT_TITLE_RESID,
                            R.string.cloyuri_tasks_title);
            startActivity(open);
        }
        finish();
    }
}
