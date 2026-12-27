// SPDX-License-Identifier: Apache-2.0
package com.android.settings.wifi.tether;

import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.net.IpPrefix;
import android.net.LinkAddress;
import android.net.wifi.ScanResult;
import android.net.wifi.SoftApCapability;
import android.net.wifi.SoftApConfiguration;
import android.net.wifi.WifiManager;
import android.provider.Settings;
import android.text.InputType;
import android.util.SparseIntArray;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceGroup;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.android.settings.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

final class CloyuriHotspotRadioPreferences {
    private static final int[] AP_BANDS = {SoftApConfiguration.BAND_2GHZ,
            SoftApConfiguration.BAND_5GHZ, SoftApConfiguration.BAND_6GHZ};
    private static final String[] BAND_LABELS = {"2.4 GHz", "5 GHz", "6 GHz"};
    private static final String[] PINNED_COUNTRIES = {
            "CN", "HK", "TW", "US", "JP", "SG", "KR", "GB", "DE", "AU", "CA"
    };
    private static final String RADIO_CATEGORY_KEY = "cloyuri_hotspot_radio";
    private static final String NET_CATEGORY_KEY = "cloyuri_hotspot_network";
    private static final String CURRENT = "current";

    private final Context mContext;
    private final WifiManager mWifi;
    private final Runnable mRadioChanged;
    private PreferenceCategory mRadioCategory;
    private PreferenceCategory mNetCategory;
    private SoftApCapability mCapability;

    private final WifiManager.SoftApCallback mCallback = new WifiManager.SoftApCallback() {
        @Override
        public void onCapabilityChanged(SoftApCapability capability) {
            mCapability = capability;
            render();
        }
    };

    CloyuriHotspotRadioPreferences(Context context, WifiManager wifi, Runnable radioChanged) {
        mRadioChanged = radioChanged;
        mContext = context;
        mWifi = wifi;
    }

    static boolean isAdvancedHotspotEnabled(Context context) {
        return context.getSystemService(WifiManager.class) != null
                && context.getResources().getBoolean(
                        com.android.internal.R.bool.config_cloyuriAdvancedHotspotSupported);
    }

    void start(PreferenceScreen screen) {
        if (mRadioCategory != null) return;
        mRadioCategory = new PreferenceCategory(mContext);
        mRadioCategory.setKey(RADIO_CATEGORY_KEY);
        mRadioCategory.setTitle(R.string.cloyuri_hotspot_radio);
        mRadioCategory.setOrder(40);
        screen.addPreference(mRadioCategory);

        mNetCategory = new PreferenceCategory(mContext);
        mNetCategory.setKey(NET_CATEGORY_KEY);
        mNetCategory.setTitle(R.string.cloyuri_hotspot_network_cat);
        mNetCategory.setOrder(55);
        screen.addPreference(mNetCategory);
        addNetworkPreferences();

        mWifi.registerSoftApCallback(mContext.getMainExecutor(), mCallback);
        render();
    }

    void stop() {
        if (mRadioCategory == null) return;
        mWifi.unregisterSoftApCallback(mCallback);
        removeCategory(mRadioCategory);
        removeCategory(mNetCategory);
        mRadioCategory = null;
        mNetCategory = null;
        mCapability = null;
    }

    private static void removeCategory(PreferenceCategory category) {
        if (category == null) return;
        final PreferenceGroup parent = category.getParent();
        if (parent != null) parent.removePreference(category);
    }

