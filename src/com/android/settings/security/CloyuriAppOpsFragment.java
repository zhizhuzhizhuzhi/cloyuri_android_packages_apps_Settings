// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import static com.android.settings.security.CloyuriAppOpControls.EDITABLE;
import static com.android.settings.security.CloyuriAppOpControls.modeText;

import android.app.Activity;
import android.app.AppOpsManager;
import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.PermissionInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.UserHandle;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.widget.SearchView;
import android.widget.Toast;

import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settings.core.SubSettingLauncher;
import com.android.settingslib.utils.ThreadUtils;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** App-scoped operation history and controls. Never changes the policy of a shared UID. */
public final class CloyuriAppOpsFragment extends SettingsPreferenceFragment {
    /** Keep automatic permission review and requests for other users on their platform path. */
    public static boolean openFromAppInfo(Context context, ApplicationInfo info) {
        if (info == null || TextUtils.isEmpty(info.packageName)
                || UserHandle.getUserId(info.uid) != UserHandle.myUserId()) return false;
        while (context instanceof ContextWrapper wrapper && !(context instanceof Activity)) {
            context = wrapper.getBaseContext();
        }
        if (!(context instanceof Activity host)) return false;
        Intent request = host.getIntent();
        if (request == null || Intent.ACTION_AUTO_REVOKE_PERMISSIONS.equals(request.getAction())
                || request.hasExtra(Intent.ACTION_AUTO_REVOKE_PERMISSIONS)) return false;
        Bundle args = new Bundle();
        args.putString(Intent.EXTRA_PACKAGE_NAME, info.packageName);
        new SubSettingLauncher(host)
                .setDestination(CloyuriAppOpsFragment.class.getName())
                .setArguments(args)
                .setTitleRes(R.string.pc_operations)
                .setSourceMetricsCategory(SettingsEnums.SECURITY)
                .launch();
        return true;
    }

