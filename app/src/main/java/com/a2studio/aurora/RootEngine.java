package com.a2studio.aurora;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.io.InputStream;

/** Temporary root flow for Quest 2 build 52371960030000150 and Quest 3 / 3S (4oot). */
public final class RootEngine {
    public interface Listener {
        void onStage(String stage, int percent, String detail);

        void onSnapshot(String device, String build, String kernel, String model);

        void onDone(boolean ok, String message);
    }

    private static final class Cancelled extends Exception {
    }

    private final Context ctx;
    private final AdbBridge adb;
    private final Listener listener;
    private volatile boolean cancelled;

    public RootEngine(Context ctx, AdbBridge adb, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.adb = adb;
        this.listener = listener;
    }

    public void cancel() {
        cancelled = true;
    }

    private void check() throws Cancelled {
        if (cancelled) throw new Cancelled();
    }

    private void stage(String name, int pct, String detail) {
        listener.onStage(name, Math.max(0, Math.min(100, pct)), detail == null ? "" : detail);
    }

    private void done(boolean ok, String msg) {
        if (ok) LogBus.ok("engine", msg);
        else LogBus.err("engine", msg);
        listener.onDone(ok, msg);
    }

    private static String firstLine(String s) {
        if (s == null) return "";
        for (String line : s.split("\\r?\\n")) {
            String t = line.trim();
            if (!t.isEmpty()) return t;
        }
        return "";
    }

    private static String logLines(String prefix, String text, int max) {
        if (text == null) return "";
        int n = 0;
        String last = "";
        for (String line : text.split("\\r?\\n")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            last = t;
            if (n < max) {
                LogBus.i(prefix, t);
                n++;
            }
        }
        return last;
    }

    private int pushAsset(String asset, String remote, int mode, String label, int pct, String stageName,
                          int weight, boolean[] cancelledFlag) throws Exception {
        check();
        stage(stageName, pct, "uploading " + label);
        try (InputStream in = ctx.getAssets().open(asset)) {
            adb.push(in, remote, mode, label, msg -> stage(stageName, pct, msg));
        }
        LogBus.i("push", label + " → " + remote);
        return pct + weight;
    }

    public void acquire() {
        try {
            runAcquire();
        } catch (Cancelled e) {
            done(false, "Cancelled.");
        } catch (Throwable t) {
            LogBus.err("engine", "unexpected: " + t);
            done(false, "Engine failed: " + t.getMessage());
        }
    }

    private void runAcquire() throws Exception {
        stage("CHECKING ROOT", 3, "probing superuser");
        RootExec.invalidate();
        if (RootExec.probe(ctx, true)) {
            LogBus.ok("engine", "root route: " + RootExec.currentRoute());
            if ("su".equals(RootExec.currentRoute())) {
                Ksu.GrantResult gr = Ksu.grantSelf(ctx);
                if (!gr.ok) LogBus.warn("engine", "root already active; self grant check: " + Ui.trim(gr.output, 140));
            }
            stage("ROOT ACTIVE", 100, "root is already active");
            done(true, "Root is already active. SELinux: " + enforceLabel() + ".");
            return;
        }

        stage("CONNECTING TO ADB", 8, "checking wireless bridge");
        if (adb == null || !adb.connected()) {
            SharedPreferences sp = ctx.getSharedPreferences("a2root", Context.MODE_PRIVATE);
            if (adb != null && sp.getBoolean("wd_paired", false)) {
                try {
                    adb.connectAuto(3000);
                    LogBus.i("adb", "paired wireless debugging reconnect: " + adb.connected());
                } catch (Throwable t) {
                    LogBus.warn("adb", "reconnect probe: " + t.getMessage());
                }
            }
        }
        if (adb == null || !adb.connected()) {
            done(false, "ADB is not connected. On the Root tab, pair or connect to Wireless debugging first.");
            return;
        }

        check();
        stage("READING HEADSET", 14, "device and firmware");
        String info = adb.shell("getprop ro.product.device; getprop ro.build.version.incremental; uname -r; id", 20000);
        String[] lines = info.trim().split("\\r?\\n");
        String device = lines.length > 0 ? lines[0].trim() : "";
        String build = lines.length > 1 ? lines[1].trim() : "";
        String kernel = lines.length > 2 ? lines[2].trim() : "";
        String shellId = lines.length > 3 ? lines[3].trim() : "";
        String model = "";
        try {
            model = adb.shell("getprop ro.product.model", 8000).trim();
        } catch (Throwable ignored) {
        }
        if (model.isEmpty()) model = Build.MODEL == null ? "Quest" : Build.MODEL;
        SharedPreferences sp = ctx.getSharedPreferences("a2root", Context.MODE_PRIVATE);
        sp.edit().putString("last_model", model).putString("last_device", device)
                .putString("last_build", build).putString("last_kernel", kernel).apply();
        listener.onSnapshot(device, build, kernel, model);
        LogBus.i("headset", "device=" + device + " build=" + build + " kernel=" + kernel);
        LogBus.i("headset", "adb shell: " + shellId);

        if ("hollywood".equals(device)) {
            if (!"52371960030000150".equals(build)
                    || !kernel.startsWith("4.19.325-cip132-st16-g54e66a0d196d")) {
                done(false, "Quest 2 build " + build + " (kernel " + kernel
                        + ") is not supported by this engine. This build has Quest 2 offsets only for build "
                        + "52371960030000150 (kernel 4.19.325-cip132-st16-g54e66a0d196d). Nothing was changed.");
                return;
            }
            runMochi(build);
        } else if ("eureka".equals(device) || "panther".equals(device)) {
            runFourOot(device, build, kernel);
        } else {
            done(false, "Device '" + device + "' has no bundled engine. A2ROOT supports Quest 2 (hollywood), "
                    + "Quest 3 (eureka) and Quest 3S (panther).");
        }
    }

