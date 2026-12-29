package com.a2studio.aurora;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** In-memory log shared by the engine, shield, tweaks and the Console screen. */
public final class LogBus {
    public static final int INFO = 0;
    public static final int OK = 1;
    public static final int WARN = 2;
    public static final int ERR = 3;
    public static final int CMD = 4;
    public static final int STAGE = 5;
    public static final int ACCENT = 6;

    private static final int MAX_ENTRIES = 1200;
    private static final ArrayList<Entry> ENTRIES = new ArrayList<>();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    public static final class Entry {
        public final long time;
        public final int level;
        public final String tag;
        public final String msg;

        Entry(long time, int level, String tag, String msg) {
            this.time = time;
            this.level = level;
            this.tag = tag == null ? "A2" : tag;
            this.msg = msg == null ? "" : msg;
        }
    }

    public interface Listener {
        void onLog(Entry entry);
    }

    private LogBus() {
    }

    public static void addListener(Listener l) {
        if (l != null && !LISTENERS.contains(l)) LISTENERS.add(l);
    }

    public static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    public static synchronized List<Entry> snapshot() {
        return new ArrayList<>(ENTRIES);
    }

    public static synchronized void clear() {
        ENTRIES.clear();
    }

    public static void add(int level, String tag, String msg) {
        Entry e = new Entry(System.currentTimeMillis(), level, tag, msg);
        synchronized (LogBus.class) {
            ENTRIES.add(e);
            while (ENTRIES.size() > MAX_ENTRIES) ENTRIES.remove(0);
        }
        for (Listener l : LISTENERS) {
            try {
                l.onLog(e);
            } catch (Throwable ignored) {
            }
        }
    }

    public static void i(String tag, String msg) {
        add(INFO, tag, msg);
    }

    public static void ok(String tag, String msg) {
        add(OK, tag, msg);
    }

    public static void warn(String tag, String msg) {
        add(WARN, tag, msg);
    }

    public static void err(String tag, String msg) {
        add(ERR, tag, msg);
    }

    public static void cmd(String tag, String msg) {
        add(CMD, tag, msg);
    }

    public static void stage(String tag, String msg) {
        add(STAGE, tag, msg);
    }

    public static void accent(String tag, String msg) {
        add(ACCENT, tag, msg);
    }
}
