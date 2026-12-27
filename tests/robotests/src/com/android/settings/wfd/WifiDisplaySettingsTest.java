/*
 * Copyright (C) 2017 The Android Open Source Project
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

package com.android.settings.wfd;

import static com.google.common.truth.Truth.assertThat;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.display.DisplayManager;
import android.hardware.display.WifiDisplay;
import android.hardware.display.WifiDisplayStatus;
import android.media.MediaRouter;
import android.net.wifi.p2p.WifiP2pManager;
import android.provider.Settings;

import androidx.preference.PreferenceManager;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.android.settings.R;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

@RunWith(RobolectricTestRunner.class)
public class WifiDisplaySettingsTest {

    @Mock
    private Activity mActivity;
    @Mock
    private MediaRouter mMediaRouter;
    @Mock
    private PackageManager mPackageManager;
    @Mock
    private PreferenceScreen mPreferenceScreen;

    private Context mContext;

    @Before
    public void setUp() {
        MockitoAnnotations.initMocks(this);
        mContext = RuntimeEnvironment.application;
        when(mActivity.getSystemService(Context.MEDIA_ROUTER_SERVICE)).thenReturn(mMediaRouter);
        when(mActivity.getPackageManager()).thenReturn(mPackageManager);
        when(mPackageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)).thenReturn(true);
    }

    @Test
    public void isAvailable_nullService_shouldReturnFalse() {
        assertThat(WifiDisplaySettings.isAvailable(mActivity)).isFalse();
    }

    @Test
    public void isAvailable_noWifiDirectFeature_shouldReturnFalse() {
        when(mPackageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT))
            .thenReturn(false);

        assertThat(WifiDisplaySettings.isAvailable(mActivity)).isFalse();
    }

    @Test
    public void isAvailable_hasService_shouldReturnTrue() {
        when(mActivity.getSystemService(Context.DISPLAY_SERVICE))
            .thenReturn(mock(DisplayManager.class));
        when(mActivity.getSystemService(Context.WIFI_P2P_SERVICE))
            .thenReturn(mock(WifiP2pManager.class));

        assertThat(WifiDisplaySettings.isAvailable(mActivity)).isTrue();
    }

    @Test
    public void noReceivers_switchIsVisibleAndOnlyWritesOnUserAction() {
        PreferenceScreen screen = new PreferenceManager(mContext).createPreferenceScreen(mContext);
        Settings.Global.putInt(mContext.getContentResolver(), Settings.Global.WIFI_DISPLAY_ON, 0);
        WifiDisplaySettings.addWifiDisplayControls(mContext, screen,
                status(WifiDisplayStatus.FEATURE_STATE_OFF, WifiDisplayStatus.SCAN_STATE_NOT_SCANNING),
                false);
        SwitchPreferenceCompat toggle = screen.findPreference(Settings.Global.WIFI_DISPLAY_ON);
        assertThat(toggle).isNotNull();
        assertThat(toggle.isPersistent()).isFalse();
        assertThat(toggle.isChecked()).isFalse();
        assertThat(toggle.getOrder()).isEqualTo(0);
        assertThat(readWifiDisplaySetting()).isEqualTo(0);
        toggle.performClick();
        assertThat(readWifiDisplaySetting()).isEqualTo(1);
        toggle.performClick();
        assertThat(readWifiDisplaySetting()).isEqualTo(0);
    }

    @Test
    public void scanningWithoutReceivers_showsDiscoveryHint() {
        PreferenceScreen screen = new PreferenceManager(mContext).createPreferenceScreen(mContext);
        WifiDisplaySettings.addWifiDisplayControls(mContext, screen,
                status(WifiDisplayStatus.FEATURE_STATE_ON, WifiDisplayStatus.SCAN_STATE_SCANNING),
                true);
        SwitchPreferenceCompat toggle = screen.findPreference(Settings.Global.WIFI_DISPLAY_ON);
        assertThat(toggle.isChecked()).isTrue();
        assertThat(toggle.getSummary().toString()).isEqualTo(
                mContext.getString(R.string.wifi_display_searching_hint));
    }

    @Test
    public void wifiDisabled_offersWifiSettingsAndPreservesSwitch() {
        PreferenceScreen screen = new PreferenceManager(mContext).createPreferenceScreen(mContext);
        WifiDisplaySettings.addWifiDisplayControls(mContext, screen,
                status(WifiDisplayStatus.FEATURE_STATE_DISABLED,
                        WifiDisplayStatus.SCAN_STATE_NOT_SCANNING), true);
        assertThat(screen.getPreferenceCount()).isEqualTo(2);
        assertThat(((SwitchPreferenceCompat) screen.getPreference(0)).isChecked()).isTrue();
        assertThat(screen.getPreference(1).getIntent().getAction())
                .isEqualTo(Settings.ACTION_WIFI_SETTINGS);
    }

    @Test
    public void unavailable_noMiracastControl() {
        WifiDisplaySettings.addWifiDisplayControls(mContext, mPreferenceScreen, null, true);
        WifiDisplaySettings.addWifiDisplayControls(
                mContext, mPreferenceScreen, new WifiDisplayStatus(), true);
        verify(mPreferenceScreen, never()).addPreference(any());
    }

    private int readWifiDisplaySetting() {
        return Settings.Global.getInt(mContext.getContentResolver(), Settings.Global.WIFI_DISPLAY_ON,
                -1);
    }

    private static WifiDisplayStatus status(int feature, int scan) {
        return new WifiDisplayStatus(feature, scan, WifiDisplayStatus.DISPLAY_STATE_NOT_CONNECTED,
                null, new WifiDisplay[0], null);
    }

    @Test
    public void updateZeroState_noPreference_addZeroStage() {
        when(mPreferenceScreen.getPreferenceCount()).thenReturn(0);

        WifiDisplaySettings.updateZeroState(mContext, mPreferenceScreen);

        verify(mPreferenceScreen).addPreference(any());
    }

    @Test
    public void updateZeroState_hasPreference_neverAddZeroStage() {
        when(mPreferenceScreen.getPreferenceCount()).thenReturn(1);

        WifiDisplaySettings.updateZeroState(mContext, mPreferenceScreen);

        verify(mPreferenceScreen, never()).addPreference(any());
    }
}
