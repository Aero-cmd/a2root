package com.a2studio.aeroroot;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbStream;

/** Wireless ADB bridge built on libadb. Reuses the RioRoot ADB identity asset. */
public final class AdbBridge extends AbsAdbConnectionManager {
    public interface Progress {
        void onProgress(String message);
    }

    private static final String SERVICE_TLS_CONNECT = "_adb-tls-connect._tcp";
    private static final String SERVICE_ADB = "_adb._tcp";

    private static AdbBridge shared;

    private final Context ctx;
    private final PrivateKey key;
    private final Certificate cert;
    private final NsdManager nsd;
    private volatile int lastPort = -1;

    public static synchronized AdbBridge get(Context context) {
        if (shared == null) {
            try {
                shared = new AdbBridge(context);
            } catch (Throwable t) {
                LogBus.err("adb", "libadb init failed: " + t);
                return null;
            }
        }
        return shared;
    }

    private AdbBridge(Context context) throws Exception {
        ctx = context.getApplicationContext();
        nsd = (NsdManager) ctx.getSystemService(Context.NSD_SERVICE);
        KeyStore store = KeyStore.getInstance("PKCS12");
        InputStream in = ctx.getAssets().open("adb_identity.p12");
        try {
            store.load(in, "riroot".toCharArray());
        } finally {
            in.close();
        }
        key = (PrivateKey) store.getKey("adbkey", "riroot".toCharArray());
        cert = store.getCertificate("adbkey");
        if (key == null || cert == null) {
            throw new IllegalStateException("ADB identity missing from asset");
        }
        setApi(Build.VERSION.SDK_INT);
        setTimeout(8, TimeUnit.SECONDS);
    }

    @Override
    protected PrivateKey getPrivateKey() {
        return key;
    }

    @Override
    protected Certificate getCertificate() {
        return cert;
    }

    @Override
    protected String getDeviceName() {
        return "AEROROOT";
    }

    public boolean pairLocal(int port, String code) throws Exception {
        return pair("127.0.0.1", port, code);
    }

    /** Port of the current or last good connection, or -1 if unknown. */
    public int lastPort() {
        return lastPort;
    }

    public synchronized boolean connectLocal(int port) throws Exception {
        disconnectSafe();
        try {
            if (tryConnect("127.0.0.1", port)) return true;
            Thread.sleep(500);
            return tryConnect("127.0.0.1", port);
        } catch (Exception e) {
            LogBus.warn("adb", "connect " + port + ": " + e.getMessage());
            return false;
        }
    }

    /**
     * Find the wireless debugging connect port by mDNS discovery and connect.
     * Tries several discovery rounds because NsdManager often needs more than one try.
     */
    public synchronized boolean connectAuto(long timeoutMs) throws Exception {
        long total = Math.max(4000L, timeoutMs);
        long deadline = System.currentTimeMillis() + total;
        WifiManager.MulticastLock lock = acquireMulticast();
        try {
            disconnectSafe();
            int round = 0;
            while (System.currentTimeMillis() < deadline) {
                if (connected()) return true;
                long left = deadline - System.currentTimeMillis();
                if (left <= 0) break;
                String type = (round % 2 == 0) ? SERVICE_TLS_CONNECT : SERVICE_ADB;
                int port = discoverPort(type, Math.min(left, 4500L));
                if (port > 0) {
                    LogBus.i("adb", "discovered " + type + " port " + port);
                    try {
                        if (tryConnect("127.0.0.1", port)) return true;
                    } catch (Exception e) {
                        LogBus.warn("adb", "discovered port " + port + ": " + e.getMessage());
                    }
                } else {
                    LogBus.warn("adb", "no " + type + " service found (round " + (round + 1) + ")");
                }
                round++;
                long pause = deadline - System.currentTimeMillis();
                if (pause > 0) Thread.sleep(Math.min(300L, pause));
            }
        } finally {
            releaseMulticast(lock);
        }
        int saved = savedPort();
        if (saved > 0 && saved != lastPort) {
            try {
                if (tryConnect("127.0.0.1", saved)) return true;
            } catch (Exception e) {
                LogBus.warn("adb", "saved port " + saved + ": " + e.getMessage());
            }
        }
        return connected();
    }

    private boolean tryConnect(String host, int port) throws Exception {
        if (connected()) return true;
        disconnectSafe();
        boolean ok = connect(host, port);
        if (!ok && connected()) ok = true;
        if (ok) {
            lastPort = port;
            LogBus.i("adb", "connected to " + host + ":" + port);
        }
        return ok;
    }

