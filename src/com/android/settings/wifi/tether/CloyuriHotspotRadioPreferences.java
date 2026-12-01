// SPDX-License-Identifier: Apache-2.0
package com.android.settings.wifi.tether;

import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.net.InetAddresses;
import android.net.IpPrefix;
import android.net.LinkAddress;
import android.net.wifi.ScanResult;
import android.net.wifi.SoftApCapability;
import android.net.wifi.SoftApConfiguration;
import android.net.wifi.WifiManager;
import android.net.wifi.WifiScanner;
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
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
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
    private static final int[] SCAN_BANDS = {WifiScanner.WIFI_BAND_24_GHZ,
            WifiScanner.WIFI_BAND_5_GHZ, WifiScanner.WIFI_BAND_6_GHZ};
    private static final String[] BAND_LABELS = {"2.4 GHz", "5 GHz", "6 GHz"};
    private static final String[] PINNED_COUNTRIES = {
            "CN", "HK", "TW", "US", "JP", "SG", "KR", "GB", "DE", "AU", "CA"
    };
    private static final String RADIO_CATEGORY_KEY = "cloyuri_hotspot_radio";
    private static final String NET_CATEGORY_KEY = "cloyuri_hotspot_network";
    private static final String CURRENT = "current";

    private final Context mContext;
    private final WifiManager mWifi;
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

    CloyuriHotspotRadioPreferences(Context context, WifiManager wifi) {
        mContext = context;
        mWifi = wifi;
    }

    static boolean isSupportedDevice(Context context) {
        return context.getResources().getBoolean(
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
        mNetCategory.removeAll();

        final SparseIntArray configured = config.getChannels();
        final int band = configured.size() == 1 ? configured.keyAt(0) : 0;
        final int channel = configured.size() == 1 ? configured.valueAt(0) : 0;

        // === Category 1: Radio & Channel ===
        // 1. Band (explicit bands ONLY — no Auto option!)
        final Map<String, CharSequence> bandEntries = new LinkedHashMap<>();
        for (int i = 0; i < AP_BANDS.length; i++) {
            final boolean supported = mCapability == null
                    ? (AP_BANDS[i] != SoftApConfiguration.BAND_6GHZ)
                    : supportedChannels(AP_BANDS[i], config).length != 0;
            if (supported) {
                bandEntries.put(Integer.toString(AP_BANDS[i]), BAND_LABELS[i]);
            }
        }
        if (!bandEntries.isEmpty()) {
            String selection = Integer.toString(band);
            if (!bandEntries.containsKey(selection)) {
                selection = CURRENT;
                bandEntries.put(CURRENT, mContext.getText(configured.size() > 1
                        ? R.string.cloyuri_hotspot_bridged : R.string.cloyuri_hotspot_band));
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
                    || save(b -> b.setBand(Integer.parseInt(value.toString())), true));
            mRadioCategory.addPreference(bandsPref);
        }

        // 2. Center frequency (MHz) — Material 3 OutlinedBox + ChipGroup
        final Preference frequency = new Preference(mContext);
        frequency.setKey("cloyuri_hotspot_frequency");
        frequency.setOrder(20);
        frequency.setTitle(R.string.cloyuri_hotspot_frequency);
        frequency.setPersistent(false);
        final int currentMHz = frequencyFor(band, channel);
        if (currentMHz > 0) {
            frequency.setSummary(currentMHz + " MHz (Ch " + channel + ")");
        } else {
            frequency.setSummary(R.string.cloyuri_hotspot_auto);
        }
        frequency.setOnPreferenceClickListener(p -> {
            showFrequencyDialog(config, band, currentMHz);
            return true;
        });
        mRadioCategory.addPreference(frequency);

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

        // === Category 2: Network ===
        // 1. Gateway & prefix length (M3 OutlinedBox dialog)
        addGatewayPreference();
        // 2. Hotspot DNS (M3 OutlinedBox dialog)
        addDnsPreference();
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
        final Map<String, String> standards = new LinkedHashMap<>();
        standards.put("0", mContext.getString(R.string.cloyuri_hotspot_auto));
        standards.put(String.valueOf(ScanResult.WIFI_STANDARD_LEGACY), "802.11a/b/g");
        standards.put(String.valueOf(ScanResult.WIFI_STANDARD_11N), "Wi-Fi 4");
        if (bandEntries.containsKey(String.valueOf(SoftApConfiguration.BAND_5GHZ)) && supportsApAc()) {
            standards.put(String.valueOf(ScanResult.WIFI_STANDARD_11AC), "Wi-Fi 5");
        }
        if (mCapability != null && mCapability.areFeaturesSupported(
                SoftApCapability.SOFTAP_FEATURE_IEEE80211_AX)) {
            standards.put(String.valueOf(ScanResult.WIFI_STANDARD_11AX), "Wi-Fi 6");
        }
        final String modeKey = "cloyuri_hotspot_standard";
        if (Settings.Global.getInt(mContext.getContentResolver(), modeKey, 0) == ScanResult.WIFI_STANDARD_11BE) {
            Settings.Global.putInt(mContext.getContentResolver(), modeKey, 0);
        }
        final ListPreference stdPref = new ListPreference(mContext);
        stdPref.setKey(modeKey);
        stdPref.setOrder(30);
        stdPref.setPersistent(false);
        stdPref.setTitle(R.string.cloyuri_hotspot_standard);
        stdPref.setEntries(standards.values().toArray(new CharSequence[0]));
        stdPref.setEntryValues(standards.keySet().toArray(new String[0]));
        stdPref.setValue(String.valueOf(Settings.Global.getInt(
                mContext.getContentResolver(), modeKey, 0)));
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
                    b -> b.setIeee80211axEnabled(mode == 0 || mode >= ScanResult.WIFI_STANDARD_11AX)
                            .setIeee80211beEnabled(false),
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

    private void addDnsPreference() {
        final String key = "cloyuri_hotspot_dns";
        final Preference pref = new Preference(mContext);
        pref.setKey(key);
        pref.setOrder(20);
        pref.setPersistent(false);
        pref.setTitle(R.string.cloyuri_hotspot_dns);
        final String saved = Settings.Global.getString(mContext.getContentResolver(), key);
        pref.setSummary(saved == null || saved.isEmpty()
                ? mContext.getString(R.string.cloyuri_hotspot_auto) : saved);
        pref.setOnPreferenceClickListener(p -> {
            showMaterialTextDialog(
                    R.string.cloyuri_hotspot_dns,
                    "1.1.1.1, 8.8.8.8",
                    Settings.Global.getString(mContext.getContentResolver(), key),
                    InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI,
                    raw -> validateDns(raw),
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
        final Context themed = new ContextThemeWrapper(
                mContext, com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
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

    private void showFrequencyDialog(SoftApConfiguration config, int currentBand, int currentMHz) {
        final Context themed = new ContextThemeWrapper(
                mContext, com.google.android.material.R.style.Theme_Material3_DynamicColors_DayNight);
        final View view = LayoutInflater.from(themed)
                .inflate(R.layout.cloyuri_hotspot_freq_dialog, null);
        final TextInputLayout layout = view.findViewById(R.id.cloyuri_freq_input_layout);
        final TextInputEditText input = view.findViewById(R.id.cloyuri_freq_input);
        final ChipGroup chips = view.findViewById(R.id.cloyuri_freq_chips);

        if (currentMHz > 0) {
            input.setText(Integer.toString(currentMHz));
            input.setSelection(input.getText().length());
        }

        // Add "Auto" chip + supported channel chips
        final Chip autoChip = new Chip(themed);
        autoChip.setText(R.string.cloyuri_hotspot_auto);
        autoChip.setCheckable(true);
        autoChip.setChecked(currentMHz <= 0);
        autoChip.setOnClickListener(v -> {
            input.setText("");
            layout.setError(null);
        });
        chips.addView(autoChip);

        final int[] listBands = isSingleBand(currentBand) ? new int[]{currentBand} : AP_BANDS;
        for (int b : listBands) {
            for (int ch : supportedChannels(b, config)) {
                final int mhz = frequencyFor(b, ch);
                if (mhz > 0) {
                    final Chip chip = new Chip(themed);
                    chip.setText(mhz + " (" + ch + ")");
                    chip.setCheckable(true);
                    chip.setChecked(mhz == currentMHz);
                    chip.setOnClickListener(v -> {
                        final String s = Integer.toString(mhz);
                        input.setText(s);
                        input.setSelection(s.length());
                        layout.setError(null);
                    });
                    chips.addView(chip);
                }
            }
        }

        final AlertDialog dialog = new MaterialAlertDialogBuilder(themed)
                .setTitle(R.string.cloyuri_hotspot_frequency)
                .setView(view)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    final String raw = input.getText() == null ? "" : input.getText().toString().trim();
                    if (applyFrequencyInput(raw, currentBand)) {
                        layout.setError(null);
                        dialog.dismiss();
                    } else {
                        layout.setError(mContext.getString(R.string.cloyuri_hotspot_error));
                    }
                }));
        dialog.show();
    }

    private boolean applyFrequencyInput(String raw, int currentBand) {
        if (raw.isEmpty()) {
            final int fallbackBand = isSingleBand(currentBand)
                    ? currentBand : SoftApConfiguration.BAND_5GHZ;
            return save(b -> b.setBand(fallbackBand), true);
        }
        final int mhz;
        try {
            mhz = Integer.parseInt(raw);
        } catch (NumberFormatException e) {
            return false;
        }
        final int[] bandAndChannel = parseFrequencyMhz(mhz, currentBand);
        if (bandAndChannel == null) return false;
        return save(b -> b.setChannel(bandAndChannel[1], bandAndChannel[0]), true);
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

    private static String validateDns(String raw) {
        if (raw.isEmpty()) return "";
        final ArrayList<String> dns = new ArrayList<>();
        for (String word : raw.split("[,\s]+")) {
            if (word.isEmpty()) continue;
            final InetAddress server = InetAddresses.parseNumericAddress(word);
            if (!(server instanceof Inet4Address) || server.isAnyLocalAddress()
                    || server.isMulticastAddress() || server.isLoopbackAddress()) {
                throw new IllegalArgumentException();
            }
            dns.add(server.getHostAddress());
        }
        return String.join(",", dns);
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

    static int[] parseFrequencyMhz(int mhz, int preferredBand) {
        if (mhz == 2484) return new int[]{SoftApConfiguration.BAND_2GHZ, 14};
        if (mhz >= 2412 && mhz <= 2472 && (mhz - 2407) % 5 == 0) {
            final int ch = (mhz - 2407) / 5;
            if (ch >= 1 && ch <= 13) return new int[]{SoftApConfiguration.BAND_2GHZ, ch};
        }
        if (preferredBand == SoftApConfiguration.BAND_6GHZ
                && mhz >= 5955 && mhz <= 7115 && (mhz - 5950) % 5 == 0) {
            final int ch = (mhz - 5950) / 5;
            if (ch >= 1 && ch <= 233) return new int[]{SoftApConfiguration.BAND_6GHZ, ch};
        }
        if (mhz >= 5170 && mhz <= 5980 && (mhz - 5000) % 5 == 0) {
            final int ch = (mhz - 5000) / 5;
            if (ch >= 34 && ch <= 196) return new int[]{SoftApConfiguration.BAND_5GHZ, ch};
        }
        if (mhz >= 5955 && mhz <= 7115 && (mhz - 5950) % 5 == 0) {
            final int ch = (mhz - 5950) / 5;
            if (ch >= 1 && ch <= 233) return new int[]{SoftApConfiguration.BAND_6GHZ, ch};
        }
        return null;
    }

    private static boolean isSingleBand(int band) {
        return band == SoftApConfiguration.BAND_2GHZ
                || band == SoftApConfiguration.BAND_5GHZ
                || band == SoftApConfiguration.BAND_6GHZ;
    }

    private int[] supportedChannels(int band, SoftApConfiguration config) {
        if (mCapability == null || config == null || scannerBand(band) < 0) return new int[0];
        if (band == SoftApConfiguration.BAND_6GHZ
                && config.getSecurityType() != SoftApConfiguration.SECURITY_TYPE_WPA3_SAE
                && config.getSecurityType() != SoftApConfiguration.SECURITY_TYPE_WPA3_OWE) {
            return new int[0];
        }
        return mCapability.getSupportedChannelList(band);
    }

    static int allowedChannel(int band, int frequencyMhz, int[] allowedChannels) {
        if (frequencyMhz <= 0) return -1;
        for (int channel : allowedChannels) {
            if (frequencyFor(band, channel) == frequencyMhz) return channel;
        }
        return -1;
    }

    private static int frequencyFor(int band, int channel) {
        if (channel <= 0) return -1;
        if (band == SoftApConfiguration.BAND_2GHZ) {
            return channel == 14 ? 2484 : (channel >= 1 && channel <= 13 ? 2407 + channel * 5 : -1);
        }
        if (band == SoftApConfiguration.BAND_5GHZ) {
            return channel >= 34 && channel <= 196 ? 5000 + channel * 5 : -1;
        }
        if (band == SoftApConfiguration.BAND_6GHZ) {
            return channel >= 1 && channel <= 233 ? 5950 + channel * 5 : -1;
        }
        final int scannerBand = scannerBand(band);
        return scannerBand < 0 ? -1
                : ScanResult.convertChannelToFrequencyMhzIfSupported(channel, scannerBand);
    }

    private static int scannerBand(int band) {
        for (int i = 0; i < AP_BANDS.length; i++) {
            if (AP_BANDS[i] == band) return SCAN_BANDS[i];
        }
        return -1;
    }

    private boolean save(Consumer<SoftApConfiguration.Builder> edit, boolean refresh) {
        final SoftApConfiguration current = mWifi.getSoftApConfiguration();
        if (current == null) return error();
        try {
            final SoftApConfiguration.Builder builder = new SoftApConfiguration.Builder(current);
            edit.accept(builder);
            if (!mWifi.setSoftApConfiguration(builder.build())) return error();
            if (refresh) mContext.getMainExecutor().execute(this::render);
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
