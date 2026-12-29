package com.a2studio.aurora;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.IOException;
import java.io.InputStream;

/** Charging rainbow for the Quest 2 side RGB LEDs. */
public final class ChargingLight {
    public interface Progress {
        void onProgress(String message);
    }

    public static final class Status {
        public final String state;
        public final String raw;

        Status(String state, String raw) {
            this.state = state == null ? "off" : state;
            this.raw = raw == null ? "" : raw;
        }

        public boolean active() {
            return "active".equals(state) || "waiting".equals(state);
        }

        public boolean error() {
            return "error".equals(state);
        }
    }

    public static final String BASE = Shield.BASE;
    public static final String SCRIPT = BASE + "/rainbowled.sh";
    public static final String STATUS = BASE + "/light.status";
    private static final String VERSION = "rainbow-1";

    private ChargingLight() {
    }

    private static boolean scriptPresent(Context ctx) {
        RootExec.Result chk = RootExec.run(ctx, "test -x " + SCRIPT + " && echo RAINBOW_OK", 8);
        return chk.code == 0 && chk.out.contains("RAINBOW_OK");
    }

    public static boolean stage(Context ctx, Progress cb) throws IOException {
        SharedPreferences sp = ctx.getSharedPreferences("a2root", Context.MODE_PRIVATE);
        boolean marked = VERSION.equals(sp.getString("light_version", ""));
        if (marked && scriptPresent(ctx)) return true;
        if (scriptPresent(ctx)) {
            sp.edit().putString("light_version", VERSION).apply();
            return true;
        }
        AdbBridge adb = AdbBridge.get(ctx);
        boolean adbReady = adb != null && adb.connected();
        if (!adbReady && adb != null && sp.getBoolean("wd_paired", false)) {
            try {
                if (cb != null) cb.onProgress("reconnecting ADB…");
                adb.connectAuto(2500);
                adbReady = adb.connected();
            } catch (Throwable ignored) {
            }
        }
        if (adb == null || !adb.connected()) {
            throw new IOException("Connect ADB once to install the light script.");
        }
        if (cb != null) cb.onProgress("installing rainbow light script…");
        try (InputStream in = ctx.getAssets().open("stealth/rainbowled.sh")) {
            adb.push(in, SCRIPT, 33261, "rainbowled.sh", null);
        } catch (Throwable t) {
            throw new IOException("Could not push rainbowled.sh: " + t.getMessage());
        }
        try {
            adb.shell("chmod 755 " + SCRIPT + " 2>/dev/null; test -x " + SCRIPT + " && echo RAINBOW_OK", 10000);
        } catch (Throwable t) {
            throw new IOException("Could not set light script permissions: " + t.getMessage());
        }
        sp.edit().putString("light_version", VERSION).apply();
        LogBus.ok("light", "Charging rainbow script staged in " + SCRIPT);
        return true;
    }

    public static Status arm(Context ctx, Progress cb) throws IOException {
        RootExec.Result pre = RootExec.run(ctx, "id -u", 8);
        if (pre.code != 0 || !pre.out.contains("0")) {
            if (!RootExec.isRootActive(ctx)) {
                throw new IOException("Acquire temporary root first, then turn on the rainbow light.");
            }
        }
        stage(ctx, cb);
        Status current = status(ctx);
        if (current.active()) {
            LogBus.i("light", "Charging rainbow already armed (" + current.state + ")");
            return current;
        }
        if (cb != null) cb.onProgress("arming charging watcher…");
        String cmd = "sh " + SCRIPT + " stop >/dev/null 2>&1; rm -f " + BASE + "/light.on " + STATUS + " 2>/dev/null; "
                + "cd " + BASE + " && (setsid nohup sh " + SCRIPT + " watch </dev/null >/dev/null 2>&1 &); "
                + "sleep 1; cat " + STATUS + " 2>/dev/null; cat " + BASE + "/light.log 2>/dev/null | tail -n 2; true";
        RootExec.Result res = RootExec.run(ctx, cmd, 25);
        if (res.code == 127 || res.out.contains("Root is not active")) {
            throw new IOException("Acquire temporary root first, then turn on the rainbow light.");
        }
        LogBus.cmd("light", "rainbow watcher start requested");
        Status st = parse(res.out);
        if (st.error()) {
            throw new IOException(st.raw.isEmpty() ? "Side RGB LEDs not available on this headset." : st.raw);
        }
        if (!st.active()) {
            // The watcher can take a second to write its first status line.
            try {
                Thread.sleep(800);
            } catch (InterruptedException ignored) {
            }
            st = status(ctx);
            if (st.error()) throw new IOException(st.raw);
        }
        if (!st.active()) throw new IOException("Rainbow watcher did not start. Check the Console.");
        LogBus.ok("light", "Charging rainbow armed (" + st.state + ")");
        return st;
    }

    public static Status status(Context ctx) {
        if (!RootExec.isRootActive(ctx)) return new Status("noroot", "");
        RootExec.Result res = RootExec.run(ctx, "cat " + STATUS + " 2>/dev/null; echo", 8);
        return parse(res.out);
    }

    public static void stop(Context ctx) {
        RootExec.Result res = RootExec.run(ctx, "sh " + SCRIPT + " stop 2>/dev/null; true", 15);
        LogBus.i("light", "rainbow stop requested" + (res.out == null || res.out.trim().isEmpty() ? "" : " · " + Ui.trim(res.out, 100)));
    }

    private static Status parse(String out) {
        if (out == null) return new Status("off", "");
        for (String part : out.split("\\r?\\n")) {
            String t = part.trim();
            if (t.isEmpty() || t.startsWith("adb:") || t.startsWith("Root is not active")
                    || t.startsWith("cat:") || t.startsWith("sh:")) continue;
            if (t.startsWith("active")) return new Status("active", t);
            if (t.startsWith("waiting")) return new Status("waiting", t);
            if (t.startsWith("error")) return new Status("error", t);
            if (t.equals("off")) return new Status("off", t);
        }
        return new Status("off", "");
    }
}
