package com.a2studio.aurora;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** KernelSU allowlist helper: grants app UIDs through the bundled ksu_grant tool. */
public final class Ksu {
    public static final String MANAGER_PACKAGE = "com.sukisu.nova";
    private static final Set<String> KNOWN_GAMES = new HashSet<>();

    static {
        KNOWN_GAMES.add("com.playgilla.gilla");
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

        public boolean isGilla() {
            return "com.playgilla.gilla".equals(pkg);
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
        return c.getSharedPreferences("a2root", Context.MODE_PRIVATE);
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
            if (a.isGilla() != b.isGilla()) return a.isGilla() ? -1 : 1;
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

    public static boolean isGrantedLocally(Context c, String pkg) {
        return prefs(c).getStringSet("granted_pkgs", new HashSet<String>()).contains(pkg);
    }

    public static void markGranted(Context c, String pkg, boolean granted) {
        SharedPreferences sp = prefs(c);
        Set<String> set = new HashSet<>(sp.getStringSet("granted_pkgs", new HashSet<String>()));
        if (granted) set.add(pkg);
        else set.remove(pkg);
        sp.edit().putStringSet("granted_pkgs", set).apply();
    }

    public static void forgetGrants(Context c) {
        prefs(c).edit().remove("granted_pkgs").apply();
    }

    public static GrantResult grant(Context c, String pkg, int uid) {
        if (!validPackage(pkg) || uid < 0) return new GrantResult(false, "invalid package or uid");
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
        if (ok) markGranted(c, pkg, true);
        return new GrantResult(ok, out);
    }

    public static GrantResult grantSelf(Context c) {
        return grant(c, c.getPackageName(), android.os.Process.myUid());
    }
}
