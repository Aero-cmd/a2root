package com.a2studio.aeroroot;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Runs root commands either through KernelSU su, temporary su, or the ADB bridge. */
public final class RootExec {
    public static final class Result {
        public final int code;
        public final String out;

        Result(int code, String out) {
            this.code = code;
            this.out = out == null ? "" : out;
        }
    }

    /** KernelSU redirects these paths to its su client. They can work even as a missing file. */
    private static final String[] KSU_SU_PATHS = {"/system/bin/su", "/system/xbin/su"};
    private static final String TEMP_SU_PATH = "/data/local/tmp/su";
    private static final long ROUTE_TTL_MS = 10000L;
    private static final long ROOT_GRACE_MS = 25000L;
    private static volatile String route = null;
    private static volatile long routeAt = 0L;
    private static volatile long lastGoodAt = 0L;
    private static volatile int failCount = 0;
    private static volatile String lastEnforce = "";

    private RootExec() {
    }

    private static boolean tempSuExists() {
        return new File(TEMP_SU_PATH).exists();
    }

    public static void invalidate() {
        route = null;
        routeAt = 0L;
        lastGoodAt = 0L;
        failCount = 0;
        lastEnforce = "";
    }

    public static String lastEnforce() {
        return lastEnforce;
    }

    public static String currentRoute() {
        return route;
    }

