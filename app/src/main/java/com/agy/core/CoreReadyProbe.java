package com.agy.core;

import com.agy.util.ProcessUtils;

import java.net.InetSocketAddress;
import java.net.Socket;

/** One-shot TCP probe of the core's loopback port. */
public final class CoreReadyProbe {

    public static final long READY_TIMEOUT_MS = 45000;
    /** Re-probe gap while the core boots; the port usually answers within ~1s. */
    private static final long RETRY_SLEEP_MS = 60;

    private CoreReadyProbe() {
    }

    public static boolean isPortOpen(int port, int connectTimeoutMs) {
        Socket socket = null;
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress("127.0.0.1", port), connectTimeoutMs);
            return true;
        } catch (Exception notOpen) {
            return false;
        } finally {
            if (socket != null) {
                try {
                    socket.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    public static boolean probeOnce(int port) {
        if (isPortOpen(port, 200)) {
            return true;
        }
        ProcessUtils.sleep(RETRY_SLEEP_MS);
        return false;
    }
}
