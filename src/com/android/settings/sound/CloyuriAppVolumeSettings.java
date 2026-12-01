// SPDX-License-Identifier: Apache-2.0
package com.android.settings.sound;

import android.app.settings.SettingsEnums;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.UserHandle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;

import androidx.annotation.NonNull;
import androidx.preference.PreferenceScreen;

import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settingslib.widget.SliderPreference;
import com.android.settingslib.widget.TopIntroPreference;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.Collator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Per-app volume control keyed strictly by packageName (the app itself only).
 */
public final class CloyuriAppVolumeSettings extends SettingsPreferenceFragment {
    public static final String SETTING_KEY = "cloyuri_app_volumes";

    private static final int MENU_SHOW_SYSTEM = 1;
    private static final int MENU_RESET_ALL = 2;

    private static final ExecutorService sExecutor = Executors.newSingleThreadExecutor();
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private boolean mShowSystem = false;

    private static final class AppVolumeRow {
        final String packageName;
        final String label;
        final Drawable icon;
        final int percent;
        final boolean active;

        AppVolumeRow(String packageName, String label, Drawable icon, int percent, boolean active) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
            this.percent = percent;
            this.active = active;
        }
    }

    @Override
    public int getMetricsCategory() {
        return SettingsEnums.SOUND;
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        setHasOptionsMenu(true);
        setPreferenceScreen(getPreferenceManager().createPreferenceScreen(requireContext()));
        getPreferenceScreen().setTitle(R.string.cloyuri_app_volume_title);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (getActivity() != null) {
            getActivity().setTitle(R.string.cloyuri_app_volume_title);
        }
        loadApps();
    }

    @Override
    public void onCreateOptionsMenu(Menu menu, MenuInflater inflater) {
        super.onCreateOptionsMenu(menu, inflater);
        menu.add(0, MENU_SHOW_SYSTEM, 0,
                mShowSystem ? R.string.cloyuri_app_volume_hide_system
                        : R.string.cloyuri_app_volume_show_system);
        menu.add(0, MENU_RESET_ALL, 1, R.string.cloyuri_app_volume_reset_all);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == MENU_SHOW_SYSTEM) {
            mShowSystem = !mShowSystem;
            if (getActivity() != null) {
                getActivity().invalidateOptionsMenu();
            }
            loadApps();
            return true;
        } else if (item.getItemId() == MENU_RESET_ALL) {
            Settings.Global.putString(requireContext().getContentResolver(), SETTING_KEY, "");
            loadApps();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    private void loadApps() {
        final Context ctx = getContext();
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        final boolean showSystem = mShowSystem;

        sExecutor.execute(() -> {
            final PackageManager pm = appCtx.getPackageManager();
            final Map<String, Integer> saved = readMap(appCtx);
            final Set<String> activePkgs = getActivePackages(appCtx, pm);
            final List<ApplicationInfo> installed = pm.getInstalledApplications(0);
            final List<AppVolumeRow> rows = new ArrayList<>();

            for (ApplicationInfo ai : installed) {
                if (ai == null || TextUtils.isEmpty(ai.packageName)) continue;
                final boolean isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                final boolean isActive = activePkgs.contains(ai.packageName);
                final int pct = saved.getOrDefault(ai.packageName, 100);
                if (!showSystem && isSystem && !isActive && pct == 100) {
                    continue;
                }
                final CharSequence cs = ai.loadLabel(pm);
                final String label = TextUtils.isEmpty(cs) ? ai.packageName : cs.toString();
                final Drawable icon = ai.loadIcon(pm);
                rows.add(new AppVolumeRow(ai.packageName, label, icon, pct, isActive));
            }

            final Collator collator = Collator.getInstance();
            rows.sort((a, b) -> {
                if (a.active != b.active) return a.active ? -1 : 1;
                final boolean aCustom = a.percent < 100;
                final boolean bCustom = b.percent < 100;
                if (aCustom != bCustom) return aCustom ? -1 : 1;
                return collator.compare(a.label, b.label);
            });

            mMainHandler.post(() -> {
                if (!isAdded()) return;
                renderRows(rows);
            });
        });
    }

    private void renderRows(@NonNull List<AppVolumeRow> rows) {
        final PreferenceScreen screen = getPreferenceScreen();
        if (screen == null) return;
        screen.removeAll();
        final Context ctx = requireContext();
        final TopIntroPreference intro = new TopIntroPreference(ctx);
        intro.setKey("cloyuri_app_volume_intro");
        intro.setTitle(R.string.cloyuri_app_volume_summary);
        screen.addPreference(intro);
        for (AppVolumeRow row : rows) {
            final SliderPreference pref = new SliderPreference(ctx);
            pref.setKey("vol:" + row.packageName);
            pref.setPersistent(false);
            pref.setTitle(row.label);
            pref.setSummary(row.percent + "%");
            pref.setIcon(row.icon);
            pref.setMin(0);
            pref.setMax(100);
            pref.setSliderIncrement(1);
            pref.setTickVisible(false);
            pref.setValue(row.percent);
            pref.setShowSliderValue(true);
            pref.setLabelFormater(v -> Math.round(v) + "%");
            pref.setUpdatesContinuously(true);
            pref.setExtraTouchListener(new com.google.android.material.slider.Slider.OnSliderTouchListener() {
                @Override
                public void onStartTrackingTouch(@NonNull com.google.android.material.slider.Slider slider) {}

                @Override
                public void onStopTrackingTouch(@NonNull com.google.android.material.slider.Slider slider) {
                    final int pct = Math.round(slider.getValue());
                    pref.setSummary(pct + "%");
                    writeVolume(ctx, row.packageName, pct);
                }
            });
            pref.setOnPreferenceChangeListener((p, newVal) -> {
                final int pct = (Integer) newVal;
                writeVolume(ctx, row.packageName, pct);
                return true;
            });
            screen.addPreference(pref);
        }
    }

    @NonNull
    private static Set<String> getActivePackages(@NonNull Context ctx, @NonNull PackageManager pm) {
        final Set<String> out = new HashSet<>();
        final AudioManager am = ctx.getSystemService(AudioManager.class);
        if (am == null) return out;
        try {
            for (AudioPlaybackConfiguration apc : am.getActivePlaybackConfigurations()) {
                if (UserHandle.getAppId(apc.getClientUid()) < Process.FIRST_APPLICATION_UID) {
                    continue;
                }
                final String[] pkgs = pm.getPackagesForUid(apc.getClientUid());
                if (pkgs != null && pkgs.length > 0 && !TextUtils.isEmpty(pkgs[0])) {
                    out.add(pkgs[0]);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    @NonNull
    private static Map<String, Integer> readMap(@NonNull Context ctx) {
        final Map<String, Integer> map = new HashMap<>();
        final String raw = Settings.Global.getString(ctx.getContentResolver(), SETTING_KEY);
        if (TextUtils.isEmpty(raw)) return map;
        try {
            final JSONObject obj = new JSONObject(raw);
            final Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                final String k = keys.next();
                map.put(k, Math.max(0, Math.min(100, obj.optInt(k, 100))));
            }
        } catch (JSONException ignored) {
        }
        return map;
    }

    private static void writeVolume(@NonNull Context ctx, @NonNull String packageName, int percent) {
        final int clamped = Math.max(0, Math.min(100, percent));
        final String raw = Settings.Global.getString(ctx.getContentResolver(), SETTING_KEY);
        JSONObject obj;
        try {
            obj = TextUtils.isEmpty(raw) ? new JSONObject() : new JSONObject(raw);
        } catch (JSONException e) {
            obj = new JSONObject();
        }
        try {
            if (clamped >= 100) {
                obj.remove(packageName);
            } else {
                obj.put(packageName, clamped);
            }
            Settings.Global.putString(
                    ctx.getContentResolver(),
                    SETTING_KEY,
                    obj.length() == 0 ? "" : obj.toString());
        } catch (Exception ignored) {
        }
    }
}