    public static String routeLabel(String r) {
        if ("su".equals(r)) return "direct su";
        if ("temp".equals(r)) return "temporary su";
        if ("adb".equals(r)) return "ADB bridge";
        return "none";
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

    /**
     * Run through KernelSU su. Both paths are tried even when the file does not
     * exist, because KernelSU redirects the exec to /data/adb/ksu/bin/su.
     */
    private static Result runKernelSu(String cmd, int timeoutSec) {
        Result last = new Result(127, "KernelSU su binary not found");
        for (String su : KSU_SU_PATHS) {
            Result r = runWith(su, cmd, timeoutSec);
            last = r;
            boolean cannotRun = r.code == -1 && r.out.startsWith("Cannot run ");
            if (cannotRun) continue;
            return r;
        }
        return last;
    }

    private static Result runTemp(String cmd, int timeoutSec) {
        if (!tempSuExists()) return new Result(127, "temporary su binary not found");
        return runWith(TEMP_SU_PATH, cmd, timeoutSec);
    }

    private static String shellQuote(String cmd) {
        return "'" + cmd.replace("'", "'\\''") + "'";
    }

    private static Result runAdbRaw(AdbBridge adb, String cmd, int timeoutSec) {
        String q = shellQuote(cmd);
        String wrapped = "if [ -x /system/bin/su ]; then /system/bin/su -c " + q
                + "; elif /system/bin/su -c true >/dev/null 2>&1; then /system/bin/su -c " + q
                + "; elif [ -x /system/xbin/su ]; then /system/xbin/su -c " + q
                + "; elif /system/xbin/su -c true >/dev/null 2>&1; then /system/xbin/su -c " + q
                + "; elif [ -x " + TEMP_SU_PATH + " ]; then " + TEMP_SU_PATH + " -c " + q
                + "; else echo 'su binary not found'; exit 127; fi";
        try {
            String out = adb.shell(wrapped, Math.max(2000L, timeoutSec * 1000L));
            return new Result(0, out);
        } catch (Throwable t) {
            return new Result(-1, "adb: " + t.getMessage());
        }
    }

    private static Result runAdb(Context ctx, String cmd, int timeoutSec) {
        AdbBridge adb = AdbBridge.get(ctx);
        if (adb == null || !adb.connected()) return new Result(127, "ADB is not connected");
        return runAdbRaw(adb, cmd, timeoutSec);
    }

    /** Try the command through ADB after the cached su route failed. */
    private static Result adbFallback(Context ctx, String cmd, int timeoutSec, Result original) {
        AdbBridge adb = AdbBridge.get(ctx);
        if (adb == null || !adb.connected()) return original;
        Result viaAdb = runAdbRaw(adb, cmd, timeoutSec);
        if (viaAdb.code == 0) {
            route = "adb";
            routeAt = System.currentTimeMillis();
            if (lastGoodAt == 0L) lastGoodAt = routeAt;
        }
        return viaAdb;
    }

    private static boolean looksLikeUid0(String out) {
        if (out == null) return false;
        return out.contains("uid=0") || out.contains("uid=0(");
    }

    /**
     * Probe for a working root route. KernelSU su sets route "su". The Mochi
     * userspace su sets route "temp" and does not count as KernelSU root.
     * The ADB bridge is the fallback.
     */
    public static synchronized boolean probe(Context ctx, boolean force) {
        long now = System.currentTimeMillis();
        if (!force && route != null && now - routeAt < ROUTE_TTL_MS) {
            return true;
        }
        String prevRoute = route;
        Result direct = runKernelSu("id; getenforce", 4);
        boolean transientFail = direct.code == -1 || direct.out.trim().isEmpty();
        if (force && !looksLikeUid0(direct.out) && transientFail) {
            try {
                Thread.sleep(300L);
            } catch (InterruptedException ignored) {
            }
            direct = runKernelSu("id; getenforce", 5);
        }
        if (looksLikeUid0(direct.out)) {
            route = "su";
            routeAt = System.currentTimeMillis();
            lastGoodAt = routeAt;
            failCount = 0;
            lastEnforce = parseEnforce(direct.out);
            return true;
        }
        Result temp = runTemp("id; getenforce", 4);
        if (looksLikeUid0(temp.out)) {
            route = "temp";
            routeAt = System.currentTimeMillis();
            lastGoodAt = routeAt;
            failCount = 0;
            lastEnforce = parseEnforce(temp.out);
            return true;
        }
        AdbBridge adb = AdbBridge.get(ctx);
        if (adb != null && adb.connected()) {
            Result viaAdb = runAdbRaw(adb, "id; getenforce", 8);
            if (looksLikeUid0(viaAdb.out)) {
                route = "adb";
                routeAt = System.currentTimeMillis();
                lastGoodAt = routeAt;
                failCount = 0;
                lastEnforce = parseEnforce(viaAdb.out);
                return true;
            }
        }
        // Keep the previous working route briefly during a transient failure.
        boolean keepPrev = prevRoute != null && lastGoodAt > 0
                && now - lastGoodAt < ROOT_GRACE_MS
                && (!"temp".equals(prevRoute) || tempSuExists());
        if (keepPrev) {
            failCount++;
            routeAt = System.currentTimeMillis();
            if (failCount == 1) {
                LogBus.warn("root", "root probe missed; keeping last root state for up to 25 s");
            }
            return true;
        }
        route = null;
        routeAt = System.currentTimeMillis();
        lastGoodAt = 0L;
        failCount = 0;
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
        if (r == null || System.currentTimeMillis() - routeAt > ROUTE_TTL_MS) {
            probe(ctx, false);
            r = route;
        }
        if ("su".equals(r)) {
            Result res = runKernelSu(cmd, timeoutSec);
            boolean routeFailed = (res.code == 127 && res.out.contains("su binary not found"))
                    || (res.code == -1 && res.out.startsWith("Cannot run "))
                    || (res.code == -1 && res.out.contains("timed out"));
            if (!routeFailed) return res;
            // Drop only the cached route here; keep lastGoodAt so the grace
            // window in probe() still covers this transient failure.
            route = null;
            routeAt = 0L;
            return adbFallback(ctx, cmd, timeoutSec, res);
        }
        if ("temp".equals(r)) {
            Result res = runTemp(cmd, timeoutSec);
            boolean routeFailed = (res.code == 127 && res.out.contains("temporary su binary not found"))
                    || (res.code == -1 && res.out.contains("timed out"));
            if (!routeFailed) return res;
            route = null;
            routeAt = 0L;
            return adbFallback(ctx, cmd, timeoutSec, res);
        }
        if ("adb".equals(r)) return runAdb(ctx, cmd, timeoutSec);
        return new Result(127, "Root is not active. Acquire root first.");
    }
}
