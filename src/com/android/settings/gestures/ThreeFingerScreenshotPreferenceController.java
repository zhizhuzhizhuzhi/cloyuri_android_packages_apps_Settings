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

package com.android.settings.gestures;

import android.content.Context;
import android.provider.Settings;

import com.android.settings.R;
import com.android.settings.core.TogglePreferenceController;

/** Controls the opt-in system touchscreen screenshot gesture for the current user. */
public final class ThreeFingerScreenshotPreferenceController extends TogglePreferenceController {
    private static final String SETTING = "cloyuri_three_finger_screenshot";

    public ThreeFingerScreenshotPreferenceController(Context context, String key) {
        super(context, key);
    }

    @Override
    public int getAvailabilityStatus() {
        return mContext.getResources().getBoolean(
                com.android.internal.R.bool.config_cloyuriThreeFingerScreenshotSupported) ? AVAILABLE : UNSUPPORTED_ON_DEVICE;
    }

    @Override
    public boolean isChecked() {
        return Settings.Secure.getIntForUser(mContext.getContentResolver(), SETTING, 0,
                mContext.getUserId()) == 1;
    }

    @Override
    public boolean setChecked(boolean checked) {
        return isAvailable() && Settings.Secure.putIntForUser(mContext.getContentResolver(),
                SETTING, checked ? 1 : 0, mContext.getUserId());
    }

    @Override
    public int getSliceHighlightMenuRes() {
        return R.string.menu_key_system;
    }
}
