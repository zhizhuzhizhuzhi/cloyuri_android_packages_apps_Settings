// SPDX-License-Identifier: Apache-2.0
package com.android.settings.wifi.tether;

import android.app.settings.SettingsEnums;
import android.net.InetAddresses;
import android.net.IpPrefix;
import android.net.LinkAddress;
import android.net.wifi.ScanResult;
import android.net.wifi.SoftApCapability;
import android.net.wifi.SoftApConfiguration;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

import androidx.preference.EditTextPreference;
import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;
import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;

public final class CloyuriHotspotSettings extends SettingsPreferenceFragment {
    private WifiManager wifi;
    private SoftApCapability capability;
    private final WifiManager.SoftApCallback callback = new WifiManager.SoftApCallback() {
        @Override public void onCapabilityChanged(SoftApCapability value) {
            capability = value;
            if (isResumed()) render();
        }
    };
    @Override public int getMetricsCategory() { return SettingsEnums.TETHER; }
    @Override public void onCreatePreferences(Bundle state, String rootKey) {
        wifi = requireContext().getSystemService(WifiManager.class);
        setPreferenceScreen(getPreferenceManager().createPreferenceScreen(requireContext()));
        getPreferenceScreen().setTitle(R.string.cloyuri_hotspot_config);
    }
    @Override public void onResume() {
        super.onResume();
        wifi.registerSoftApCallback(requireContext().getMainExecutor(), callback);
        render();
    }
    @Override public void onPause() { wifi.unregisterSoftApCallback(callback); super.onPause(); }
    private static int[] configuredBands(SoftApConfiguration config) {
        // getBands() is hidden from Settings' Wi-Fi SDK surface. The supported
        // channel map carries every band, including both bridged AP instances.
        android.util.SparseIntArray channels = config.getChannels();
        int[] bands = new int[channels.size()];
        for (int i = 0; i < bands.length; i++) bands[i] = channels.keyAt(i);
        return bands;
    }

