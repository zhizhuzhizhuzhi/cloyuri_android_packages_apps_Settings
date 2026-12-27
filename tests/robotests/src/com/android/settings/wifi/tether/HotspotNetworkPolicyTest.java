// SPDX-License-Identifier: Apache-2.0
package com.android.settings.wifi.tether;

import static android.net.wifi.SoftApConfiguration.BAND_2GHZ;
import static android.net.wifi.SoftApConfiguration.BAND_5GHZ;
import static android.net.wifi.SoftApConfiguration.BAND_6GHZ;
import static android.net.wifi.SoftApConfiguration.SECURITY_TYPE_OPEN;
import static android.net.wifi.SoftApConfiguration.SECURITY_TYPE_WPA2_PSK;
import static android.net.wifi.SoftApConfiguration.SECURITY_TYPE_WPA3_OWE;
import static android.net.wifi.SoftApConfiguration.SECURITY_TYPE_WPA3_OWE_TRANSITION;
import static android.net.wifi.SoftApConfiguration.SECURITY_TYPE_WPA3_SAE;
import static android.net.wifi.SoftApConfiguration.SECURITY_TYPE_WPA3_SAE_TRANSITION;
import static com.android.settings.wifi.tether.HotspotNetworkPolicy.availableChannels;
import static com.android.settings.wifi.tether.HotspotNetworkPolicy.frequencyFor;
import static com.android.settings.wifi.tether.HotspotNetworkPolicy.normalizeDns;
import static com.android.settings.wifi.tether.HotspotNetworkPolicy.sixGhzSecurity;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public class HotspotNetworkPolicyTest {
    @Test
    public void overlappingChannels_useCorrectBand() {
        assertEquals(2412, frequencyFor(BAND_2GHZ, 1));
        assertEquals(2484, frequencyFor(BAND_2GHZ, 14));
        assertEquals(5180, frequencyFor(BAND_5GHZ, 36));
        assertEquals(5955, frequencyFor(BAND_6GHZ, 1));
        assertEquals(5935, frequencyFor(BAND_6GHZ, 2));
        assertEquals(7115, frequencyFor(BAND_6GHZ, 233));
    }

    @Test
    public void oldDialog_canNeverApplyChannelOrAutomaticToADifferentBand() {
        for (int channel : new int[]{0, 1, 5}) {
            String key = HotspotNetworkPolicy.channelKey(BAND_2GHZ, channel);
            assertEquals(channel, HotspotNetworkPolicy.decodeChannel(BAND_2GHZ, key));
            assertEquals(-1, HotspotNetworkPolicy.decodeChannel(BAND_6GHZ, key));
        }
    }

    @Test
    public void corruptedOrLegacyChannelKeys_areNotAutomatic() {
        for (String key : new String[]{"1", "0", "1/", "1/+1", "1/-1", "1/01", "1/4294967296"}) {
            assertEquals(-1, HotspotNetworkPolicy.decodeChannel(BAND_2GHZ, key));
        }
    }

    @Test
    public void unknownAndBridgedBands_noFixedFrequency() {
        assertEquals(-1, frequencyFor(0, 1));
        assertEquals(-1, frequencyFor(BAND_2GHZ | BAND_5GHZ, 1));
        assertEquals(-1, frequencyFor(BAND_6GHZ, 0));
        assertEquals(-1, frequencyFor(BAND_6GHZ, 234));
    }

    @Test
    public void unavailableBand_neverInventChannels() {
        assertArrayEquals(new int[0], availableChannels(BAND_6GHZ, new int[0]));
        assertArrayEquals(new int[0], availableChannels(BAND_6GHZ, new int[]{0, -1, 280}));
    }

    @Test
    public void availableChannels_sortedByMHz_withoutDuplicatesOrMutation() {
        int[] supported = {5, 5, 1, 233, 2, 0, 280, -1};
        int[] copy = supported.clone();
        assertArrayEquals(new int[]{2, 1, 5, 233}, availableChannels(BAND_6GHZ, supported));
        assertArrayEquals(copy, supported);
    }

    @Test
    public void passwordProtected_migratesToSae() {
        assertEquals(SECURITY_TYPE_WPA3_SAE, sixGhzSecurity(SECURITY_TYPE_WPA2_PSK));
        assertEquals(SECURITY_TYPE_WPA3_SAE, sixGhzSecurity(SECURITY_TYPE_WPA3_SAE_TRANSITION));
        assertEquals(SECURITY_TYPE_WPA3_SAE, sixGhzSecurity(SECURITY_TYPE_WPA3_SAE));
    }

    @Test
    public void openNetwork_offersOwe_unknownSecurityRefused() {
        assertEquals(SECURITY_TYPE_WPA3_OWE, sixGhzSecurity(SECURITY_TYPE_OPEN));
        assertEquals(SECURITY_TYPE_WPA3_OWE, sixGhzSecurity(SECURITY_TYPE_WPA3_OWE_TRANSITION));
        assertEquals(SECURITY_TYPE_WPA3_OWE, sixGhzSecurity(SECURITY_TYPE_WPA3_OWE));
        assertEquals(-1, sixGhzSecurity(Integer.MAX_VALUE));
    }

    @Test
    public void dhcpDns_publicAndPrivateUnicast() {
        for (String ip : new String[]{"1.1.1.1", "10.0.0.1", "192.168.43.1", "223.5.5.5"}) {
            assertEquals(ip, normalizeDns(ip));
        }
    }

    @Test
    public void dhcpDns_rejectAmbiguousAndNonUnicast() {
        for (String ip : new String[]{"", "localhost", "1", "1.2", "1.2.3", "1.2.3.4.5",
                "008.8.8.8", "255.255.255.255", "127.0.0.1", "169.254.0.1", "224.0.0.1",
                "0.0.0.0", "240.1.0.1", "256.1.1.1", "fe80::1", "::ffff:192.0.2.1"}) {
            assertThrows(ip, IllegalArgumentException.class, () -> normalizeDns(ip));
        }
    }
}