    private String enforceLabel() {
        String e = RootExec.lastEnforce();
        return e == null || e.isEmpty() ? "unknown" : e;
    }

    // ------------------------------------------------------------------ Quest 2

    private void runMochi(String build) throws Exception {
        check();
        LogBus.stage("mochi", "Quest 2 engine starting");
        adb.shell("mkdir -p /data/local/tmp", 15000);
        try {
            adb.shell("pkill -9 -x mochi_q2 2>/dev/null; true", 8000);
        } catch (Throwable ignored) {
        }

        int pct = 22;
        pct = pushAsset("engine/mochi/mochi_q2", "/data/local/tmp/mochi_q2", 33261, "mochi_q2", pct, "UPLOADING ENGINE", 12, null);
        pct = pushAsset("engine/mochi/su", "/data/local/tmp/su", 33261, "su", pct, "UPLOADING ENGINE", 10, null);
        check();
        adb.shell("chmod 755 /data/local/tmp/mochi_q2 /data/local/tmp/su", 12000);

        stage("RUNNING EXPLOIT", 46, "mochi starting");
        String startCmd = "cd /data/local/tmp && pkill -9 -x mochi_q2 2>/dev/null; rm -f mochi_q2.log mochi_root.txt 2>/dev/null; "
                + "(MOCHI_STORM=1024 MOCHI_SLO=1500 MOCHI_SHI=3000 MOCHI_CLO=150 MOCHI_CHI=150 nohup ./mochi_q2 -b "
                + build + " -a 60000 -n 512 -f 2547 -l /data/local/tmp/mochi_q2.log </dev/null >/dev/null 2>&1 &); "
                + "sleep 1; echo started";
        String started = adb.shell(startCmd, 15000);
        LogBus.i("mochi", "engine: " + Ui.trim(started, 80));

        long startAt = System.currentTimeMillis();
        long deadline = startAt + 15L * 60L * 1000L;
        int seenLines = 0;
        int polls = 0;
        String lastLine = "";
        boolean rootUp = false;
        boolean phase1 = false;
        boolean phase1Logged = false;
        while (System.currentTimeMillis() < deadline) {
            check();
            Thread.sleep(2000);
            polls++;
            String log = "";
            try {
                log = adb.shell("cat /data/local/tmp/mochi_q2.log 2>/dev/null", 15000);
            } catch (Throwable t) {
                LogBus.warn("mochi", "log poll: " + t.getMessage());
            }
            String[] logArr = log.split("\\r?\\n");
            if (logArr.length > seenLines) {
                for (int i = seenLines; i < logArr.length; i++) {
                    String t = logArr[i].trim();
                    if (!t.isEmpty()) {
                        LogBus.i("mochi", t);
                        lastLine = t;
                    }
                }
                seenLines = logArr.length;
            }
            if (log.contains("PHASE1 SELinux enforcing cleared")) {
                phase1 = true;
                if (!phase1Logged) {
                    LogBus.warn("mochi", "SELinux is permissive during the exploit; A2ROOT restores Enforcing after setup.");
                    phase1Logged = true;
                }
            }
            if (log.contains("root shell on 127.0.0.1:4444")) {
                rootUp = true;
                break;
            }
            String fail = null;
            if (log.contains("[-] done attempts=")) fail = "exploit exhausted its attempt budget";
            else if (log.contains("[-] no KASLR base")) fail = "KASLR leak failed";
            else if (log.contains("[-] tracefs")) fail = "tracefs KASLR leak failed";
            else if (log.contains("[-] preflight")) fail = "preflight failed";
            if (fail != null) {
                adb.shell("pkill -9 -x mochi_q2 2>/dev/null; true", 8000);
                done(false, "Mochi stopped: " + fail + ". Last engine line: " + lastLine
                        + " Reboot the headset before retrying. Full output is in Console.");
                return;
            }
            if (polls % 5 == 0) {
                String pid = "";
                try {
                    pid = adb.shell("pidof mochi_q2 2>/dev/null", 8000).trim();
                } catch (Throwable ignored) {
                }
                if (pid.isEmpty()) {
                    done(false, "Mochi exited before its root shell came up. Last engine line: " + lastLine
                            + " Reboot the headset before retrying. Full output is in Console.");
                    return;
                }
            }
            float frac = Math.min(1f, (System.currentTimeMillis() - startAt) / (15f * 60f * 1000f));
            stage("RUNNING EXPLOIT", 46 + (int) (frac * 46f),
                    phase1 ? "SELinux permissive · gaining root" : "kernel stage running · " + (polls * 2) + "s");
            if (logArr.length == 0 && polls % 15 == 0) {
                try {
                    adb.shell("ls -l /data/local/tmp/mochi_q2.log 2>&1", 8000);
                } catch (Throwable ignored) {
                }
            }
        }
        if (!rootUp) {
            done(false, "Mochi did not bring up its root shell within 15 minutes. Last engine line: " + lastLine
                    + " Reboot the headset before retrying. Full output is in Console.");
            return;
        }

        check();
        stage("VERIFYING ROOT", 92, "probing temporary su");
        String probe = "";
        for (int i = 0; i < 15; i++) {
            check();
            if (i > 0) Thread.sleep(1000);
            try {
                probe = adb.shell("/data/local/tmp/su -c 'id; getenforce' 2>&1", 15000);
            } catch (Throwable t) {
                probe = "";
            }
            if (probe.contains("uid=0")) break;
        }
        LogBus.i("mochi", "root probe: " + Ui.trim(probe.replace('\n', ' '), 160));
        if (!probe.contains("uid=0")) {
            try {
                adb.shell("pkill -9 -x mochi_q2 2>/dev/null; true", 8000);
            } catch (Throwable ignored) {
            }
            done(false, "Mochi reported its root shell, but /data/local/tmp/su did not answer uid=0. "
                    + "Reboot the headset before retrying.");
            return;
        }

        boolean ksuOk = false;
        String ksuErr = "";
        try {
            ksuOk = setupQuest2();
        } catch (Cancelled e) {
            throw e;
        } catch (Throwable t) {
            ksuErr = t.getMessage() == null ? String.valueOf(t) : t.getMessage();
            LogBus.err("suki", "setup error: " + ksuErr);
        }
        check();
        RootExec.invalidate();
        boolean rootNow = RootExec.probe(ctx, true);
        boolean direct = rootNow && "su".equals(RootExec.currentRoute());
        SharedPreferences sp = ctx.getSharedPreferences("a2root", Context.MODE_PRIVATE);
        sp.edit().putString("grant_helper", "/data/local/tmp/.tiramisu/ksu_grant")
                .putString("root_kind", "mochi").apply();
        stage("FINALIZING", 99, direct ? "cleaning temporary exploit files" : "verifying root route");
        if (ksuOk && direct) {
            try {
                adb.shell("/system/bin/su -c 'pkill -9 -x mochi_q2 2>/dev/null; "
                        + "rm -f /data/local/tmp/mochi_q2 /data/local/tmp/su /data/local/tmp/mochi_q2.log "
                        + "/data/local/tmp/mochi_root.txt; true' 2>&1", 15000);
                LogBus.ok("cleanup", "mochi_q2 and temporary exploit files removed");
            } catch (Throwable t) {
                LogBus.warn("cleanup", "cleanup: " + t.getMessage());
            }
            RootExec.invalidate();
            RootExec.probe(ctx, true);
            done(true, "Temporary root is live until reboot. SELinux: " + enforceLabel()
                    + ". KernelSU is loaded. A2ROOT is granted. Game Shield is ready.");
        } else if (rootNow) {
            String why = ksuOk ? "Direct superuser for A2ROOT was not granted. Open SukiSU Nova, grant A2ROOT, then tap Re-check."
                    : "KernelSU setup did not finish" + (ksuErr.isEmpty() ? "" : " (" + ksuErr + ")")
                    + ". Root still works through the ADB bridge and /data/local/tmp/su. Check Console; reboot before retrying.";
            done(true, "Temporary root is live through the ADB bridge. " + why);
        } else {
            done(false, "Mochi root worked, but KernelSU setup did not complete"
                    + (ksuErr.isEmpty() ? "" : ": " + ksuErr) + ". Check Console; reboot before retrying.");
        }
    }

