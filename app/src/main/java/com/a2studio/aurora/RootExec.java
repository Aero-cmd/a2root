package com.a2studio.aurora;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Runs root commands either through direct su or through the ADB bridge. */
public final class RootExec {
    public static final class Result {
        public final int code;
        public final String out;

        Result(int code, String out) {
            this.code = code;
            this.out = out == null ? "" : out;
        }

        public boolean ok() {
            return code == 0;
        }
    }

    private static final String[] SU_PATHS = {"/system/bin/su", "/system/xbin/su", "/data/local/tmp/su"};
    private static volatile String route = null;
    private static volatile long routeAt = 0L;
    private static volatile String lastEnforce = "";

    private RootExec() {
    }

    public static String directSuBinary() {
        for (String p : SU_PATHS) {
            if (new java.io.File(p).exists()) return p;
        }
        return null;
    }

    public static void invalidate() {
        route = null;
        routeAt = 0L;
        lastEnforce = "";
    }

    public static String lastEnforce() {
        return lastEnforce;
    }

    public static String currentRoute() {
        return route;
    }

    private static Result runWith(String su, String cmd, int timeoutSec) {
        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(su, "-c", cmd);
            pb.redirectErrorStream(true);
            p = pb.start();
            try {
                p.getOutputStream().close();
            } catch (Throwable ignored) {
            }
            final Process proc = p;
            final InputStream ins = proc.getInputStream();
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            Thread reader = new Thread(() -> {
                byte[] buf = new byte[4096];
                try {
                    int n;
                    while ((n = ins.read(buf)) > 0) {
                        synchronized (out) {
                            out.write(buf, 0, n);
                        }
                    }
                } catch (Throwable ignored) {
                }
            }, "aurora-su-reader");
            reader.setDaemon(true);
            reader.start();
            boolean finished = proc.waitFor(Math.max(1, timeoutSec), TimeUnit.SECONDS);
            if (!finished) {
                proc.destroyForcibly();
                reader.join(500);
                return new Result(-1, "su command timed out after " + timeoutSec + "s (root not granted?)");
            }
            reader.join(600);
            String text;
            synchronized (out) {
                text = new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
            return new Result(proc.exitValue(), text);
        } catch (Throwable t) {
            if (p != null) p.destroyForcibly();
            return new Result(-1, "Cannot run " + su + ": " + t.getMessage());
        }
    }

    public static Result runDirect(String cmd, int timeoutSec) {
        String su = directSuBinary();
        if (su == null) return new Result(127, "su binary not found");
        return runWith(su, cmd, timeoutSec);
    }

    private static String shellQuote(String cmd) {
        return "'" + cmd.replace("'", "'\\''") + "'";
    }

    private static Result runAdbRaw(AdbBridge adb, String cmd, int timeoutSec) {
        String q = shellQuote(cmd);
        String wrapped = "if [ -x /system/bin/su ]; then /system/bin/su -c " + q
                + " || { if [ -x /data/local/tmp/su ]; then /data/local/tmp/su -c " + q + "; else exit 1; fi; } "
                + "; elif [ -x /system/xbin/su ]; then /system/xbin/su -c " + q
                + "; elif [ -x /data/local/tmp/su ]; then /data/local/tmp/su -c " + q
                + "; else echo 'su binary not found'; exit 127; fi";
        try {
            String out = adb.shell(wrapped, Math.max(2000L, timeoutSec * 1000L));
            return new Result(0, out);
        } catch (Throwable t) {
            return new Result(-1, "adb: " + t.getMessage());
        }
    }

    public static Result runAdb(Context ctx, String cmd, int timeoutSec) {
        AdbBridge adb = AdbBridge.get(ctx);
        if (adb == null || !adb.connected()) return new Result(127, "ADB is not connected");
        return runAdbRaw(adb, cmd, timeoutSec);
    }

    /**
     * Probe for a working root route. Direct su is preferred; the ADB bridge is
     * the fallback used before A2ROOT itself has been granted superuser.
     */
    public static synchronized boolean probe(Context ctx, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && route != null && now - routeAt < 10000L) {
            return true;
        }
        int timeout = 4;
        Result direct = runDirect("id; getenforce", timeout);
        String dout = direct.out;
        if (dout.contains("uid=0")) {
            route = "su";
            routeAt = now;
            lastEnforce = parseEnforce(dout);
            return true;
        }
        AdbBridge adb = AdbBridge.get(ctx);
        if (adb != null && adb.connected()) {
            Result viaAdb = runAdbRaw(adb, "id; getenforce", 8);
            if (viaAdb.out.contains("uid=0")) {
                route = "adb";
                routeAt = now;
                lastEnforce = parseEnforce(viaAdb.out);
                return true;
            }
        }
        route = null;
        routeAt = now;
        lastEnforce = "";
        return false;
    }

    public static boolean isRootActive(Context ctx) {
        return probe(ctx, false);
    }

    private static String parseEnforce(String output) {
        if (output == null) return "";
        if (output.contains("Enforcing")) return "Enforcing";
        if (output.contains("Permissive")) return "Permissive";
        if (output.contains("Disabled")) return "Disabled";
        return "";
    }

    /** Run a command as root. Uses the cached route; falls back to ADB when possible. */
    public static Result run(Context ctx, String cmd, int timeoutSec) {
        String r = route;
        if (r == null || System.currentTimeMillis() - routeAt > 10000L) {
            probe(ctx, false);
            r = route;
        }
        if ("su".equals(r)) {
            Result res = runDirect(cmd, timeoutSec);
            boolean routeFailed = res.code == 127 && res.out.contains("su binary not found");
            boolean timedOut = res.code == -1 && res.out.contains("timed out");
            boolean startFailed = res.code == -1 && res.out.startsWith("Cannot run ");
            if (!routeFailed && !timedOut && !startFailed) return res;
            invalidate();
            AdbBridge adb = AdbBridge.get(ctx);
            if (adb != null && adb.connected()) {
                Result viaAdb = runAdbRaw(adb, cmd, timeoutSec);
                if (viaAdb.code == 0) {
                    route = "adb";
                    routeAt = System.currentTimeMillis();
                }
                return viaAdb;
            }
            return res;
        }
        if ("adb".equals(r)) return runAdb(ctx, cmd, timeoutSec);
        return new Result(127, "Root is not active. Acquire root first.");
    }
}
