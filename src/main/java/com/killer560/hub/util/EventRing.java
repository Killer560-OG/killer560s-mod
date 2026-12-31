package com.killer560.hub.util;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;

/**
 * The bug report's event recorder (bugreport-log-1202): a fixed ring of typed events kept in memory only, so a report made
 * after a run still shows what happened during it. Eight preallocated int arrays ({@value #CAP} events, 32 bytes each,
 * 8 MB), nothing is allocated, formatted or written when an event is recorded; text is built only when a report is made
 * ({@link #render}). The ring is never cleared (a world change keeps it) and never grows: the oldest event is overwritten.
 * Free text goes in a second preallocated ring of {@value #TEXTS} strings the caller built anyway at a state change; an
 * event whose text has been overwritten reads "(text expired)". Pure Java (no Minecraft class), because it is called from
 * mixins and from {@link ModLog}-era code alike. Everything leaves the PC only when the player sends a report.
 */
public final class EventRing {

    public static final int CAP = 1 << 18;
    private static final int MASK = CAP - 1;
    private static final int TEXTS = 4096;
    private static final int MAX_TEXT = 220;
    private static final int MAX_STRS = 1024;

    public static final int K_STALL = 1, K_POS = 2, K_SRVPOS = 3, K_CORR = 4, K_OUT = 5, K_BLOCK = 6, K_CONT = 7, K_WORLD = 8,
            K_FLOOR = 9, K_PHASE = 10, K_ROOM = 11, K_CONFIG = 12, K_STATE = 13, K_PARTY = 14, K_PING = 15, K_SRVGAP = 16,
            K_GC = 17, K_ACT = 18, K_DENY = 19;

    /** Read by every hook first; false = nothing is recorded and the arrays are released ({@link #enable}). */
    public static volatile boolean on;
    /** Client tick counter, advanced by {@code bugreport/EventLog.tick}. */
    public static volatile int tick;

    private static final AtomicLong SEQ = new AtomicLong();
    private static final AtomicLong TSEQ = new AtomicLong();
    private static final long BASE = System.currentTimeMillis();
    private static final ConcurrentHashMap<String, Integer> STR_ID = new ConcurrentHashMap<>();
    private static final String[] STRS = new String[MAX_STRS];
    private static int strCount = 1;
    private static int[] tm, tk, kd, ea, eb, ec, ed, ee;
    private static String[] texts;

    private EventRing() {
    }

    /** Allocates (on) or releases (off) the ring; the events already recorded stay while it is on. */
    public static synchronized void enable(boolean want) {
        if (want && tm == null) {
            tm = new int[CAP]; tk = new int[CAP]; kd = new int[CAP];
            ea = new int[CAP]; eb = new int[CAP]; ec = new int[CAP]; ed = new int[CAP]; ee = new int[CAP];
            texts = new String[TEXTS];
        } else if (!want) {
            on = false;
            tm = null; tk = null; kd = null; ea = null; eb = null; ec = null; ed = null; ee = null; texts = null;
            SEQ.set(0);
            TSEQ.set(0);
        }
        on = want;
    }

    /** Records one event: no allocation, no formatting. Safe from any thread; a torn read of the newest event is harmless. */
    public static void rec(int kind, int a, int b, int c, int d, int e) {
        int[] t = tm;
        if (!on || t == null) return;
        int i = (int) (SEQ.getAndIncrement() & MASK);
        t[i] = (int) (System.currentTimeMillis() - BASE);
        tk[i] = tick;
        kd[i] = kind;
        ea[i] = a; eb[i] = b; ec[i] = c; ed[i] = d; ee[i] = e;
    }

    /** An id for a name from a small fixed set (feature, key, reason class); more than {@value #MAX_STRS} distinct ones read "?". */
    public static int str(String s) {
        if (s == null) return 0;
        Integer id = STR_ID.get(s);
        if (id != null) return id;
        synchronized (STRS) {
            if (strCount >= MAX_STRS) return 0;
            STRS[strCount] = s;
            STR_ID.put(s, strCount);
            return strCount++;
        }
    }

    /** Stores free text in the text ring and returns its sequence number for an event field. */
    public static int text(String s) {
        String[] t = texts;
        if (t == null || s == null) return -1;
        long q = TSEQ.getAndIncrement();
        t[(int) (q & (TEXTS - 1))] = s.length() > MAX_TEXT ? s.substring(0, MAX_TEXT) : s;
        return (int) q;
    }

