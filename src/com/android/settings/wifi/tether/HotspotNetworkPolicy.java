// SPDX-License-Identifier: Apache-2.0
package com.android.settings.wifi.tether;

import android.net.InetAddresses;
import android.net.wifi.ScanResult;
import android.net.wifi.SoftApConfiguration;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.Comparator;

/** Stateless conversions shared by the hotspot controls. Only expose channels reported by the AP. */
final class HotspotNetworkPolicy {
    private HotspotNetworkPolicy() {}

    static int sixGhzSecurity(int security) {
        switch (security) {
            case SoftApConfiguration.SECURITY_TYPE_WPA3_SAE:
            case SoftApConfiguration.SECURITY_TYPE_WPA3_SAE_TRANSITION:
            case SoftApConfiguration.SECURITY_TYPE_WPA2_PSK:
                return SoftApConfiguration.SECURITY_TYPE_WPA3_SAE;
            case SoftApConfiguration.SECURITY_TYPE_WPA3_OWE:
            case SoftApConfiguration.SECURITY_TYPE_WPA3_OWE_TRANSITION:
            case SoftApConfiguration.SECURITY_TYPE_OPEN:
                return SoftApConfiguration.SECURITY_TYPE_WPA3_OWE;
            default:
                return -1;
        }
    }

    static int frequencyFor(int band, int channel) {
        if (channel < 1) return -1;
        int scanBand = switch (band) {
            case SoftApConfiguration.BAND_2GHZ -> ScanResult.WIFI_BAND_24_GHZ;
            case SoftApConfiguration.BAND_5GHZ -> ScanResult.WIFI_BAND_5_GHZ;
            case SoftApConfiguration.BAND_6GHZ -> ScanResult.WIFI_BAND_6_GHZ;
            default -> -1;
        };
        return scanBand < 0 ? -1
                : ScanResult.convertChannelToFrequencyMhzIfSupported(channel, scanBand);
    }

    // A restored ListPreference dialog can be rebound to another band with the
    // same channel number. Keep the original band in each entry, including Auto.
    static String channelKey(int band, int channel) {
        return band + "/" + channel;
    }

    static int decodeChannel(int band, String key) {
        String prefix = band + "/";
        if (!key.startsWith(prefix)) return -1;
        try {
            int channel = Integer.parseInt(key.substring(prefix.length()));
            return channel >= 0 && key.equals(channelKey(band, channel)) ? channel : -1;
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }

    static int[] availableChannels(int band, int[] reported) {
        // 6 GHz channel 2 is below channel 1. Order the frequency picker by MHz.
        return Arrays.stream(reported)
                .filter(channel -> frequencyFor(band, channel) > 0)
                .distinct().boxed()
                .sorted(Comparator.comparingInt(channel -> frequencyFor(band, channel)))
                .mapToInt(Integer::intValue).toArray();
    }

    static String normalizeDns(String value) {
        if (!value.matches("(?:0|[1-9][0-9]{0,2})(?:[.](?:0|[1-9][0-9]{0,2})){3}")) {
            throw new IllegalArgumentException();
        }
        final InetAddress address = InetAddresses.parseNumericAddress(value);
        final int first = address.getAddress()[0] & 0xff;
        if (!(address instanceof Inet4Address) || first == 0 || first >= 224
                || address.isLoopbackAddress() || address.isLinkLocalAddress()) {
            throw new IllegalArgumentException();
        }
        return address.getHostAddress();
    }
}
