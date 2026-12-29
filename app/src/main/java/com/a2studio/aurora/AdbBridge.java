package com.a2studio.aurora;

import android.content.Context;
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
import java.util.concurrent.TimeUnit;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbStream;

/** Wireless ADB bridge built on libadb. Reuses the RioRoot ADB identity asset. */
public final class AdbBridge extends AbsAdbConnectionManager {
    public interface Progress {
        void onProgress(String message);
    }

    private static AdbBridge shared;

    private final Context ctx;
    private final PrivateKey key;
    private final Certificate cert;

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
        setTimeout(15, TimeUnit.SECONDS);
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
        return "A2ROOT";
    }

    public boolean pairLocal(int port, String code) throws Exception {
        return pair("127.0.0.1", port, code);
    }

    public boolean connectLocal(int port) throws Exception {
        return connect("127.0.0.1", port);
    }

    public boolean connectAuto(long timeoutMs) throws Exception {
        return connectTls(ctx, timeoutMs);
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

    /** Open a shell stream, collect output until it closes or the timeout expires. */
    public String shell(String command, long timeoutMs) throws Exception {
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