    private void render() {
        if (mRadioCategory == null || mNetCategory == null) return;
        final SoftApConfiguration config = mWifi.getSoftApConfiguration();
        if (config == null) return;
        mRadioCategory.removeAll();

        final SparseIntArray configured = config.getChannels();
        final int band = configured.size() == 1 ? configured.keyAt(0) : 0;
        final int channel = configured.size() == 1 ? configured.valueAt(0) : 0;

        // Capability is independent of the current WPA mode. Offer a migration on selection.
        final Map<String, CharSequence> bandEntries = new LinkedHashMap<>();
        for (int i = 0; i < AP_BANDS.length; i++) {
            if (availableChannels(AP_BANDS[i]).length != 0) {
                bandEntries.put(Integer.toString(AP_BANDS[i]), BAND_LABELS[i]);
            }
        }
        if (!bandEntries.isEmpty()) {
            String selection = Integer.toString(band);
            if (!bandEntries.containsKey(selection)) {
                selection = CURRENT;
                bandEntries.put(CURRENT, mContext.getText(configured.size() > 1
                        ? R.string.cloyuri_hotspot_bridged : R.string.cloyuri_hotspot_auto));
            }
            final ListPreference bandsPref = new ListPreference(mContext);
            bandsPref.setKey("cloyuri_hotspot_band");
            bandsPref.setOrder(10);
            bandsPref.setTitle(R.string.cloyuri_hotspot_band);
            bandsPref.setPersistent(false);
            bandsPref.setEntries(bandEntries.values().toArray(new CharSequence[0]));
            bandsPref.setEntryValues(bandEntries.keySet().toArray(new String[0]));
            bandsPref.setValue(selection);
            bandsPref.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
            bandsPref.setOnPreferenceChangeListener((p, value) -> CURRENT.equals(value)
                    || selectBand(Integer.parseInt(value.toString())));
            mRadioCategory.addPreference(bandsPref);
        }

        if (mCapability != null && mCapability.areFeaturesSupported(
                SoftApCapability.SOFTAP_FEATURE_BAND_6G_SUPPORTED)
                && availableChannels(SoftApConfiguration.BAND_6GHZ).length == 0) {
            final Preference info = new Preference(mContext);
            info.setKey("cloyuri_hotspot_6ghz_unavailable");
            info.setTitle("6 GHz");
            info.setOrder(15);
            info.setSelectable(false);
            info.setEnabled(false);
            info.setSummary(R.string.cloyuri_hotspot_no_channel);
            mRadioCategory.addPreference(info);
        }
        addFrequencyPreference(band, channel);

        // 3. Wi-Fi Standard
        addStandardPreference(config, bandEntries);

        // 4. Wi-Fi Country Code (ListPreference — native single-choice list!)
        addCountryListPreference();

        // 5. Hidden SSID
        final SwitchPreferenceCompat hidden = new SwitchPreferenceCompat(mContext);
        hidden.setKey("cloyuri_hotspot_hidden");
        hidden.setOrder(50);
        hidden.setTitle(R.string.cloyuri_hotspot_hidden);
        hidden.setPersistent(false);
        hidden.setChecked(config.isHiddenSsid());
        hidden.setOnPreferenceChangeListener((p, value) ->
                save(b -> b.setHiddenSsid((Boolean) value), false));
        mRadioCategory.addPreference(hidden);
    }

    // Capability updates only concern the radio. Keep in-progress DNS edits alive.
    private void addNetworkPreferences() {
        addGatewayPreference();
        final Preference dns = new HotspotDnsPreference(mContext);
        dns.setOrder(20);
        mNetCategory.addPreference(dns);
        // 3. Share VPN
        final SwitchPreferenceCompat vpn = new SwitchPreferenceCompat(mContext);
        vpn.setKey("cloyuri_hotspot_vpn");
        vpn.setOrder(30);
        vpn.setPersistent(false);
        vpn.setTitle(R.string.cloyuri_hotspot_vpn);
        vpn.setChecked(Settings.Global.getInt(mContext.getContentResolver(),
                "cloyuri_hotspot_vpn", 0) != 0);
        vpn.setOnPreferenceChangeListener((p, value) -> Settings.Global.putInt(
                mContext.getContentResolver(), "cloyuri_hotspot_vpn", (Boolean) value ? 1 : 0));
        mNetCategory.addPreference(vpn);
    }

