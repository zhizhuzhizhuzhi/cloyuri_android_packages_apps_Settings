// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.AppOpsManager;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.UserHandle;
import android.view.ContextThemeWrapper;
import android.widget.Toast;

import com.android.settings.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Independent package-scoped operations shared by both Permission Center views. */
final class CloyuriAppOpControls {
    private CloyuriAppOpControls() {}

    static final Map<Integer, Integer> EDITABLE = Map.ofEntries(
            Map.entry(AppOpsManager.OP_READ_CLIPBOARD, R.string.cloyuri_sec_clipboard_title),
            Map.entry(AppOpsManager.OP_WRITE_CLIPBOARD, R.string.pc_write_clipboard),
            Map.entry(AppOpsManager.OP_WAKE_LOCK, R.string.pc_wake_lock),
            Map.entry(AppOpsManager.OP_VIBRATE, R.string.pc_vibrate),
            Map.entry(AppOpsManager.OP_PLAY_AUDIO, R.string.pc_audio),
            Map.entry(AppOpsManager.OP_TAKE_AUDIO_FOCUS, R.string.pc_focus),
            Map.entry(AppOpsManager.OP_TOAST_WINDOW, R.string.pc_toast),
            Map.entry(AppOpsManager.OP_RUN_IN_BACKGROUND, R.string.pc_background),
            Map.entry(AppOpsManager.OP_RUN_ANY_IN_BACKGROUND, R.string.pc_any_background),
            Map.entry(AppOpsManager.OP_START_FOREGROUND, R.string.pc_fgs));

    static int modeText(int mode) {
        return switch (mode) {
            case AppOpsManager.MODE_ALLOWED -> R.string.pc_allow;
            case AppOpsManager.MODE_FOREGROUND -> R.string.pc_foreground;
            case AppOpsManager.MODE_IGNORED -> R.string.pc_ignore;
            case AppOpsManager.MODE_ERRORED -> R.string.pc_deny;
            default -> R.string.pc_default;
        };
    }

    /** Count independent denied switches in one IPC. Clipboard is already counted separately. */
    static Map<String, Integer> deniedOperationCounts(Context context) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        int[] operations = EDITABLE.keySet().stream()
                .filter(op -> op != AppOpsManager.OP_READ_CLIPBOARD)
                .mapToInt(Integer::intValue).toArray();
        AppOpsManager manager = context.getSystemService(AppOpsManager.class);
        if (manager == null) return counts;
        try {
            List<AppOpsManager.PackageOps> entries = manager.getPackagesForOps(operations);
            if (entries == null) return counts;
            for (AppOpsManager.PackageOps entry : entries) {
                if (UserHandle.getUserId(entry.getUid()) != context.getUserId()) continue;
                for (AppOpsManager.OpEntry op : entry.getOps()) {
                    if (denied(op.getMode())
                            && op.getMode() != AppOpsManager.opToDefaultMode(op.getOp())) {
                        counts.merge(entry.getPackageName(), 1, Integer::sum);
                    }
                }
            }
        } catch (SecurityException ignored) {
            // The other app controls are still available.
        }
        return counts;
    }

    static boolean denied(int mode) {
        return mode == AppOpsManager.MODE_IGNORED || mode == AppOpsManager.MODE_ERRORED;
    }

    static Context dialogContext(Context context) {
        return new ContextThemeWrapper(context,
                com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
    }

    static void edit(Context context, ApplicationInfo app, int op, int mode, CharSequence title,
            Runnable onChanged) {
        if (!EDITABLE.containsKey(op) || UserHandle.getUserId(app.uid) != context.getUserId()
                || CloyuriSecurityStore.isAlwaysAllowed(app)) return;
        int[] choices = {AppOpsManager.MODE_ALLOWED, AppOpsManager.MODE_FOREGROUND,
                AppOpsManager.MODE_IGNORED, AppOpsManager.opToDefaultMode(op)};
        String[] labels = {context.getString(R.string.pc_allow),
                context.getString(R.string.pc_foreground), context.getString(R.string.pc_ignore),
                context.getString(R.string.pc_reset)};
        int checked = -1;
        for (int i = 0; i < 3; ++i) if (choices[i] == mode) checked = i;
        new MaterialAlertDialogBuilder(dialogContext(context))
                .setTitle(title)
                .setSingleChoiceItems(labels, checked, (dialog, index) -> {
                    dialog.dismiss();
                    String pkg = app.packageName;
                    try {
                        ApplicationInfo now = context.getPackageManager().getApplicationInfo(pkg, 0);
                        if (now.uid != app.uid || CloyuriSecurityStore.isAlwaysAllowed(now)) {
                            throw new SecurityException();
                        }
                        AppOpsManager manager = context.getSystemService(AppOpsManager.class);
                        manager.setMode(op, now.uid, pkg, choices[index]);
                        if (manager.unsafeCheckOpRawNoThrow(op, now.uid, pkg) != choices[index]) {
                            Toast.makeText(context, R.string.pc_overridden, Toast.LENGTH_LONG)
                                    .show();
                        }
                    } catch (PackageManager.NameNotFoundException | RuntimeException ignored) {
                        Toast.makeText(context, R.string.pc_unavailable, Toast.LENGTH_SHORT).show();
                    }
                    onChanged.run();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }
}
