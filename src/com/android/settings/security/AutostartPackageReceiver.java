// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.UserHandle;

/** Remove the rule for this installation only. Updates and archiving keep the rule. */
public final class AutostartPackageReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_PACKAGE_FULLY_REMOVED.equals(intent.getAction())
                || intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                || intent.getBooleanExtra(Intent.EXTRA_ARCHIVAL, false)) return;
        Uri data = intent.getData();
        int uid = intent.getIntExtra(Intent.EXTRA_UID, -1);
        if (data == null || !"package".equals(data.getScheme())
                || !UserHandle.isApp(uid) || UserHandle.getUserId(uid) != context.getUserId()) {
            return;
        }
        AutostartStore.remove(context, data.getSchemeSpecificPart(), uid);
    }
}
