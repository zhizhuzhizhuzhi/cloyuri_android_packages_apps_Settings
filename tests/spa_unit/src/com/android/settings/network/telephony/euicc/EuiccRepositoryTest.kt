/*
 * Copyright (C) 2024 The Android Open Source Project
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

package com.android.settings.network.telephony.euicc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.telephony.TelephonyManager
import android.telephony.UiccCardInfo
import android.telephony.UiccPortInfo
import android.telephony.euicc.EuiccManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.settings.R
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doNothing
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.spy
import org.mockito.kotlin.stub
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@RunWith(AndroidJUnit4::class)
class EuiccRepositoryTest {

    private val mockEuiccManager = mock<EuiccManager> { on { isEnabled } doReturn true }

    private val mockTelephonyManager =
        mock<TelephonyManager> {
            on { activeModemCount } doReturn 1
            on { getNetworkCountryIso(any()) } doReturn COUNTRY_CODE
        }

    private val context: Context =
        spy(ApplicationProvider.getApplicationContext()) {
            on { getSystemService(EuiccManager::class.java) } doReturn mockEuiccManager
            on { getSystemService(TelephonyManager::class.java) } doReturn mockTelephonyManager
            on { getSystemService(Context.TELEPHONY_SERVICE) } doReturn mockTelephonyManager
        }

    private val resources =
        spy(context.resources) { on { getBoolean(R.bool.config_show_sim_info) } doReturn true }

    private var euiccProvisioned = false

    private val repository =
        EuiccRepository(
            context,
            isEuiccProvisioned = { euiccProvisioned },
            isDevelopmentSettingsEnabled = { false },
        )

    @Before
    fun setUp() {
        context.stub { on { resources } doReturn resources }

	// By default visible
        resources.stub { on { getBoolean(R.bool.config_show_sim_info) } doReturn true }
        mockTelephonyManager.stub {
            on { isDataCapable } doReturn true
            on { isDeviceVoiceCapable } doReturn true
	}
    }

    @Test
    fun showEuiccSettings_euiccProvisioned_returnTrue() {
        euiccProvisioned = true

        val showEuiccSettings = repository.showEuiccSettings()

        assertThat(showEuiccSettings).isTrue()
    }

    @Test
    fun showEuiccSettings_noShowSimInfo_returnFalse() {
        euiccProvisioned = true
        resources.stub { on { getBoolean(R.bool.config_show_sim_info) } doReturn false }

        val showEuiccSettings = repository.showEuiccSettings()

        assertThat(showEuiccSettings).isFalse()
    }

    @Test
    fun showEuiccSettings_voiceCapable_noDataCapable_returnTrue() {
        euiccProvisioned = true
        mockTelephonyManager.stub {
            on { isDataCapable } doReturn false
            on { isDeviceVoiceCapable } doReturn true
	}

        val showEuiccSettings = repository.showEuiccSettings()

        assertThat(showEuiccSettings).isTrue()
    }

    @Test
    fun showEuiccSettings_noVoiceCapable_dataCapable_returnTrue() {
        euiccProvisioned = true
        mockTelephonyManager.stub {
            on { isDataCapable } doReturn true
            on { isDeviceVoiceCapable } doReturn false
	}

        val showEuiccSettings = repository.showEuiccSettings()

        assertThat(showEuiccSettings).isTrue()
    }

    @Test
    fun showEuiccSettings_noVoiceCapable_noDataCapable_returnFalse() {
        euiccProvisioned = true
        mockTelephonyManager.stub {
            on { isDataCapable } doReturn false
            on { isDeviceVoiceCapable } doReturn false
	}

        val showEuiccSettings = repository.showEuiccSettings()

        assertThat(showEuiccSettings).isFalse()
    }

    @Test
    fun showEuiccSettings_euiccDisabled_returnFalse() {
        mockEuiccManager.stub { on { isEnabled } doReturn false }

        val showEuiccSettings = repository.showEuiccSettings()

        assertThat(showEuiccSettings).isFalse()
    }

    @Test
    fun showEuiccSettings_countryNotSupported_returnFalse() {
        mockEuiccManager.stub { on { isSupportedCountry(COUNTRY_CODE) } doReturn false }

        val showEuiccSettings = repository.showEuiccSettings()

        assertThat(showEuiccSettings).isFalse()
    }

    private fun setRemovableCard(isEuicc: Boolean, isActive: Boolean, id: Int = 2) {
        val port = mock<UiccPortInfo> { on { this.isActive } doReturn isActive }
        val card = mock<UiccCardInfo> {
            on { this.isEuicc } doReturn isEuicc
            on { isRemovable } doReturn true
            on { cardId } doReturn id
            on { ports } doReturn listOf(port)
        }
        mockTelephonyManager.stub { on { uiccCardsInfo } doReturn listOf(card) }
    }

    @Test
    fun showEuiccSettingsFlow_slotChange_refreshesAndUnregisters(): Unit = runBlocking {
        val registered = CompletableDeferred<BroadcastReceiver>()
        doAnswer { call ->
                val filter = call.getArgument<IntentFilter>(1)
                if (filter.hasAction(TelephonyManager.ACTION_SIM_SLOT_STATUS_CHANGED)) {
                    registered.complete(call.getArgument<BroadcastReceiver>(0))
                }
                null
            }
            .whenever(context)
            .registerReceiver(any(), any())
        doNothing().whenever(context).unregisterReceiver(any())
        euiccProvisioned = true
        mockEuiccManager.stub { on { isEnabled } doReturn false }

        val values = Channel<Boolean>(Channel.UNLIMITED)
        val job = launch { repository.showEuiccSettingsFlow().collect { values.send(it) } }
        try {
            withTimeout(5000) {
                assertThat(values.receive()).isFalse()
                assertThat(registered.isCompleted).isTrue()
                val change = Intent(TelephonyManager.ACTION_SIM_SLOT_STATUS_CHANGED)
                val receiver = registered.await()
                mockEuiccManager.stub { on { isEnabled } doReturn true }
                receiver.onReceive(context, change)
                assertThat(values.receive()).isTrue()
                mockEuiccManager.stub { on { isEnabled } doReturn false }
                receiver.onReceive(context, change)
                assertThat(values.receive()).isFalse()
            }
        } finally {
            job.cancelAndJoin()
        }
        verify(context).unregisterReceiver(registered.await())
    }

    @Test
    fun shouldEnableDsdsForProvisioning_activeRemovableDefault_openDirectly() {
        mockTelephonyManager.stub {
            on { isMultiSimSupported } doReturn TelephonyManager.MULTISIM_ALLOWED
            on { cardIdForDefaultEuicc } doReturn 2
        }
        setRemovableCard(isEuicc = true, isActive = true)
        assertThat(repository.shouldEnableDsdsForProvisioning()).isFalse()

        setRemovableCard(isEuicc = true, isActive = false)
        assertThat(repository.shouldEnableDsdsForProvisioning()).isTrue()
    }

    @Test
    fun shouldEnableDsdsForProvisioning_differentDefaultOrBuiltIn_keepDsdsSetup() {
        mockTelephonyManager.stub {
            on { isMultiSimSupported } doReturn TelephonyManager.MULTISIM_ALLOWED
            on { cardIdForDefaultEuicc } doReturn 3
        }
        setRemovableCard(isEuicc = true, isActive = true)
        assertThat(repository.shouldEnableDsdsForProvisioning()).isTrue()

        val builtIn = mock<UiccCardInfo> {
            on { isEuicc } doReturn true
            on { isRemovable } doReturn false
            on { cardId } doReturn 3
        }
        mockTelephonyManager.stub { on { uiccCardsInfo } doReturn listOf(builtIn) }
        assertThat(repository.shouldEnableDsdsForProvisioning()).isTrue()
    }

    @Test
    fun shouldEnableDsdsForProvisioning_unavailableOrAlreadyEnabled_openDirectly() {
        mockTelephonyManager.stub {
            on { isMultiSimSupported } doReturn TelephonyManager.MULTISIM_NOT_SUPPORTED_BY_HARDWARE
        }
        assertThat(repository.shouldEnableDsdsForProvisioning()).isFalse()

        mockTelephonyManager.stub {
            on { isMultiSimSupported } doReturn TelephonyManager.MULTISIM_ALLOWED
            on { activeModemCount } doReturn 2
        }
        assertThat(repository.shouldEnableDsdsForProvisioning()).isFalse()
    }

    @Test
    fun showEuiccSettings_emptyRemovableEuiccWithoutNetwork_returnTrue() {
        mockTelephonyManager.stub { on { getNetworkCountryIso(any()) } doReturn "" }
        setRemovableCard(isEuicc = true, isActive = true)

        assertThat(repository.showEuiccSettings()).isTrue()
    }

    @Test
    fun showEuiccSettings_simOrInactiveOrUnknownCardWithoutNetwork_returnFalse() {
        mockTelephonyManager.stub { on { getNetworkCountryIso(any()) } doReturn "" }
        setRemovableCard(isEuicc = false, isActive = true)
        assertThat(repository.showEuiccSettings()).isFalse()
        setRemovableCard(isEuicc = true, isActive = false)
        assertThat(repository.showEuiccSettings()).isFalse()
        setRemovableCard(isEuicc = true, isActive = true, id = -2)
        assertThat(repository.showEuiccSettings()).isFalse()
    }

    @Test
    fun showEuiccSettings_removableEuiccCountryNotSupported_returnFalse() {
        setRemovableCard(isEuicc = true, isActive = true)
        mockEuiccManager.stub { on { isSupportedCountry(COUNTRY_CODE) } doReturn false }

        assertThat(repository.showEuiccSettings()).isFalse()
    }

    @Test
    fun showEuiccSettings_countrySupported_returnTrue() {
        mockEuiccManager.stub { on { isSupportedCountry(COUNTRY_CODE) } doReturn true }
        val showEuiccSettings = repository.showEuiccSettings()

        assertThat(showEuiccSettings).isTrue()
    }

    private companion object {
        const val COUNTRY_CODE = "us"
    }
}
