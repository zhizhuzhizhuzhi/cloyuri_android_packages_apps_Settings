/*
 * Copyright (C) 2026 CloyuriOS
 */

package com.android.settings.wifi.details2;

import android.content.Context;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.preference.Preference;

import com.android.settings.core.BasePreferenceController;
import com.android.settings.network.CloyuriPrivateDnsOverrides;
import com.android.wifitrackerlib.WifiEntry;

/**
 * Per-Wi-Fi Private DNS override controller in Wi-Fi network details.
 */
public class CloyuriWifiPrivateDnsController extends BasePreferenceController {
    public static final String KEY_WIFI_PRIVATE_DNS = "cloyuri_wifi_private_dns";
    private final WifiEntry mWifiEntry;

    public CloyuriWifiPrivateDnsController(Context context, WifiEntry wifiEntry) {
        super(context, KEY_WIFI_PRIVATE_DNS);
        mWifiEntry = wifiEntry;
    }

    @Nullable
    private String getSsid() {
        if (mWifiEntry == null) {
            return null;
        }
        final String ssid = mWifiEntry.getSsid();
        return TextUtils.isEmpty(ssid) ? null : ssid;
    }

    @Override
    public int getAvailabilityStatus() {
        return getSsid() != null ? AVAILABLE : CONDITIONALLY_UNAVAILABLE;
    }

    @Override
    public CharSequence getSummary() {
        final String ssid = getSsid();
        if (ssid == null) {
            return "";
        }
        return CloyuriPrivateDnsOverrides.getSummary(
                mContext, CloyuriPrivateDnsOverrides.wifiKey(ssid));
    }

    @Override
    public void updateState(Preference preference) {
        super.updateState(preference);
        preference.setSummary(getSummary());
    }

    @Override
    public boolean handlePreferenceTreeClick(@NonNull Preference preference) {
        if (!TextUtils.equals(preference.getKey(), getPreferenceKey())) {
            return false;
        }
        final String ssid = getSsid();
        if (ssid == null) {
            return false;
        }
        CloyuriPrivateDnsOverrides.showDialog(
                mContext,
                CloyuriPrivateDnsOverrides.wifiKey(ssid),
                ssid,
                () -> refreshSummary(preference));
        return true;
    }
}
