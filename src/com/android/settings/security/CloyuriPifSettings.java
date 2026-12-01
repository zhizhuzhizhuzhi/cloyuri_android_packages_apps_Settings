// SPDX-License-Identifier: Apache-2.0
package com.android.settings.security;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.settings.SettingsEnums;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settingslib.widget.FooterPreference;
import com.android.settingslib.widget.MainSwitchPreference;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/** User-scoped PIF configuration for the built-in Google compatibility implementation. */
public final class CloyuriPifSettings extends SettingsPreferenceFragment {
    private static final String ENABLED = "cloyuri_pif_enabled";
    private static final String CONFIG = "cloyuri_pif_config";
    private static final int PICK_CONFIG = 1;
    private static final int PICK_KEYBOX = 2;
    private Preference keybox;
    private Preference removeProfile;
    private Preference removeKeybox;
    private static final int MAX_BYTES = 65536;
    private MainSwitchPreference enabled;
    private Preference imported;
    private boolean updating;

    @Override public int getMetricsCategory() { return SettingsEnums.SECURITY; }

    @Override public void onCreatePreferences(Bundle state, String key) {
        setPreferenceScreen(getPreferenceManager().createPreferenceScreen(requireContext()));
        getPreferenceScreen().setTitle(R.string.cloyuri_pif_title);

        enabled = new MainSwitchPreference(requireContext());
        enabled.setKey("cloyuri_pif_main_switch");
        enabled.setTitle(R.string.cloyuri_pif_enable);
        enabled.addOnSwitchChangeListener((buttonView, isChecked) -> {
            if (updating) return;
            Settings.Secure.putInt(getContentResolver(), ENABLED, isChecked ? 1 : 0);
            restartTargets();
        });
        getPreferenceScreen().addPreference(enabled);

        PreferenceCategory profileCat = new PreferenceCategory(requireContext());
        profileCat.setTitle(R.string.cloyuri_pif_category_profile);
        getPreferenceScreen().addPreference(profileCat);

        imported = action(profileCat, R.string.cloyuri_pif_import, () ->
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_CONFIG));
        removeProfile = action(profileCat, R.string.cloyuri_pif_clear, () -> new AlertDialog.Builder(requireContext())
                .setMessage(R.string.cloyuri_pif_clear_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    Settings.Secure.putInt(getContentResolver(), ENABLED, 0);
                    Settings.Secure.putString(getContentResolver(), CONFIG, null);
                    restartTargets();
                    refresh();
                }).show());

        PreferenceCategory keyboxCat = new PreferenceCategory(requireContext());
        keyboxCat.setTitle(R.string.cloyuri_pif_category_keybox);
        getPreferenceScreen().addPreference(keyboxCat);

        keybox = action(keyboxCat, R.string.cloyuri_keybox_import, () ->
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK_KEYBOX));
        removeKeybox = action(keyboxCat, R.string.cloyuri_keybox_remove, () -> new AlertDialog.Builder(requireContext())
                .setMessage(R.string.cloyuri_keybox_remove_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    try {
                        if (!ActivityManager.getService().setCloyuriKeybox(null)) {
                            throw new IllegalStateException();
                        }
                        restartTargets();
                        refresh();
                    } catch (Exception e) { keyboxError(); }
                }).show());

        FooterPreference footer = new FooterPreference(requireContext());
        footer.setTitle(R.string.cloyuri_pif_enable_summary);
        footer.setSelectable(false);
        getPreferenceScreen().addPreference(footer);

        refresh();
    }

    private Preference action(PreferenceCategory category, int title, Runnable action) {
        Preference row = new Preference(requireContext());
        row.setTitle(title);
        row.setOnPreferenceClickListener(p -> { action.run(); return true; });
        category.addPreference(row);
        return row;
    }

    private void refresh() {
        String value = Settings.Secure.getString(getContentResolver(), CONFIG);
        boolean present = value != null && !value.isBlank();
        imported.setSummary(present ? R.string.cloyuri_pif_configured : R.string.cloyuri_pif_missing);
        removeProfile.setEnabled(present);
        boolean keyboxPresent = false;
        try {
            keyboxPresent = ActivityManager.getService().hasCloyuriKeybox();
            keybox.setSummary(keyboxPresent
                    ? R.string.cloyuri_keybox_present : R.string.cloyuri_keybox_missing);
        } catch (Exception e) { keybox.setSummary(R.string.cloyuri_keybox_error); }
        removeKeybox.setEnabled(keyboxPresent);
        boolean configured = present || keyboxPresent;
        updating = true;
        try {
            enabled.setEnabled(configured);
            enabled.setChecked(configured
                    && Settings.Secure.getInt(getContentResolver(), ENABLED, 0) != 0);
        } finally {
            updating = false;
        }
    }

    @Override public void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if ((request != PICK_CONFIG && request != PICK_KEYBOX) || result != Activity.RESULT_OK || data == null
                || data.getData() == null || !"content".equals(data.getData().getScheme())) return;
        try (InputStream input = getContentResolver().openInputStream(data.getData())) {
            if (input == null) throw new IllegalArgumentException();
            int limit = request == PICK_KEYBOX ? 262144 : MAX_BYTES;
            byte[] bytes = input.readNBytes(limit + 1);
            if (bytes.length > limit) throw new IllegalArgumentException();
            String raw = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (request == PICK_KEYBOX) {
                if (!ActivityManager.getService().setCloyuriKeybox(raw)) {
                    throw new IllegalArgumentException();
                }
                restartTargets();
                refresh();
                return;
            }
            JSONObject config = parse(raw);
            // One write commits the complete validated configuration.
            if (!Settings.Secure.putString(getContentResolver(), CONFIG, config.toString())) {
                throw new IllegalStateException();
            }
            restartTargets();
            refresh();
        } catch (Exception e) {
            Toast.makeText(requireContext(), request == PICK_KEYBOX
                    ? R.string.cloyuri_keybox_error : R.string.cloyuri_pif_invalid,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void keyboxError() {
        Toast.makeText(requireContext(), R.string.cloyuri_keybox_error, Toast.LENGTH_LONG).show();
    }

    static JSONObject parse(String raw) throws Exception {
        JSONObject result;
        if (raw.stripLeading().startsWith("{")) {
            result = new JSONObject(raw);
        } else {
            result = new JSONObject();
            for (String line : raw.split("\\R")) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                int separator = line.indexOf('=');
                if (separator <= 0) throw new IllegalArgumentException();
                String value = line.substring(separator + 1).split("#", 2)[0].trim();
                result.put(line.substring(0, separator).trim(), value);
            }
        }
        for (var keys = result.keys(); keys.hasNext();) {
            String key = keys.next();
            Object value = result.get(key);
            if (key.isBlank() || key.length() > 128
                    || !(value instanceof String || value instanceof Boolean || value instanceof Number)
                    || value.toString().length() > 4096) throw new IllegalArgumentException();
        }
        String fingerprint = result.optString("FINGERPRINT");
        if (!fingerprint.matches("[^/\\s]+/[^/\\s]+/[^:/\\s]+:[^/\\s]+/[^/\\s]+/[^:/\\s]+:[^/\\s]+/[^/\\s]+")) {
            throw new IllegalArgumentException();
        }
        return result;
    }

    private void restartTargets() {
        ActivityManager manager = requireContext().getSystemService(ActivityManager.class);
        manager.forceStopPackage("com.google.android.gms");
        manager.forceStopPackage("com.android.vending");
    }
}
