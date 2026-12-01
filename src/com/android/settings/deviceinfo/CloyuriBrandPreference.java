/*
 * Copyright (C) 2026 Cloyuri OS
 * SPDX-License-Identifier: Apache-2.0
 */
package com.android.settings.deviceinfo;

import android.content.Context;
import android.os.SystemProperties;
import android.util.AttributeSet;
import android.widget.TextView;
import androidx.preference.Preference;
import androidx.preference.PreferenceViewHolder;
import com.android.settings.R;

/** Shared ROM identity header; contains no device-specific values. */
public final class CloyuriBrandPreference extends Preference {
    public CloyuriBrandPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        setLayoutResource(R.layout.cloyuri_about_header);
        setSelectable(false);
        setPersistent(false);
        setIconSpaceReserved(false);
        setVisible(isCloyuriBuild());
    }

    public static boolean isCloyuriBuild() {
        return "Cloyuri OS".equals(SystemProperties.get("ro.cloyuri.name"));
    }

    @Override
    public void onBindViewHolder(PreferenceViewHolder holder) {
        super.onBindViewHolder(holder);
        holder.setDividerAllowedAbove(false);
        holder.setDividerAllowedBelow(false);
        ((TextView) holder.findViewById(R.id.cloyuri_version)).setText(
                SystemProperties.get("ro.cloyuri.version", "17.0"));
    }
}