    private void addStandardPreference(
            SoftApConfiguration config, Map<String, CharSequence> bandEntries) {
        final String modeKey = HotspotStandardPolicy.KEY;
        final Map<String, String> standards = HotspotStandardPolicy.choices(
                mContext.getString(R.string.cloyuri_hotspot_auto),
                bandEntries.containsKey(String.valueOf(SoftApConfiguration.BAND_5GHZ))
                        && supportsApAc(),
                mCapability);
        final String selected = String.valueOf(Settings.Global.getInt(
                mContext.getContentResolver(), modeKey, 0));
        final String visibleMode = standards.containsKey(selected) ? selected : "0";
        final ListPreference stdPref = new ListPreference(mContext);
        stdPref.setKey(modeKey);
        stdPref.setOrder(30);
        stdPref.setPersistent(false);
        stdPref.setTitle(R.string.cloyuri_hotspot_standard);
        stdPref.setEntries(standards.values().toArray(new CharSequence[0]));
        stdPref.setEntryValues(standards.keySet().toArray(new String[0]));
        stdPref.setValue(visibleMode);
        stdPref.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
        stdPref.setOnPreferenceChangeListener((p, value) -> {
            final int mode = Integer.parseInt(value.toString());
            final SparseIntArray chs = mWifi.getSoftApConfiguration().getChannels();
            for (int i = 0; i < chs.size(); i++) {
                final int b = chs.keyAt(i);
                if (mode != 0 && mode < ScanResult.WIFI_STANDARD_11AX
                        && (b & (SoftApConfiguration.BAND_6GHZ | SoftApConfiguration.BAND_60GHZ)) != 0) {
                    return error();
                }
            }
            final int old = Settings.Global.getInt(mContext.getContentResolver(), modeKey, 0);
            if (!Settings.Global.putInt(mContext.getContentResolver(), modeKey, mode)) return error();
            final boolean ok = save(
                    b -> HotspotStandardPolicy.apply(b, mode, mCapability),
                    false);
            if (!ok) Settings.Global.putInt(mContext.getContentResolver(), modeKey, old);
            return ok;
        });
        mRadioCategory.addPreference(stdPref);
    }

    private void addCountryListPreference() {
        final String key = "cloyuri_wifi_country";
        final ListPreference country = new ListPreference(mContext);
        country.setKey(key);
        country.setOrder(40);
        country.setPersistent(false);
        country.setTitle(R.string.cloyuri_hotspot_country);

        final List<CharSequence> labels = new ArrayList<>();
        final List<CharSequence> values = new ArrayList<>();
        labels.add(mContext.getString(R.string.cloyuri_hotspot_auto));
        values.add("");

        final Locale displayLocale = Locale.getDefault();
        final Set<String> added = new LinkedHashSet<>();
        final Set<String> isoSet = new LinkedHashSet<>(Arrays.asList(Locale.getISOCountries()));
        for (String code : PINNED_COUNTRIES) {
            if (isoSet.contains(code)) {
                final String name = new Locale("", code).getDisplayCountry(displayLocale);
                labels.add(name + " (" + code + ")");
                values.add(code);
                added.add(code);
            }
        }
        final List<String> rest = new ArrayList<>();
        for (String code : isoSet) {
            if (!added.contains(code)) rest.add(code);
        }
        final Collator collator = Collator.getInstance(displayLocale);
        rest.sort((a, b) -> collator.compare(
                new Locale("", a).getDisplayCountry(displayLocale),
                new Locale("", b).getDisplayCountry(displayLocale)));
        for (String code : rest) {
            final String name = new Locale("", code).getDisplayCountry(displayLocale);
            labels.add(name + " (" + code + ")");
            values.add(code);
        }

        country.setEntries(labels.toArray(new CharSequence[0]));
        country.setEntryValues(values.toArray(new CharSequence[0]));

        final String selected = Settings.Global.getString(mContext.getContentResolver(), key);
        final String currentVal = (selected == null || selected.isEmpty()) ? "" : selected.toUpperCase(Locale.ROOT);
        country.setValue(currentVal);
        updateCountrySummary(country, currentVal);

        country.setOnPreferenceChangeListener((p, newVal) -> {
            final String code = newVal.toString().trim().toUpperCase(Locale.ROOT);
            try {
                if (code.isEmpty()) {
                    mWifi.clearOverrideCountryCode();
                } else {
                    mWifi.setOverrideCountryCode(code);
                }
                if (!Settings.Global.putString(
                        mContext.getContentResolver(), key, code.isEmpty() ? null : code)) {
                    return error();
                }
                updateCountrySummary(country, code);
                // Re-register for the current capability even if the country did not change.
                mWifi.unregisterSoftApCallback(mCallback);
                mCapability = null;
                mWifi.registerSoftApCallback(mContext.getMainExecutor(), mCallback);
                mContext.getMainExecutor().execute(this::render);
                return true;
            } catch (IllegalArgumentException | SecurityException e) {
                return error();
            }
        });
        mRadioCategory.addPreference(country);
    }

