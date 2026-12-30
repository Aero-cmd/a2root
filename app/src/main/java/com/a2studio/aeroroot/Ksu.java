package com.a2studio.aeroroot;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** KernelSU allowlist helper: grants and removes app superuser access. */
public final class Ksu {
    public static final String MANAGER_PACKAGE = "com.sukisu.nova";
    private static final Set<String> KNOWN_GAMES = new HashSet<>();
    private static final String REVOKE_TOOL = "/data/local/tmp/.aeroroot/ksu_revoke";

    static {
        KNOWN_GAMES.add("com.AnotherAxiom.GorillaTag");
        KNOWN_GAMES.add("com.AnotherAxiom.GorillaTagDemo");
        KNOWN_GAMES.add("com.beatgames.beatsaber");
        KNOWN_GAMES.add("com.BigBoxVR.PopulationOne");
        KNOWN_GAMES.add("com.Sanzaru.Walkabout");
        KNOWN_GAMES.add("com.SuperhotVR.Superhot");
        KNOWN_GAMES.add("com.OwlchemyLabs.JobSimulator");
        KNOWN_GAMES.add("com.vrchat.oculus");
        KNOWN_GAMES.add("com.AgainstGravity.RecRoom");
        KNOWN_GAMES.add("com.Warpfrog.BladeAndSorcery");
        KNOWN_GAMES.add("com.VinciGames.Contractors");
        KNOWN_GAMES.add("com.vankrupt.pavlov");
        KNOWN_GAMES.add("com.CombatWaffel.GhostsOfTabor");
        KNOWN_GAMES.add("com.trianglefactory.breachersvr");
        KNOWN_GAMES.add("com.DownpourDigital.Onward");
        KNOWN_GAMES.add("com.StressLevelZero.BONELAB");
        KNOWN_GAMES.add("com.StressLevelZero.BONEWORKS");
    }

    public static final class AppEntry {
        public final String label;
        public final String pkg;
        public final int uid;
        public final boolean system;
        public final boolean game;

        AppEntry(String label, String pkg, int uid, boolean system, boolean game) {
            this.label = label;
            this.pkg = pkg;
            this.uid = uid;
            this.system = system;
            this.game = game;
        }
    }

    public static final class GrantResult {
        public final boolean ok;
        public final String output;

        GrantResult(boolean ok, String output) {
            this.ok = ok;
            this.output = output == null ? "" : output;
        }
    }

