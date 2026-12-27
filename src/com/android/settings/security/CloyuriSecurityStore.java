// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.provider.Settings;
import android.text.TextUtils;

import androidx.annotation.NonNull;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Unified backend store for CloyuriOS Security Center:
 * - Per-pair App jump rules (Settings.Global["cloyuri_sec_jump_rules"])
 * - App jump first-ask guard (Settings.Global["cloyuri_sec_jump_guard_enabled"])
 * - One-shot jump allow token (Settings.Global["cloyuri_sec_jump_once"])
 * - Sensors (Settings.Global["cloyuri_sec_deny_sensors"])
 * - Read app list (Settings.Global["cloyuri_sec_deny_app_list"])
 * - Read clipboard (AppOpsManager.OP_READ_CLIPBOARD)
 * - Jump interception log (Settings.Global["cloyuri_sec_jump_log"])
 */
public final class CloyuriSecurityStore {
    public static final String MODE_APP_JUMP = "app_jump";
    public static final String MODE_SENSORS = "sensors";
    public static final String MODE_APP_LIST = "app_list";
    public static final String MODE_AUTOSTART = "autostart";
    public static final String MODE_CLIPBOARD = "clipboard";

    public static final String SETTING_DENY_APP_JUMP = "cloyuri_sec_deny_app_jump";
    public static final String SETTING_JUMP_RULES = "cloyuri_sec_jump_rules";
    public static final String SETTING_JUMP_GUARD_ENABLED = "cloyuri_sec_jump_guard_enabled";
    public static final String SETTING_JUMP_ONCE = "cloyuri_sec_jump_once";
    public static final String SETTING_DENY_SENSORS = "cloyuri_sec_deny_sensors";
    public static final String SETTING_DENY_APP_LIST = "cloyuri_sec_deny_app_list";
    public static final String SETTING_JUMP_LOG = "cloyuri_sec_jump_log";

    private static final String PAIR_SEP = "->";
    private static final long ONCE_TTL_MS = 5000L;

    public static final Set<String> PROTECTED_PACKAGES = new HashSet<>(Arrays.asList(
            "android",
            "com.android.settings",
            "com.android.systemui",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.launcher3",
            "com.cloyuri.launcher",
            "org.cloyuri.launcher",
            "org.cloyuri.securitycenter",
            "com.android.phone",
            "com.android.shell"
    ));

    public static final class JumpRule {
        public final String srcPackage;
        public final String dstPackage;
        public final boolean allowed;

        public JumpRule(@NonNull String srcPackage, @NonNull String dstPackage, boolean allowed) {
            this.srcPackage = srcPackage;
            this.dstPackage = dstPackage;
            this.allowed = allowed;
        }
    }

    public static final class JumpLogEntry {
        public final long timestampMs;
        public final String srcPackage;
        public final String dstPackage;

        public JumpLogEntry(long timestampMs, String srcPackage, String dstPackage) {
            this.timestampMs = timestampMs;
            this.srcPackage = srcPackage;
            this.dstPackage = dstPackage;
        }
    }

    private CloyuriSecurityStore() {}