    private void updateCountrySummary(ListPreference pref, String code) {
        if (code == null || code.isEmpty()) {
            final String active = mWifi.getCountryCode();
            pref.setSummary(mContext.getString(R.string.cloyuri_hotspot_auto)
                    + (active == null || active.isEmpty() ? "" : " · " + active));
        } else {
            final String name = new Locale("", code).getDisplayCountry(Locale.getDefault());
            pref.setSummary(name + " (" + code + ")");
        }
    }

    private void addGatewayPreference() {
        final String key = "cloyuri_hotspot_address";
        final Preference pref = new Preference(mContext);
        pref.setKey(key);
        pref.setOrder(10);
        pref.setPersistent(false);
        pref.setTitle(R.string.cloyuri_hotspot_address);
        final String saved = Settings.Global.getString(mContext.getContentResolver(), key);
        pref.setSummary(saved == null || saved.isEmpty()
                ? mContext.getString(R.string.cloyuri_hotspot_auto) : saved);
        pref.setOnPreferenceClickListener(p -> {
            showMaterialTextDialog(
                    R.string.cloyuri_hotspot_address,
                    "192.168.43.1/24",
                    Settings.Global.getString(mContext.getContentResolver(), key),
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI,
                    raw -> validateGateway(raw),
                    validated -> {
                        if (!Settings.Global.putString(mContext.getContentResolver(), key, validated)) {
                            error();
                            return;
                        }
                        pref.setSummary(validated.isEmpty()
                                ? mContext.getString(R.string.cloyuri_hotspot_auto) : validated);
                    });
            return true;
        });
        mNetCategory.addPreference(pref);
    }

