/* SPDX-License-Identifier: Apache-2.0 */
package com.android.settings.connecteddevice.usb;

import android.app.settings.SettingsEnums;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConfiguration;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.hardware.usb.UsbPort;
import android.hardware.usb.UsbPortStatus;
import android.os.Bundle;
import android.os.UserManager;
import android.widget.Toast;

import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.SwitchPreferenceCompat;

import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settingslib.utils.ThreadUtils;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Physical USB ports, host bus paths and bound interface drivers. */
public class UsbPeripheralFragment extends SettingsPreferenceFragment {
    private static final File USB_SYSFS = new File("/sys/bus/usb/devices");
    private int mGeneration;
    private final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { refresh(); }
    };

    @Override public int getMetricsCategory() { return SettingsEnums.USB_DEVICE_DETAILS; }

    @Override public void onCreatePreferences(Bundle state, String rootKey) {
        setPreferencesFromResource(R.xml.cloyuri_usb_peripherals, rootKey);
    }

    @Override public void onStart() {
        super.onStart();
        IntentFilter filter = new IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        filter.addAction(UsbManager.ACTION_USB_PORT_CHANGED);
        requireContext().registerReceiver(mReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        refresh();
    }

    @Override public void onStop() {
        mGeneration++;
        requireContext().unregisterReceiver(mReceiver);
        super.onStop();
    }

    private record Row(String title, String summary, UsbPort port, UsbPortStatus status) {}

    private void refresh() {
        final int generation = ++mGeneration;
        Context context = requireContext().getApplicationContext();
        ThreadUtils.postOnBackgroundThread(() -> {
            List<Row> rows = readDevices(context);
            ThreadUtils.postOnMainThread(() -> {
                if (generation != mGeneration || !isAdded()) return;
                render(rows);
            });
        });
    }

    private static List<Row> readDevices(Context context) {
        UsbManager manager = context.getSystemService(UsbManager.class);
        List<Row> rows = new ArrayList<>();
        if (manager == null) return rows;
        for (UsbPort port : manager.getPorts()) {
            UsbPortStatus status = port.getStatus();
            if (status == null) continue;
            rows.add(new Row(port.getId(), context.getString(R.string.cloyuri_usb_port_status,
                    UsbPort.powerRoleToString(status.getCurrentPowerRole()),
                    UsbPort.dataRoleToString(status.getCurrentDataRole()),
                    UsbPort.usbDataStatusToString(status.getUsbDataStatus())), port, status));
        }
        Map<String, File> paths = hostPaths();
        List<UsbDevice> devices = new ArrayList<>(manager.getDeviceList().values());
        devices.sort(Comparator.comparing(UsbDevice::getDeviceName));
        for (UsbDevice device : devices) {
            File sys = paths.get(device.getDeviceName());
            String title = device.getProductName();
            String id = String.format(Locale.ROOT, "%04x:%04x", device.getVendorId(),
                    device.getProductId());
            StringBuilder info = new StringBuilder(device.getDeviceName()).append(" · ").append(id);
            if (sys != null) {
                info.append("\n").append(context.getString(R.string.cloyuri_usb_bus_path,
                        sys.getName()));
            }
            for (int c = 0; c < device.getConfigurationCount(); c++) {
                UsbConfiguration config = device.getConfiguration(c);
                for (int i = 0; i < config.getInterfaceCount(); i++) {
                    UsbInterface iface = config.getInterface(i);
                    File intf = sys == null ? null : new File(USB_SYSFS, sys.getName() + ":"
                            + config.getId() + "." + iface.getId());
                    info.append("\n").append(context.getString(R.string.cloyuri_usb_interface,
                            config.getId(), iface.getId(), iface.getAlternateSetting(),
                            driver(context, intf)));
                }
            }
            rows.add(new Row(title == null ? id : title, info.toString(), null, null));
        }
        return rows;
    }

    private static Map<String, File> hostPaths() {
        Map<String, File> paths = new HashMap<>();
        File[] entries = USB_SYSFS.listFiles();
        if (entries == null) return paths;
        for (File entry : entries) {
            if (entry.getName().contains(":")) continue;
            try {
                int bus = readNumber(new File(entry, "busnum"));
                int device = readNumber(new File(entry, "devnum"));
                paths.put(String.format(Locale.ROOT, "/dev/bus/usb/%03d/%03d", bus, device), entry);
            } catch (IOException | NumberFormatException ignored) {
                // A device can detach between enumeration and reading its attributes.
            }
        }
        return paths;
    }

    private static int readNumber(File file) throws IOException {
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            return Integer.parseInt(reader.readLine());
        }
    }

    private static String driver(Context context, File intf) {
        if (intf != null && intf.isDirectory()) {
            try {
                return Files.readSymbolicLink(new File(intf, "driver").toPath())
                        .getFileName().toString();
            } catch (NoSuchFileException e) {
                return context.getString(R.string.cloyuri_usb_unbound);
            } catch (IOException ignored) { }
        }
        return context.getString(R.string.cloyuri_usb_driver_unknown);
    }

    private void render(List<Row> rows) {
        PreferenceCategory ports = findPreference("usb_ports");
        PreferenceCategory devices = findPreference("usb_devices");
        ports.removeAll();
        devices.removeAll();
        Context context = requireContext();
        UserManager users = context.getSystemService(UserManager.class);
        for (Row row : rows) {
            Preference info = new Preference(context);
            info.setTitle(row.title());
            info.setSummary(row.summary());
            info.setSelectable(false);
            if (row.port() == null) {
                devices.addPreference(info);
                continue;
            }
            ports.addPreference(info);
            SwitchPreferenceCompat data = new SwitchPreferenceCompat(context);
            data.setPersistent(false);
            data.setTitle(R.string.cloyuri_usb_allow_data);
            int status = row.status().getUsbDataStatus();
            data.setChecked((status & UsbPortStatus.DATA_STATUS_DISABLED_FORCE) == 0);
            data.setEnabled(users.isAdminUser() && status != UsbPortStatus.DATA_STATUS_UNKNOWN);
            data.setOnPreferenceChangeListener((pref, value) -> {
                data.setEnabled(false);
                ThreadUtils.postOnBackgroundThread(() -> {
                    int result = row.port().enableUsbData((Boolean) value);
                    ThreadUtils.postOnMainThread(() -> {
                        if (!isResumed()) return;
                        if (result != UsbPort.ENABLE_USB_DATA_SUCCESS) {
                            Toast.makeText(context, R.string.cloyuri_usb_change_failed,
                                    Toast.LENGTH_SHORT).show();
                        }
                        refresh();
                    });
                });
                return false;
            });
            ports.addPreference(data);
        }
        if (devices.getPreferenceCount() == 0) {
            Preference empty = new Preference(context);
            empty.setTitle(R.string.cloyuri_usb_none);
            empty.setSelectable(false);
            devices.addPreference(empty);
        }
        ports.setVisible(ports.getPreferenceCount() > 0);
    }
}