    public static boolean isAlwaysAllowed(ApplicationInfo ai) {
        return ai != null && ((ai.flags & (ApplicationInfo.FLAG_SYSTEM
                | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                || PROTECTED_PACKAGES.contains(ai.packageName));
    }

    public static boolean isAlwaysAllowed(Context context, String pkg) {
        if (pkg == null) return false;
        if (PROTECTED_PACKAGES.contains(pkg)) return true;
        try {
            return isAlwaysAllowed(context.getPackageManager().getApplicationInfo(pkg, 0));
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    // Remove old Security Center restrictions before hiding system applications.
    public static void restoreSystemApps(Context context) {
        for (ApplicationInfo ai : context.getPackageManager().getInstalledApplications(0)) {
            if (!isAlwaysAllowed(ai)) continue;
            for (String mode : new String[]{MODE_SENSORS, MODE_APP_LIST}) {
                Set<String> denied = readSettingSet(context, settingKeyForMode(mode));
                if (denied.remove(ai.packageName)) {
                    writeSettingSet(context, settingKeyForMode(mode), denied);
                }
            }
            AppOpsManager ops = context.getSystemService(AppOpsManager.class);
            if (ops != null) {
                int current = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_READ_CLIPBOARD,
                        ai.uid, ai.packageName);
                if (current == AppOpsManager.MODE_IGNORED
                        || current == AppOpsManager.MODE_ERRORED) {
                    ops.setMode(AppOpsManager.OP_READ_CLIPBOARD, ai.uid, ai.packageName,
                            AppOpsManager.MODE_ALLOWED);
                }
            }
        }
        try {
            String raw = Settings.Global.getString(context.getContentResolver(), SETTING_JUMP_RULES);
            JSONObject obj = TextUtils.isEmpty(raw) ? new JSONObject() : new JSONObject(raw);
            List<String> remove = new ArrayList<>();
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String pair = keys.next();
                int sep = pair.indexOf(PAIR_SEP);
                if (sep > 0 && (isAlwaysAllowed(context, pair.substring(0, sep))
                        || isAlwaysAllowed(context, pair.substring(sep + PAIR_SEP.length())))) {
                    remove.add(pair);
                }
            }
            for (String pair : remove) obj.remove(pair);
            if (!remove.isEmpty()) Settings.Global.putString(context.getContentResolver(),
                    SETTING_JUMP_RULES, obj.toString());
        } catch (org.json.JSONException ignored) { }
    }

    // ---- Per-pair app jump rules ----

    public static boolean isJumpGuardEnabled(@NonNull Context context) {
        return Settings.Global.getInt(
                context.getContentResolver(), SETTING_JUMP_GUARD_ENABLED, 1) != 0;
    }

    public static void setJumpGuardEnabled(@NonNull Context context, boolean enabled) {
        Settings.Global.putInt(
                context.getContentResolver(), SETTING_JUMP_GUARD_ENABLED, enabled ? 1 : 0);
    }

    @NonNull
    public static List<JumpRule> readJumpRules(@NonNull Context context) {
        final List<JumpRule> out = new ArrayList<>();
        final String raw = Settings.Global.getString(
                context.getContentResolver(), SETTING_JUMP_RULES);
        if (TextUtils.isEmpty(raw)) return out;
        try {
            final JSONObject obj = new JSONObject(raw);
            final Iterator<String> it = obj.keys();
            while (it.hasNext()) {
                final String k = it.next();
                final int sep = k.indexOf(PAIR_SEP);
                if (sep <= 0 || sep + PAIR_SEP.length() >= k.length()) continue;
                final String src = k.substring(0, sep);
                final String dst = k.substring(sep + PAIR_SEP.length());
                if (isAlwaysAllowed(context, src) || isAlwaysAllowed(context, dst)) continue;
                final String val = obj.optString(k, "");
                if ("allow".equals(val) || "deny".equals(val)) {
                    out.add(new JumpRule(src, dst, "allow".equals(val)));
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void setJumpRule(
            @NonNull Context context, @NonNull String srcPkg, @NonNull String dstPkg,
            boolean allow) {
        if (isAlwaysAllowed(context, srcPkg) || isAlwaysAllowed(context, dstPkg)) {
            removeJumpRule(context, srcPkg, dstPkg);
            return;
        }
        try {
            final String raw = Settings.Global.getString(
                    context.getContentResolver(), SETTING_JUMP_RULES);
            final JSONObject obj = TextUtils.isEmpty(raw)
                    ? new JSONObject() : new JSONObject(raw);
            obj.put(srcPkg + PAIR_SEP + dstPkg, allow ? "allow" : "deny");
            Settings.Global.putString(
                    context.getContentResolver(), SETTING_JUMP_RULES, obj.toString());
        } catch (Exception ignored) {
        }
    }

    public static void removeJumpRule(
            @NonNull Context context, @NonNull String srcPkg, @NonNull String dstPkg) {
        try {
            final String raw = Settings.Global.getString(
                    context.getContentResolver(), SETTING_JUMP_RULES);
            if (TextUtils.isEmpty(raw)) return;
            final JSONObject obj = new JSONObject(raw);
            obj.remove(srcPkg + PAIR_SEP + dstPkg);
            Settings.Global.putString(
                    context.getContentResolver(),
                    SETTING_JUMP_RULES,
                    obj.length() == 0 ? "" : obj.toString());
        } catch (Exception ignored) {
        }
    }

    public static void clearJumpRules(@NonNull Context context) {
        Settings.Global.putString(context.getContentResolver(), SETTING_JUMP_RULES, "");
    }

    public static void grantOnceJump(
            @NonNull Context context, @NonNull String srcPkg, @NonNull String dstPkg) {
        final long exp = System.currentTimeMillis() + ONCE_TTL_MS;
        Settings.Global.putString(
                context.getContentResolver(),
                SETTING_JUMP_ONCE,
                srcPkg + PAIR_SEP + dstPkg + ":" + exp);
    }

    public static void recordBlockedJump(
            @NonNull Context context, @NonNull String srcPkg, @NonNull String dstPkg) {
        try {
            final String raw = Settings.Global.getString(
                    context.getContentResolver(), SETTING_JUMP_LOG);
            final JSONArray arr = TextUtils.isEmpty(raw) ? new JSONArray() : new JSONArray(raw);
            final JSONObject item = new JSONObject();
            item.put("t", System.currentTimeMillis());
            item.put("s", srcPkg);
            item.put("d", dstPkg);
            arr.put(item);
            final JSONArray trimmed = new JSONArray();
            final int start = Math.max(0, arr.length() - 40);
            for (int i = start; i < arr.length(); i++) {
                trimmed.put(arr.get(i));
            }
            Settings.Global.putString(
                    context.getContentResolver(), SETTING_JUMP_LOG, trimmed.toString());
        } catch (Exception ignored) {
        }
    }

    // ---- Per-app permissions (Sensors, App List, Clipboard) ----

    @NonNull
    public static Set<String> readDeniedPackages(@NonNull Context context, @NonNull String mode) {
        if (MODE_AUTOSTART.equals(mode)) {
            return AutostartStore.denied(context);
        }
        if (MODE_CLIPBOARD.equals(mode)) {
            return readClipboardDeniedPackages(context);
        }
        Set<String> denied = readSettingSet(context, settingKeyForMode(mode));
        denied.removeIf(pkg -> isAlwaysAllowed(context, pkg));
        return denied;
    }

    public static boolean isDenied(@NonNull Context context, @NonNull String mode,
            @NonNull String packageName, int uid) {
        if (isAlwaysAllowed(context, packageName)) return false;
        if (MODE_AUTOSTART.equals(mode)) {
            return AutostartStore.isDenied(context, packageName, uid);
        }
        if (MODE_CLIPBOARD.equals(mode)) {
            final AppOpsManager aom = context.getSystemService(AppOpsManager.class);
            if (aom == null) return false;
            try {
                final int m = aom.unsafeCheckOpRawNoThrow(
                        AppOpsManager.OP_READ_CLIPBOARD, uid, packageName);
                return m == AppOpsManager.MODE_IGNORED || m == AppOpsManager.MODE_ERRORED;
            } catch (Exception e) {
                return false;
            }
        }
        return readSettingSet(context, settingKeyForMode(mode)).contains(packageName);
    }

    public static void setAllowed(@NonNull Context context, @NonNull String mode,
            @NonNull String packageName, int uid, boolean allow) {
        if (isAlwaysAllowed(context, packageName)) allow = true;
        if (MODE_AUTOSTART.equals(mode)) {
            try {
                ApplicationInfo info = context.getPackageManager().getApplicationInfo(packageName, 0);
                if (info.uid == uid) AutostartStore.setAllowed(context, List.of(info), allow);
            } catch (PackageManager.NameNotFoundException ignored) {
                // Removed while the list was open.
            }
            return;
        }
        if (MODE_CLIPBOARD.equals(mode)) {
            final AppOpsManager aom = context.getSystemService(AppOpsManager.class);
            if (aom == null) return;
            try {
                aom.setMode(
                        AppOpsManager.OP_READ_CLIPBOARD,
                        uid,
                        packageName,
                        allow ? AppOpsManager.MODE_ALLOWED : AppOpsManager.MODE_IGNORED);
            } catch (Exception ignored) {
            }
            return;
        }
        final String key = settingKeyForMode(mode);
        final Set<String> set = readSettingSet(context, key);
        if (allow) set.remove(packageName);
        else set.add(packageName);
        writeSettingSet(context, key, set);
    }

    public static void setAllAllowed(@NonNull Context context, @NonNull String mode,
            @NonNull List<ApplicationInfo> targets, boolean allow) {
        if (MODE_AUTOSTART.equals(mode)) {
            AutostartStore.setAllowed(context, targets, allow);
            return;
        }
        if (MODE_CLIPBOARD.equals(mode)) {
            final AppOpsManager aom = context.getSystemService(AppOpsManager.class);
            if (aom == null) return;
            final int opMode = allow ? AppOpsManager.MODE_ALLOWED : AppOpsManager.MODE_IGNORED;
            for (ApplicationInfo ai : targets) {
                if (ai == null || isAlwaysAllowed(ai)) continue;
                try {
                    aom.setMode(AppOpsManager.OP_READ_CLIPBOARD, ai.uid, ai.packageName, opMode);
                } catch (Exception ignored) {
                }
            }
            return;
        }
        final String key = settingKeyForMode(mode);
        final Set<String> set = readSettingSet(context, key);
        for (ApplicationInfo ai : targets) {
            if (ai == null || isAlwaysAllowed(ai)) continue;
            if (allow) set.remove(ai.packageName);
            else set.add(ai.packageName);
        }
        writeSettingSet(context, key, set);
    }

    @NonNull
    public static List<JumpLogEntry> readJumpLogs(@NonNull Context context) {
        final List<JumpLogEntry> out = new ArrayList<>();
        final String raw = Settings.Global.getString(
                context.getContentResolver(), SETTING_JUMP_LOG);
        if (TextUtils.isEmpty(raw)) return out;
        try {
            final JSONArray arr = new JSONArray(raw);
            for (int i = arr.length() - 1; i >= 0; i--) {
                final JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                final String s = o.optString("s", "");
                final String d = o.optString("d", "");
                final long t = o.optLong("t", 0L);
                if (!s.isEmpty() && !d.isEmpty()
                        && !isAlwaysAllowed(context, s) && !isAlwaysAllowed(context, d)) {
                    out.add(new JumpLogEntry(t, s, d));
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void clearJumpLogs(@NonNull Context context) {
        Settings.Global.putString(context.getContentResolver(), SETTING_JUMP_LOG, "");
    }

    @NonNull
    private static String settingKeyForMode(@NonNull String mode) {
        switch (mode) {
            case MODE_SENSORS:
                return SETTING_DENY_SENSORS;
            case MODE_APP_LIST:
                return SETTING_DENY_APP_LIST;
            case MODE_APP_JUMP:
            default:
                return SETTING_DENY_APP_JUMP;
        }
    }

    @NonNull
    private static Set<String> readSettingSet(@NonNull Context context, @NonNull String key) {
        final Set<String> out = new LinkedHashSet<>();
        final String raw = Settings.Global.getString(context.getContentResolver(), key);
        if (TextUtils.isEmpty(raw)) return out;
        for (String part : raw.split(",")) {
            final String trimmed = part.trim();
            if (!trimmed.isEmpty()) out.add(trimmed);
        }
        return out;
    }

    private static void writeSettingSet(
            @NonNull Context context, @NonNull String key, @NonNull Set<String> set) {
        Settings.Global.putString(
                context.getContentResolver(),
                key,
                set.isEmpty() ? "" : TextUtils.join(",", set));
    }

    @NonNull
    private static Set<String> readClipboardDeniedPackages(@NonNull Context context) {
        final Set<String> out = new LinkedHashSet<>();
        final AppOpsManager aom = context.getSystemService(AppOpsManager.class);
        if (aom == null) return out;
        try {
            final List<AppOpsManager.PackageOps> ops = aom.getPackagesForOps(
                    new int[]{AppOpsManager.OP_READ_CLIPBOARD});
            if (ops != null) {
                for (AppOpsManager.PackageOps po : ops) {
                    if (po == null || TextUtils.isEmpty(po.getPackageName())
                            || android.os.UserHandle.getUserId(po.getUid())
                                    != context.getUserId()) continue;
                    if (isAlwaysAllowed(context, po.getPackageName())) continue;
                    for (AppOpsManager.OpEntry entry : po.getOps()) {
                        if (entry.getOp() == AppOpsManager.OP_READ_CLIPBOARD) {
                            final int m = entry.getMode();
                            if (m == AppOpsManager.MODE_IGNORED || m == AppOpsManager.MODE_ERRORED) {
                                out.add(po.getPackageName());
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    @NonNull
    public static String resolveAppLabel(@NonNull PackageManager pm, @NonNull String pkg) {
        try {
            final CharSequence cs = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
            return TextUtils.isEmpty(cs) ? pkg : cs.toString();
        } catch (Exception e) {
            return pkg;
        }
    }
}
