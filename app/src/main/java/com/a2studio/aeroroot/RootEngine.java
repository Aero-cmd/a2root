package com.a2studio.aeroroot;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

import java.io.InputStream;

/** Temporary root flow restored from RioRoot: Quest 2 mochi + KernelSU, Quest 3 / 3S 4oot. */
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

    private static void logLines(String prefix, String text, int max) {
        if (text == null) return;
        int n = 0;
        for (String line : text.split("\\r?\\n")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (n < max) {
                LogBus.i(prefix, t);
                n++;
            }
        }
    }

    private static String lastLineNote(String lastLine) {
        return lastLine == null || lastLine.isEmpty() ? "" : " Last engine line: " + lastLine;
    }

    private void pushAsset(String asset, String remote, int mode, String label, int pct, String stageName)
            throws Exception {
        check();
        stage(stageName, pct, label);
        try (InputStream in = ctx.getAssets().open(asset)) {
            adb.push(in, remote, mode, label, msg -> stage(stageName, pct, msg));
        }
        LogBus.i("push", label + " -> " + remote);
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
            String route = RootExec.currentRoute();
            LogBus.ok("engine", "root route: " + route);
            if ("temp".equals(route)) {
                LogBus.i("engine", "temporary su is active; retrying KernelSU setup");
                finishQuest2Setup();
                return;
            }
            if ("su".equals(route)) {
                Ksu.GrantResult gr = Ksu.grantSelf(ctx);
                if (!gr.ok) LogBus.warn("engine", "root already active; self grant check: " + Ui.trim(gr.output, 140));
            }
            stage("ROOT ACTIVE", 100, "root is already active");
            done(true, "Root is already active. SELinux: " + enforceLabel() + ".");
            return;
        }

        stage("CONNECTING TO ADB", 8, "checking wireless bridge");
        if (adb == null || !adb.connected()) {
            SharedPreferences sp = ctx.getSharedPreferences("aeroroot", Context.MODE_PRIVATE);
            if (adb != null && sp.getBoolean("wd_paired", false)) {
                try {
                    adb.connectAuto(12000);
                    LogBus.i("adb", "paired wireless debugging reconnect: " + adb.connected());
                } catch (Throwable t) {
                    LogBus.warn("adb", "reconnect probe: " + t.getMessage());
                }
            }
        }
        if (adb == null || !adb.connected()) {
            done(false, "ADB is not connected. Pair or connect on the Root tab first.");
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
        SharedPreferences sp = ctx.getSharedPreferences("aeroroot", Context.MODE_PRIVATE);
        sp.edit().putString("last_model", model).putString("last_device", device)
                .putString("last_build", build).putString("last_kernel", kernel).apply();
        listener.onSnapshot(device, build, kernel, model);
        LogBus.i("headset", "device=" + device + " build=" + build + " kernel=" + kernel);
        LogBus.i("headset", "adb shell: " + shellId);

        if ("hollywood".equals(device)) {
            if (!"52371960030000150".equals(build)
                    || !kernel.startsWith("4.19.325-cip132-st16-g54e66a0d196d")) {
                done(false, "Quest 2 build " + build + " (kernel " + kernel
                        + ") is not supported. This engine has Quest 2 offsets only for build "
                        + "52371960030000150 (kernel 4.19.325-cip132-st16-g54e66a0d196d). Nothing was changed.");
                return;
            }
            runMochi(build);
        } else if ("eureka".equals(device) || "panther".equals(device)) {
            runFourOot(device, build, kernel);
        } else {
            done(false, "Device '" + device + "' has no bundled engine.");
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

        pushAsset("engine/mochi/mochi_q2", "/data/local/tmp/mochi_q2", 33261, "mochi_q2", 24, "UPLOADING ENGINE");
        pushAsset("engine/mochi/su", "/data/local/tmp/su", 33261, "su", 30, "UPLOADING ENGINE");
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
        String hardFail = null;
        boolean rootUp = false;
        boolean exitedEarly = false;
        boolean phase1 = false;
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
            if (log.contains("PHASE1 SELinux enforcing cleared")) phase1 = true;
            if (log.contains("root shell on 127.0.0.1:4444")) {
                rootUp = true;
                break;
            }
            if (log.contains("[-] done attempts=")) {
                hardFail = "exploit exhausted its attempt budget";
                break;
            }
            if (log.contains("[-] no KASLR base")) {
                hardFail = "KASLR leak failed";
                break;
            }
            if (log.contains("[-] tracefs")) {
                hardFail = "tracefs KASLR leak failed";
                break;
            }
            if (log.contains("[-] preflight")) {
                hardFail = "preflight failed";
                break;
            }
            if (polls % 5 == 0) {
                String pid = "";
                try {
                    pid = adb.shell("pidof mochi_q2 2>/dev/null", 8000).trim();
                } catch (Throwable ignored) {
                }
                if (pid.isEmpty()) {
                    exitedEarly = true;
                    break;
                }
            }
            float frac = Math.min(1f, (System.currentTimeMillis() - startAt) / (15f * 60f * 1000f));
            stage("RUNNING EXPLOIT", 46 + (int) (frac * 46f),
                    phase1 ? "SELinux permissive · gaining root" : "kernel stage running · " + (polls * 2) + "s");
        }
        if (hardFail != null) {
            try {
                adb.shell("pkill -9 -x mochi_q2 2>/dev/null; true", 8000);
            } catch (Throwable ignored) {
            }
            done(false, "Mochi stopped: " + hardFail + "." + lastLineNote(lastLine)
                    + " Reboot before retrying. Full output is in Console.");
            return;
        }

        check();
        stage("VERIFYING ROOT", 92, "probing temporary su");
        String probe = "";
        for (int i = 0; i < 15; i++) {
            check();
            Thread.sleep(1000);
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
            String reason;
            if (rootUp) {
                reason = "Mochi reported its root shell, but /data/local/tmp/su did not answer uid=0.";
            } else if (exitedEarly) {
                reason = "Mochi exited before its root shell came up.";
            } else {
                reason = "Mochi did not bring up its root shell within 15 minutes.";
            }
            done(false, reason + lastLineNote(lastLine) + " Reboot before retrying. Full output is in Console.");
            return;
        }

        finishQuest2Setup();
    }

    private void finishQuest2Setup() throws Exception {
        check();
        boolean ksuOk = false;
        try {
            ksuOk = setupQuest2SukiSU();
        } catch (Cancelled e) {
            throw e;
        } catch (Throwable t) {
            LogBus.err("suki", "setup error: " + t);
        }
        check();
        RootExec.invalidate();
        boolean direct = RootExec.probe(ctx, true) && "su".equals(RootExec.currentRoute());
        if (ksuOk) {
            SharedPreferences sp = ctx.getSharedPreferences("aeroroot", Context.MODE_PRIVATE);
            sp.edit().putString("grant_helper", "/data/local/tmp/.tiramisu/ksu_grant")
                    .putString("root_kind", "mochi").apply();
            if (direct) {
                Ksu.markGranted(ctx, ctx.getPackageName(), true);
            }
        }
        stage("FINALIZING", 99, direct ? "root ready" : "verifying root route");
        if (ksuOk && direct) {
            done(true, "Temporary root is live until reboot. SukiSU Nova / KernelSU is loaded and AEROROOT is granted.");
        } else if (ksuOk) {
            done(true, "Temporary root is live until reboot. KernelSU is loaded, but direct su did not answer. Check Console.");
        } else {
            done(true, "Temporary root is live until reboot, but automatic SukiSU setup did not finish. "
                    + "Root still works through /data/local/tmp/su. Check Console.");
        }
    }

    /** RioRoot Quest 2 SukiSU stage: original tiramisu-root, ksud, q2 scripts and app_process64 shim. */
    private boolean setupQuest2SukiSU() throws Exception {
        check();
        stage("SETTING UP SUKISU", 93, "staging KernelSU engine");
        adb.shell("mkdir -p /data/local/tmp/.tiramisu", 15000);
        pushAsset("engine/mochi/ksu/tiramisu-root", "/data/local/tmp/.tiramisu/tiramisu-root", 33261, "tiramisu-root", 93, "SETTING UP SUKISU");
        pushAsset("engine/mochi/ksu/kernelsu-q2.ko", "/data/local/tmp/.tiramisu/kernelsu-q2.ko", 33188, "kernelsu-q2.ko", 93, "SETTING UP SUKISU");
        pushAsset("engine/mochi/ksu/susfs_guard_lkm.ko", "/data/local/tmp/.tiramisu/susfs_guard_lkm.ko", 33188, "susfs_guard_lkm.ko", 93, "SETTING UP SUKISU");
        pushAsset("engine/mochi/ksu/ksud.real", "/data/local/tmp/.tiramisu/ksud.real", 33261, "ksud.real", 93, "SETTING UP SUKISU");
        pushAsset("engine/mochi/ksu/ksud", "/data/local/tmp/.tiramisu/ksud", 33261, "ksud", 93, "SETTING UP SUKISU");
        pushAsset("engine/mochi/ksu/ksu_grant", "/data/local/tmp/.tiramisu/ksu_grant", 33261, "ksu_grant", 93, "SETTING UP SUKISU");
        pushAsset("engine/mochi/ksu/app_process64_shim", "/data/local/tmp/.tiramisu/app_process64_shim", 33261, "app_process64_shim", 93, "SETTING UP SUKISU");
        pushAsset("engine/mochi/ksu/bind_mount_app_process", "/data/local/tmp/.tiramisu/bind_mount_app_process", 33261, "bind_mount_app_process", 93, "SETTING UP SUKISU");
        pushAsset("engine/mochi/ksu/q2_stage.sh", "/data/local/tmp/.tiramisu/q2_stage.sh", 33261, "q2_stage.sh", 93, "SETTING UP SUKISU");
        pushAsset("engine/mochi/ksu/q2_fix_sukisu.sh", "/data/local/tmp/.tiramisu/q2_fix_sukisu.sh", 33261, "q2_fix_sukisu.sh", 93, "SETTING UP SUKISU");
        pushAsset("engine/4oot/SukiSU_Nova.apk", "/data/local/tmp/.tiramisu/sukisu-q2.apk", 33188, "SukiSU_Nova.apk", 96, "SETTING UP SUKISU");
        check();
        adb.shell("chmod 755 /data/local/tmp/.tiramisu/tiramisu-root /data/local/tmp/.tiramisu/ksud.real "
                + "/data/local/tmp/.tiramisu/ksud /data/local/tmp/.tiramisu/q2_stage.sh "
                + "/data/local/tmp/.tiramisu/q2_fix_sukisu.sh /data/local/tmp/.tiramisu/app_process64_shim "
                + "/data/local/tmp/.tiramisu/bind_mount_app_process /data/local/tmp/.tiramisu/ksu_grant; "
                + "chmod 644 /data/local/tmp/.tiramisu/kernelsu-q2.ko /data/local/tmp/.tiramisu/susfs_guard_lkm.ko "
                + "/data/local/tmp/.tiramisu/sukisu-q2.apk", 15000);

        check();
        stage("SETTING UP SUKISU", 97, "loading KernelSU");
        String staged = adb.shell("/data/local/tmp/su -c 'sh /data/local/tmp/.tiramisu/q2_stage.sh' 2>&1", 240000);
        logLines("ksu", staged, 100);
        if (!staged.contains("AEROROOT_KSU_STAGE_OK")) {
            LogBus.err("suki", "stage did not complete");
            return false;
        }

        check();
        stage("SETTING UP SUKISU", 98, "fixing SukiSU + granting AEROROOT");
        String post = adb.shell("/system/bin/su -c 'sh /data/local/tmp/.tiramisu/q2_fix_sukisu.sh' 2>&1", 90000);
        logLines("ksu", post, 100);
        boolean ok = post.contains("AEROROOT_KSU_FIX_OK");
        if (ok) {
            try {
                adb.shell("am force-stop com.sukisu.nova >/dev/null 2>&1; true", 10000);
            } catch (Throwable ignored) {
            }
            String verify = adb.shell("/system/bin/su -c id 2>&1", 15000);
            LogBus.i("suki", "verify: " + Ui.trim(verify.replace('\n', ' '), 140));
            ok = verify.contains("uid=0");
        }
        LogBus.add(ok ? LogBus.OK : LogBus.ERR, "suki", ok ? "setup complete" : "setup incomplete");
        return ok;
    }

    // -------------------------------------------------------------------- 4oot

    private void runFourOot(String device, String build, String kernel) throws Exception {
        check();
        LogBus.stage("4oot", "engine starting for " + device + " build " + build);
        stage("PREPARING 4OOT ENGINE", 24, "4oot");
        adb.shell("mkdir -p /data/local/tmp/.4oot", 15000);
        pushAsset("engine/4oot/4oot", "/data/local/tmp/4oot", 33261, "4oot", 26, "UPLOADING ENGINE");
        pushAsset("engine/4oot/4oot-root", "/data/local/tmp/.4oot/4oot-root", 33261, "4oot-root", 30, "UPLOADING ENGINE");
        pushAsset("engine/4oot/ksud", "/data/local/tmp/.4oot/ksud", 33261, "ksud", 30, "UPLOADING ENGINE");
        pushAsset("engine/4oot/ksu_grant", "/data/local/tmp/.4oot/ksu_grant", 33261, "ksu_grant", 30, "UPLOADING ENGINE");
        pushAsset("engine/4oot/kernelsu-quest.ko", "/data/local/tmp/.4oot/kernelsu-quest.ko", 33188, "kernelsu-quest.ko", 30, "UPLOADING ENGINE");
        pushAsset("engine/4oot/SukiSU_Nova_v300.apk", "/data/local/tmp/.4oot/SukiSU_Nova.apk", 33188, "SukiSU_Nova.apk", 30, "UPLOADING ENGINE");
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
        String stopReason = "";
        boolean moduleLive = false;
        long moduleLiveAt = 0L;
        boolean success = false;
        boolean unverified = false;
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
                        if (t.contains("is not one of the verified releases")) unverified = true;
                    }
                }
                seenLines = logArr.length;
            }
            if (log.contains("4oot stage complete")) {
                success = true;
                break;
            }
            if (log.contains("kernelsu module is live") && !moduleLive) {
                moduleLive = true;
                moduleLiveAt = System.currentTimeMillis();
            }
            if (moduleLive && System.currentTimeMillis() - moduleLiveAt > 60000L) {
                success = true;
                break;
            }
            if (log.contains("unsupported build") || log.contains("no hardcoded profile")) {
                stopReason = "unsupported build: 4oot has no kernel profile for this firmware";
            } else if (log.contains("IPV6_ADDRFORM: Protocol not available")) {
                stopReason = "this firmware removed IPV6_ADDRFORM (4oot's socket primitive is patched)";
            } else if (log.contains("exploit attempts exhausted")) {
                stopReason = "exploit attempts exhausted";
            } else if (log.contains("caps phase failed")) {
                stopReason = "caps phase failed";
            } else if (log.contains("callchain oracle did not recover a slide")) {
                stopReason = "KASLR callchain oracle did not recover a slide";
            } else if (log.contains("cred site slide") && log.contains("disagrees with oracle")) {
                stopReason = "cred site slide disagrees with KASLR oracle";
            }
            if (!stopReason.isEmpty()) break;
            if (polls % 2 == 0) {
                String pid = "";
                try {
                    pid = adb.shell("pidof 4oot 2>/dev/null", 8000).trim();
                } catch (Throwable ignored) {
                }
                if (pid.isEmpty()) {
                    stopReason = "4oot process exited without reporting success";
                    break;
                }
            }
            float frac = Math.min(1f, (System.currentTimeMillis() - startAt) / 360000f);
            stage("RUNNING EXPLOIT", 62 + (int) (frac * 30f),
                    moduleLive ? "finishing module load" : "kernel stage running · " + (polls * 2) + "s");
        }
        if (!success) {
            try {
                adb.shell("pkill -9 -x 4oot 2>/dev/null; true", 8000);
            } catch (Throwable ignored) {
            }
            if (stopReason.isEmpty()) stopReason = "4oot did not report success within 360 s";
        }

        check();
        stage("VERIFYING SHELL ROOT", 92, "probing su");
        String probe = "";
        for (int i = 0; i < 4; i++) {
            check();
            Thread.sleep(i == 0 ? 1000 : 2500);
            try {
                probe = adb.shell("su -c id 2>&1 || /data/local/tmp/su -c id 2>&1 || id", 30000);
            } catch (Throwable t) {
                probe = "";
            }
            LogBus.i("4oot", "shell root probe: " + Ui.trim(probe.replace('\n', ' '), 160));
            if (probe.contains("uid=0")) break;
        }
        if (!probe.contains("uid=0")) {
            if (success) {
                done(false, "4oot loaded KernelSU but the shell root probe did not return uid=0. "
                        + "Check Console; reboot before retrying.");
            } else {
                String msg = "4oot stopped: " + stopReason + "."
                        + (unverified ? " This firmware is not one of 4oot's verified kernels." : "")
                        + lastLineNote(lastLine) + " Full output is in Console.";
                done(false, msg);
            }
            return;
        }

        check();
        stage("GRANTING SUPERUSER", 95, "granting AEROROOT");
        String grantScript = "MGR=$(stat -c %u /data/user/0/com.sukisu.nova 2>/dev/null); "
                + "SELF=$(stat -c %u /data/user/0/com.a2studio.aeroroot 2>/dev/null); "
                + "if [ -n \"$MGR\" ] && [ -n \"$SELF\" ]; then /data/local/tmp/.4oot/ksu_grant \"$MGR\" \"$SELF\" "
                + "com.a2studio.aeroroot \"$MGR\" com.sukisu.nova; else echo \"missing uid mgr=$MGR self=$SELF\"; fi";
        try {
            String grantOut = adb.shell("su -c '" + grantScript + "' 2>&1", 45000);
            LogBus.i("ksu", "grant: " + Ui.trim(grantOut, 220));
        } catch (Throwable t) {
            LogBus.warn("ksu", "grant call: " + t.getMessage());
        }

        RootExec.invalidate();
        boolean rootNow = RootExec.probe(ctx, true);
        boolean direct = rootNow && "su".equals(RootExec.currentRoute());
        SharedPreferences sp = ctx.getSharedPreferences("aeroroot", Context.MODE_PRIVATE);
        sp.edit().putString("grant_helper", "/data/local/tmp/.4oot/ksu_grant")
                .putString("root_kind", "4oot").putString("last_device", device)
                .putString("last_build", build).putString("last_kernel", kernel).apply();
        if (direct) {
            Ksu.markGranted(ctx, ctx.getPackageName(), true);
            stage("FINALIZING", 99, "root ready");
            done(true, "Temporary root is live until reboot. KernelSU is loaded and AEROROOT is granted.");
        } else {
            stage("FINALIZING", 98, "granting superuser");
            done(true, "Temporary root is live through the ADB bridge. Open SukiSU Nova, grant AEROROOT, then tap CHECK ROOT.");
        }
    }
}
