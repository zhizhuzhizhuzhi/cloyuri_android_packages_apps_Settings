// SPDX-License-Identifier: Apache-2.0
package com.android.settings.notification.modes;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.preference.Preference;

import com.android.settingslib.notification.modes.ZenMode;
import com.android.settingslib.notification.modes.ZenModesBackend;

/** Time-window entry only on the built-in Do Not Disturb mode. */
final class CloyuriDndScheduleController extends AbstractZenModePreferenceController {
    private final ZenModeFragment mHost;

    CloyuriDndScheduleController(Context context, ZenModeFragment host, ZenModesBackend backend) {
        super(context, "cloyuri_dnd_schedule", backend);
        mHost = host;
    }

    @Override
    public boolean isAvailable(@NonNull ZenMode mode) {
        return mode.isManualDnd();
    }

    @Override
    void updateState(Preference preference, @NonNull ZenMode mode) {
        preference.setOnPreferenceClickListener(p -> {
            final var manager = mHost.getChildFragmentManager();
            final String tag = "cloyuri_dnd_schedule_editor";
            if (!manager.isStateSaved() && manager.findFragmentByTag(tag) == null) {
                new CloyuriDndScheduleDialog().showNow(manager, tag);
            }
            return true;
        });
    }
}
