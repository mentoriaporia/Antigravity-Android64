package com.agy.usb;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Process;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Loopback-only USB OTG Bridge Server (127.0.0.1:45159) backing agy-device-hub.
 *
 * Bridges Android's Java UsbManager (USB Host permission dialog + Bulk IN/OUT
 * endpoints) to localhost TCP sockets (127.0.0.1:45160..45199) so unrooted
 * $PREFIX/bin/adb and UART clients can communicate over direct USB-C OTG cables.
 */
public final class UsbOtgBridgeServer {

    private static final String TAG = "UsbOtgBridge";
    private static final String SERVICE_NAME = "agy-usb-otg-bridge";
    private static final String SERVICE_VERSION = "1.0.0";

    private static final int DEFAULT_CONTROL_PORT = 45159;
    private static final int FALLBACK_CONTROL_PORT = 45199;
    private static final int TUNNEL_PORT_MIN = 45160;
    private static final int TUNNEL_PORT_MAX = 45198;

    private static final int MAX_HTTP_HEADER_BYTES = 16 * 1024;
    private static final int MAX_HTTP_BODY_BYTES = 64 * 1024;
    private static final int MAX_ADB_PAYLOAD_BYTES = 4 * 1024 * 1024;
    private static final int USB_BULK_CHUNK_BYTES = 16384; // Exact multiple of 512 & 1024

    private final Context appContext;
    private final UsbManager usbManager;
    private final String actionUsbPermission;
    private final String authToken;
    private final long startedAtUnix;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ConcurrentHashMap<Integer, BridgeSession> sessionsByDevice = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Integer, PermissionWaiter> permissionWaiters = new ConcurrentHashMap<>();

