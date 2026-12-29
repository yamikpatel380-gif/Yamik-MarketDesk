package com.marketdesk.pos;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.RequiresApi;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static com.marketdesk.pos.MainActivity.GREEN;
import static com.marketdesk.pos.MainActivity.MUTED;

@RequiresApi(28)
@SuppressLint("MissingPermission")
final class BluetoothScan {
    // Classic HID boot keyboard, with an 8-byte input and a 1-byte LED output report.
    private static final byte[] DESCRIPTOR = {
            0x05, 0x01, 0x09, 0x06, (byte) 0xA1, 0x01, 0x05, 0x07, 0x19, (byte) 0xE0,
            0x29, (byte) 0xE7, 0x15, 0x00, 0x25, 0x01, 0x75, 0x01, (byte) 0x95, 0x08,
            (byte) 0x81, 0x02, (byte) 0x95, 0x01, 0x75, 0x08, (byte) 0x81, 0x01,
            (byte) 0x95, 0x05, 0x75, 0x01, 0x05, 0x08, 0x19, 0x01, 0x29, 0x05,
            (byte) 0x91, 0x02, (byte) 0x95, 0x01, 0x75, 0x03, (byte) 0x91, 0x01,
            (byte) 0x95, 0x06, 0x75, 0x08, 0x15, 0x00, 0x25, 0x65, 0x05, 0x07,
            0x19, 0x00, 0x29, 0x65, (byte) 0x81, 0x00, (byte) 0xC0
    };
    private static final int REPORT_ID = 0;
    private static final byte[] RELEASE = new byte[8];
    private static final String[] PERMISSIONS = {
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE
    };

    private final MainActivity a;
    private final BluetoothAdapter adapter;
    private volatile BluetoothHidDevice hid;
    private volatile BluetoothDevice host;
    private volatile boolean capsLock;
    private BluetoothDevice requestedHost;
    private int generation;
    private boolean starting;
    private boolean registered;
    private String message = "Bluetooth scanner is off.";
    private TextView status;
    private MaterialButton startButton;
    private MaterialButton pairButton;
    private MaterialButton selectButton;
    private MaterialButton scanButton;
    private MaterialButton stopButton;

    BluetoothScan(MainActivity activity) {
        a = activity;
        BluetoothManager manager = a.getSystemService(BluetoothManager.class);
        adapter = manager == null ? null : manager.getAdapter();
    }

