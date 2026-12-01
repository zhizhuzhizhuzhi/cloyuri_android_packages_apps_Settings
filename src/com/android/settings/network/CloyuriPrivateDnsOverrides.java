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

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.settings.R;
import com.google.common.net.InternetDomainName;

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
                return context.getString(R.string.cloyuri_private_dns_off);
            case MODE_OPPORTUNISTIC:
                return context.getString(R.string.cloyuri_private_dns_automatic);
            case MODE_HOSTNAME:
                return !TextUtils.isEmpty(entry.specifier)
                        ? entry.specifier
                        : context.getString(R.string.cloyuri_private_dns_hostname);
            case MODE_FOLLOW:
            default:
                return context.getString(R.string.cloyuri_private_dns_follow_system);
        }
    }

    public static boolean isValidHostname(@Nullable String host) {
        if (TextUtils.isEmpty(host)) {
            return false;
        }
        final String trimmed = host.trim();
        return !TextUtils.isEmpty(trimmed) && InternetDomainName.isValid(trimmed);
    }

    public static void showDialog(
            @NonNull Context context,
            @NonNull String key,
            @Nullable String targetLabel,
            @Nullable Runnable onSaved) {
        final Entry current = get(context, key);
        final int padH = dpToPx(context, 24);
        final int padV = dpToPx(context, 12);

        final LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(padH, padV, padH, padV);

        final RadioGroup group = new RadioGroup(context);
        group.setOrientation(RadioGroup.VERTICAL);

        final RadioButton rbFollow = new RadioButton(context);
        rbFollow.setId(View.generateViewId());
        rbFollow.setText(R.string.cloyuri_private_dns_follow_system);

        final RadioButton rbOff = new RadioButton(context);
        rbOff.setId(View.generateViewId());
        rbOff.setText(R.string.cloyuri_private_dns_off);

        final RadioButton rbAuto = new RadioButton(context);
        rbAuto.setId(View.generateViewId());
        rbAuto.setText(R.string.cloyuri_private_dns_automatic);

        final RadioButton rbHost = new RadioButton(context);
        rbHost.setId(View.generateViewId());
        rbHost.setText(R.string.cloyuri_private_dns_hostname);

        group.addView(rbFollow);
        group.addView(rbOff);
        group.addView(rbAuto);
        group.addView(rbHost);
        container.addView(group);

        final EditText hostInput = new EditText(context);
        hostInput.setHint(R.string.cloyuri_private_dns_hostname_hint);
        hostInput.setSingleLine(true);
        hostInput.setInputType(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        hostInput.setText(current.specifier);
        final LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        editLp.topMargin = dpToPx(context, 8);
        editLp.setMarginStart(dpToPx(context, 28));
        hostInput.setLayoutParams(editLp);
        container.addView(hostInput);

        switch (current.mode) {
            case MODE_OFF:
                group.check(rbOff.getId());
                break;
            case MODE_OPPORTUNISTIC:
                group.check(rbAuto.getId());
                break;
            case MODE_HOSTNAME:
                group.check(rbHost.getId());
                break;
            case MODE_FOLLOW:
            default:
                group.check(rbFollow.getId());
                break;
        }

        final String title = TextUtils.isEmpty(targetLabel)
                ? context.getString(R.string.cloyuri_private_dns_title)
                : context.getString(R.string.cloyuri_private_dns_title) + " (" + targetLabel + ")";

        final AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(title)
                .setView(container)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.save, (d, which) -> {
                    final int checked = group.getCheckedRadioButtonId();
                    final Entry next;
                    if (checked == rbOff.getId()) {
                        next = new Entry(MODE_OFF, "");
                    } else if (checked == rbAuto.getId()) {
                        next = new Entry(MODE_OPPORTUNISTIC, "");
                    } else if (checked == rbHost.getId()) {
                        final String host = hostInput.getText().toString().trim();
                        if (!isValidHostname(host)) {
                            return;
                        }
                        next = new Entry(MODE_HOSTNAME, host);
                    } else {
                        next = new Entry(MODE_FOLLOW, "");
                    }
                    set(context, key, next);
                    if (onSaved != null) {
                        onSaved.run();
                    }
                })
                .create();

        final Runnable updateUi = () -> {
            final boolean isHostMode = group.getCheckedRadioButtonId() == rbHost.getId();
            hostInput.setEnabled(isHostMode);
            hostInput.setVisibility(isHostMode ? View.VISIBLE : View.GONE);
            final Button saveBtn = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
            if (saveBtn != null) {
                if (!isHostMode) {
                    saveBtn.setEnabled(true);
                    hostInput.setError(null);
                } else {
                    final String text = hostInput.getText().toString().trim();
                    final boolean valid = isValidHostname(text);
                    saveBtn.setEnabled(valid);
                    if (!TextUtils.isEmpty(text) && !valid) {
                        hostInput.setError(
                                context.getString(R.string.cloyuri_private_dns_hostname_invalid));
                    } else {
                        hostInput.setError(null);
                    }
                }
            }
        };

        group.setOnCheckedChangeListener((g, id) -> updateUi.run());
        hostInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                updateUi.run();
            }
        });

        dialog.setOnShowListener(d -> updateUi.run());
        dialog.show();
    }

    private static int dpToPx(@NonNull Context context, int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, context.getResources().getDisplayMetrics()));
    }
}