    private String mPackage;
    private int mGeneration;
    private boolean mAllOps;
    private final Map<Preference, String> mSearchIndex = new LinkedHashMap<>();
    private String mQuery = "";
    private Preference mEmpty;
    private PreferenceCategory mOperations;

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.SECURITY;
    }

    @Override
    public void onCreatePreferences(Bundle state, String rootKey) {
        setPreferenceScreen(getPreferenceManager().createPreferenceScreen(requireContext()));
        mPackage = getArguments() == null ? null
                : getArguments().getString(Intent.EXTRA_PACKAGE_NAME);
        setHasOptionsMenu(true);
        if (state != null) {
            mAllOps = state.getBoolean("showAll");
            mQuery = state.getString("operationQuery", "");
        }
    }

    @Override
    public void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean("showAll", mAllOps);
        state.putString("operationQuery", mQuery);
    }

    @Override
    public void onCreateOptionsMenu(Menu menu, MenuInflater inflater) {
        super.onCreateOptionsMenu(menu, inflater);
        SearchView search = new SearchView(requireContext());
        search.setQueryHint(getString(R.string.pc_search));
        MenuItem item = menu.add(R.string.pc_search);
        item.setIcon(android.R.drawable.ic_menu_search);
        item.setActionView(search);
        item.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM
                | MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW);
        if (!mQuery.isEmpty()) {
            item.expandActionView();
            search.setQuery(mQuery, false);
            search.clearFocus();
        }
        search.setOnQueryTextListener(new SearchView.OnQueryTextListener() {
            @Override
            public boolean onQueryTextSubmit(String text) {
                search.clearFocus();
                return true;
            }

            @Override
            public boolean onQueryTextChange(String text) {
                boolean wasEmpty = mQuery.isEmpty();
                mQuery = text.trim().toLowerCase(Locale.ROOT);
                if (isResumed()) {
                    if (!mAllOps && wasEmpty != mQuery.isEmpty()) {
                        load();
                    } else {
                        filterOperations();
                    }
                }
                return true;
            }
        });
    }

    private void filterOperations() {
        if (mOperations == null) return;
        boolean browsing = mQuery.isEmpty();
        PreferenceScreen screen = getPreferenceScreen();
        for (int i = 0; i < screen.getPreferenceCount(); ++i) {
            Preference item = screen.getPreference(i);
            if (item != mOperations) item.setVisible(browsing);
        }
        int matches = 0;
        for (Map.Entry<Preference, String> item : mSearchIndex.entrySet()) {
            boolean shown = browsing || item.getValue().contains(mQuery);
            item.getKey().setVisible(shown);
            if (shown) ++matches;
        }
        mEmpty.setVisible(matches == 0);
    }

    @Override
    public void onDestroyView() {
        mSearchIndex.clear();
        mOperations = null;
        mEmpty = null;
        super.onDestroyView();
    }

    @Override
    public void onResume() {
        super.onResume();
        load();
    }

    @Override
    public void onPause() {
        ++mGeneration;
        super.onPause();
    }

    private static final class Operation {
        final int op;
        final int mode;
        CharSequence title;
        long lastAccess;
        long lastReject;
        boolean runtime;
        int permissionStatus;

        Operation(int op, int mode) {
            this.op = op;
            this.mode = mode;
        }

        long latest() {
            return Math.max(lastAccess, lastReject);
        }
    }

    private void load() {
        final Context context = requireContext().getApplicationContext();
        final int token = ++mGeneration;
        final String pkg = mPackage;
        final boolean all = mAllOps || !mQuery.isEmpty();
        if (TextUtils.isEmpty(pkg)) {
            finish();
            return;
        }
        ThreadUtils.postOnBackgroundThread(() -> {
            final PackageManager pm = context.getPackageManager();
            try {
                final ApplicationInfo app = pm.getApplicationInfo(pkg, 0);
                final CharSequence label = app.loadLabel(pm);
                final boolean canStart = AutostartStore.candidates(pm).contains(pkg);
                final List<Operation> ops = readOperations(context, app, all);
                ThreadUtils.postOnMainThread(() -> {
                    if (token == mGeneration && isResumed()) render(app, label, canStart, ops);
                });
            } catch (PackageManager.NameNotFoundException | RuntimeException e) {
                ThreadUtils.postOnMainThread(() -> {
                    if (token == mGeneration && isResumed()) {
                        Toast.makeText(context, R.string.pc_unavailable, Toast.LENGTH_SHORT).show();
                        finish();
                    }
                });
            }
        });
    }

    private static List<Operation> readOperations(Context context, ApplicationInfo app, boolean all)
            throws PackageManager.NameNotFoundException {
        final AppOpsManager manager = context.getSystemService(AppOpsManager.class);
        final PackageManager pm = context.getPackageManager();
        final Map<Integer, Operation> ops = new LinkedHashMap<>();
        final String pkg = app.packageName;
        final PackageInfo info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS);
        final String[] requested = info.requestedPermissions;
        final Map<String, Boolean> grants = new LinkedHashMap<>();
        final Set<Integer> codes = new java.util.LinkedHashSet<>(EDITABLE.keySet());
        if (requested != null) {
            for (int i = 0; i < requested.length; i++) {
                String permission = requested[i];
                grants.put(permission, info.requestedPermissionsFlags != null
                        && (info.requestedPermissionsFlags[i]
                                & PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0);
                int code = AppOpsManager.permissionToOpCode(permission);
                if (code != AppOpsManager.OP_NONE) codes.add(AppOpsManager.opToSwitch(code));
            }
        }
        final List<AppOpsManager.PackageOps> history = manager.getOpsForPackage(
                app.uid, pkg, (int[]) null);
        if (history != null) {
            for (AppOpsManager.PackageOps entries : history) {
                for (AppOpsManager.OpEntry entry : entries.getOps()) {
                    final int op = AppOpsManager.opToSwitch(entry.getOp());
                    codes.add(op);
                }
            }
        }
        if (all) {
            for (int i = 0; i < AppOpsManager._NUM_OP; ++i) {
                if (AppOpsManager.opToSwitch(i) == i) codes.add(i);
            }
        }
        for (int code : codes) {
            if (code < 0 || code >= AppOpsManager._NUM_OP) continue;
            final String name = AppOpsManager.opToName(code);
            if (TextUtils.isEmpty(name) || name.startsWith("DEPRECATED")) continue;
            final int mode;
            try {
                mode = manager.unsafeCheckOpRawNoThrow(code, app.uid, pkg);
            } catch (IllegalArgumentException | SecurityException inaccessible) {
                continue;
            }
            final Operation row = new Operation(code, mode);
            row.title = name.replace('_', ' ');
            final String permission = AppOpsManager.opToPermission(code);
            if (permission != null) {
                try {
                    PermissionInfo details = pm.getPermissionInfo(permission, 0);
                    row.runtime = details.getProtection() == PermissionInfo.PROTECTION_DANGEROUS;
                    row.title = details.loadLabel(pm);
                    if (row.runtime) {
                        Boolean granted = grants.get(permission);
                        row.permissionStatus = granted == null ? R.string.pc_not_requested
                                : (granted ? R.string.pc_granted : R.string.pc_not_granted);
                    }
                } catch (PackageManager.NameNotFoundException ignored) {
                    // Some vendor operations have a name but no permission declaration.
                }
            }
            if (EDITABLE.containsKey(code)) row.title = context.getString(EDITABLE.get(code));
            ops.put(code, row);
        }
        if (history != null) {
            for (AppOpsManager.PackageOps entries : history) {
                for (AppOpsManager.OpEntry entry : entries.getOps()) {
                    Operation row = ops.get(AppOpsManager.opToSwitch(entry.getOp()));
                    if (row == null) continue;
                    row.lastAccess = Math.max(row.lastAccess,
                            entry.getLastAccessTime(AppOpsManager.OP_FLAGS_ALL));
                    row.lastReject = Math.max(row.lastReject,
                            entry.getLastRejectTime(AppOpsManager.OP_FLAGS_ALL));
                }
            }
        }
        final List<Operation> sorted = new ArrayList<>(ops.values());
        sorted.sort(Comparator.comparingLong(Operation::latest).reversed()
                .thenComparingInt(entry -> entry.op));
        return sorted;
    }

    private Preference add(int title) {
        Preference row = new Preference(requireContext());
        row.setPersistent(false);
        row.setTitle(title);
        getPreferenceScreen().addPreference(row);
        return row;
    }

    private void control(ApplicationInfo app, int title, String mode) {
        Context ctx = requireContext();
        SwitchPreferenceCompat control = new SwitchPreferenceCompat(ctx);
        control.setPersistent(false);
        control.setKey("pc_" + mode);
        control.setTitle(title);
        control.setChecked(!CloyuriSecurityStore.isDenied(ctx, mode, mPackage, app.uid));
        if (CloyuriSecurityStore.MODE_AUTOSTART.equals(mode)) {
            control.setSummary(R.string.pc_autostart_hint);
        }
        control.setOnPreferenceChangeListener((p, value) -> {
            boolean allow = (Boolean) value;
            CloyuriSecurityStore.setAllowed(ctx, mode, mPackage, app.uid, allow);
            boolean changed = CloyuriSecurityStore.isDenied(ctx, mode, mPackage, app.uid) != allow;
            if (!changed) Toast.makeText(ctx, R.string.pc_overridden, Toast.LENGTH_SHORT).show();
            return changed;
        });
        getPreferenceScreen().addPreference(control);
    }

    private Intent runtimePermissions() {
        return new Intent(Intent.ACTION_MANAGE_APP_PERMISSIONS)
                .setPackage(requireContext().getPackageManager().getPermissionControllerPackageName())
                .putExtra(Intent.EXTRA_PACKAGE_NAME, mPackage)
                .putExtra("hideInfoButton", true);
    }

    private void render(ApplicationInfo app, CharSequence label, boolean canStart,
            List<Operation> operations) {
        Context ctx = requireContext();
        final PreferenceScreen screen = getPreferenceScreen();
        screen.removeAll();
        mSearchIndex.clear();
        requireActivity().setTitle(label);
        final Preference permissions = add(R.string.app_permissions);
        permissions.setSummary(mPackage);
        permissions.setIntent(runtimePermissions());
        add(R.string.pc_notifications).setIntent(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, mPackage).setPackage(ctx.getPackageName()));
        final boolean system = CloyuriSecurityStore.isAlwaysAllowed(app);
        if (!system) {
            if (canStart || AutostartStore.isDenied(ctx, mPackage, app.uid)) {
                control(app, R.string.pc_autostart, CloyuriSecurityStore.MODE_AUTOSTART);
            }
            control(app, R.string.cloyuri_sec_sensors_title, CloyuriSecurityStore.MODE_SENSORS);
            control(app, R.string.cloyuri_sec_app_list_title, CloyuriSecurityStore.MODE_APP_LIST);
            add(R.string.cloyuri_sec_app_jump_title).setOnPreferenceClickListener(p -> {
                Bundle args = new Bundle();
                args.putString(CloyuriAppJumpRulesFragment.ARG_FILTER_SRC_PKG, mPackage);
                new SubSettingLauncher(ctx)
                        .setDestination(CloyuriAppJumpRulesFragment.class.getName())
                        .setArguments(args).setTitleRes(R.string.cloyuri_sec_app_jump_title)
                        .setSourceMetricsCategory(getMetricsCategory()).launch();
                return true;
            });
        }
        final PreferenceCategory category = new PreferenceCategory(ctx);
        mOperations = category;
        category.setTitle(R.string.pc_operations);
        screen.addPreference(category);
        SwitchPreferenceCompat all = new SwitchPreferenceCompat(ctx);
        all.setPersistent(false);
        all.setTitle(R.string.pc_all_ops);
        all.setSummary(system ? R.string.pc_system_readonly : R.string.pc_operations_hint);
        all.setChecked(mAllOps);
        all.setOnPreferenceChangeListener((pref, value) -> {
            mAllOps = (Boolean) value;
            load();
            return true;
        });
        category.addPreference(all);
        for (Operation op : operations) {
            final Preference row = new Preference(ctx);
            row.setPersistent(false);
            row.setKey("appop_" + op.op);
            row.setTitle(op.title);
            String summary = getString(modeText(op.mode));
            if (op.runtime) summary = getString(op.permissionStatus, summary);
            if (op.latest() > 0) {
                summary += " · " + getString(op.lastAccess >= op.lastReject
                                ? R.string.pc_access : R.string.pc_reject,
                        DateUtils.getRelativeTimeSpanString(op.latest(), System.currentTimeMillis(),
                                DateUtils.MINUTE_IN_MILLIS));
            }
            final String name = AppOpsManager.opToName(op.op);
            if (mAllOps || !mQuery.isEmpty()) summary += "\n" + name;
            row.setSummary(summary);
            String terms = op.title + " " + name + " " + name.replace('_', ' ');
            String permission = AppOpsManager.opToPermission(op.op);
            if (permission != null) terms += " " + permission;
            mSearchIndex.put(row, terms.toLowerCase(Locale.ROOT));
            if (!system && !op.runtime && EDITABLE.containsKey(op.op)) {
                row.setOnPreferenceClickListener(p -> {
                    CloyuriAppOpControls.edit(ctx, app, op.op, op.mode, op.title, () -> {
                        if (isResumed()) load();
                    });
                    return true;
                });
            } else if (op.runtime) {
                row.setIntent(runtimePermissions());
            } else {
                String action = specialAction(op.op);
                final Intent intent = action == null ? null : new Intent(action,
                        Uri.fromParts("package", mPackage, null)).setPackage(ctx.getPackageName());
                if (intent != null && intent.resolveActivity(ctx.getPackageManager()) != null) {
                    row.setIntent(intent);
                } else {
                    row.setSelectable(false);
                }
            }
            category.addPreference(row);
        }
        mEmpty = new Preference(ctx);
        mEmpty.setSelectable(false);
        mEmpty.setTitle(R.string.pc_no_matches);
        category.addPreference(mEmpty);
        filterOperations();
    }

    private static String specialAction(int op) {
        return switch (op) {
            case AppOpsManager.OP_SYSTEM_ALERT_WINDOW -> Settings.ACTION_MANAGE_OVERLAY_PERMISSION;
            case AppOpsManager.OP_WRITE_SETTINGS -> Settings.ACTION_MANAGE_WRITE_SETTINGS;
            case AppOpsManager.OP_REQUEST_INSTALL_PACKAGES ->
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES;
            case AppOpsManager.OP_MANAGE_EXTERNAL_STORAGE ->
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION;
            case AppOpsManager.OP_PICTURE_IN_PICTURE -> Settings.ACTION_PICTURE_IN_PICTURE_SETTINGS;
            case AppOpsManager.OP_GET_USAGE_STATS -> Settings.ACTION_USAGE_ACCESS_SETTINGS;
            case AppOpsManager.OP_SCHEDULE_EXACT_ALARM -> Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM;
            default -> null;
        };
    }
}
