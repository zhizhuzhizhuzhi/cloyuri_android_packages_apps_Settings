// SPDX-License-Identifier: Apache-2.0
package com.android.settings.wifi.tether;

import android.content.Context;
import android.content.DialogInterface;
import android.provider.Settings;
import android.text.InputType;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.preference.Preference;

import com.android.settings.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Edits the ordered DHCP DNS list without exposing its storage format. */
final class HotspotDnsPreference extends Preference {
    private static final String KEY = "cloyuri_hotspot_dns";
    private AlertDialog mDialog;

    HotspotDnsPreference(Context context) {
        super(context);
        setKey(KEY);
        setTitle(R.string.cloyuri_hotspot_dns);
        setPersistent(false);
        updateSummary(read());
    }

    private String read() {
        final String saved = Settings.Global.getString(getContext().getContentResolver(), KEY);
        return saved == null ? "" : saved;
    }

    private void updateSummary(String saved) {
        setSummary(saved.isEmpty() ? getContext().getString(R.string.cloyuri_hotspot_auto)
                : saved.replace(",", ", "));
    }

    @Override
    protected void onClick() {
        if (mDialog != null) return;
        final Context context = new ContextThemeWrapper(getContext(),
                com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
        final ScrollView scroll = new ScrollView(context);
        final LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        final String[] saved = read().split(",");
        final int count = Math.max(2, saved.length);
        final List<TextInputLayout> fields = new ArrayList<>();
        for (int i = 0; i < count; ++i) {
            final LinearLayout row = (LinearLayout) LayoutInflater.from(context)
                    .inflate(R.layout.cloyuri_hotspot_text_dialog, body, false);
            final TextInputLayout field = row.findViewById(R.id.cloyuri_dialog_input_layout);
            final TextInputEditText input = row.findViewById(R.id.cloyuri_dialog_input);
            field.setHint(i == 0 ? context.getString(R.string.cloyuri_hotspot_dns_primary)
                    : i == 1 ? context.getString(R.string.cloyuri_hotspot_dns_secondary)
                    : context.getString(R.string.cloyuri_hotspot_dns_extra, i + 1));
            input.setId(View.generateViewId());
            if (i > 0) {
                fields.get(i - 1).getEditText().setNextFocusForwardId(input.getId());
            }
            input.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789."));
            input.setRawInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
            input.setImeOptions(i + 1 == count ? EditorInfo.IME_ACTION_DONE
                    : EditorInfo.IME_ACTION_NEXT);
            if (i < saved.length) input.setText(saved[i]);
            body.addView(row);
            fields.add(field);
        }

        final AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setTitle(getTitle())
                .setMessage(R.string.cloyuri_hotspot_dns_help)
                .setView(scroll)
                .setNeutralButton(R.string.cloyuri_hotspot_auto, null)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        fields.get(count - 1).getEditText().setOnEditorActionListener((view, action, event) -> {
            if (action != EditorInfo.IME_ACTION_DONE) return false;
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick();
            return true;
        });
        dialog.setOnShowListener(d -> {
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL)
                    .setOnClickListener(v -> save("", dialog));
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v -> {
                final Set<String> servers = new LinkedHashSet<>();
                for (TextInputLayout field : fields) field.setError(null);
                for (TextInputLayout field : fields) {
                    final String value = field.getEditText().getText().toString().trim();
                    if (value.isEmpty()) continue;
                    try {
                        if (!servers.add(HotspotNetworkPolicy.normalizeDns(value))) {
                            field.setError(context.getText(R.string.cloyuri_hotspot_dns_duplicate));
                            field.getEditText().requestFocus();
                            return;
                        }
                    } catch (IllegalArgumentException badAddress) {
                        field.setError(context.getText(R.string.cloyuri_hotspot_dns_invalid));
                        field.getEditText().requestFocus();
                        return;
                    }
                }
                save(String.join(",", servers), dialog);
            });
        });
        dialog.setOnDismissListener(d -> mDialog = null);
        mDialog = dialog;
        dialog.show();
    }

    private void save(String value, AlertDialog dialog) {
        if (!Settings.Global.putString(getContext().getContentResolver(), KEY, value)) {
            Toast.makeText(getContext(), R.string.cloyuri_hotspot_error, Toast.LENGTH_SHORT).show();
            return;
        }
        updateSummary(value);
        dialog.dismiss();
        Toast.makeText(getContext(), R.string.cloyuri_hotspot_restart, Toast.LENGTH_SHORT).show();
    }

    @Override
    public void onDetached() {
        if (mDialog != null) mDialog.dismiss();
        super.onDetached();
    }
}