    private boolean error() {
        Toast.makeText(requireContext(), R.string.cloyuri_hotspot_error, Toast.LENGTH_SHORT).show();
        return false;
    }
    private void render() {
        PreferenceScreen screen = getPreferenceScreen();
        screen.removeAll();
        SoftApConfiguration cfg = wifi.getSoftApConfiguration();
        addText("cloyuri_hotspot_address", R.string.cloyuri_hotspot_address, true);
        addText("cloyuri_hotspot_dns", R.string.cloyuri_hotspot_dns, false);
        addCountry();
        Map<String,String> bands = new LinkedHashMap<>();
        int[] masks = {SoftApConfiguration.BAND_2GHZ, SoftApConfiguration.BAND_5GHZ,
                SoftApConfiguration.BAND_6GHZ, SoftApConfiguration.BAND_60GHZ};
        String[] names = {"2.4 GHz", "5 GHz", "6 GHz", "60 GHz"};
        for (int i = 0; i < masks.length; i++) {
            if (capability != null && capability.getSupportedChannelList(masks[i]).length > 0)
                bands.put(String.valueOf(masks[i]), names[i]);
        }
        if (!CloyuriHotspotRadioPreferences.isSupportedDevice(requireContext()) && !bands.isEmpty()) {
            int all = bands.keySet().stream().mapToInt(Integer::parseInt).reduce(0, (a,b) -> a | b);
            if (bands.size() > 1) bands.put(String.valueOf(all), getString(R.string.cloyuri_hotspot_auto));
            int[] currentBands = configuredBands(cfg);
            String current = String.valueOf(currentBands[0]);
            if (currentBands.length > 1) {
                current = "bridged";
                bands.put(current, getString(R.string.cloyuri_hotspot_bridged));
            }
            addList(R.string.cloyuri_hotspot_band, bands, current,
                    v -> v.equals("bridged") || save(b -> b.setBand(Integer.parseInt(v))));
        }
        Map<String,String> standards = new LinkedHashMap<>();
        standards.put("0", getString(R.string.cloyuri_hotspot_auto));
        standards.put(String.valueOf(ScanResult.WIFI_STANDARD_LEGACY), "802.11a/b/g");
        standards.put(String.valueOf(ScanResult.WIFI_STANDARD_11N), "Wi-Fi 4");
        if (bands.containsKey(String.valueOf(SoftApConfiguration.BAND_5GHZ))
                && supportsApAc()) {
            standards.put(String.valueOf(ScanResult.WIFI_STANDARD_11AC), "Wi-Fi 5");
        }
        if (capability != null && capability.areFeaturesSupported(SoftApCapability.SOFTAP_FEATURE_IEEE80211_AX))
            standards.put(String.valueOf(ScanResult.WIFI_STANDARD_11AX), "Wi-Fi 6");
String modeKey = "cloyuri_hotspot_standard";
        if (Settings.Global.getInt(getContentResolver(), modeKey, 0) == ScanResult.WIFI_STANDARD_11BE) {
            Settings.Global.putInt(getContentResolver(), modeKey, 0);
        }
        addList(R.string.cloyuri_hotspot_standard, standards,
                String.valueOf(Settings.Global.getInt(getContentResolver(), modeKey, 0)), text -> {
                    int mode = Integer.parseInt(text);
                    int[] selectedBands = configuredBands(wifi.getSoftApConfiguration());
                    if (mode != 0 && mode < ScanResult.WIFI_STANDARD_11AX
                            && java.util.Arrays.stream(selectedBands).anyMatch(band ->
                                (band & (SoftApConfiguration.BAND_6GHZ | SoftApConfiguration.BAND_60GHZ)) != 0)) {
                        return error();
                    }
                    int old = Settings.Global.getInt(getContentResolver(), modeKey, 0);
                    if (!Settings.Global.putInt(getContentResolver(), modeKey, mode)) return error();
                    boolean ok = save(b -> b.setIeee80211axEnabled(mode == 0 || mode >= ScanResult.WIFI_STANDARD_11AX)
                            .setIeee80211beEnabled(false));
                    if (!ok) Settings.Global.putInt(getContentResolver(), modeKey, old);
                    return ok;
                });
        SwitchPreferenceCompat hidden = new SwitchPreferenceCompat(requireContext());
        hidden.setPersistent(false);
        hidden.setTitle(R.string.cloyuri_hotspot_hidden);
        hidden.setChecked(cfg.isHiddenSsid());
        hidden.setOnPreferenceChangeListener((p,v) -> save(b -> b.setHiddenSsid((boolean)v)));
        if (!CloyuriHotspotRadioPreferences.isSupportedDevice(requireContext())) {
            screen.addPreference(hidden);
        }
        SwitchPreferenceCompat vpn = new SwitchPreferenceCompat(requireContext());
        vpn.setPersistent(false);
        vpn.setTitle(R.string.cloyuri_hotspot_vpn);
        vpn.setChecked(Settings.Global.getInt(getContentResolver(), "cloyuri_hotspot_vpn", 0) != 0);
        vpn.setOnPreferenceChangeListener((p, value) -> Settings.Global.putInt(getContentResolver(),
                "cloyuri_hotspot_vpn", (boolean) value ? 1 : 0));
        screen.addPreference(vpn);
    }
    private boolean supportsApAc() {
        android.content.pm.PackageManager pm = requireContext().getPackageManager();
        android.content.Intent resourcesIntent = new android.content.Intent(
                "com.android.server.wifi.intent.action.SERVICE_WIFI_RESOURCES_APK");
        for (android.content.pm.ResolveInfo app : pm.queryIntentActivities(resourcesIntent,
                android.content.pm.PackageManager.MATCH_SYSTEM_ONLY)) {
            try {
                String pkg = app.activityInfo.packageName;
                android.content.res.Resources resources = pm.getResourcesForApplication(pkg);
                int id = resources.getIdentifier("config_wifi_softap_ieee80211ac_supported", "bool", pkg);
                if (id != 0) return resources.getBoolean(id);
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        }
        return false;
    }

    private void addCountry() {
        String key = "cloyuri_wifi_country";
        EditTextPreference country = new EditTextPreference(requireContext());
        country.setPersistent(false);
        country.setKey(key);
        country.setTitle(R.string.cloyuri_hotspot_country);
        String selected = Settings.Global.getString(getContentResolver(), key);
        country.setText(selected == null ? "" : selected);
        String active = wifi.getCountryCode();
        country.setSummary(selected == null ? getString(R.string.cloyuri_hotspot_auto)
                + (active == null ? "" : " · " + active) : selected);
        country.setOnPreferenceChangeListener((p, input) -> {
            String code = input.toString().trim().toUpperCase(java.util.Locale.ROOT);
            if (!code.isEmpty() && !java.util.Arrays.asList(java.util.Locale.getISOCountries()).contains(code))
                return error();
            try {
                if (code.isEmpty()) wifi.clearOverrideCountryCode();
                else wifi.setOverrideCountryCode(code);
                if (!Settings.Global.putString(getContentResolver(), key, code.isEmpty() ? null : code)) return error();
                country.setSummary(code.isEmpty() ? getString(R.string.cloyuri_hotspot_auto) : code);
                return true;
            } catch (IllegalArgumentException | SecurityException e) { return error(); }
        });
        getPreferenceScreen().addPreference(country);
    }

    private boolean save(Consumer<SoftApConfiguration.Builder> change) {
        try {
            SoftApConfiguration.Builder builder = new SoftApConfiguration.Builder(wifi.getSoftApConfiguration());
            change.accept(builder);
            return wifi.setSoftApConfiguration(builder.build()) || error();
        } catch (IllegalArgumentException | IllegalStateException e) { return error(); }
    }
    private void addList(int title, Map<String,String> entries, String current,
            java.util.function.Predicate<String> update) {
        ListPreference list = new ListPreference(requireContext());
        list.setKey(getResources().getResourceEntryName(title));
        list.setPersistent(false);
        list.setTitle(title);
        list.setEntries(entries.values().toArray(new String[0]));
        list.setEntryValues(entries.keySet().toArray(new String[0]));
        list.setValue(current);
        list.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
        list.setOnPreferenceChangeListener((p,v) -> update.test((String)v));
        getPreferenceScreen().addPreference(list);
    }
    private void addText(String key, int title, boolean gateway) {
        EditTextPreference p = new EditTextPreference(requireContext());
        p.setKey(key); p.setPersistent(false); p.setTitle(title);
        String saved = Settings.Global.getString(getContentResolver(), key);
        p.setText(saved == null ? "" : saved);
        p.setSummaryProvider(pref -> p.getText().isEmpty() ? getString(R.string.cloyuri_hotspot_auto) : p.getText());
        p.setOnPreferenceChangeListener((pref,input) -> {
            String raw = input.toString().trim();
            try {
                String value = raw;
                if (!raw.isEmpty() && gateway) {
                    LinkAddress addr = new LinkAddress(raw);
                    IpPrefix prefix = new IpPrefix(addr.getAddress(), addr.getPrefixLength());
                    InetAddress ip = addr.getAddress();
                    if (!(ip instanceof Inet4Address) || !ip.isSiteLocalAddress()
                            || addr.getPrefixLength() > 30 || !prefix.getAddress().isSiteLocalAddress()
                            || addr.getPrefixLength() < (ip.getAddress()[0] == 10 ? 8 :
                                (ip.getAddress()[0] & 255) == 172 ? 12 : 16)) return error();
                    int host = java.nio.ByteBuffer.wrap(ip.getAddress()).getInt();
                    int hostMask = -1 >>> addr.getPrefixLength();
                    if ((host & hostMask) == hostMask) return error();
                    // A subnet such as 192.168.8.0/24 implies the first usable gateway.
                    if ((host & hostMask) == 0) {
                        byte[] bytes = ip.getAddress(); bytes[3] |= 1;
                        value = InetAddress.getByAddress(bytes).getHostAddress() + "/" + addr.getPrefixLength();
                    }
                } else if (!raw.isEmpty()) {
                    ArrayList<String> dns = new ArrayList<>();
                    for (String word : raw.split("[,\\s]+")) {
                        InetAddress server = InetAddresses.parseNumericAddress(word);
                        if (!(server instanceof Inet4Address) || server.isAnyLocalAddress()
                                || server.isMulticastAddress() || server.isLoopbackAddress()) return error();
                        dns.add(server.getHostAddress());
                    }
                    value = String.join(",", dns);
                }
                if (!Settings.Global.putString(getContentResolver(), key, value)) return error();
                p.setText(value);
                return false;
            } catch (IllegalArgumentException | java.net.UnknownHostException e) { return error(); }
        });
        getPreferenceScreen().addPreference(p);
    }
}
