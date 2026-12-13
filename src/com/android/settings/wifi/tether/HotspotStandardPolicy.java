// SPDX-License-Identifier: Apache-2.0
package com.android.settings.wifi.tether;

import android.net.wifi.ScanResult;
import android.net.wifi.SoftApCapability;
import android.net.wifi.SoftApConfiguration;

import java.util.LinkedHashMap;
import java.util.Map;

/** Shared PHY choices for both hotspot screens. A missing capability is not support. */
final class HotspotStandardPolicy {
    static final String KEY = "cloyuri_hotspot_standard";

    private HotspotStandardPolicy() {}

    static Map<String, String> choices(String auto, boolean allowAc, SoftApCapability capability) {
        Map<String, String> choices = new LinkedHashMap<>();
        choices.put("0", auto);
        choices.put(String.valueOf(ScanResult.WIFI_STANDARD_LEGACY), "802.11a/b/g");
        choices.put(String.valueOf(ScanResult.WIFI_STANDARD_11N), "Wi-Fi 4");
        if (allowAc) {
            choices.put(String.valueOf(ScanResult.WIFI_STANDARD_11AC), "Wi-Fi 5");
        }
        if (capability != null && capability.areFeaturesSupported(
                SoftApCapability.SOFTAP_FEATURE_IEEE80211_AX)) {
            choices.put(String.valueOf(ScanResult.WIFI_STANDARD_11AX), "Wi-Fi 6");
        }
        if (supportsBe(capability)) {
            choices.put(String.valueOf(ScanResult.WIFI_STANDARD_11BE), "Wi-Fi 7");
        }
        return choices;
    }

    static void apply(SoftApConfiguration.Builder builder, int mode, SoftApCapability capability) {
        builder.setIeee80211axEnabled(mode == 0 || mode >= ScanResult.WIFI_STANDARD_11AX);
        builder.setIeee80211beEnabled(supportsBe(capability)
                && (mode == 0 || mode == ScanResult.WIFI_STANDARD_11BE));
    }

    private static boolean supportsBe(SoftApCapability capability) {
        return capability != null && capability.areFeaturesSupported(
                SoftApCapability.SOFTAP_FEATURE_IEEE80211_BE);
    }
}