    private int savedPort() {
        try {
            SharedPreferences sp = ctx.getSharedPreferences("aeroroot", Context.MODE_PRIVATE);
            return Integer.parseInt(sp.getString("adb_port", "-1").trim());
        } catch (Throwable ignored) {
            return -1;
        }
    }

    private WifiManager.MulticastLock acquireMulticast() {
        try {
            WifiManager wm = (WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            if (wm == null) return null;
            WifiManager.MulticastLock lock = wm.createMulticastLock("aeroroot-adb");
            lock.setReferenceCounted(false);
            lock.acquire();
            return lock;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void releaseMulticast(WifiManager.MulticastLock lock) {
        if (lock == null) return;
        try {
            lock.release();
        } catch (Throwable ignored) {
        }
    }

    /** One mDNS discovery round. Returns the resolved port, or -1. */
    private int discoverPort(String serviceType, long timeoutMs) throws InterruptedException {
        if (nsd == null || timeoutMs <= 0) return -1;
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicInteger found = new AtomicInteger(-1);
        final AtomicBoolean failedStart = new AtomicBoolean(false);
        final NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override
            public void onDiscoveryStarted(String type) {
            }

            @Override
            public void onStartDiscoveryFailed(String type, int errorCode) {
                failedStart.set(true);
                done.countDown();
            }

            @Override
            public void onDiscoveryStopped(String type) {
            }

            @Override
            public void onStopDiscoveryFailed(String type, int errorCode) {
            }

            @Override
            public void onServiceFound(NsdServiceInfo info) {
                resolvePort(info, found, done, 0);
            }

            @Override
            public void onServiceLost(NsdServiceInfo info) {
            }
        };
        try {
            nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener);
        } catch (Throwable t) {
            LogBus.warn("adb", "discovery start: " + t.getMessage());
            return -1;
        }
        try {
            done.await(timeoutMs, TimeUnit.MILLISECONDS);
        } finally {
            try {
                nsd.stopServiceDiscovery(listener);
            } catch (Throwable ignored) {
            }
        }
        if (failedStart.get()) return -1;
        return found.get();
    }

    /** Resolve a found service, with short retries because resolve often fails on Quest. */
    private void resolvePort(final NsdServiceInfo info, final AtomicInteger found,
                             final CountDownLatch done, final int attempt) {
        if (nsd == null || found.get() > 0) return;
        try {
            nsd.resolveService(info, new NsdManager.ResolveListener() {
                @Override
                public void onResolveFailed(NsdServiceInfo serviceInfo, int errorCode) {
                    if (attempt >= 2 || found.get() > 0) return;
                    new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                            () -> resolvePort(info, found, done, attempt + 1), 200L);
                }

                @Override
                public void onServiceResolved(NsdServiceInfo serviceInfo) {
                    if (serviceInfo == null) return;
                    int port = serviceInfo.getPort();
                    if (port > 0 && found.compareAndSet(-1, port)) done.countDown();
                }
            });
        } catch (Throwable ignored) {
        }
    }

    public boolean connected() {
        try {
            return isConnected();
        } catch (Throwable t) {
            return false;
        }
    }

    public synchronized void disconnectSafe() {
        try {
            disconnect();
        } catch (Throwable t) {
            LogBus.warn("adb", "disconnect: " + t.getMessage());
        }
    }

    /** Reconnect on the last known port, or by discovery. */
    private boolean reconnectQuietly() {
        try {
            disconnectSafe();
            int port = lastPort > 0 ? lastPort : savedPort();
            if (port > 0 && tryConnect("127.0.0.1", port)) return true;
            return connectAuto(8000);
        } catch (Throwable t) {
            LogBus.warn("adb", "reconnect: " + t.getMessage());
            return false;
        }
    }

    /** Open a shell stream, collect output until it closes or the timeout expires. */
    public String shell(String command, long timeoutMs) throws Exception {
        try {
            return shellOnce(command, timeoutMs);
        } catch (Exception e) {
            String m = e.getMessage();
            if (m == null || !m.contains("Not connected to ADB")) throw e;
            LogBus.warn("adb", "shell lost connection; reconnecting");
            if (!reconnectQuietly()) throw e;
            return shellOnce(command, timeoutMs);
        }
    }