    private Context dialogContext() {
        return new ContextThemeWrapper(mContext,
                com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
    }

    private interface Validator {
        String validate(String raw) throws IllegalArgumentException;
    }

    private void showMaterialTextDialog(
            int titleRes,
            String hint,
            String currentValue,
            int inputType,
            Validator validator,
            Consumer<String> onValidated) {
        final Context themed = dialogContext();
        final View view = LayoutInflater.from(themed)
                .inflate(R.layout.cloyuri_hotspot_text_dialog, null);
        final TextInputLayout layout = view.findViewById(R.id.cloyuri_dialog_input_layout);
        final TextInputEditText input = view.findViewById(R.id.cloyuri_dialog_input);
        layout.setHint(hint);
        input.setInputType(inputType);
        if (currentValue != null && !currentValue.isEmpty()) {
            input.setText(currentValue);
            input.setSelection(currentValue.length());
        }

        final AlertDialog dialog = new MaterialAlertDialogBuilder(themed)
                .setTitle(titleRes)
                .setView(view)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    final String raw = input.getText() == null ? "" : input.getText().toString().trim();
                    try {
                        final String normalized = validator.validate(raw);
                        layout.setError(null);
                        onValidated.accept(normalized);
                        dialog.dismiss();
                    } catch (IllegalArgumentException e) {
                        layout.setError(mContext.getString(R.string.cloyuri_hotspot_error));
                    }
                }));
        dialog.show();
    }

    private static String validateGateway(String raw) {
        if (raw.isEmpty()) return "";
        final LinkAddress addr = new LinkAddress(raw);
        final IpPrefix prefix = new IpPrefix(addr.getAddress(), addr.getPrefixLength());
        final InetAddress ip = addr.getAddress();
        if (!(ip instanceof Inet4Address) || !ip.isSiteLocalAddress()
                || addr.getPrefixLength() > 30 || !prefix.getAddress().isSiteLocalAddress()
                || addr.getPrefixLength() < (ip.getAddress()[0] == 10 ? 8 :
                        (ip.getAddress()[0] & 255) == 172 ? 12 : 16)) {
            throw new IllegalArgumentException();
        }
        final int host = ByteBuffer.wrap(ip.getAddress()).getInt();
        final int hostMask = -1 >>> addr.getPrefixLength();
        if ((host & hostMask) == hostMask) throw new IllegalArgumentException();
        if ((host & hostMask) == 0) {
            final byte[] bytes = ip.getAddress();
            bytes[3] |= 1;
            try {
                return InetAddress.getByAddress(bytes).getHostAddress() + "/" + addr.getPrefixLength();
            } catch (UnknownHostException e) {
                throw new IllegalArgumentException(e);
            }
        }
        return raw;
    }

    private boolean supportsApAc() {
        final PackageManager pm = mContext.getPackageManager();
        final Intent resourcesIntent = new Intent(
                "com.android.server.wifi.intent.action.SERVICE_WIFI_RESOURCES_APK");
        for (ResolveInfo app : pm.queryIntentActivities(resourcesIntent,
                PackageManager.MATCH_SYSTEM_ONLY)) {
            try {
                final String pkg = app.activityInfo.packageName;
                final Resources resources = pm.getResourcesForApplication(pkg);
                final int id = resources.getIdentifier(
                        "config_wifi_softap_ieee80211ac_supported", "bool", pkg);
                if (id != 0) return resources.getBoolean(id);
            } catch (PackageManager.NameNotFoundException ignored) {
            }
        }
        return false;
    }

    private static boolean isSingleBand(int band) {
        return band == SoftApConfiguration.BAND_2GHZ
                || band == SoftApConfiguration.BAND_5GHZ
                || band == SoftApConfiguration.BAND_6GHZ;
    }

    private int[] availableChannels(int band) {
        if (mCapability == null || !isSingleBand(band)) return new int[0];
        return HotspotNetworkPolicy.availableChannels(band,
                mCapability.getSupportedChannelList(band));
    }

    private void addFrequencyPreference(int band, int channel) {
        final ListPreference list = new ListPreference(mContext);
        list.setKey("cloyuri_hotspot_frequency");
        list.setTitle(R.string.cloyuri_hotspot_frequency);
        list.setDialogTitle(R.string.cloyuri_hotspot_frequency);
        list.setOrder(20);
        list.setPersistent(false);
        final int[] allowed = availableChannels(band);
        final CharSequence[] entries = new CharSequence[allowed.length + 1];
        final String[] values = new String[entries.length];
        entries[0] = mContext.getText(R.string.cloyuri_hotspot_auto);
        values[0] = HotspotNetworkPolicy.channelKey(band, 0);
        for (int i = 0; i < allowed.length; i++) {
            entries[i + 1] = mContext.getString(R.string.cloyuri_hotspot_channel_label,
                    HotspotNetworkPolicy.frequencyFor(band, allowed[i]), allowed[i]);
            values[i + 1] = HotspotNetworkPolicy.channelKey(band, allowed[i]);
        }
        list.setEntries(entries);
        list.setEntryValues(values);
        list.setValue(HotspotNetworkPolicy.channelKey(band, channel));
        if (allowed.length == 0) {
            list.setEnabled(false);
            list.setSummary(isSingleBand(band) ? R.string.cloyuri_hotspot_no_channel
                    : R.string.cloyuri_hotspot_select_band);
        } else if (list.getEntry() == null) {
            list.setSummary(R.string.cloyuri_hotspot_stale_channel);
        } else {
            list.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
        }
        list.setOnPreferenceChangeListener((pref, value) -> {
            final int next = HotspotNetworkPolicy.decodeChannel(band, value.toString());
            final SoftApConfiguration current = mWifi.getSoftApConfiguration();
            // The country or band can change while the selection dialog is open.
            if (current == null || current.getChannels().size() != 1
                    || current.getChannels().keyAt(0) != band
                    || !isAvailable(band, next)) {
                render();
                return error();
            }
            return save(builder -> {
                if (next == 0) builder.setBand(band);
                else builder.setChannel(next, band);
            }, true);
        });
        mRadioCategory.addPreference(list);
    }

    private boolean isAvailable(int band, int channel) {
        final int[] allowed = availableChannels(band);
        return allowed.length > 0
                && (channel == 0 || Arrays.stream(allowed).anyMatch(c -> c == channel));
    }

    private boolean selectBand(int band) {
        final SoftApConfiguration current = mWifi.getSoftApConfiguration();
        if (current == null || !isAvailable(band, 0)) return error();
        if (current.getChannels().size() == 1 && current.getChannels().keyAt(0) == band) {
            return true;
        }
        if (band != SoftApConfiguration.BAND_6GHZ) {
            return save(builder -> builder.setBand(band), true);
        }
        final int security = current.getSecurityType();
        final int newSecurity = HotspotNetworkPolicy.sixGhzSecurity(security);
        final boolean enhancedOpen = newSecurity == SoftApConfiguration.SECURITY_TYPE_WPA3_OWE;
        final long feature = enhancedOpen ? SoftApCapability.SOFTAP_FEATURE_WPA3_OWE
                : SoftApCapability.SOFTAP_FEATURE_WPA3_SAE;
        final int mode = Settings.Global.getInt(
                mContext.getContentResolver(), HotspotStandardPolicy.KEY, 0);
        final boolean resetStandard = mode != 0 && mode < ScanResult.WIFI_STANDARD_11AX;
        if (newSecurity == -1 || !mCapability.areFeaturesSupported(feature)
                || (!enhancedOpen && android.text.TextUtils.isEmpty(current.getPassphrase()))) {
            Toast.makeText(mContext, R.string.cloyuri_hotspot_security_needed,
                    Toast.LENGTH_LONG).show();
            return false;
        }
        if (newSecurity == security && !resetStandard) {
            return save(builder -> builder.setBand(band), true);
        }
        final StringBuilder message = new StringBuilder();
        if (security != newSecurity) {
            message.append(mContext.getText(enhancedOpen
                    ? R.string.cloyuri_hotspot_enable_owe : R.string.cloyuri_hotspot_enable_sae));
        }
        if (resetStandard) {
            if (message.length() > 0) message.append("\n\n");
            message.append(mContext.getText(R.string.cloyuri_hotspot_reset_standard));
        }
        new MaterialAlertDialogBuilder(dialogContext())
                .setTitle(R.string.cloyuri_hotspot_enable_6ghz)
                .setMessage(message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    final SoftApConfiguration latest = mWifi.getSoftApConfiguration();
                    if (!current.equals(latest) || !isAvailable(band, 0)
                            || !mCapability.areFeaturesSupported(feature)
                            || mode != Settings.Global.getInt(mContext.getContentResolver(),
                                    HotspotStandardPolicy.KEY, 0)) {
                        render();
                        error();
                        return;
                    }
                    if (resetStandard && !Settings.Global.putInt(mContext.getContentResolver(),
                            HotspotStandardPolicy.KEY, 0)) {
                        error();
                        return;
                    }
                    boolean saved = save(builder -> {
                        if (security != newSecurity) {
                            builder.setPassphrase(enhancedOpen ? null : latest.getPassphrase(),
                                    newSecurity);
                        }
                        if (resetStandard) HotspotStandardPolicy.apply(builder, 0, mCapability);
                        builder.setBand(band);
                    }, true);
                    if (!saved && resetStandard) {
                        Settings.Global.putInt(mContext.getContentResolver(),
                                HotspotStandardPolicy.KEY, mode);
                    }
                })
                .show();
        // The callback will update the UI only after the user confirms the change.
        return false;
    }

    private boolean save(Consumer<SoftApConfiguration.Builder> edit, boolean refresh) {
        final SoftApConfiguration current = mWifi.getSoftApConfiguration();
        if (current == null) return error();
        try {
            final SoftApConfiguration.Builder builder = new SoftApConfiguration.Builder(current);
            edit.accept(builder);
            if (!mWifi.setSoftApConfiguration(builder.build())) return error();
            if (refresh) {
                mContext.getMainExecutor().execute(() -> {
                    if (mRadioCategory == null) return;
                    mRadioChanged.run();
                    render();
                });
            }
            return true;
        } catch (IllegalArgumentException | IllegalStateException | SecurityException e) {
            return error();
        }
    }

    private boolean error() {
        Toast.makeText(mContext, R.string.cloyuri_hotspot_error, Toast.LENGTH_SHORT).show();
        return false;
    }
}
