package com.killer560.hub.killswitch;

import java.lang.invoke.MethodHandles;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One on/off setting as the block list sees it. The build ({@code tools/killswitch/WeaveSwitches.java}) sends every read
 * and write of a settings class's boolean field through {@link #read} and {@link #write}. A block can only make a setting
 * read off: nothing here can turn one on, and the field keeps the player's own value. A settings class's
 * {@code isX(key)} goes through {@link #readKeyed}, one switch per key.
 */
public final class Switch {

    static final int FREE = 0;
    /** Reads as before until its own off path writes it: that path then runs in full. */
    static final int TURNING_OFF = 1;
    static final int BLOCKED = 2;

    private static final Map<String, Switch> ALL = new ConcurrentHashMap<>();
    /** Table settings, by getter and then key. Filled only while a tab is resolved, so it holds rows of the menu. */
    private static final Map<String, Map<Object, Switch>> KEYED = new ConcurrentHashMap<>();
    /** False while nothing is blocked: a read then costs this one check. */
    static volatile boolean watching;
    /** Inside a method that reads or writes a settings file on this thread, which sees the player's own values. */
    private static final ThreadLocal<int[]> FILE = ThreadLocal.withInitial(() -> new int[1]);
    /** The setting the client thread read last: the one the row being built shows. */
    private static Switch last;
    static Thread client;
    /** While a tab is built to learn which setting each row shows, what was read since the last row: all but {@link #dark}
     *  read on there, so {@code a && b} is read to its end. */
    static List<Switch> reads;
    static Switch dark;

    /** {@code settings/class#field}. */
    final String id;
    /** Kept in no file: once off it stays off. */
    private final boolean runtime;
    /** One key of a table: it has no field of its own, so its off path is not run. */
    final boolean keyed;
    volatile int state;

    private Switch(String id, boolean runtime, boolean keyed) {
        this.id = id;
        this.runtime = runtime;
        this.keyed = keyed;
    }

    /** Called by the woven classes' constants, once per class and field. */
    public static Switch of(MethodHandles.Lookup lookup, String name, Class<?> type, String id) {
        return ALL.computeIfAbsent(id, k -> new Switch(k, name.equals("runtime"), false));
    }

    public static boolean read(boolean value, Switch s) {
        return watching ? s.watched(value) : value;
    }

    /** {@code value} is what the table {@code owner} holds for {@code key}. */
    public static boolean readKeyed(boolean value, Object key, String owner) {
        if (!watching || key == null) {
            return value;
        }
        Map<Object, Switch> table = KEYED.get(owner);
        Switch s = table == null ? null : table.get(key);
        if (s == null) {
            if (reads == null || Thread.currentThread() != client) {
                return value;
            }
            s = KEYED.computeIfAbsent(owner, o -> new ConcurrentHashMap<>()).computeIfAbsent(key,
                    k -> new Switch(owner + "(" + (k instanceof Enum<?> e ? e.name() : k instanceof Class<?> c ? c.getSimpleName() : k) + ")", false, true));
        }
        return s.watched(value);
    }

    /** For a field of a settings class several features extend; {@code key} is the feature's own class. */
    public static boolean writeKeyed(boolean value, boolean old, Object key, String owner) {
        Map<Object, Switch> table = watching ? KEYED.get(owner) : null;
        Switch s = table == null ? null : table.get(key);
        return s == null ? value : write(value, old, s);
    }

    /** For a switch that is null until it is first pressed. */
    public static Boolean read(Boolean value, Switch s) {
        if (!watching) {
            return value;
        }
        if (!s.watched(true)) {
            return Boolean.FALSE;
        }
        return reads != null && Thread.currentThread() == client ? Boolean.TRUE : value;
    }

    public static Boolean write(Boolean value, Boolean old, Switch s) {
        boolean on = Boolean.TRUE.equals(value);
        return !watching || write(on, !on, s) == on ? value : old;
    }

    private boolean watched(boolean value) {
        if (Thread.currentThread() == client) {
            last = this;
            if (reads != null) {
                reads.add(this);
                return this != dark;
            }
        }
        return value && (state != BLOCKED || FILE.get()[0] > 0);
    }

    /** What the field gets when {@code value} is written over {@code old}. */
    public static boolean write(boolean value, boolean old, Switch s) {
        if (!watching || s.state == FREE || FILE.get()[0] > 0) {
            return value;
        }
        if (!value) {
            s.state = BLOCKED;
            if (s.runtime) {
                return false;
            }
        } else if (s.state == BLOCKED) {
            KillSwitch.refused(s);
        }
        return old;
    }

    public static void fileBegin() {
        FILE.get()[0]++;
    }

    public static void fileEnd() {
        FILE.get()[0]--;
    }

    /** The key part of a table switch's id. */
    String key() {
        return id.substring(id.indexOf('('));
    }

    /** The setting read last on the client thread, once. */
    static Switch takeLast() {
        Switch s = last;
        last = null;
        return s;
    }
}