    void open(Runnable back) {
        LinearLayout body = a.page("Bluetooth scanner", "PHONE SCANNER", () -> { close(); back.run(); }, false);
        LinearLayout card = a.card(body);
        card.addView(a.text(a.t("Scan to Windows"), 23, GREEN, true));
        a.space(card, 8);
        card.addView(a.text(a.t("Pair your phone in Windows Bluetooth settings. In MarketDesk Billing, focus the barcode box before scanning."),
                15, MUTED, false));
        status = a.text("", 15, GREEN, true);
        card.addView(status);
        if (adapter == null) {
            status.setText(a.t("Bluetooth keyboard mode requires a compatible Android 9 or newer phone."));
            return;
        }
        startButton = add(body, "Start Bluetooth scanner", true, this::start);
        pairButton = add(body, "Make phone visible for pairing", false, this::discoverable);
        selectButton = add(body, "Connect to paired PC", false, this::selectHost);
        scanButton = add(body, "Scan barcode to Windows", true, this::scan);
        stopButton = add(body, "Stop Bluetooth scanner", false, this::close);
        a.full(body, "Bluetooth settings", false, () -> a.startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)));
        render();
    }

    private MaterialButton add(LinearLayout body, String title, boolean primary, Runnable action) {
        MaterialButton button = a.button(title, primary, action);
        body.addView(button, new LinearLayout.LayoutParams(-1, -2));
        return button;
    }

    private boolean permitted() {
        if (Build.VERSION.SDK_INT < 31) return true;
        for (String permission : PERMISSIONS)
            if (ContextCompat.checkSelfPermission(a, permission) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    void afterPermissions() {
        if (permitted() && startButton != null && startButton.isAttachedToWindow()) start();
        else if (!permitted()) note("Allow Nearby devices to use the Bluetooth scanner.");
    }

    private void start() {
        if (adapter == null || starting || registered) return;
        if (!permitted()) {
            a.requestScannerBluetoothPermissions(PERMISSIONS);
            return;
        }
        if (!adapter.isEnabled()) { note("Turn on Bluetooth in your phone settings, then start the scanner."); return; }
        int session = ++generation;
        starting = true;
        note("Starting Bluetooth scanner…");
        boolean accepted = adapter.getProfileProxy(a, new BluetoothProfile.ServiceListener() {
            @Override public void onServiceConnected(int profile, BluetoothProfile proxy) {
                if (session != generation) { adapter.closeProfileProxy(profile, proxy); return; }
                hid = (BluetoothHidDevice) proxy;
                var settings = new BluetoothHidDeviceAppSdpSettings("Yamik MarketDesk Scanner",
                        "Camera barcode scanner", "Yamik MarketDesk", BluetoothHidDevice.SUBCLASS1_KEYBOARD, DESCRIPTOR);
                if (!hid.registerApp(settings, null, null, a::runOnUiThread, callbacks(session)))
                    fail("This phone could not start Bluetooth keyboard mode.");
            }

            @Override public void onServiceDisconnected(int profile) {
                if (session != generation) return;
                fail("Bluetooth disconnected. Start the scanner again.");
            }
        }, BluetoothProfile.HID_DEVICE);
        if (!accepted) fail("This phone does not offer Bluetooth keyboard mode.");
        a.handler.postDelayed(() -> {
            if (session == generation && starting) fail("Bluetooth keyboard mode did not start. Check Bluetooth support on this phone.");
        }, 8_000);
    }

    private BluetoothHidDevice.Callback callbacks(int session) {
        return new BluetoothHidDevice.Callback() {
            @Override public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean active) {
                if (session != generation) return;
                if (!active) { fail("Bluetooth scanner stopped. Return here and start it again."); return; }
                starting = false;
                registered = true;
                if (pluggedDevice != null && pluggedDevice.getBondState() == BluetoothDevice.BOND_BONDED
                        && hid != null && hid.getConnectionState(pluggedDevice) == BluetoothProfile.STATE_CONNECTED) {
                    host = pluggedDevice;
                    note("Connected to " + deviceName(pluggedDevice));
                } else note("Ready to pair or connect to a PC.");
            }

            @Override public void onConnectionStateChanged(BluetoothDevice device, int state) {
                if (session != generation) return;
                if (state == BluetoothProfile.STATE_CONNECTED) {
                    if (device.getBondState() != BluetoothDevice.BOND_BONDED
                            || host != null && !host.equals(device)
                            || requestedHost != null && !requestedHost.equals(device)) {
                        if (hid != null) hid.disconnect(device);
                        return;
                    }
                    host = device;
                    requestedHost = null;
                    note("Connected to " + deviceName(device));
                } else if (state == BluetoothProfile.STATE_DISCONNECTED
                        && (device.equals(host) || device.equals(requestedHost))) {
                    host = null;
                    requestedHost = null;
                    capsLock = false;
                    note("PC disconnected. Pair or connect to the PC again.");
                }
            }

            @Override public void onGetReport(BluetoothDevice device, byte type, byte id, int size) {
                BluetoothHidDevice profile = hid;
                if (session != generation || profile == null || id != REPORT_ID) return;
                if (type == BluetoothHidDevice.REPORT_TYPE_INPUT)
                    profile.replyReport(device, type, id, RELEASE);
                else if (type == BluetoothHidDevice.REPORT_TYPE_OUTPUT)
                    profile.replyReport(device, type, id, new byte[]{(byte) (capsLock ? 2 : 0)});
            }

            @Override public void onSetReport(BluetoothDevice device, byte type, byte id, byte[] data) {
                BluetoothHidDevice profile = hid;
                if (session != generation || profile == null || type != BluetoothHidDevice.REPORT_TYPE_OUTPUT
                        || id != REPORT_ID || data.length != 1) return;
                if (device.equals(host)) capsLock = (data[0] & 2) != 0;
                profile.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS);
            }

            @Override public void onInterruptData(BluetoothDevice device, byte id, byte[] data) {
                if (session == generation && device.equals(host) && id == REPORT_ID && data.length == 1)
                    capsLock = (data[0] & 2) != 0;
            }
        };
    }

    private void discoverable() {
        if (!registered || !permitted()) return;
        Intent intent = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120);
        a.startActivity(intent);
        note("In Windows Bluetooth settings, select Add device and choose this phone.");
    }

    private void selectHost() {
        if (!registered || hid == null || !permitted() || requestedHost != null) return;
        List<BluetoothDevice> devices = new ArrayList<>(adapter.getBondedDevices());
        devices.sort(Comparator.comparing(this::deviceName));
        if (devices.isEmpty()) { note("Pair this phone in Windows Bluetooth settings first."); return; }
        a.choose("Choose your Windows PC", devices.stream().map(this::deviceName).toArray(String[]::new), index -> {
            BluetoothDevice device = devices.get(index);
            BluetoothHidDevice profile = hid;
            if (profile == null || !registered) return;
            requestedHost = device;
            if (!profile.connect(device)) {
                requestedHost = null;
                note("Could not connect. Check that the PC supports Bluetooth keyboards.");
            } else {
                note("Connecting to " + deviceName(device));
                a.handler.postDelayed(() -> {
                    if (!device.equals(requestedHost)) return;
                    requestedHost = null;
                    if (hid == profile) profile.disconnect(device);
                    note("Connection timed out. Pair the phone again in Windows Bluetooth settings.");
                }, 12_000);
            }
        });
    }

    private String deviceName(BluetoothDevice device) {
        String name = device.getName();
        return name == null || name.isEmpty() ? device.getAddress() : name;
    }

    private void scan() {
        BluetoothDevice device = host;
        BluetoothHidDevice profile = hid;
        if (device == null || profile == null) return;
        a.launchCamera(true, result -> {
            String barcode = result.getStringExtra("code");
            if (barcode != null && barcode.startsWith(PhoneScanLink.PREFIX)) {
                a.inform("Scan a product barcode or Customer Card.");
                return;
            }
            final List<byte[]> reports;
            try { reports = HidBarcode.reports(barcode, capsLock); }
            catch (IllegalArgumentException error) { a.inform(error.getMessage()); return; }
            scanButton.setEnabled(false);
            note("Sending barcode…");
            a.run(() -> {
                try {
                    for (byte[] report : reports) {
                        if (profile != hid || !device.equals(host)
                                || !profile.sendReport(device, REPORT_ID, report))
                            throw new IllegalArgumentException("Bluetooth scan interrupted. Check the PC's barcode box.");
                        Thread.sleep(9);
                        if (!profile.sendReport(device, REPORT_ID, RELEASE))
                            throw new IllegalArgumentException("Bluetooth scan interrupted. Check the PC's barcode box.");
                        Thread.sleep(9);
                    }
                    return true;
                } finally {
                    if (profile == hid && device.equals(host)) profile.sendReport(device, REPORT_ID, RELEASE);
                }
            }, sent -> {
                scanButton.setEnabled(true);
                note("Barcode sent to Windows.");
            }, error -> {
                scanButton.setEnabled(true);
                note(error);
            });
        });
    }

    private void fail(String text) { close(); note(text); }

    void close() {
        ++generation;
        BluetoothHidDevice profile = hid;
        BluetoothDevice device = host;
        hid = null;
        host = null;
        requestedHost = null;
        capsLock = false;
        starting = false;
        registered = false;
        if (profile != null) {
            try {
                if (permitted()) {
                    if (device != null) profile.disconnect(device);
                    profile.unregisterApp();
                }
            } catch (SecurityException ignored) {
                // Permissions may have been revoked while the app was open.
            } finally { adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, profile); }
        }
        note("Bluetooth scanner is off.");
    }

    private void note(String text) { message = text; render(); }

    private void render() {
        if (startButton == null || status == null) return;
        status.setText(a.t(message));
        startButton.setVisibility(starting || registered ? android.view.View.GONE : android.view.View.VISIBLE);
        pairButton.setVisibility(registered && host == null ? android.view.View.VISIBLE : android.view.View.GONE);
        selectButton.setVisibility(registered && host == null && requestedHost == null
                ? android.view.View.VISIBLE : android.view.View.GONE);
        scanButton.setVisibility(host != null ? android.view.View.VISIBLE : android.view.View.GONE);
        stopButton.setVisibility(starting || registered ? android.view.View.VISIBLE : android.view.View.GONE);
    }
}