    private Ksu() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("aeroroot", Context.MODE_PRIVATE);
    }

    public static boolean isKnownGame(String pkg) {
        return pkg != null && KNOWN_GAMES.contains(pkg);
    }

    public static List<AppEntry> listApps(Context context) {
        PackageManager pm = context.getPackageManager();
        List<AppEntry> out = new ArrayList<>();
        try {
            List<ApplicationInfo> infos = pm.getInstalledApplications(0);
            if (infos != null) {
                for (ApplicationInfo ai : infos) {
                    if (ai == null || ai.packageName == null) continue;
                    CharSequence cs = pm.getApplicationLabel(ai);
                    String label = cs == null ? ai.packageName : cs.toString().trim();
                    if (label.isEmpty()) label = ai.packageName;
                    boolean system = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    boolean game = ai.category == ApplicationInfo.CATEGORY_GAME || isKnownGame(ai.packageName);
                    out.add(new AppEntry(label, ai.packageName, ai.uid, system, game));
                }
            }
        } catch (Throwable t) {
            LogBus.err("apps", "list failed: " + t.getMessage());
        }
        Collections.sort(out, (a, b) -> {
            if (a.game != b.game) return a.game ? -1 : 1;
            if (a.system != b.system) return a.system ? 1 : -1;
            int c = a.label.compareToIgnoreCase(b.label);
            if (c != 0) return c;
            return a.pkg.compareTo(b.pkg);
        });
        return out;
    }

    public static boolean validPackage(String pkg) {
        if (pkg == null || pkg.isEmpty() || pkg.length() > 128) return false;
        for (int i = 0; i < pkg.length(); i++) {
            char ch = pkg.charAt(i);
            boolean ok = (ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z')
                    || (ch >= '0' && ch <= '9') || ch == '.' || ch == '_';
            if (!ok) return false;
        }
        return true;
    }

    /** A saved grant only counts while the app still has the same UID. */
    public static boolean isGrantedLocally(Context c, String pkg, int uid) {
        SharedPreferences sp = prefs(c);
        if (!sp.getStringSet("granted_pkgs", new HashSet<String>()).contains(pkg)) return false;
        String saved = sp.getString("granted_uid_" + pkg, "");
        if (saved == null || saved.isEmpty()) return true;
        return saved.equals(String.valueOf(uid));
    }

    public static void markGranted(Context c, String pkg, boolean granted) {
        int uid = -1;
        try {
            ApplicationInfo ai = c.getPackageManager().getApplicationInfo(pkg, 0);
            if (ai != null) uid = ai.uid;
        } catch (Throwable ignored) {
        }
        markGranted(c, pkg, uid, granted);
    }

    public static void markGranted(Context c, String pkg, int uid, boolean granted) {
        SharedPreferences sp = prefs(c);
        Set<String> set = new HashSet<>(sp.getStringSet("granted_pkgs", new HashSet<String>()));
        SharedPreferences.Editor ed = sp.edit();
        if (granted) {
            set.add(pkg);
            if (uid >= 0) ed.putString("granted_uid_" + pkg, String.valueOf(uid));
        } else {
            set.remove(pkg);
            ed.remove("granted_uid_" + pkg);
        }
        ed.putStringSet("granted_pkgs", set).apply();
    }

    public static GrantResult grant(Context c, String pkg, int uid) {
        return grantInternal(c, pkg, uid, true);
    }

    private static GrantResult grantInternal(Context c, String pkg, int uid, boolean requireDirect) {
        if (!validPackage(pkg) || uid < 0) return new GrantResult(false, "invalid package or uid");
        if (requireDirect) {
            RootExec.probe(c, true);
            if (!"su".equals(RootExec.currentRoute())) {
                String msg = "KernelSU direct su is not active. Acquire root again, then grant.";
                LogBus.err("ksu", msg);
                return new GrantResult(false, msg);
            }
        }
        String helper = prefs(c).getString("grant_helper", "/data/local/tmp/.tiramisu/ksu_grant");
        String script = "G=\"\"; for p in \"" + helper + "\" /data/local/tmp/.tiramisu/ksu_grant"
                + " /data/local/tmp/.4oot/ksu_grant; do if [ -x \"$p\" ]; then G=\"$p\"; break; fi; done; "
                + "if [ -z \"$G\" ]; then echo \"grant helper missing (acquire root first)\"; exit 11; fi; "
                + "MGR=$(stat -c %u /data/user/0/" + MANAGER_PACKAGE + " 2>/dev/null); "
                + "if [ -z \"$MGR\" ]; then echo \"SukiSU Nova manager UID unavailable\"; exit 12; fi; "
                + "\"$G\" \"$MGR\" " + uid + " \"" + pkg + "\" \"$MGR\" " + MANAGER_PACKAGE;
        LogBus.cmd("ksu", "grant " + pkg + " (uid " + uid + ")");
        RootExec.Result res = RootExec.run(c, script, 25);
        String out = res.out.trim();
        boolean ok = out.contains("[+] granted") && !out.contains("[-] failed");
        LogBus.add(ok ? LogBus.OK : LogBus.ERR, "ksu", out.isEmpty() ? "no output (exit " + res.code + ")" : Ui.trim(out, 300));
        if (ok) markGranted(c, pkg, uid, true);
        return new GrantResult(ok, out);
    }

    private static boolean ensureRevokeTool(Context c) {
        RootExec.Result chk = RootExec.run(c,
                "for p in " + REVOKE_TOOL + " /data/local/tmp/.tiramisu/ksu_revoke /data/local/tmp/.4oot/ksu_revoke;"
                        + " do if [ -x \"$p\" ]; then echo \"TOOL=$p\"; break; fi; done", 10);
        if (chk.out.contains("TOOL=")) return true;
        File tmp = new File(c.getCacheDir(), "ksu_revoke");
        try (InputStream in = c.getAssets().open("engine/ksu_revoke");
             FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (Throwable t) {
            LogBus.err("ksu", "revoke helper unpack failed: " + t.getMessage());
            return false;
        }
        RootExec.Result cp = RootExec.run(c, "mkdir -p /data/local/tmp/.aeroroot; cp \"" + tmp.getAbsolutePath()
                + "\" " + REVOKE_TOOL + "; chmod 755 " + REVOKE_TOOL
                + "; test -x " + REVOKE_TOOL + " && echo TOOL_OK", 20);
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
        return cp.out.contains("TOOL_OK");
    }

    /** Remove an app from the KernelSU allowlist so su is denied again. */
    public static GrantResult revoke(Context c, String pkg, int uid) {
        if (!validPackage(pkg) || uid < 0) return new GrantResult(false, "invalid package or uid");
        if (!ensureRevokeTool(c)) {
            String msg = "revoke helper missing (acquire root first)";
            LogBus.err("ksu", msg);
            return new GrantResult(false, msg);
        }
        String script = "H=\"\"; for p in " + REVOKE_TOOL + " /data/local/tmp/.tiramisu/ksu_revoke"
                + " /data/local/tmp/.4oot/ksu_revoke; do if [ -x \"$p\" ]; then H=\"$p\"; break; fi; done; "
                + "if [ -z \"$H\" ]; then echo \"revoke helper missing (acquire root first)\"; exit 11; fi; "
                + "MGR=$(stat -c %u /data/user/0/" + MANAGER_PACKAGE + " 2>/dev/null); "
                + "if [ -z \"$MGR\" ]; then echo \"SukiSU Nova manager UID unavailable\"; exit 12; fi; "
                + "\"$H\" \"$MGR\" " + uid + " \"" + pkg + "\"";
        LogBus.cmd("ksu", "remove superuser from " + pkg + " (uid " + uid + ")");
        RootExec.Result res = RootExec.run(c, script, 25);
        String out = res.out.trim();
        boolean ok = out.contains("[+] revoked") && !out.contains("[-] failed");
        LogBus.add(ok ? LogBus.OK : LogBus.ERR, "ksu", out.isEmpty() ? "no output (exit " + res.code + ")" : Ui.trim(out, 300));
        if (ok) markGranted(c, pkg, uid, false);
        return new GrantResult(ok, out);
    }

    public static GrantResult grantSelf(Context c) {
        // Setup uses this after grant to repair AEROROOT's allowlist entry through ADB.
        return grantInternal(c, c.getPackageName(), android.os.Process.myUid(), false);
    }
}