    private volatile ServerSocket controlServer;
    private volatile int boundControlPort = 0;
    private volatile File descriptorFile;
    private volatile boolean receiverRegistered = false;

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) {
                return;
            }
            String action = intent.getAction();
            if (actionUsbPermission.equals(action)) {
                UsbDevice dev = extractUsbDevice(intent);
                boolean granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false);
                if (dev != null) {
                    if (!granted && usbManager != null) {
                        try {
                            granted = usbManager.hasPermission(dev);
                        } catch (Throwable ignored) {
                        }
                    }
                    PermissionWaiter waiter = permissionWaiters.remove(dev.getDeviceId());
                    if (waiter != null) {
                        waiter.complete(granted);
                    }
                } else {
                    for (Map.Entry<Integer, PermissionWaiter> entry : permissionWaiters.entrySet()) {
                        UsbDevice cand = findDeviceById(entry.getKey());
                        boolean hasPerm = cand != null && safeHasPermission(cand);
                        entry.getValue().complete(granted || hasPerm);
                    }
                    permissionWaiters.clear();
                }
            } else if (UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                UsbDevice dev = extractUsbDevice(intent);
                if (dev != null) {
                    BridgeSession removed = sessionsByDevice.remove(dev.getDeviceId());
                    if (removed != null) {
                        Log.i(TAG, "USB device detached (id=" + dev.getDeviceId() + "); closing tunnel port " + removed.port);
                        removed.close();
                    }
                }
            }
        }
    };

    public UsbOtgBridgeServer(Context context) {
        this.appContext = context.getApplicationContext();
        Object svc = this.appContext.getSystemService(Context.USB_SERVICE);
        this.usbManager = (svc instanceof UsbManager) ? (UsbManager) svc : null;
        this.actionUsbPermission = this.appContext.getPackageName() + ".USB_PERMISSION";
        this.authToken = generateRandomHexToken(32);
        this.startedAtUnix = System.currentTimeMillis() / 1000L;
    }

    public synchronized void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        registerUsbReceiver();
        try {
            InetAddress loopback = InetAddress.getByName("127.0.0.1");
            ServerSocket ss = tryBindControlSocket(loopback);
            this.controlServer = ss;
            this.boundControlPort = ss.getLocalPort();
            writeRuntimeDescriptor();
            Log.i(TAG, "USB OTG Bridge listening on 127.0.0.1:" + boundControlPort);

            Thread acceptThread = new Thread(this::runControlAcceptLoop, "AgyUsbOtgControl");
            acceptThread.setDaemon(true);
            acceptThread.start();
        } catch (Throwable t) {
            Log.e(TAG, "Failed to start USB OTG Bridge server", t);
            running.set(false);
            unregisterUsbReceiver();
        }
    }

    public synchronized void stop() {
        if (!running.compareAndSet(false, false)) {
            return;
        }
        unregisterUsbReceiver();
        for (PermissionWaiter w : permissionWaiters.values()) {
            w.complete(false);
        }
        permissionWaiters.clear();

        for (BridgeSession session : sessionsByDevice.values()) {
            session.close();
        }
        sessionsByDevice.clear();

        ServerSocket ss = this.controlServer;
        this.controlServer = null;
        if (ss != null) {
            try {
                ss.close();
            } catch (IOException ignored) {
            }
        }
        deleteRuntimeDescriptor();
    }

    private ServerSocket tryBindControlSocket(InetAddress loopback) throws IOException {
        int[] candidates = new int[]{DEFAULT_CONTROL_PORT, FALLBACK_CONTROL_PORT, 0};
        IOException lastErr = null;
        for (int port : candidates) {
            try {
                ServerSocket ss = new ServerSocket(port, 16, loopback);
                ss.setReuseAddress(true);
                return ss;
            } catch (IOException e) {
                lastErr = e;
            }
        }
        throw lastErr != null ? lastErr : new IOException("Cannot bind loopback control socket");
    }

    private void registerUsbReceiver() {
        if (receiverRegistered) {
            return;
        }
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(actionUsbPermission);
            filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
            filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
            if (Build.VERSION.SDK_INT >= 33) {
                // Context.RECEIVER_EXPORTED = 0x2 so system USB permission/detach broadcasts arrive on Android 13/14+
                appContext.registerReceiver(usbReceiver, filter, 0x2);
            } else {
                appContext.registerReceiver(usbReceiver, filter);
            }
            receiverRegistered = true;
        } catch (Throwable t) {
            Log.w(TAG, "registerUsbReceiver fallback: " + t.getMessage());
            try {
                IntentFilter filter = new IntentFilter();
                filter.addAction(actionUsbPermission);
                filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);
                filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
                appContext.registerReceiver(usbReceiver, filter);
                receiverRegistered = true;
            } catch (Throwable ignored) {
            }
        }
    }

    private void unregisterUsbReceiver() {
        if (!receiverRegistered) {
            return;
        }
        receiverRegistered = false;
        try {
            appContext.unregisterReceiver(usbReceiver);
        } catch (Throwable ignored) {
        }
    }

    private void writeRuntimeDescriptor() {
        try {
            File rtDir = new File(appContext.getFilesDir(), ".gemini/runtime");
            if (!rtDir.exists()) {
                rtDir.mkdirs();
            }
            File target = new File(rtDir, "usb-otg-bridge.json");
            File tmp = new File(rtDir, ".usb-otg-bridge.json.tmp");

            JSONObject obj = new JSONObject();
            obj.put("version", 1);
            obj.put("url", "http://127.0.0.1:" + boundControlPort);
            obj.put("token", authToken);
            obj.put("pid", Process.myPid());
            obj.put("started_at", startedAtUnix);

            byte[] bytes = (obj.toString(2) + "\n").getBytes(StandardCharsets.UTF_8);
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(bytes);
                fos.flush();
            }
            tmp.setReadable(false, false);
            tmp.setReadable(true, true);
            tmp.setWritable(false, false);
            tmp.setWritable(true, true);
            if (!tmp.renameTo(target)) {
                if (target.exists()) {
                    target.delete();
                }
                tmp.renameTo(target);
            }
            target.setReadable(false, false);
            target.setReadable(true, true);
            target.setWritable(false, false);
            target.setWritable(true, true);
            this.descriptorFile = target;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to write usb-otg-bridge.json: " + t.getMessage());
        }
    }

    private void deleteRuntimeDescriptor() {
        File f = this.descriptorFile;
        this.descriptorFile = null;
        if (f != null && f.isFile()) {
            try {
                f.delete();
            } catch (Throwable ignored) {
            }
        }
    }

    private void runControlAcceptLoop() {
        while (running.get()) {
            ServerSocket ss = this.controlServer;
            if (ss == null || ss.isClosed()) {
                break;
            }
            try {
                final Socket client = ss.accept();
                Thread worker = new Thread(() -> handleControlClient(client), "AgyUsbOtgHttp");
                worker.setDaemon(true);
                worker.start();
            } catch (IOException e) {
                if (running.get()) {
                    Log.w(TAG, "Control accept error: " + e.getMessage());
                }
            }
        }
    }

    private void handleControlClient(Socket socket) {
        try {
            if (!socket.getInetAddress().isLoopbackAddress()) {
                socket.close();
                return;
            }
            socket.setSoTimeout(30_000);
            InputStream in = new BufferedInputStream(socket.getInputStream(), 4096);
            OutputStream out = new BufferedOutputStream(socket.getOutputStream(), 4096);

            HttpRequest req = readHttpRequest(in);
            if (req == null) {
                sendJson(out, 400, errorJson("bad_request", "Malformed HTTP request"));
                return;
            }

            // GET /v1/health returns non-sensitive status metadata; all /v1/usb/* require Bearer token.
            boolean isHealth = "GET".equals(req.method) && "/v1/health".equals(req.path);
            if (!isHealth && !isAuthorized(req.headers)) {
                sendJson(out, 401, errorJson("unauthorized", "Missing or invalid Bearer token"));
                return;
            }

            if (isHealth) {
                if (!req.headers.isEmpty() && req.headers.containsKey("authorization") && !isAuthorized(req.headers)) {
                    sendJson(out, 401, errorJson("unauthorized", "Invalid Bearer token"));
                    return;
                }
                sendJson(out, 200, handleHealth());
                return;
            }

            if ("GET".equals(req.method) && "/v1/usb/devices".equals(req.path)) {
                sendJson(out, 200, handleListDevices());
                return;
            }

            JSONObject bodyJson = parseJsonBody(req.body);
            if ("POST".equals(req.method) && "/v1/usb/request-permission".equals(req.path)) {
                handleRequestPermission(out, bodyJson);
                return;
            }
            if ("POST".equals(req.method) && "/v1/usb/bridge".equals(req.path)) {
                handleOpenBridge(out, bodyJson);
                return;
            }
            if ("POST".equals(req.method) && "/v1/usb/close".equals(req.path)) {
                handleCloseBridge(out, bodyJson);
                return;
            }

            sendJson(out, 404, errorJson("not_found", "Unknown endpoint: " + req.method + " " + req.path));
        } catch (Throwable t) {
            Log.w(TAG, "Control request failed: " + t.getMessage());
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }

    private boolean isAuthorized(Map<String, String> headers) {
        String auth = headers.get("authorization");
        if (auth == null) {
            return false;
        }
        String trimmed = auth.trim();
        if (!trimmed.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return false;
        }
        String provided = trimmed.substring(7).trim();
        return MessageDigest.isEqual(
                provided.getBytes(StandardCharsets.UTF_8),
                authToken.getBytes(StandardCharsets.UTF_8));
    }

    private JSONObject handleHealth() throws Exception {
        pruneDeadSessions();
        boolean hostSupported = usbManager != null
                && appContext.getPackageManager().hasSystemFeature(PackageManager.FEATURE_USB_HOST);
        JSONObject res = new JSONObject();
        res.put("ok", true);
        res.put("service", SERVICE_NAME);
        res.put("version", SERVICE_VERSION);
        res.put("usb_host_supported", hostSupported);
        res.put("active_bridges", sessionsByDevice.size());
        return res;
    }

    private JSONObject handleListDevices() throws Exception {
        pruneDeadSessions();
        JSONArray arr = new JSONArray();
        if (usbManager != null) {
            HashMap<String, UsbDevice> map = usbManager.getDeviceList();
            if (map != null && !map.isEmpty()) {
                List<UsbDevice> list = new ArrayList<>(map.values());
                Collections.sort(list, Comparator.comparingInt(UsbDevice::getDeviceId));
                for (UsbDevice dev : list) {
                    arr.put(serializeDevice(dev));
                }
            }
        }
        JSONObject res = new JSONObject();
        res.put("ok", true);
        res.put("devices", arr);
        return res;
    }

    private JSONObject serializeDevice(UsbDevice dev) throws Exception {
        int devId = dev.getDeviceId();
        boolean hasPerm = safeHasPermission(dev);
        InterfaceMatch match = selectBestInterface(dev, null);
        BridgeSession active = sessionsByDevice.get(devId);
        if (active != null && !active.isOpen()) {
            sessionsByDevice.remove(devId, active);
            active = null;
        }

        JSONObject o = new JSONObject();
        o.put("device_id", devId);
        o.put("device_name", dev.getDeviceName());
        o.put("vendor_id", String.format(Locale.US, "%04x", dev.getVendorId() & 0xFFFF));
        o.put("product_id", String.format(Locale.US, "%04x", dev.getProductId() & 0xFFFF));
        o.put("manufacturer", safeStringOrNull(dev.getManufacturerName()));
        o.put("product_name", safeStringOrNull(dev.getProductName()));
        o.put("serial", hasPerm ? safeSerialOrNull(dev) : JSONObject.NULL);
        o.put("protocol", match.protocol);
        o.put("interface_id", match.usbInterface != null ? match.usbInterface.getId() : JSONObject.NULL);
        o.put("has_permission", hasPerm);
        if (active != null) {
            o.put("bridge_active", true);
            o.put("bridge_port", active.port);
            o.put("adb_endpoint", "127.0.0.1:" + active.port);
        } else {
            o.put("bridge_active", false);
            o.put("bridge_port", JSONObject.NULL);
            o.put("adb_endpoint", JSONObject.NULL);
        }
        return o;
    }

    private void handleRequestPermission(OutputStream out, JSONObject body) throws Exception {
        if (usbManager == null) {
            sendJson(out, 503, errorJson("usb_unavailable", "UsbManager is unavailable on this device"));
            return;
        }
        int devId = body.optInt("device_id", -1);
        if (devId < 0) {
            sendJson(out, 400, errorJson("missing_device_id", "device_id is required"));
            return;
        }
        UsbDevice dev = findDeviceById(devId);
        if (dev == null) {
            sendJson(out, 404, errorJson("device_not_found", "USB device_id=" + devId + " is not attached"));
            return;
        }
        if (safeHasPermission(dev)) {
            JSONObject ok = new JSONObject();
            ok.put("ok", true);
            ok.put("granted", true);
            ok.put("device_id", devId);
            sendJson(out, 200, ok);
            return;
        }

        PermissionWaiter waiter = new PermissionWaiter();
        PermissionWaiter existing = permissionWaiters.putIfAbsent(devId, waiter);
        if (existing != null) {
            waiter = existing;
        } else {
            Intent permIntent = new Intent(actionUsbPermission);
            permIntent.setPackage(appContext.getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) {
                flags |= PendingIntent.FLAG_MUTABLE;
            }
            PendingIntent pi = PendingIntent.getBroadcast(appContext, devId & 0xFFFF, permIntent, flags);
            usbManager.requestPermission(dev, pi);
        }

        boolean granted = waiter.await(20_000L) || safeHasPermission(dev);
        permissionWaiters.remove(devId, waiter);

        JSONObject res = new JSONObject();
        res.put("ok", true);
        res.put("granted", granted);
        res.put("device_id", devId);
        sendJson(out, 200, res);
    }

    private synchronized void handleOpenBridge(OutputStream out, JSONObject body) throws Exception {
        if (usbManager == null) {
            sendJson(out, 503, errorJson("usb_unavailable", "UsbManager is unavailable on this device"));
            return;
        }
        int devId = body.optInt("device_id", -1);
        String requestedProto = body.optString("protocol", "").trim().toLowerCase(Locale.US);
        int baudRate = body.optInt("baud_rate", 115200);
        if (baudRate <= 0) {
            baudRate = 115200;
        }

        if (devId < 0) {
            sendJson(out, 400, errorJson("missing_device_id", "device_id is required"));
            return;
        }

        UsbDevice dev = findDeviceById(devId);
        if (dev == null) {
            sendJson(out, 404, errorJson("device_not_found", "USB device_id=" + devId + " is not attached"));
            return;
        }
        if (!safeHasPermission(dev)) {
            sendJson(out, 403, errorJson("permission_required", "USB permission has not been granted for device_id=" + devId));
            return;
        }

        pruneDeadSessions();
        BridgeSession existing = sessionsByDevice.get(devId);
        if (existing != null && existing.isOpen()) {
            if (requestedProto.isEmpty() || requestedProto.equals(existing.protocol)) {
                sendJson(out, 200, existing.toBridgeResponse());
                return;
            }
            sessionsByDevice.remove(devId, existing);
            existing.close();
        }

        InterfaceMatch match = selectBestInterface(dev, requestedProto.isEmpty() ? null : requestedProto);
        if (match.usbInterface == null || match.epIn == null || match.epOut == null) {
            sendJson(out, 422, errorJson(
                    "unsupported_interface",
                    "No matching USB Bulk IN/OUT interface found on device_id=" + devId
                            + (requestedProto.isEmpty() ? "" : " for protocol=" + requestedProto)));
            return;
        }

        UsbDeviceConnection conn = usbManager.openDevice(dev);
        if (conn == null) {
            sendJson(out, 500, errorJson("open_failed", "UsbManager.openDevice returned null"));
            return;
        }

        UsbInterface dataIface = match.usbInterface;
        if (!conn.claimInterface(dataIface, true)) {
            conn.close();
            sendJson(out, 409, errorJson("claim_failed", "Failed to claim USB interface #" + dataIface.getId()));
            return;
        }

        UsbInterface ctrlIface = null;
        if ("serial".equals(match.protocol) && match.controlInterface != null
                && match.controlInterface.getId() != dataIface.getId()) {
            if (conn.claimInterface(match.controlInterface, true)) {
                ctrlIface = match.controlInterface;
            }
        }

        if ("serial".equals(match.protocol)) {
            configureSerialPort(conn, dev, dataIface, ctrlIface, baudRate);
        }

        ServerSocket tunnelServer;
        try {
            tunnelServer = bindTunnelPort();
        } catch (IOException e) {
            if (ctrlIface != null) {
                try {
                    conn.releaseInterface(ctrlIface);
                } catch (Throwable ignored) {
                }
            }
            try {
                conn.releaseInterface(dataIface);
            } catch (Throwable ignored) {
            }
            conn.close();
            sendJson(out, 500, errorJson("bind_failed", "Cannot allocate local tunnel port: " + e.getMessage()));
            return;
        }

        BridgeSession session = new BridgeSession(
                devId,
                match.protocol,
                tunnelServer.getLocalPort(),
                tunnelServer,
                conn,
                dataIface,
                ctrlIface,
                match.epIn,
                match.epOut
        );
        sessionsByDevice.put(devId, session);
        session.start();

        Log.i(TAG, "Opened USB OTG " + match.protocol + " bridge for device_id=" + devId
                + " on 127.0.0.1:" + session.port);
        sendJson(out, 200, session.toBridgeResponse());
    }

    private synchronized void handleCloseBridge(OutputStream out, JSONObject body) throws Exception {
        int devId = body.optInt("device_id", -1);
        int port = body.optInt("port", -1);
        boolean closedAny = false;

        if (devId >= 0) {
            BridgeSession s = sessionsByDevice.remove(devId);
            if (s != null) {
                s.close();
                closedAny = true;
            }
        }
        if (port > 0) {
            for (Map.Entry<Integer, BridgeSession> entry : sessionsByDevice.entrySet()) {
                BridgeSession s = entry.getValue();
                if (s.port == port) {
                    if (sessionsByDevice.remove(entry.getKey(), s)) {
                        s.close();
                        closedAny = true;
                    }
                }
            }
        }

        JSONObject res = new JSONObject();
        res.put("ok", true);
        res.put("closed", closedAny);
        sendJson(out, 200, res);
    }

    private ServerSocket bindTunnelPort() throws IOException {
        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        for (int port = TUNNEL_PORT_MIN; port <= TUNNEL_PORT_MAX; port++) {
            boolean inUse = false;
            for (BridgeSession s : sessionsByDevice.values()) {
                if (s.port == port && s.isOpen()) {
                    inUse = true;
                    break;
                }
            }
            if (inUse) {
                continue;
            }
            try {
                ServerSocket ss = new ServerSocket(port, 4, loopback);
                ss.setReuseAddress(true);
                return ss;
            } catch (IOException ignored) {
            }
        }
        return new ServerSocket(0, 4, loopback);
    }

    private void pruneDeadSessions() {
        if (usbManager == null) {
            return;
        }
        HashMap<String, UsbDevice> current = usbManager.getDeviceList();
        for (Map.Entry<Integer, BridgeSession> entry : sessionsByDevice.entrySet()) {
            BridgeSession s = entry.getValue();
            boolean stillPresent = false;
            if (current != null) {
                for (UsbDevice d : current.values()) {
                    if (d.getDeviceId() == entry.getKey()) {
                        stillPresent = true;
                        break;
                    }
                }
            }
            if (!stillPresent || !s.isOpen()) {
                if (sessionsByDevice.remove(entry.getKey(), s)) {
                    s.close();
                }
            }
        }
    }

    private UsbDevice findDeviceById(int deviceId) {
        if (usbManager == null) {
            return null;
        }
        HashMap<String, UsbDevice> map = usbManager.getDeviceList();
        if (map == null) {
            return null;
        }
        for (UsbDevice dev : map.values()) {
            if (dev.getDeviceId() == deviceId) {
                return dev;
            }
        }
        return null;
    }

    private boolean safeHasPermission(UsbDevice dev) {
        if (usbManager == null || dev == null) {
            return false;
        }
        try {
            return usbManager.hasPermission(dev);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String safeSerialOrNull(UsbDevice dev) {
        try {
            String s = dev.getSerialNumber();
            return (s != null && !s.trim().isEmpty()) ? s.trim() : null;
        } catch (SecurityException ignored) {
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object safeStringOrNull(String s) {
        return (s != null && !s.trim().isEmpty()) ? s.trim() : JSONObject.NULL;
    }

    @SuppressWarnings("deprecation")
    private static UsbDevice extractUsbDevice(Intent intent) {
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice.class);
            }
            return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
        } catch (Throwable t) {
            try {
                return intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    private static boolean isSerialVendor(int vid) {
        return vid == 0x0403 // FTDI
                || vid == 0x1A86 // QinHeng CH340 / CH341 / CH9102
                || vid == 0x10C4 // Silicon Labs CP210x
                || vid == 0x067B // Prolific PL2303
                || vid == 0x2341 // Arduino
                || vid == 0x2E8A // Raspberry Pi Pico CDC
                || vid == 0x303A; // Espressif USB JTAG/Serial
    }

    private static int protocolRank(String proto) {
        if ("adb".equals(proto)) return 4;
        if ("fastboot".equals(proto)) return 3;
        if ("serial".equals(proto)) return 2;
        return 1;
    }

    private static InterfaceMatch selectBestInterface(UsbDevice dev, String requiredProto) {
        UsbInterface cdcControlIface = null;
        int count = dev.getInterfaceCount();
        for (int i = 0; i < count; i++) {
            UsbInterface iface = dev.getInterface(i);
            if (iface.getInterfaceClass() == UsbConstants.USB_CLASS_COMM) {
                cdcControlIface = iface;
                break;
            }
        }

        InterfaceMatch best = new InterfaceMatch("other", null, null, null, null);
        int bestRank = 0;
        int vid = dev.getVendorId() & 0xFFFF;

        for (int i = 0; i < count; i++) {
            UsbInterface iface = dev.getInterface(i);
            int cls = iface.getInterfaceClass();
            int sub = iface.getInterfaceSubclass();
            int proto = iface.getInterfaceProtocol();

            UsbEndpoint bulkIn = null;
            UsbEndpoint bulkOut = null;
            int epCount = iface.getEndpointCount();
            for (int e = 0; e < epCount; e++) {
                UsbEndpoint ep = iface.getEndpoint(e);
                if (ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.getDirection() == UsbConstants.USB_DIR_IN && bulkIn == null) {
                        bulkIn = ep;
                    } else if (ep.getDirection() == UsbConstants.USB_DIR_OUT && bulkOut == null) {
                        bulkOut = ep;
                    }
                }
            }

            String detected = "other";
            if (cls == 0xFF && sub == 0x42 && proto == 0x01 && bulkIn != null && bulkOut != null) {
                detected = "adb";
            } else if (cls == 0xFF && sub == 0x42 && proto == 0x03 && bulkIn != null && bulkOut != null) {
                detected = "fastboot";
            } else if ((cls == UsbConstants.USB_CLASS_CDC_DATA
                    || cls == UsbConstants.USB_CLASS_COMM
                    || isSerialVendor(vid)) && bulkIn != null && bulkOut != null) {
                detected = "serial";
            }

            if (requiredProto != null && !requiredProto.equals(detected)) {
                continue;
            }

            int rank = protocolRank(detected);
            if (rank > bestRank) {
                bestRank = rank;
                best = new InterfaceMatch(
                        detected,
                        iface,
                        "serial".equals(detected) ? cdcControlIface : null,
                        bulkIn,
                        bulkOut
                );
            }
        }
        return best;
    }

    private static void configureSerialPort(
            UsbDeviceConnection conn,
            UsbDevice dev,
            UsbInterface dataIface,
            UsbInterface ctrlIface,
            int baudRate
    ) {
        int vid = dev.getVendorId() & 0xFFFF;
        int ifaceIndex = ctrlIface != null ? ctrlIface.getId() : dataIface.getId();
        try {
            if (vid == 0x10C4) {
                // Silicon Labs CP210x: IFC_ENABLE + SET_BAUDRATE + 8N1 + DTR/RTS
                conn.controlTransfer(0x41, 0x00, 0x0001, ifaceIndex, null, 0, 1000);
                byte[] baudLe = new byte[]{
                        (byte) (baudRate & 0xFF),
                        (byte) ((baudRate >> 8) & 0xFF),
                        (byte) ((baudRate >> 16) & 0xFF),
                        (byte) ((baudRate >> 24) & 0xFF)
                };
                conn.controlTransfer(0x41, 0x1E, 0, ifaceIndex, baudLe, 4, 1000);
                conn.controlTransfer(0x41, 0x03, 0x0800, ifaceIndex, null, 0, 1000);
                conn.controlTransfer(0x41, 0x07, 0x0303, ifaceIndex, null, 0, 1000);
            } else if (vid == 0x0403) {
                // FTDI: RESET + SET_BAUDRATE + 8N1 + DTR/RTS
                conn.controlTransfer(0x40, 0x00, 0, ifaceIndex, null, 0, 1000);
                int divisor = Math.max(1, 3_000_000 / baudRate);
                conn.controlTransfer(0x40, 0x03, divisor & 0xFFFF, (divisor >> 16) & 0xFFFF, null, 0, 1000);
                conn.controlTransfer(0x40, 0x04, 0x0008, ifaceIndex, null, 0, 1000);
                conn.controlTransfer(0x40, 0x01, 0x0303, ifaceIndex, null, 0, 1000);
            } else if (vid == 0x1A86 && dataIface.getInterfaceClass() == 0xFF) {
                // QinHeng CH340/CH341 vendor mode: init + baud divisor
                conn.controlTransfer(0x40, 0xA1, 0, 0, null, 0, 1000);
                int factor = (baudRate == 115200) ? 0xCC03 : computeCh340BaudValue(baudRate);
                conn.controlTransfer(0x40, 0x9A, 0x1312, factor, null, 0, 1000);
                conn.controlTransfer(0x40, 0x9A, 0x2518, 0x00C3, null, 0, 1000);
                conn.controlTransfer(0x40, 0xA4, ~0x60 & 0xFFFF, 0, null, 0, 1000);
            } else {
                // Standard USB CDC-ACM / PL2303 SET_LINE_CODING (0x20) + SET_CONTROL_LINE_STATE (0x22)
                byte[] lineCoding = new byte[]{
                        (byte) (baudRate & 0xFF),
                        (byte) ((baudRate >> 8) & 0xFF),
                        (byte) ((baudRate >> 16) & 0xFF),
                        (byte) ((baudRate >> 24) & 0xFF),
                        0, // 1 stop bit
                        0, // no parity
                        8  // 8 data bits
                };
                conn.controlTransfer(0x21, 0x20, 0, ifaceIndex, lineCoding, lineCoding.length, 1000);
                conn.controlTransfer(0x21, 0x22, 0x0003, ifaceIndex, null, 0, 1000);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Serial controlTransfer setup note: " + t.getMessage());
        }
    }

    private static int computeCh340BaudValue(int baud) {
        long clk = 12_000_000L;
        int prescaler = 2;
        if (baud <= 600) {
            clk /= 256;
            prescaler = 0;
        } else if (baud <= 4800) {
            clk /= 32;
            prescaler = 1;
        } else if (baud <= 38400) {
            clk /= 4;
            prescaler = 2;
        } else {
            prescaler = 3;
        }
        long div = 256L - (clk / Math.max(1, baud));
        div = Math.max(2L, Math.min(255L, div));
        return (int) ((div << 8) | prescaler | 0x80);
    }

    private static final class InterfaceMatch {
        final String protocol;
        final UsbInterface usbInterface;
        final UsbInterface controlInterface;
        final UsbEndpoint epIn;
        final UsbEndpoint epOut;

        InterfaceMatch(String protocol, UsbInterface usbInterface, UsbInterface controlInterface,
                       UsbEndpoint epIn, UsbEndpoint epOut) {
            this.protocol = protocol;
            this.usbInterface = usbInterface;
            this.controlInterface = controlInterface;
            this.epIn = epIn;
            this.epOut = epOut;
        }
    }

    private static final class PermissionWaiter {
        private final CountDownLatch latch = new CountDownLatch(1);
        private volatile boolean granted = false;

        void complete(boolean isGranted) {
            this.granted = isGranted;
            this.latch.countDown();
        }

        boolean await(long timeoutMs) {
            try {
                this.latch.await(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            return this.granted;
        }
    }

    private static final class BridgeSession {
        final int deviceId;
        final String protocol;
        final int port;
        final ServerSocket serverSocket;
        final UsbDeviceConnection usbConn;
        final UsbInterface dataInterface;
        final UsbInterface controlInterface;
        final UsbEndpoint epIn;
        final UsbEndpoint epOut;
        final AtomicBoolean open = new AtomicBoolean(true);
        volatile Socket activeClient = null;

        BridgeSession(
                int deviceId,
                String protocol,
                int port,
                ServerSocket serverSocket,
                UsbDeviceConnection usbConn,
                UsbInterface dataInterface,
                UsbInterface controlInterface,
                UsbEndpoint epIn,
                UsbEndpoint epOut
        ) {
            this.deviceId = deviceId;
            this.protocol = protocol;
            this.port = port;
            this.serverSocket = serverSocket;
            this.usbConn = usbConn;
            this.dataInterface = dataInterface;
            this.controlInterface = controlInterface;
            this.epIn = epIn;
            this.epOut = epOut;
        }

        boolean isOpen() {
            return open.get() && !serverSocket.isClosed();
        }

        JSONObject toBridgeResponse() throws Exception {
            JSONObject o = new JSONObject();
            o.put("ok", true);
            o.put("device_id", deviceId);
            o.put("protocol", protocol);
            o.put("host", "127.0.0.1");
            o.put("port", port);
            o.put("adb_endpoint", "127.0.0.1:" + port);
            return o;
        }

        void start() {
            Thread t = new Thread(this::acceptLoop, "AgyUsbTunnel-" + port);
            t.setDaemon(true);
            t.start();
        }

        private void acceptLoop() {
            while (isOpen()) {
                try {
                    Socket client = serverSocket.accept();
                    if (!client.getInetAddress().isLoopbackAddress()) {
                        client.close();
                        continue;
                    }
                    client.setTcpNoDelay(true);
                    Socket prev = this.activeClient;
                    this.activeClient = client;
                    if (prev != null && !prev.isClosed()) {
                        try {
                            prev.close();
                        } catch (IOException ignored) {
                        }
                    }
                    runTunnelForClient(client);
                } catch (IOException e) {
                    if (isOpen()) {
                        Log.w(TAG, "Tunnel accept error on port " + port + ": " + e.getMessage());
                    }
                }
            }
        }

        private void runTunnelForClient(final Socket client) {
            final AtomicBoolean clientActive = new AtomicBoolean(true);
            Thread usbToTcp = new Thread(() -> pumpUsbToTcp(client, clientActive), "UsbIn-" + port);
            usbToTcp.setDaemon(true);
            usbToTcp.start();

            try {
                InputStream tcpIn = new BufferedInputStream(client.getInputStream(), 32768);
                if ("adb".equals(protocol)) {
                    pumpTcpToUsbAdb(tcpIn, clientActive);
                } else {
                    pumpTcpToUsbRaw(tcpIn, clientActive);
                }
            } catch (EOFException ignored) {
                // Normal client disconnect
            } catch (IOException e) {
                if (isOpen() && clientActive.get()) {
                    Log.d(TAG, "TCP->USB ended on port " + port + ": " + e.getMessage());
                }
            } finally {
                clientActive.set(false);
                try {
                    client.close();
                } catch (IOException ignored) {
                }
                try {
                    usbToTcp.join(700L);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
        }

        private void pumpTcpToUsbAdb(InputStream tcpIn, AtomicBoolean clientActive) throws IOException {
            byte[] header = new byte[24];
            byte[] empty = new byte[0];
            int maxPkt = Math.max(64, epOut.getMaxPacketSize());

            while (isOpen() && clientActive.get()) {
                readFully(tcpIn, header, 24);
                int cmd = readLeInt(header, 0);
                int dataLen = readLeInt(header, 12);
                int magic = readLeInt(header, 20);
                if ((cmd ^ -1) != magic) {
                    throw new IOException("Invalid ADB packet magic");
                }
                if (dataLen < 0 || dataLen > MAX_ADB_PAYLOAD_BYTES) {
                    throw new IOException("ADB payload length out of bounds: " + dataLen);
                }

                // 1) Send 24-byte ADB message header as its own USB bulk transfer
                int sentHdr = usbConn.bulkTransfer(epOut, header, 24, 5000);
                if (sentHdr != 24) {
                    throw new IOException("USB bulk OUT header transfer failed (" + sentHdr + ")");
                }

                // 2) Send ADB payload preserving USB packet boundaries + ZLP if exact multiple of maxPacketSize
                if (dataLen > 0) {
                    byte[] payload = new byte[dataLen];
                    readFully(tcpIn, payload, dataLen);
                    int off = 0;
                    while (off < dataLen) {
                        int chunk = Math.min(USB_BULK_CHUNK_BYTES, dataLen - off);
                        int n = usbConn.bulkTransfer(epOut, payload, off, chunk, 5000);
                        if (n <= 0) {
                            throw new IOException("USB bulk OUT payload transfer failed (" + n + ")");
                        }
                        off += n;
                    }
                    if ((dataLen % maxPkt) == 0) {
                        usbConn.bulkTransfer(epOut, empty, 0, 2000);
                    }
                }
            }
        }

        private void pumpTcpToUsbRaw(InputStream tcpIn, AtomicBoolean clientActive) throws IOException {
            byte[] buf = new byte[4096];
            while (isOpen() && clientActive.get()) {
                int r = tcpIn.read(buf);
                if (r < 0) {
                    break;
                }
                int off = 0;
                while (off < r) {
                    int chunk = Math.min(USB_BULK_CHUNK_BYTES, r - off);
                    int sent = usbConn.bulkTransfer(epOut, buf, off, chunk, 5000);
                    if (sent <= 0) {
                        throw new IOException("USB bulk OUT raw transfer failed (" + sent + ")");
                    }
                    off += sent;
                }
            }
        }

        private void pumpUsbToTcp(Socket client, AtomicBoolean clientActive) {
            byte[] buf = new byte[USB_BULK_CHUNK_BYTES];
            try {
                OutputStream tcpOut = new BufferedOutputStream(client.getOutputStream(), 32768);
                while (isOpen() && clientActive.get() && !client.isClosed()) {
                    int n = usbConn.bulkTransfer(epIn, buf, buf.length, 250);
                    if (n > 0) {
                        tcpOut.write(buf, 0, n);
                        tcpOut.flush();
                    }
                }
                tcpOut.flush();
            } catch (IOException ignored) {
            } finally {
                clientActive.set(false);
                try {
                    client.close();
                } catch (IOException ignored) {
                }
            }
        }

        void close() {
            if (!open.compareAndSet(true, false)) {
                return;
            }
            Socket c = this.activeClient;
            this.activeClient = null;
            if (c != null) {
                try {
                    c.close();
                } catch (IOException ignored) {
                }
            }
            try {
                serverSocket.close();
            } catch (IOException ignored) {
            }
            if (controlInterface != null) {
                try {
                    usbConn.releaseInterface(controlInterface);
                } catch (Throwable ignored) {
                }
            }
            try {
                usbConn.releaseInterface(dataInterface);
            } catch (Throwable ignored) {
            }
            try {
                usbConn.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private static final class HttpRequest {
        final String method;
        final String path;
        final Map<String, String> headers;
        final byte[] body;

        HttpRequest(String method, String path, Map<String, String> headers, byte[] body) {
            this.method = method;
            this.path = path;
            this.headers = headers;
            this.body = body;
        }
    }

    private static HttpRequest readHttpRequest(InputStream in) throws IOException {
        String requestLine = readAsciiLine(in, 2048);
        if (requestLine == null || requestLine.isEmpty()) {
            return null;
        }
        String[] parts = requestLine.split("\\s+");
        if (parts.length < 2) {
            return null;
        }
        String method = parts[0].toUpperCase(Locale.US);
        String rawTarget = parts[1];
        int q = rawTarget.indexOf('?');
        String path = q >= 0 ? rawTarget.substring(0, q) : rawTarget;

        Map<String, String> headers = new HashMap<>();
        int headerBytes = requestLine.length();
        while (true) {
            String line = readAsciiLine(in, 4096);
            if (line == null || line.isEmpty()) {
                break;
            }
            headerBytes += line.length();
            if (headerBytes > MAX_HTTP_HEADER_BYTES) {
                throw new IOException("HTTP headers too large");
            }
            int colon = line.indexOf(':');
            if (colon > 0) {
                String k = line.substring(0, colon).trim().toLowerCase(Locale.US);
                String v = line.substring(colon + 1).trim();
                headers.put(k, v);
            }
        }

        int contentLen = 0;
        String clStr = headers.get("content-length");
        if (clStr != null && !clStr.isEmpty()) {
            try {
                contentLen = Integer.parseInt(clStr);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        if (contentLen < 0 || contentLen > MAX_HTTP_BODY_BYTES) {
            throw new IOException("Invalid HTTP Content-Length: " + contentLen);
        }
        byte[] body = new byte[contentLen];
        if (contentLen > 0) {
            readFully(in, body, contentLen);
        }
        return new HttpRequest(method, path, headers, body);
    }

    private static String readAsciiLine(InputStream in, int maxLen) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(128);
        while (true) {
            int b;
            try {
                b = in.read();
            } catch (SocketTimeoutException e) {
                return bos.size() == 0 ? null : new String(bos.toByteArray(), StandardCharsets.US_ASCII);
            }
            if (b < 0) {
                return bos.size() == 0 ? null : new String(bos.toByteArray(), StandardCharsets.US_ASCII);
            }
            if (b == '\n') {
                break;
            }
            if (b != '\r') {
                if (bos.size() >= maxLen) {
                    throw new IOException("HTTP line exceeded max length");
                }
                bos.write(b);
            }
        }
        return new String(bos.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static JSONObject parseJsonBody(byte[] body) {
        if (body == null || body.length == 0) {
            return new JSONObject();
        }
        String raw = new String(body, StandardCharsets.UTF_8).trim();
        if (raw.isEmpty()) {
            return new JSONObject();
        }
        try {
            return new JSONObject(raw);
        } catch (Exception ignored) {
            return new JSONObject();
        }
    }

    private static JSONObject errorJson(String code, String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error", code);
            o.put("message", message);
        } catch (Exception ignored) {
        }
        return o;
    }

    private static void sendJson(OutputStream out, int status, JSONObject payload) throws IOException {
        String reason;
        switch (status) {
            case 200: reason = "OK"; break;
            case 400: reason = "Bad Request"; break;
            case 401: reason = "Unauthorized"; break;
            case 403: reason = "Forbidden"; break;
            case 404: reason = "Not Found"; break;
            case 409: reason = "Conflict"; break;
            case 422: reason = "Unprocessable Entity"; break;
            case 503: reason = "Service Unavailable"; break;
            default: reason = "Internal Server Error"; break;
        }
        byte[] body = (payload.toString() + "\n").getBytes(StandardCharsets.UTF_8);
        String hdr = "HTTP/1.1 " + status + " " + reason + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(body);
        out.flush();
    }

    private static void readFully(InputStream in, byte[] buf, int len) throws IOException {
        int off = 0;
        while (off < len) {
            int n = in.read(buf, off, len - off);
            if (n < 0) {
                throw new EOFException("Unexpected EOF after " + off + "/" + len + " bytes");
            }
            off += n;
        }
    }

    private static int readLeInt(byte[] b, int off) {
        return (b[off] & 0xFF)
                | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16)
                | ((b[off + 3] & 0xFF) << 24);
    }

    private static String generateRandomHexToken(int numBytes) {
        byte[] rnd = new byte[numBytes];
        new SecureRandom().nextBytes(rnd);
        StringBuilder sb = new StringBuilder(numBytes * 2);
        for (byte b : rnd) {
            sb.append(String.format(Locale.US, "%02x", b & 0xFF));
        }
        return sb.toString();
    }
}