    /** A feature's decision at a transition, with a short reason (never per tick). */
    public static void state(String feature, String text) {
        if (on) rec(K_STATE, str(feature), text(text), 0, 0, 0);
    }

    /** Party data: dir 0 queued, 1 sent, 2 dropped (queue full / sharing off), 3 received; key is the packet kind. */
    public static void party(int dir, String key, int depth, long ageMs) {
        if (on) rec(K_PARTY, dir, str(key), depth, (int) Math.min(ageMs, Integer.MAX_VALUE), 0);
    }

    /** Events recorded so far (not capped at {@link #CAP}). */
    public static long count() { return SEQ.get(); }

    public static long bytesInUse() { return tm == null ? 0 : 8L * 4 * CAP; }

    private static String strOf(int id) { return id <= 0 || id >= MAX_STRS || STRS[id] == null ? "?" : STRS[id]; }

    private static String textOf(int q) {
        String[] t = texts;
        if (t == null || q < 0 || TSEQ.get() - q > TEXTS) return "(text expired)";
        String s = t[q & (TEXTS - 1)];
        return s == null ? "(text expired)" : s;
    }

    private static float f(int bits) { return Float.intBitsToFloat(bits); }

    private static String actor(int id) {
        ActionGate.Actor[] a = ActionGate.Actor.values();
        return id <= 0 || id > a.length ? "player/other" : a[id - 1].name();
    }

