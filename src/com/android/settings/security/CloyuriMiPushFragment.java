// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.Manifest;
import android.app.NotificationManager;
import android.app.settings.SettingsEnums;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.os.RemoteException;
import android.provider.Settings;

import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;

import com.android.internal.util.HexDump;
import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settingslib.utils.ThreadUtils;

/** Local MiPush controls for user builds. No network access, token reads or privileged grants. */
public final class CloyuriMiPushFragment extends SettingsPreferenceFragment {
    private static final String SERVICE = "com.xiaomi.xmsf";
    private static final String MANAGER = "io.github.magisk317.mipush";
    private static final String ENDPOINT = "com.xiaomi.push.service.XMPushService";
    // Signing certificate of the release pair in vendor/cloyuri/apps/MiPush/sources.json.
    private static final byte[] CERTIFICATE = HexDump.hexStringToByteArray(
            "027b936e1d82a606d83599548b8b11e49a2c8ae2588c4a9fbe8311e2c54f103a");

    private int mGeneration;

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.SECURITY;
    }

    @Override
    public void onCreatePreferences(Bundle state, String rootKey) {
        setPreferenceScreen(getPreferenceManager().createPreferenceScreen(requireContext()));
    }

    @Override
    public void onResume() {
        super.onResume();
        final int generation = ++mGeneration;
        Context context = requireContext().getApplicationContext();
        ThreadUtils.postOnBackgroundThread(() -> {
            State state = inspect(context);
            ThreadUtils.postOnMainThread(() -> {
                if (generation == mGeneration && isResumed()) showState(state);
            });
        });
    }

    @Override
    public void onPause() {
        ++mGeneration;
        super.onPause();
    }

    private static final class State {
        String version;
        boolean enabled;
        boolean endpoint;
        boolean notifications;
        boolean exempt;
        boolean managerInstalled;
        Intent managerIntent;
    }

    private static PackageInfo trusted(PackageManager pm, String name)
            throws PackageManager.NameNotFoundException {
        PackageInfo pkg = pm.getPackageInfo(name,
                PackageManager.MATCH_SYSTEM_ONLY | PackageManager.MATCH_DISABLED_COMPONENTS);
        if (pkg.applicationInfo == null
                || !pm.hasSigningCertificate(name, CERTIFICATE,
                        PackageManager.CERT_INPUT_SHA256)) {
            throw new PackageManager.NameNotFoundException(name);
        }
        return pkg;
    }

    private static State inspect(Context context) {
        PackageManager pm = context.getPackageManager();
        State state = new State();
        try {
            PackageInfo service = trusted(pm, SERVICE);
            ApplicationInfo app = service.applicationInfo;
            state.version = service.versionName != null
                    ? service.versionName : Long.toString(service.getLongVersionCode());
            state.enabled = app.enabled && !pm.isPackageSuspended(SERVICE);
            ServiceInfo endpoint = pm.getServiceInfo(new ComponentName(SERVICE, ENDPOINT),
                    PackageManager.MATCH_DISABLED_COMPONENTS);
            state.endpoint = endpoint.exported && endpoint.enabled;
            state.exempt = context.getSystemService(PowerManager.class)
                    .isIgnoringBatteryOptimizations(SERVICE);
            state.notifications = pm.checkPermission(Manifest.permission.POST_NOTIFICATIONS,
                    SERVICE) == PackageManager.PERMISSION_GRANTED
                    && NotificationManager.getService().areNotificationsEnabledForPackage(
                            SERVICE, app.uid);
        } catch (PackageManager.NameNotFoundException | RemoteException | SecurityException e) {
            return null;
        }
        try {
            PackageInfo manager = trusted(pm, MANAGER);
            state.managerInstalled = pm.checkSignatures(SERVICE, MANAGER)
                    == PackageManager.SIGNATURE_MATCH;
            if (state.managerInstalled && manager.applicationInfo.enabled
                    && !pm.isPackageSuspended(MANAGER)) {
                state.managerIntent = pm.getLaunchIntentForPackage(MANAGER);
            }
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            // Controls for the service stay available without the optional manager.
        }
        return state;
    }

    private Intent details(String pkg) {
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", pkg, null)).setPackage(requireContext().getPackageName());
    }

    private void add(int title, CharSequence summary, Intent intent) {
        Preference row = new Preference(requireContext());
        row.setPersistent(false);
        row.setTitle(title);
        row.setSummary(summary);
        row.setSelectable(intent != null);
        if (intent != null) row.setIntent(intent);
        getPreferenceScreen().addPreference(row);
    }

    private void showState(State state) {
        getPreferenceScreen().removeAll();
        if (state == null) {
            add(R.string.pc_push, getString(R.string.pc_push_unavailable), null);
            return;
        }
        String settings = requireContext().getPackageName();
        add(R.string.pc_push_runtime, getString(state.enabled && state.endpoint
                ? R.string.pc_push_enabled : R.string.pc_push_disabled, state.version),
                details(SERVICE));
        add(R.string.pc_push_notifications, getString(state.notifications
                ? R.string.pc_push_allowed : R.string.pc_push_blocked),
                new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .setPackage(settings).putExtra(Settings.EXTRA_APP_PACKAGE, SERVICE));
        add(R.string.pc_push_battery, getString(state.exempt
                ? R.string.pc_push_exempt : R.string.pc_push_optimized),
                new Intent(Settings.ACTION_VIEW_ADVANCED_POWER_USAGE_DETAIL,
                        Uri.fromParts("package", SERVICE, null)).setPackage(settings));
        if (state.managerInstalled) {
            add(R.string.pc_push_manager, getString(state.managerIntent == null
                    ? R.string.pc_push_manager_disabled : R.string.pc_push_manager_help),
                    state.managerIntent != null ? state.managerIntent : details(MANAGER));
        }
        add(R.string.pc_push_about, getString(R.string.pc_push_description), null);
    }
}
