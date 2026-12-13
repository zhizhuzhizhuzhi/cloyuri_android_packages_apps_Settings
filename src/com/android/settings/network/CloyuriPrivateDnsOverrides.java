/*
 * Copyright (C) 2026 CloyuriOS
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.settings.network;

import android.content.Context;
import android.content.DialogInterface;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.RadioGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.android.settings.R;

import com.google.android.material.textfield.TextInputLayout;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Storage and dialog UI for per-SIM ("sim:<subId>") and per-Wi-Fi ("wifi:<ssid>")
 * Private DNS overrides stored in Settings.Global["cloyuri_private_dns_overrides"].
 */
public final class CloyuriPrivateDnsOverrides {
    private static final String TAG = "CloyuriPrivateDns";
    public static final String SETTING_KEY = "cloyuri_private_dns_overrides";

    public static final String MODE_FOLLOW = "follow";
    public static final String MODE_OFF = "off";
    public static final String MODE_OPPORTUNISTIC = "opportunistic";
    public static final String MODE_HOSTNAME = "hostname";

    public static final class Entry {
        @NonNull public final String mode;
        @NonNull public final String specifier;

        public Entry(@NonNull String mode, @NonNull String specifier) {
            this.mode = mode;
            this.specifier = specifier;
        }
    }

    private CloyuriPrivateDnsOverrides() {}

    @NonNull
    public static String wifiKey(@NonNull String ssid) {
        return "wifi:" + ssid;
    }

    @NonNull
    public static String simKey(int subId) {
        return "sim:" + subId;
    }

    @NonNull
    public static Entry get(@NonNull Context context, @NonNull String key) {
        final String raw = Settings.Global.getString(context.getContentResolver(), SETTING_KEY);
        if (TextUtils.isEmpty(raw)) {
            return new Entry(MODE_FOLLOW, "");
        }
        try {
            final JSONObject root = new JSONObject(raw);
            final JSONObject obj = root.optJSONObject(key);
            if (obj == null) {
                return new Entry(MODE_FOLLOW, "");
            }
            final String mode = obj.optString("mode", MODE_FOLLOW);
            final String specifier = obj.optString("specifier", "").trim();
            if (MODE_OFF.equals(mode) || MODE_OPPORTUNISTIC.equals(mode)
                    || (MODE_HOSTNAME.equals(mode) && !TextUtils.isEmpty(specifier))) {
                return new Entry(mode, specifier);
            }
        } catch (JSONException e) {
            Log.w(TAG, "Failed to parse " + SETTING_KEY, e);
        }
        return new Entry(MODE_FOLLOW, "");
    }

    public static void set(@NonNull Context context, @NonNull String key, @NonNull Entry entry) {
        JSONObject root;
        final String raw = Settings.Global.getString(context.getContentResolver(), SETTING_KEY);
        try {
            root = TextUtils.isEmpty(raw) ? new JSONObject() : new JSONObject(raw);
        } catch (JSONException e) {
            root = new JSONObject();
        }
        try {
            if (MODE_FOLLOW.equals(entry.mode)) {
                root.remove(key);
            } else {
                final JSONObject obj = new JSONObject();
                obj.put("mode", entry.mode);
                if (MODE_HOSTNAME.equals(entry.mode)) {
                    obj.put("specifier", entry.specifier.trim());
                }
                root.put(key, obj);
            }
            Settings.Global.putString(
                    context.getContentResolver(),
                    SETTING_KEY,
                    root.length() == 0 ? "" : root.toString());
        } catch (JSONException e) {
            Log.w(TAG, "Failed to write " + SETTING_KEY, e);
        }
    }

    @NonNull
    public static CharSequence getSummary(@NonNull Context context, @NonNull String key) {
        final Entry entry = get(context, key);
        switch (entry.mode) {
            case MODE_OFF:
                return context.getString(com.android.settingslib.R.string.private_dns_mode_off);
            case MODE_OPPORTUNISTIC:
                return context.getString(com.android.settingslib.R.string.private_dns_mode_opportunistic);
            case MODE_HOSTNAME:
                return !TextUtils.isEmpty(entry.specifier)
                        ? entry.specifier
                        : context.getString(com.android.settingslib.R.string.private_dns_mode_provider);
            case MODE_FOLLOW:
            default:
                return context.getString(R.string.cloyuri_private_dns_follow_system);
        }
    }

    public static void showDialog(
            @NonNull Context context,
            @NonNull String key,
            @Nullable String targetLabel,
            @Nullable Runnable onSaved) {
        final Entry current = get(context, key);
        final AlertDialog.Builder builder = new AlertDialog.Builder(context);
        final View content = LayoutInflater.from(builder.getContext())
                .inflate(R.layout.private_dns_mode_dialog, null);
        PrivateDnsModeDialogPreference.bindDialogLabels(context, content);

        final RadioGroup group = content.findViewById(R.id.private_dns_radio_group);
        final RadioButton follow = content.findViewById(R.id.private_dns_mode_follow_system);
        follow.setText(R.string.cloyuri_private_dns_follow_system);
        follow.setVisibility(View.VISIBLE);
        group.check(switch (current.mode) {
            case MODE_OFF -> R.id.private_dns_mode_off;
            case MODE_OPPORTUNISTIC -> R.id.private_dns_mode_opportunistic;
            case MODE_HOSTNAME -> R.id.private_dns_mode_provider;
            default -> R.id.private_dns_mode_follow_system;
        });

        final TextInputLayout hostnameLayout =
                content.findViewById(R.id.private_dns_mode_provider_hostname_layout);
        final EditText hostname = content.findViewById(R.id.private_dns_mode_provider_hostname);
        hostname.setText(current.specifier);
        hostnameLayout.setEnabled(MODE_HOSTNAME.equals(current.mode));
        group.setOnCheckedChangeListener((g, checkedId) -> {
            hostnameLayout.setEnabled(checkedId == R.id.private_dns_mode_provider);
            hostnameLayout.setErrorEnabled(false);
        });
        hostname.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                hostnameLayout.setErrorEnabled(false);
            }
        });

        final CharSequence title = TextUtils.isEmpty(targetLabel)
                ? context.getText(R.string.cloyuri_private_dns_title)
                : context.getString(R.string.cloyuri_private_dns_title_for_network, targetLabel);
        final AlertDialog dialog = builder.setTitle(title)
                .setView(content)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.save, null)
                .create();
        dialog.setOnShowListener(ignored -> {
            final Button save = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
            save.setOnClickListener(v -> {
                final int checked = group.getCheckedRadioButtonId();
                final Entry next;
                if (checked == R.id.private_dns_mode_provider) {
                    final String host = hostname.getText().toString().trim();
                    final int error = PrivateDnsModeDialogPreference.getHostnameError(host);
                    if (error != 0) {
                        hostnameLayout.setError(context.getString(error));
                        return;
                    }
                    next = new Entry(MODE_HOSTNAME, host);
                } else if (checked == R.id.private_dns_mode_off) {
                    next = new Entry(MODE_OFF, "");
                } else if (checked == R.id.private_dns_mode_opportunistic) {
                    next = new Entry(MODE_OPPORTUNISTIC, "");
                } else {
                    next = new Entry(MODE_FOLLOW, "");
                }
                set(context, key, next);
                if (onSaved != null) {
                    onSaved.run();
                }
                dialog.dismiss();
            });
        });
        dialog.show();
    }
}