    private boolean setupQuest2() throws Exception {
        check();
        stage("SETTING UP SUKISU", 93, "staging KernelSU engine");
        adb.shell("mkdir -p /data/local/tmp/.tiramisu", 15000);
        int pct = 93;
        pct = pushAsset("engine/mochi/ksu/tiramisu-root", "/data/local/tmp/.tiramisu/tiramisu-root", 33261, "tiramisu-root", pct, "SETTING UP SUKISU", 1, null);
        pushAsset("engine/mochi/ksu/kernelsu-q2.ko", "/data/local/tmp/.tiramisu/kernelsu-q2.ko", 33188, "kernelsu-q2.ko", pct, "SETTING UP SUKISU", 0, null);
        pushAsset("engine/mochi/ksu/susfs_guard_lkm.ko", "/data/local/tmp/.tiramisu/susfs_guard_lkm.ko", 33188, "susfs_guard_lkm.ko", pct, "SETTING UP SUKISU", 0, null);
        pushAsset("engine/mochi/ksu/ksud.real", "/data/local/tmp/.tiramisu/ksud.real", 33261, "ksud.real", pct, "SETTING UP SUKISU", 0, null);
        pushAsset("engine/mochi/ksu/ksud", "/data/local/tmp/.tiramisu/ksud", 33261, "ksud", pct, "SETTING UP SUKISU", 0, null);
        pushAsset("engine/mochi/ksu/ksu_grant", "/data/local/tmp/.tiramisu/ksu_grant", 33261, "ksu_grant", pct, "SETTING UP SUKISU", 0, null);
        pushAsset("engine/4oot/SukiSU_Nova.apk", "/data/local/tmp/.tiramisu/sukisu-q2.apk", 33188, "SukiSU_Nova.apk", pct, "SETTING UP SUKISU", 1, null);
        pushAsset("scripts/a2_stage.sh", "/data/local/tmp/.tiramisu/a2_stage.sh", 33261, "a2_stage.sh", pct, "SETTING UP SUKISU", 0, null);
        pushAsset("scripts/a2_post.sh", "/data/local/tmp/.tiramisu/a2_post.sh", 33261, "a2_post.sh", pct, "SETTING UP SUKISU", 0, null);
        check();
        adb.shell("chmod 755 /data/local/tmp/.tiramisu/tiramisu-root /data/local/tmp/.tiramisu/ksud.real "
                + "/data/local/tmp/.tiramisu/ksud /data/local/tmp/.tiramisu/ksu_grant "
                + "/data/local/tmp/.tiramisu/a2_stage.sh /data/local/tmp/.tiramisu/a2_post.sh; "
                + "chmod 644 /data/local/tmp/.tiramisu/kernelsu-q2.ko /data/local/tmp/.tiramisu/susfs_guard_lkm.ko "
                + "/data/local/tmp/.tiramisu/sukisu-q2.apk", 15000);

        check();
        stage("SETTING UP SUKISU", 97, "loading KernelSU");
        String staged = adb.shell("/data/local/tmp/su -c 'sh /data/local/tmp/.tiramisu/a2_stage.sh' 2>&1", 240000);
        logLines("ksu", staged, 80);
        if (!staged.contains("A2_STAGE_OK")) {
            LogBus.err("suki", "stage did not complete");
            return false;
        }
        check();
        stage("FIXING SUPERUSER", 98, "granting A2ROOT");
        String post = adb.shell("/system/bin/su -c 'sh /data/local/tmp/.tiramisu/a2_post.sh' 2>&1", 90000);
        logLines("ksu", post, 40);
        if (!post.contains("A2_POST_OK")) {
            LogBus.err("suki", "post stage did not complete");
            return false;
        }
        try {
            adb.shell("am force-stop com.sukisu.nova >/dev/null 2>&1; true", 10000);
        } catch (Throwable ignored) {
        }

        String verify = adb.shell("/system/bin/su -c 'id; getenforce' 2>&1", 15000);
        LogBus.i("suki", "verify: " + Ui.trim(verify.replace('\n', ' '), 160));
        if (!verify.contains("uid=0")) return false;

        // Restore Enforcing if Mochi left SELinux permissive. Keep the Mochi root
        // fallback alive until this check succeeds so it can revert safely.
        if (verify.contains("Permissive")) {
            check();
            stage("FIXING SELINUX", 98, "restoring Enforcing");
            try {
                adb.shell("/system/bin/su -c 'setenforce 1 2>/dev/null; echo 1 > /sys/fs/selinux/enforce 2>/dev/null; id; getenforce' 2>&1", 15000);
                String after = adb.shell("/system/bin/su -c 'id; getenforce' 2>&1", 15000);
                if (after.contains("uid=0") && after.contains("Enforcing")) {
                    LogBus.ok("selinux", "Enforcing restored; su still answers uid=0");
                } else {
                    adb.shell("/data/local/tmp/su -c 'setenforce 0 2>/dev/null; echo 0 > /sys/fs/selinux/enforce 2>/dev/null; true' 2>&1", 10000);
                    LogBus.warn("selinux", "Enforcing broke su; kept Permissive for stability");
                }
            } catch (Throwable t) {
                try {
                    adb.shell("/data/local/tmp/su -c 'setenforce 0 2>/dev/null; true' 2>&1", 10000);
                } catch (Throwable ignored) {
                }
                LogBus.warn("selinux", "could not restore Enforcing: " + t.getMessage());
            }
        } else if (verify.contains("Enforcing")) {
            LogBus.ok("selinux", "SELinux is Enforcing");
        }

        // Test whether KernelSU now allows our app to call su directly.
        RootExec.invalidate();
        boolean active = RootExec.probe(ctx, true);
        boolean direct = active && "su".equals(RootExec.currentRoute());
        LogBus.i("suki", "route after setup: " + (active ? RootExec.currentRoute() : "none"));
        if (direct) {
            Ksu.markGranted(ctx, ctx.getPackageName(), true);
            return true;
        }
        // KSU is running through the ADB shell, but the app grant did not take.
        // Try one more harmless grant through the working shell.
        try {
            Ksu.GrantResult again = Ksu.grantSelf(ctx);
            LogBus.i("suki", "second self grant: " + (again.ok ? "ok" : Ui.trim(again.output, 120)));
            RootExec.invalidate();
            active = RootExec.probe(ctx, true);
            direct = active && "su".equals(RootExec.currentRoute());
            if (direct) Ksu.markGranted(ctx, ctx.getPackageName(), true);
        } catch (Throwable t) {
            LogBus.warn("suki", "second self grant: " + t.getMessage());
        }
        return direct;
    }

