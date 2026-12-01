/*
 * Copyright (C) 2026 CloyuriOS
 */

package com.android.settings.network.telephony;

import android.content.Context;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.preference.Preference;

import com.android.settings.network.CloyuriPrivateDnsOverrides;
import com.android.settings.network.SubscriptionUtil;

/**
 * Per-SIM Private DNS override controller in Mobile Network settings.
 */
public class CloyuriSimPrivateDnsPreferenceController extends TelephonyBasePreferenceController {

    public CloyuriSimPrivateDnsPreferenceController(Context context, String key) {
        super(context, key);
    }

    public void init(int subId) {
        mSubId = subId;
    }

    @Override
    public int getAvailabilityStatus(int subId) {
        return SubscriptionManager.isValidSubscriptionId(subId)
                ? AVAILABLE
                : CONDITIONALLY_UNAVAILABLE;
    }

    @Override
    public CharSequence getSummary() {
        if (!SubscriptionManager.isValidSubscriptionId(mSubId)) {
            return "";
        }
        return CloyuriPrivateDnsOverrides.getSummary(
                mContext, CloyuriPrivateDnsOverrides.simKey(mSubId));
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
        if (!SubscriptionManager.isValidSubscriptionId(mSubId)) {
            return false;
        }
        String label = null;
        final SubscriptionInfo info = SubscriptionUtil.getSubById(
                mContext.getSystemService(SubscriptionManager.class), mSubId);
        if (info != null && !TextUtils.isEmpty(info.getDisplayName())) {
            label = info.getDisplayName().toString();
        }
        CloyuriPrivateDnsOverrides.showDialog(
                mContext,
                CloyuriPrivateDnsOverrides.simKey(mSubId),
                label,
                () -> refreshSummary(preference));
        return true;
    }
}
