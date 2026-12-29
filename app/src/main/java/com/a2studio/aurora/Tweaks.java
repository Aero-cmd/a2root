package com.a2studio.aurora;

import android.content.Context;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Root tweaks ported from the RioRoot mod set, plus a raw command runner. */
public final class Tweaks {
    public static final class Tweak {
        public final String id;
        public final String name;
        public final String desc;
        public final int accent;
        public final String action;
        public final List<String> commands;
        public String status = "";

        Tweak(String id, String name, String desc, String accentName, String action, String... commands) {
            this.id = id;
            this.name = name;
            this.desc = desc;
            this.accent = Ui.accent(accentName);
            this.action = action;
            this.commands = new ArrayList<>(Arrays.asList(commands));
            this.status = "READY";
        }
    }

    public static final class Result {
        public final boolean ok;
        public final String message;

        Result(boolean ok, String message) {
            this.ok = ok;
            this.message = message == null ? "" : message;
        }
    }

    private Tweaks() {
    }

    public static List<Tweak> builtIns() {
        List<Tweak> list = new ArrayList<>();
        list.add(new Tweak("parrot_overclock", "Parrot Overclock",
                "Asks the runtime for the top CPU and GPU level and 120 Hz where supported. Lasts until reboot.",
                "green", "BOOST",
                "setprop debug.oculus.cpuLevel 4",
                "setprop debug.oculus.gpuLevel 4",
                "setprop debug.oculus.refreshRate 120",
                "echo cpu=$(getprop debug.oculus.cpuLevel) gpu=$(getprop debug.oculus.gpuLevel) hz=$(getprop debug.oculus.refreshRate)"));
        list.add(new Tweak("performance_governor", "Performance Governor",
                "Pins every CPU core to the performance cpufreq governor for this boot.",
                "yellow", "PIN",
                "for g in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do echo performance > $g 2>/dev/null; done; "
                        + "grep -h . /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor 2>/dev/null | sort -u"));
        list.add(new Tweak("adb_keep_awake", "Keep ADB Awake",
                "Keeps ADB on, developer settings on, and the screen awake while charging.",
                "blue", "APPLY",
                "settings put global adb_enabled 1",
                "settings put global development_settings_enabled 1",
                "settings put global stay_on_while_plugged_in 7",
                "echo adb=$(settings get global adb_enabled) stay=$(settings get global stay_on_while_plugged_in)"));
        list.add(new Tweak("trim_telemetry", "Trim Telemetry",
                "Disables optional telemetry, metrics, diagnostics and help packages by name.",
                "violet", "TRIM",
                "n=0; for p in $(pm list packages | grep -iE 'telemetry|metric|helpcenter|diagnostic' | cut -d: -f2); "
                        + "do pm disable-user --user 0 \"$p\" >/dev/null 2>&1 && n=$((n+1)); done; echo trimmed=$n"));
        list.add(new Tweak("pause_ota", "Pause OTA Updates",
                "Disables packages whose names look like software updaters so an update cannot land mid-session. "
                        + "Re-enable with pm enable <package>.",
                "red", "PAUSE",
                "n=0; for p in $(pm list packages | grep -iE 'ota|updater' | cut -d: -f2); "
                        + "do pm disable-user --user 0 \"$p\" >/dev/null 2>&1 && n=$((n+1)); done; echo paused=$n"));
        list.add(new Tweak("free_memory", "Free Memory",
                "Kills background app processes and trims cached storage.",
                "teal", "FREE",
                "am kill-all; pm trim-caches 999G >/dev/null 2>&1; echo freed"));
        return list;
    }

    public static Result apply(Context ctx, Tweak t) {
        if (t == null) return new Result(false, "No tweak selected");
        LogBus.cmd("tweak", t.name + " starting");
        String lastOut = "";
        for (String cmd : t.commands) {
            RootExec.Result res = RootExec.run(ctx, cmd, 60);
            String out = res.out == null ? "" : res.out.trim();
            lastOut = out;
            if (!out.isEmpty()) LogBus.i("tweak", Ui.trim(out, 260));
            if (res.code == 127 || res.out.contains("Root is not active")) {
                t.status = "ROOT REQUIRED";
                LogBus.err("tweak", t.name + " failed: root not active");
                return new Result(false, "Root is not active. Acquire root first.");
            }
            if (res.code != 0 && !"su".equals(RootExec.currentRoute()) && res.code < 0) {
                t.status = "FAILED";
                LogBus.err("tweak", t.name + " failed: " + Ui.trim(out, 160));
                return new Result(false, Ui.trim(out, 160));
            }
            if (res.code != 0 && "su".equals(RootExec.currentRoute())) {
                t.status = "FAILED (" + res.code + ")";
                LogBus.err("tweak", t.name + " failed (exit " + res.code + "): " + Ui.trim(out, 160));
                return new Result(false, Ui.trim(out, 160));
            }
        }
        t.status = "APPLIED";
        LogBus.ok("tweak", t.name + " applied" + (lastOut.isEmpty() ? "" : " · " + Ui.trim(lastOut, 120)));
        return new Result(true, lastOut.isEmpty() ? "Applied" : Ui.trim(lastOut, 120));
    }

    public static Result runRaw(Context ctx, String command) {
        if (command == null || command.trim().isEmpty()) return new Result(false, "Enter a command first.");
        LogBus.cmd("console", "$ " + command.trim());
        RootExec.Result res = RootExec.run(ctx, command.trim(), 120);
        String out = res.out == null ? "" : res.out.trim();
        if (!out.isEmpty()) {
            for (String line : out.split("\\r?\\n")) {
                if (!line.trim().isEmpty()) LogBus.i("console", line);
            }
        }
        if (res.code == 127) {
            LogBus.err("console", "Root is not active");
            return new Result(false, "Root is not active.");
        }
        LogBus.add(res.code == 0 ? LogBus.OK : LogBus.WARN, "console", "exit " + res.code);
        return new Result(res.code == 0, out.isEmpty() ? "exit " + res.code : Ui.trim(out, 160));
    }
}