    // -------------------------------------------------------------------- 4oot

    private void runFourOot(String device, String build, String kernel) throws Exception {
        check();
        LogBus.stage("4oot", "engine starting for " + device + " build " + build);
        adb.shell("mkdir -p /data/local/tmp/.4oot", 15000);
        int pct = 24;
        pct = pushAsset("engine/4oot/4oot", "/data/local/tmp/4oot", 33261, "4oot", pct, "UPLOADING 4OOT ENGINE", 8, null);
        pushAsset("engine/4oot/4oot-root", "/data/local/tmp/.4oot/4oot-root", 33261, "4oot-root", pct, "UPLOADING 4OOT ENGINE", 0, null);
        pushAsset("engine/4oot/ksud", "/data/local/tmp/.4oot/ksud", 33261, "ksud", pct, "UPLOADING 4OOT ENGINE", 0, null);
        pushAsset("engine/4oot/ksu_grant", "/data/local/tmp/.4oot/ksu_grant", 33261, "ksu_grant", pct, "UPLOADING 4OOT ENGINE", 0, null);
        pushAsset("engine/4oot/kernelsu-quest.ko", "/data/local/tmp/.4oot/kernelsu-quest.ko", 33188, "kernelsu-quest.ko", pct, "UPLOADING 4OOT ENGINE", 0, null);
        pushAsset("engine/4oot/SukiSU_Nova_v300.apk", "/data/local/tmp/.4oot/SukiSU_Nova.apk", 33188, "SukiSU_Nova.apk", pct, "UPLOADING 4OOT ENGINE", 0, null);
        check();
        adb.shell("chmod 755 /data/local/tmp/4oot /data/local/tmp/.4oot/4oot-root /data/local/tmp/.4oot/ksud "
                + "/data/local/tmp/.4oot/ksu_grant; chmod 644 /data/local/tmp/.4oot/kernelsu-quest.ko "
                + "/data/local/tmp/.4oot/SukiSU_Nova.apk", 15000);

        check();
        stage("PREPARING MANAGER", 60, "installing SukiSU Nova v3.0.0");
        try {
            String inst = adb.shell("pm install -r -d -g /data/local/tmp/.4oot/SukiSU_Nova.apk 2>&1", 120000);
            LogBus.i("4oot", "manager preinstall: " + Ui.trim(inst, 160));
        } catch (Throwable t) {
            LogBus.warn("4oot", "manager preinstall: " + t.getMessage());
        }
        check();
        stage("RUNNING EXPLOIT", 62, "kernel stage starting");
        String started = adb.shell("cd /data/local/tmp && pkill -9 -x 4oot 2>/dev/null; rm -f 4oot.log; "
                + "(setsid nohup ./4oot </dev/null >4oot.log 2>&1 &); sleep 1; echo started", 20000);
        LogBus.i("4oot", "engine: " + Ui.trim(started, 80));

        long startAt = System.currentTimeMillis();
        long deadline = startAt + 360000L;
        int seenLines = 0;
        int polls = 0;
        String lastLine = "";
        String terminal = null;
        boolean moduleLive = false;
        long moduleLiveAt = 0L;
        String doneLine = "";
        while (System.currentTimeMillis() < deadline) {
            check();
            Thread.sleep(2000);
            polls++;
            String log = "";
            try {
                log = adb.shell("cat /data/local/tmp/4oot.log 2>/dev/null", 15000);
            } catch (Throwable t) {
                LogBus.warn("4oot", "log poll: " + t.getMessage());
            }
            String[] logArr = log.split("\\r?\\n");
            if (logArr.length > seenLines) {
                for (int i = seenLines; i < logArr.length; i++) {
                    String t = logArr[i].trim();
                    if (!t.isEmpty()) {
                        LogBus.i("4oot", t);
                        lastLine = t;
                        if (t.contains("kernelsu module is live") && !moduleLive) {
                            moduleLive = true;
                            moduleLiveAt = System.currentTimeMillis();
                        }
                    }
                }
                seenLines = logArr.length;
            }
            if (log.contains("4oot stage complete")) {
                doneLine = log;
                break;
            }
            if (log.contains("is not one of the verified releases") || log.contains("unsupported build")
                    || log.contains("no hardcoded profile") || log.contains("IPV6_ADDRFORM: Protocol not available")
                    || log.contains("exploit attempts exhausted") || log.contains("caps phase failed")
                    || log.contains("callchain oracle did not recover a slide") || log.contains("cred site slide")) {
                String fail;
                if (log.contains("is not one of the verified releases") || log.contains("unsupported build")
                        || log.contains("no hardcoded profile")) fail = "unsupported firmware";
                else if (log.contains("IPV6_ADDRFORM: Protocol not available")) fail = "firmware patched 4oot's socket primitive";
                else if (log.contains("exploit attempts exhausted")) fail = "exploit attempts exhausted";
                else if (log.contains("caps phase failed")) fail = "capability phase failed";
                else fail = "KASLR slide recovery failed";
                done(false, "4oot stopped: " + fail + ". Last engine line: " + lastLine + " Full output is in Console.");
                return;
            }
            if (moduleLive && System.currentTimeMillis() - moduleLiveAt > 60000L) {
                break;
            }
            if (polls % 2 == 0) {
                String pid = "";
                try {
                    pid = adb.shell("pidof 4oot 2>/dev/null", 8000).trim();
                } catch (Throwable ignored) {
                }
                if (pid.isEmpty()) {
                    if (moduleLive) {
                        break;
                    }
                    done(false, "4oot exited without reporting success. Last engine line: " + lastLine
                            + " Full output is in Console.");
                    return;
                }
            }
            float frac = Math.min(1f, (System.currentTimeMillis() - startAt) / 360000f);
            stage("RUNNING EXPLOIT", 62 + (int) (frac * 30f),
                    moduleLive ? "finishing module load" : "kernel stage running · " + (polls * 2) + "s");
        }
        if (doneLine.isEmpty() && !moduleLive) {
            done(false, "4oot did not report success within 360 s. Last engine line: " + lastLine
                    + " Full output is in Console.");
            return;
        }

        check();
        stage("VERIFYING SHELL ROOT", 92, "probing su");
        String probe = "";
        for (int i = 0; i < 4; i++) {
            check();
            if (i > 0) Thread.sleep(2000);
            try {
                probe = adb.shell("su -c id 2>&1 || /data/local/tmp/su -c id 2>&1 || id", 30000);
            } catch (Throwable t) {
                probe = "";
            }
            LogBus.i("4oot", "shell root probe: " + Ui.trim(probe.replace('\n', ' '), 160));
            if (probe.contains("uid=0")) break;
        }
        if (!probe.contains("uid=0")) {
            done(false, "4oot loaded KernelSU, but the shell root probe did not return uid=0. "
                    + "Reboot the headset before retrying. Full output is in Console.");
            return;
        }

        check();
        stage("GRANTING SUPERUSER", 95, "granting A2ROOT");
        String grantScript = "MGR=$(stat -c %u /data/user/0/com.sukisu.nova 2>/dev/null); "
                + "SELF=$(stat -c %u /data/user/0/com.a2studio.aurora 2>/dev/null); "
                + "if [ -n \"$MGR\" ] && [ -n \"$SELF\" ]; then /data/local/tmp/.4oot/ksu_grant \"$MGR\" \"$SELF\" "
                + "com.a2studio.aurora \"$MGR\" com.sukisu.nova; else echo \"missing uid mgr=$MGR self=$SELF\"; fi";
        try {
            String grantOut = adb.shell("su -c '" + grantScript + "' 2>&1", 45000);
            LogBus.i("ksu", "grant: " + Ui.trim(grantOut, 220));
        } catch (Throwable t) {
            LogBus.warn("ksu", "grant call: " + t.getMessage());
        }

        RootExec.invalidate();
        boolean rootNow = RootExec.probe(ctx, true);
        boolean direct = rootNow && "su".equals(RootExec.currentRoute());
        if (direct) {
            Ksu.markGranted(ctx, ctx.getPackageName(), true);
        }
        SharedPreferences sp = ctx.getSharedPreferences("a2root", Context.MODE_PRIVATE);
        sp.edit().putString("grant_helper", "/data/local/tmp/.4oot/ksu_grant")
                .putString("root_kind", "4oot").putString("last_device", device)
                .putString("last_build", build).putString("last_kernel", kernel).apply();
        stage("FINALIZING", 99, "cleaning engine binary");
        try {
            RootExec.Result clean = RootExec.run(ctx,
                    "pkill -9 -x 4oot 2>/dev/null; rm -f /data/local/tmp/4oot /data/local/tmp/4oot.log; true", 15);
            if (clean.code == 0) LogBus.ok("cleanup", "4oot binary and log removed");
            else LogBus.warn("cleanup", Ui.trim(clean.out, 120));
        } catch (Throwable t) {
            LogBus.warn("cleanup", t.getMessage());
        }
        if (direct) {
            done(true, "Temporary root is live until reboot. SELinux: " + enforceLabel()
                    + ". KernelSU is loaded. A2ROOT is granted. Game Shield is ready.");
        } else if (rootNow) {
            done(true, "Temporary root is live through the ADB bridge. Open SukiSU Nova and grant A2ROOT "
                    + "for direct superuser, then tap Re-check.");
        } else {
            done(false, "KernelSU loaded, but A2ROOT could not reach root. Check Console and reboot before retrying.");
        }
    }
}
