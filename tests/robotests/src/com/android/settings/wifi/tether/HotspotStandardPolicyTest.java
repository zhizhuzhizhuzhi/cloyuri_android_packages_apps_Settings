// SPDX-License-Identifier: Apache-2.0
package com.android.settings.wifi.tether;

import static com.google.common.truth.Truth.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.net.wifi.ScanResult;
import android.net.wifi.SoftApCapability;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public class HotspotStandardPolicyTest {
    @Test
    public void pendingCapabilityHidesOptionalStandards() {
        assertThat(HotspotStandardPolicy.choices("Auto", false, null).keySet())
                .containsExactly("0", String.valueOf(ScanResult.WIFI_STANDARD_LEGACY),
                        String.valueOf(ScanResult.WIFI_STANDARD_11N));
    }

    @Test
    public void wifiSevenRequiresExplicitSupport() {
        SoftApCapability cap = mock(SoftApCapability.class);
        String be = String.valueOf(ScanResult.WIFI_STANDARD_11BE);
        when(cap.areFeaturesSupported(SoftApCapability.SOFTAP_FEATURE_IEEE80211_AX))
                .thenReturn(true);
        assertThat(HotspotStandardPolicy.choices("Auto", true, cap)).doesNotContainKey(be);
        when(cap.areFeaturesSupported(SoftApCapability.SOFTAP_FEATURE_IEEE80211_BE))
                .thenReturn(true);
        assertThat(HotspotStandardPolicy.choices("Auto", true, cap)).containsKey(be);
    }
}