    private String shellOnce(String command, long timeoutMs) throws Exception {
        final AdbStream stream = openStream("shell:" + command);
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final Exception[] readError = new Exception[1];
        Thread reader = new Thread(() -> {
            byte[] buf = new byte[32768];
            try {
                while (true) {
                    int n = stream.read(buf, 0, buf.length);
                    if (n < 0) break;
                    if (n == 0) {
                        if (stream.isClosed()) break;
                        Thread.sleep(8);
                        continue;
                    }
                    synchronized (out) {
                        out.write(buf, 0, n);
                    }
                }
            } catch (Exception e) {
                if (!stream.isClosed()) readError[0] = e;
            }
        }, "aurora-adb-shell");
        reader.setDaemon(true);
        reader.start();

        long deadline = System.currentTimeMillis() + Math.max(1000L, timeoutMs);
        while (reader.isAlive()) {
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) break;
            reader.join(Math.min(150L, left));
        }
        boolean timedOut = reader.isAlive();
        try {
            stream.close();
        } catch (Throwable ignored) {
        }
        if (timedOut) reader.join(700);

        String text;
        synchronized (out) {
            text = new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
        if (timedOut) {
            String prefix = text.trim().isEmpty() ? "" : text.trim() + "\n";
            throw new IOException(prefix + "ADB shell timed out after " + timeoutMs + " ms");
        }
        if (readError[0] != null && text.isEmpty()) throw readError[0];
        return text;
    }

    /** Push one stream with the ADB sync protocol. mode is a decimal file mode. */
    public void push(InputStream in, String remotePath, int mode, String label, Progress cb) throws Exception {
        final AdbStream stream = openStream("sync:");
        try {
            String spec = remotePath + "," + mode;
            byte[] specBytes = spec.getBytes(StandardCharsets.UTF_8);
            ByteBuffer send = ByteBuffer.allocate(specBytes.length + 8).order(ByteOrder.LITTLE_ENDIAN);
            send.put("SEND".getBytes(StandardCharsets.US_ASCII)).putInt(specBytes.length).put(specBytes);
            byte[] sendBytes = send.array();
            stream.write(sendBytes, 0, sendBytes.length);

            byte[] buf = new byte[65536];
            long sent = 0;
            long lastReport = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                ByteBuffer data = ByteBuffer.allocate(n + 8).order(ByteOrder.LITTLE_ENDIAN);
                data.put("DATA".getBytes(StandardCharsets.US_ASCII)).putInt(n).put(buf, 0, n);
                byte[] packet = data.array();
                stream.write(packet, 0, packet.length);
                sent += n;
                if (cb != null && sent - lastReport >= 4L * 1024L * 1024L) {
                    cb.onProgress((label == null ? "pushing" : label) + " " + (sent / 1048576L) + " MB");
                    lastReport = sent;
                }
            }
            byte[] done = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    .put("DONE".getBytes(StandardCharsets.US_ASCII))
                    .putInt((int) (System.currentTimeMillis() / 1000L)).array();
            stream.write(done, 0, 8);
            stream.flush();

            byte[] hdr = new byte[8];
            int got = 0;
            long waitStart = System.currentTimeMillis();
            while (got < 8) {
                int r = stream.read(hdr, got, 8 - got);
                if (r > 0) {
                    got += r;
                    waitStart = System.currentTimeMillis();
                } else {
                    if (stream.isClosed()) break;
                    if (System.currentTimeMillis() - waitStart > 30000L) {
                        throw new IOException("sync reply timed out for " + remotePath);
                    }
                    Thread.sleep(10);
                }
            }
            if (got < 8) throw new IOException("sync stream closed before reply for " + remotePath);
            String tag = new String(hdr, 0, 4, StandardCharsets.US_ASCII);
            if ("OKAY".equals(tag)) {
                if (cb != null && label != null) {
                    cb.onProgress(label + " " + (sent / 1024L) + " KB sent");
                }
                return;
            }
            int len = ByteBuffer.wrap(hdr, 4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
            if (len < 0) len = 0;
            if (len > 4096) len = 4096;
            byte[] msg = new byte[len];
            int mg = 0;
            while (mg < len) {
                int r = stream.read(msg, mg, len - mg);
                if (r > 0) mg += r;
                else {
                    if (stream.isClosed()) break;
                    Thread.sleep(10);
                }
            }
            throw new IOException("adb push failed for " + remotePath + ": "
                    + new String(msg, 0, mg, StandardCharsets.UTF_8).trim());
        } finally {
            try {
                stream.close();
            } catch (Throwable ignored) {
            }
        }
    }
}
