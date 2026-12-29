package com.a2studio.aurora;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.IOException;
import java.io.InputStream;

/** Game Shield: keeps the App Safety root-hiding hook active while games run. */
public final class Shield {
    public interface Progress {
        void onProgress(String message);
    }

    public static final class Status {
        public final String state;
        public final int pid;
        public final String raw;

        Status(String state, int pid, String raw) {
            this.state = state == null ? "off" : state;
            this.pid = pid;
            this.raw = raw == null ? "" : raw;
        }

        public boolean active() {
            return "active".equals(state);
        }
    }

    public static final String BASE = "/data/local/tmp/.a2root";
    public static final String STAGE_DIR = BASE + "/shield";
    public static final String SCRIPT = STAGE_DIR + "/gameshield.sh";
    private static final String VERSION = "a2shield-2";

    private Shield() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("a2root", Context.MODE_PRIVATE);
    }

    private static boolean filesPresent(AdbBridge adb) {
        try {
            String out = adb.shell("test -x " + STAGE_DIR + "/frida_injector && test -f " + STAGE_DIR
                    + "/rootbypass.js && test -x " + SCRIPT + " && echo SHIELD_OK", 10000);
            return out.contains("SHIELD_OK");
        } catch (Throwable t) {
            return false;
        }
    }

    private static void pushAsset(Context ctx, AdbBridge adb, String asset, String remote, int mode,
                                  String label, Progress cb) throws Exception {
        try (InputStream in = ctx.getAssets().open(asset)) {
            adb.push(in, remote, mode, label, msg -> {
                if (cb != null) cb.onProgress(msg);
            });
        }
    }

    /** Make sure the shield engine is staged on the headset. Needs ADB for the first push. */
    public static boolean stage(Context ctx, Progress cb) throws IOException {
        SharedPreferences sp = prefs(ctx);
        boolean marked = VERSION.equals(sp.getString("shield_version", ""));
        AdbBridge adb = AdbBridge.get(ctx);
        boolean adbReady = adb != null && adb.connected();
        if (!adbReady && adb != null && marked) {
            // Files were staged before. They may survive a disconnected ADB session.
            RootExec.Result chk = RootExec.run(ctx, "test -x " + STAGE_DIR + "/frida_injector && test -f "
                    + STAGE_DIR + "/rootbypass.js && test -x " + SCRIPT + " && echo SHIELD_OK", 8);
            if (chk.out.contains("SHIELD_OK")) return true;
        }
        if (!adbReady && adb != null && sp.getBoolean("wd_paired", false)) {
            try {
                if (cb != null) cb.onProgress("reconnecting ADB…");
                adb.connectAuto(2500);
                adbReady = adb.connected();
            } catch (Throwable ignored) {
            }
        }
        if (adb == null || !adb.connected()) {
            throw new IOException("Connect ADB on the Root tab to stage Game Shield the first time.");
        }
        if (marked && filesPresent(adb)) return true;
        if (cb != null) cb.onProgress("staging Game Shield engine…");
        try {
            adb.shell("mkdir -p " + STAGE_DIR, 15000);
        } catch (Throwable t) {
            throw new IOException("Could not create shield folder: " + t.getMessage());
        }
        try {
            pushAsset(ctx, adb, "stealth/frida_injector", STAGE_DIR + "/frida_injector", 33261, "frida_injector", cb);
            pushAsset(ctx, adb, "stealth/rootbypass.js", STAGE_DIR + "/rootbypass.js", 33188, "rootbypass.js", cb);
            pushAsset(ctx, adb, "stealth/gameshield.sh", SCRIPT, 33261, "gameshield.sh", cb);
            adb.shell("chmod 755 " + STAGE_DIR + "/frida_injector " + SCRIPT
                    + "; chmod 644 " + STAGE_DIR + "/rootbypass.js", 15000);
        } catch (Throwable t) {
            throw new IOException("Shield staging failed: " + t.getMessage());
        }
        sp.edit().putString("shield_version", VERSION).apply();
        LogBus.ok("shield", "Game Shield engine staged in " + STAGE_DIR);
        return true;
    }

    /** Start (or refresh) the background root watcher that injects rootbypass.js into App Safety. */
    public static void arm(Context ctx, Progress cb) throws IOException {
        RootExec.Result pre = RootExec.run(ctx, "id -u", 8);
        if (pre.code != 0 || !pre.out.contains("0")) {
            if (!RootExec.isRootActive(ctx)) {
                throw new IOException("Acquire temporary root first, then arm Game Shield.");
            }
        }
        stage(ctx, cb);
        if (cb != null) cb.onProgress("arming watcher…");
        String cmd = "sh " + SCRIPT + " stop >/dev/null 2>&1; "
                + "rm -f " + BASE + "/shield.on " + BASE + "/shield.status 2>/dev/null; "
                + "cd " + BASE + " && (setsid nohup sh " + SCRIPT + " watch </dev/null >/dev/null 2>&1 &); "
                + "sleep 1; cat " + BASE + "/shield.status 2>/dev/null; cat " + BASE + "/shield.log 2>/dev/null | tail -n 2; true";
        RootExec.Result res = RootExec.run(ctx, cmd, 25);
        if (res.code == 127 || res.out.contains("Root is not active")) {
            throw new IOException("Acquire temporary root first, then arm Game Shield.");
        }
        LogBus.cmd("shield", "watcher start requested");
        if (!res.out.trim().isEmpty()) LogBus.i("shield", Ui.trim(res.out, 260));
    }

    public static Status status(Context ctx) {
        if (!RootExec.isRootActive(ctx)) return new Status("off", -1, "");
        RootExec.Result res = RootExec.run(ctx, "cat " + BASE + "/shield.status 2>/dev/null; echo", 8);
        String out = res.out == null ? "" : res.out;
        String line = "";
        for (String part : out.split("\\r?\\n")) {
            String t = part.trim();
            if (!t.isEmpty() && !t.startsWith("adb:") && !t.startsWith("Root is not active")
                    && !t.startsWith("cat:")) {
                line = t;
                break;
            }
        }
        if (line.isEmpty() || line.equals("off")) return new Status("off", -1, line);
        if (line.startsWith("active")) {
            int pid = -1;
            String[] parts = line.split("\\s+");
            if (parts.length >= 2) {
                try {
                    pid = Integer.parseInt(parts[1]);
                } catch (Throwable ignored) {
                }
            }
            return new Status("active", pid, line);
        }
        if (line.startsWith("busy")) return new Status("busy", -1, line);
        if (line.startsWith("waiting")) return new Status("waiting", -1, line);
        if (line.startsWith("error")) return new Status("error", -1, line);
        return new Status("off", -1, line);
    }

    /** Arm the watcher and wait until rootbypass.js reports active in App Safety. */
    public static Status ensureArmed(Context ctx, Progress cb) throws IOException {
        Status st = status(ctx);
        // Old watchers reported active without the hooks=1 proof marker.
        if (!st.active() || !st.raw.contains("hooks=1")) {
            arm(ctx, cb);
            long deadline = System.currentTimeMillis() + 30000L;
            while (System.currentTimeMillis() < deadline) {
                try {
                    Thread.sleep(900);
                } catch (InterruptedException e) {
                    throw new IOException("Interrupted while arming shield");
                }
                st = status(ctx);
                if (st.active()) return st;
                if ("error".equals(st.state)) {
                    throw new IOException("App Safety injection failed: " + st.raw + ". See Console.");
                }
                if (cb != null && !st.raw.isEmpty()) cb.onProgress(st.raw);
            }
            throw new IOException("Shield did not become active in 30 s. Tap Arm again or check Console.");
        }
        return st;
    }

    public static void stop(Context ctx) {
        RootExec.Result res = RootExec.run(ctx, "sh " + SCRIPT + " stop; pkill -x frida_injector 2>/dev/null; true", 15);
        LogBus.i("shield", "stop requested" + (res.out.trim().isEmpty() ? "" : " · " + Ui.trim(res.out, 120)));
    }

    public static String launch(Context ctx, String pkg, boolean withShield, Progress cb) throws IOException {
        if (!Ksu.validPackage(pkg)) throw new IOException("Invalid package name");
        if (withShield) {
            ensureArmed(ctx, cb);
        } else {
            stage(ctx, cb);
        }
        if (cb != null) cb.onProgress("launching " + pkg + "…");
        RootExec.Result res = RootExec.run(ctx, "sh " + SCRIPT + " launch " + pkg, 35);
        String out = res.out == null ? "" : res.out.trim();
        if (res.code == 127 || out.contains("Root is not active")) {
            throw new IOException("Root is not active. Acquire root first.");
        }
        if (!out.isEmpty()) LogBus.i("launch", Ui.trim(out, 220));
        if (out.contains("Launch failed") || out.contains("launch failed")) {
            throw new IOException(out);
        }
        return out;
    }
}
