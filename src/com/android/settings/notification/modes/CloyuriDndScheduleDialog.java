// SPDX-License-Identifier: Apache-2.0
package com.android.settings.notification.modes;

import android.app.AlertDialog;
import android.app.AutomaticZenRule;
import android.app.Dialog;
import android.app.NotificationManager;
import android.app.TimePickerDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.service.notification.SystemZenRules;
import android.service.notification.ZenModeConfig;
import android.text.format.DateFormat;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ToggleButton;

import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;

import com.android.settings.R;
import com.android.settingslib.notification.modes.ZenMode;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Arrays;

/** Native schedule editor; only the explicit Save button can change a Zen rule. */
public final class CloyuriDndScheduleDialog extends DialogFragment {
    private static final String PREFS = "cloyuri_dnd_schedule";
    private static final String RULE_ID = "rule_id";
    private ZenModeConfig.ScheduleInfo mDraft;
    private boolean mEnabled;
    private String mLoadedRuleId;
    private TextView mStart;
    private TextView mEnd;
    private TextView mDuration;

    @NonNull
    @Override
    public Dialog onCreateDialog(Bundle state) {
        final Context context = requireContext();
        final NotificationManager nm = context.getSystemService(NotificationManager.class);
        mLoadedRuleId = prefs().getString(RULE_ID, null);
        final AutomaticZenRule existing = ownSchedule(nm, mLoadedRuleId);
        mDraft = existing == null
                ? new ZenModeConfig.ScheduleInfo()
                : ZenModeConfig.tryParseScheduleConditionId(existing.getConditionId());
        mEnabled = existing == null || existing.isEnabled();
        if (existing == null) {
            mDraft.startHour = 23;
            mDraft.endHour = 7;
            mDraft.days = new int[]{Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
                    Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY};
        }
        if (state != null) {
            mLoadedRuleId = state.getString(RULE_ID);
            mDraft.startHour = state.getInt("sh");
            mDraft.startMinute = state.getInt("sm");
            mDraft.endHour = state.getInt("eh");
            mDraft.endMinute = state.getInt("em");
            mDraft.days = state.getIntArray("days");
            mDraft.exitAtAlarm = state.getBoolean("exit");
            mEnabled = state.getBoolean("enabled");
        }
        final AlertDialog.Builder builder = new AlertDialog.Builder(context);
        final LinearLayout layout = (LinearLayout) LayoutInflater.from(builder.getContext())
                .inflate(R.layout.modes_set_schedule_layout, null, false);
        mStart = layout.findViewById(R.id.start_time);
        mEnd = layout.findViewById(R.id.end_time);
        mDuration = layout.findViewById(R.id.schedule_duration);
        mStart.setOnClickListener(v -> pickTime(true));
        mEnd.setOnClickListener(v -> pickTime(false));
        bindTimes();
        final Calendar c = Calendar.getInstance();
        final int[] days = ZenModeSetSchedulePreferenceController.getDaysOfWeekForLocale(c);
        for (int i = 0; i < days.length; i++) {
            final int day = days[i];
            final ToggleButton button = layout.findViewById(
                    ZenModeSetSchedulePreferenceController.resIdForDayIndex(i));
            c.set(Calendar.DAY_OF_WEEK, day);
            final String shortName = new SimpleDateFormat("EEEEE").format(c.getTime());
            button.setTextOn(shortName);
            button.setTextOff(shortName);
            button.setContentDescription(new SimpleDateFormat("EEEE").format(c.getTime()));
            button.setChecked(mDraft.days != null
                    && Arrays.stream(mDraft.days).anyMatch(value -> value == day));
            button.setOnCheckedChangeListener((v, checked) ->
                    ZenModeSetSchedulePreferenceController.updateScheduleDays(mDraft, day, checked));
        }
        final CheckBox enabled = new CheckBox(builder.getContext());
        enabled.setText(R.string.cloyuri_dnd_schedule_enabled);
        enabled.setChecked(mEnabled);
        enabled.setOnCheckedChangeListener((b, checked) -> mEnabled = checked);
        layout.addView(enabled);
        final TextView note = new TextView(builder.getContext());
        note.setText(R.string.cloyuri_dnd_schedule_details);
        layout.addView(note);
        final AlertDialog dialog = builder.setTitle(R.string.cloyuri_dnd_schedule_title)
                .setView(layout)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.cloyuri_dnd_schedule_save, null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    if (save(nm)) dismiss();
                }));
        return dialog;
    }

    private SharedPreferences prefs() {
        return requireContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private AutomaticZenRule ownSchedule(NotificationManager nm, String id) {
        if (id == null || nm == null) return null;
        final AutomaticZenRule rule = nm.getAutomaticZenRule(id);
        if (rule == null || !"android".equals(rule.getPackageName())
                || rule.getType() != AutomaticZenRule.TYPE_SCHEDULE_TIME
                || !ZenModeConfig.getScheduleConditionProvider().equals(rule.getOwner())
                || ZenModeConfig.tryParseScheduleConditionId(rule.getConditionId()) == null) {
            return null;
        }
        return rule;
    }

    private boolean save(NotificationManager nm) {
        if (mDraft.days == null || mDraft.days.length == 0
                || (mDraft.startHour == mDraft.endHour && mDraft.startMinute == mDraft.endMinute)) {
            Toast.makeText(requireContext(), R.string.cloyuri_dnd_schedule_invalid,
                    Toast.LENGTH_SHORT).show();
            return false;
        }
        if (!(getParentFragment() instanceof ZenModeFragment host) || nm == null) return failure();
        // Re-read manual mode at Save so the rule snapshots the current manual filter and policy.
        final ZenMode manual = host.mBackend.getMode(ZenMode.MANUAL_DND_MODE_ID);
        if (manual == null || !manual.isManualDnd()) return failure();
        try {
            final AutomaticZenRule existing = ownSchedule(nm, mLoadedRuleId);
            // If the old rule was changed/deleted elsewhere, do not overwrite arbitrary rules.
            if (mLoadedRuleId != null && existing == null
                    && nm.getAutomaticZenRule(mLoadedRuleId) != null) return failure();
            final var condition = ZenModeConfig.toScheduleConditionId(mDraft);
            final var builder = existing == null
                    ? new AutomaticZenRule.Builder(
                            getString(R.string.cloyuri_dnd_schedule_title), condition)
                            .setPackage("android")
                            .setOwner(ZenModeConfig.getScheduleConditionProvider())
                            .setType(AutomaticZenRule.TYPE_SCHEDULE_TIME)
                            .setManualInvocationAllowed(true)
                    : new AutomaticZenRule.Builder(existing).setConditionId(condition);
            final int filter = manual.getInterruptionFilter();
            final AutomaticZenRule rule = builder.setEnabled(mEnabled)
                    .setInterruptionFilter(filter)
                    // The platform accepts a custom policy only for the PRIORITY filter.
                    // ALARMS and NONE use the platform's exact corresponding policy.
                    .setZenPolicy(filter == NotificationManager.INTERRUPTION_FILTER_PRIORITY
                            ? manual.getPolicy() : null)
                    .setDeviceEffects(manual.getDeviceEffects())
                    .setTriggerDescription(SystemZenRules.getTriggerDescriptionForScheduleTime(
                            requireContext(), mDraft))
                    .build();
            if (existing != null) {
                return nm.updateAutomaticZenRule(mLoadedRuleId, rule, /* fromUser= */ true)
                        || failure();
            }
            final String id = nm.addAutomaticZenRule(rule);
            if (id == null || id.isEmpty()) return failure();
            prefs().edit().putString(RULE_ID, id).apply();
            return true;
        } catch (IllegalArgumentException | IllegalStateException | SecurityException e) {
            return failure();
        }
    }

    private boolean failure() {
        Toast.makeText(requireContext(), R.string.cloyuri_dnd_schedule_error,
                Toast.LENGTH_SHORT).show();
        return false;
    }

    private void pickTime(boolean start) {
        final Context context = requireContext();
        final var dialog = new TimePickerDialog(context, (view, hour, minute) -> {
            if (start) {
                mDraft.startHour = hour;
                mDraft.startMinute = minute;
            } else {
                mDraft.endHour = hour;
                mDraft.endMinute = minute;
            }
            bindTimes();
        }, start ? mDraft.startHour : mDraft.endHour, start ? mDraft.startMinute : mDraft.endMinute,
                DateFormat.is24HourFormat(context));
        dialog.show();
    }

    private void bindTimes() {
        final Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, mDraft.startHour);
        c.set(Calendar.MINUTE, mDraft.startMinute);
        mStart.setText(DateFormat.getTimeFormat(requireContext()).format(c.getTime()));
        mStart.setContentDescription(getString(R.string.zen_mode_start_time) + " " + mStart.getText());
        c.set(Calendar.HOUR_OF_DAY, mDraft.endHour);
        c.set(Calendar.MINUTE, mDraft.endMinute);
        mEnd.setText(DateFormat.getTimeFormat(requireContext()).format(c.getTime()));
        mEnd.setContentDescription(getString(R.string.zen_mode_end_time) + " " + mEnd.getText());
        final int duration = (60 * (mDraft.endHour - mDraft.startHour)
                + mDraft.endMinute - mDraft.startMinute + 24 * 60) % (24 * 60);
        mDuration.setText(getString(R.string.zen_mode_schedule_duration, duration / 60, duration % 60));
    }

    @Override
    public void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("sh", mDraft.startHour);
        out.putInt("sm", mDraft.startMinute);
        out.putInt("eh", mDraft.endHour);
        out.putInt("em", mDraft.endMinute);
        out.putIntArray("days", mDraft.days);
        out.putBoolean("exit", mDraft.exitAtAlarm);
        out.putBoolean("enabled", mEnabled);
        out.putString(RULE_ID, mLoadedRuleId);
    }
}