    /**
     * The events as text, oldest first, at most about {@code maxChars} characters (the oldest events are left out and the
     * header says how many). {@code scrub} is applied to every line that carries free text. Worker thread only.
     */
    public static String render(int maxChars, UnaryOperator<String> scrub) {
        int[] T = tm;
        long end = SEQ.get();
        if (T == null || end == 0) return "No events recorded (the event log is off, or nothing has happened yet).\n";
        long first = Math.max(0, end - CAP);
        long cut = Math.max(first, end - maxChars / 70);
        long nowMs = System.currentTimeMillis();
        int nowRel = (int) (nowMs - BASE);
        int off = java.util.TimeZone.getDefault().getOffset(nowMs);
        StringBuilder sb = new StringBuilder(Math.min(maxChars, (int) Math.min(Integer.MAX_VALUE / 2, (end - cut) * 64)));
        sb.append("Event log: ").append(end - cut).append(" events kept in memory of ").append(end).append(" recorded this session");
        if (cut > first) sb.append(" (the ").append(cut - first).append(" oldest left out: size limit)");
        else if (end > CAP) sb.append(" (the ").append(end - CAP).append(" oldest were overwritten: the ring holds ").append(CAP).append(')');
        sb.append(".\nColumns: clock time, client tick, KIND, details. Positions are blocks, angles degrees, ms milliseconds.\n")
                .append("POS = the player's position when it changed (sampled every 2nd tick); SRVPOS = a server position packet (distance moved);\n")
                .append("OUT = a packet we sent (actor = what asked for it, 'player/other' if no automation held the tick); BLOCK = the server's\n")
                .append("answer for a block we clicked or dug; PARTY = party data queued/sent/dropped/received with queue depth and age.\n");
        float px = Float.NaN, pz = 0;
        int ptk = 0;
        for (long s = cut; s < end; s++) {
            int i = (int) (s & MASK);
            long wall = nowMs - (nowRel - T[i]);
            int day = (int) (((wall + off) % 86_400_000L + 86_400_000L) % 86_400_000L);
            int k = kd[i];
            if (k == K_WORLD || k == K_FLOOR) sb.append("===== ");
            sb.append(String.format("%02d:%02d:%02d.%03d", day / 3_600_000, day / 60_000 % 60, day / 1000 % 60, day % 1000))
                    .append(" t=").append(tk[i]).append(' ');
            int a = ea[i], b = eb[i], c = ec[i], d = ed[i], e = ee[i];
            String line;
            switch (k) {
                case K_STALL -> line = "STALL the game's tick loop waited " + a + " ms";
                case K_POS -> {
                    float x = f(a), z = f(c);
                    String v = Float.isNaN(px) || tk[i] <= ptk ? "" : String.format(" speed %.3f b/t",
                            Math.hypot(x - px, z - pz) / (tk[i] - ptk));
                    px = x; pz = z; ptk = tk[i];
                    line = String.format("POS %.2f %.2f %.2f yaw %.1f pitch %.1f slot %d%s%s%s%s", x, f(b), z, f(d),
                            (short) (e & 0xFFFF) / 100f, (e >> 16) & 15, (e & (1 << 20)) != 0 ? " ground" : " air",
                            (e & (1 << 21)) != 0 ? " sprint" : "", (e & (1 << 22)) != 0 ? " sneak" : "", v);
                }
                case K_SRVPOS -> line = String.format("SRVPOS server moved us %.2f %.2f %.2f (%.2f blocks), turned %.1f", a / 100f,
                        b / 100f, c / 100f, Math.sqrt((double) a * a + (double) b * b + (double) c * c) / 100.0, d / 10f);
                case K_CORR -> line = "CORRECTION " + strOf(a) + ": " + textOf(b) + String.format(" (%.2f blocks)", c / 100f);
                case K_OUT -> line = "OUT " + outName(a & 0xFF) + " by " + actor(a >>> 8) + outDetail(a & 0xFF, b, c, d, e);
                case K_BLOCK -> line = "BLOCK answer " + a + " ms after our click at " + b + " " + c + " " + d + ": state " + e;
                case K_CONT -> line = "CONTAINER " + (a == 0 ? "opened" : a == 1 ? "closed by server" : "closed by us") + " id " + b
                        + (c >= 0 ? " title " + textOf(c) : "");
                case K_WORLD -> line = a == 0 ? "world gone (no level)" : "world changed (level #" + Integer.toHexString(b) + ")";
                case K_FLOOR -> line = "floor " + strOf(a) + " (was " + strOf(b) + ")";
                case K_PHASE -> line = "boss phase " + (a == 1 ? "started" : "ended");
                case K_ROOM -> line = "ROOM cell " + a + " type " + strOf(b);
                case K_CONFIG -> line = "SETTING " + textOf(a);
                case K_STATE -> line = "STATE " + strOf(a) + ": " + textOf(b);
                case K_PARTY -> line = "PARTY " + (a == 0 ? "queued" : a == 1 ? "sent" : a == 2 ? "DROPPED" : "received") + " " + strOf(b)
                        + " queue " + c + (d > 0 ? " age " + d + " ms" : "");
                case K_PING -> line = "PING " + a + " ms";
                case K_SRVGAP -> line = "SERVER no time packet for " + a + " ms";
                case K_GC -> line = "GC " + a + " ms of pauses in the last second";
                case K_ACT -> line = "ACTION granted to " + actor(a);
                case K_DENY -> line = "ACTION held back from " + actor(a) + ": " + strOf(b);
                default -> line = "kind " + k;
            }
            sb.append(k == K_CORR || k == K_CONFIG || k == K_STATE || k == K_CONT ? scrub.apply(line) : line).append('\n');
        }
        return sb.toString();
    }

    private static String outName(int sub) {
        return switch (sub) {
            case 1 -> "use_item_on (block click)";
            case 2 -> "use_item";
            case 3 -> "dig/player action";
            case 4 -> "container click";
            case 5 -> "container close";
            case 6 -> "hotbar swap";
            case 7 -> "attack/interact";
            case 8 -> "swing";
            case 9 -> "teleport accept";
            case 10 -> "command";
            case 11 -> "attack/interact NOT SENT (held or canceled inside the client)";
            case 12 -> "click on an entity made NO attack/interact";
            default -> "packet " + sub;
        };
    }

    private static String outDetail(int sub, int b, int c, int d, int e) {
        return switch (sub) {
            case 1 -> " at " + b + " " + c + " " + d + " face " + e;
            case 3 -> " action " + e + " at " + b + " " + c + " " + d;
            case 4 -> " container " + b + " slot " + c + " button " + d + " type " + e;
            case 5, 9 -> " id " + b;
            case 6 -> " to slot " + b;
            case 7 -> (e == 1 ? " attack" : " interact") + " on entity " + b + " " + textOf(c);
            case 11, 12 -> " on entity " + b + " " + textOf(c);
            default -> "";
        };
    }
}
