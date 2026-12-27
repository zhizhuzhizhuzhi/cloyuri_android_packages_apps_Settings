// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.ArraySet;

import java.util.Collection;
import java.util.Set;

/** Uses the current user's secure settings. A new installation must also match the UID. */
final class AutostartStore {
    private static final String KEY = "cloyuri_autostart_denied";

    private AutostartStore() {}

    static Set<String> candidates(PackageManager pm) {
        final Set<String> result = new ArraySet<>();
        for (String action : new String[] {Intent.ACTION_BOOT_COMPLETED,
                Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED}) {
            for (ResolveInfo info : pm.queryBroadcastReceivers(new Intent(action),
                    PackageManager.MATCH_DIRECT_BOOT_AWARE
                            | PackageManager.MATCH_DIRECT_BOOT_UNAWARE)) {
                if (info.activityInfo != null) result.add(info.activityInfo.packageName);
            }
        }
        return result;
    }

    private static Set<String> read(Context context) {
        final Set<String> entries = new ArraySet<>();
        final String saved = Settings.Secure.getString(context.getContentResolver(), KEY);
        if (!TextUtils.isEmpty(saved)) {
            for (String entry : saved.split(",")) if (!entry.isEmpty()) entries.add(entry);
        }
        return entries;
    }

    static Set<String> denied(Context context) {
        final Set<String> entries = read(context);
        final Set<String> results = new ArraySet<>();
        if (entries.isEmpty()) return results;
        for (ApplicationInfo app : context.getPackageManager().getInstalledApplications(0)) {
            if (!CloyuriSecurityStore.isAlwaysAllowed(app)
                    && entries.contains(app.packageName + ":" + app.uid)) {
                results.add(app.packageName);
            }
        }
        return results;
    }

    static boolean isDenied(Context context, String pkg, int uid) {
        return read(context).contains(pkg + ":" + uid);
    }

    static synchronized void remove(Context context, String pkg, int uid) {
        if (TextUtils.isEmpty(pkg)) return;
        final Set<String> entries = read(context);
        if (entries.remove(pkg + ":" + uid)) {
            Settings.Secure.putString(context.getContentResolver(), KEY,
                    TextUtils.join(",", entries));
        }
    }

    static synchronized void setAllowed(Context context, Collection<ApplicationInfo> targets,
            boolean allowed) {
        final Set<String> entries = read(context);
        for (ApplicationInfo app : targets) {
            if (app == null || CloyuriSecurityStore.isAlwaysAllowed(app)) continue;
            entries.removeIf(value -> value.startsWith(app.packageName + ":"));
            if (!allowed) entries.add(app.packageName + ":" + app.uid);
        }
        Settings.Secure.putString(context.getContentResolver(), KEY, TextUtils.join(",", entries));
    }
}
