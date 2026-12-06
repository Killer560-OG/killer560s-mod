package com.killer560.hub.util.aimbank;

import com.killer560.hub.util.ModLog;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.random.RandomGenerator;
import java.util.zip.GZIPInputStream;
import org.slf4j.Logger;

/**
 * The aim bank (aimbank-player-1127): about 19,000 pre-made human mouse turns, one 7 ms sampled path each, in the KMAB
 * format (amplitude-sorted index of 32-byte entries, then zigzag-varint sample deltas in angle units, independent of
 * mouse sensitivity). The file is NOT in the jar: it is the theme-asset download {@link #ASSET} (group "aim-bank"), kept
 * once per PC in the shared store, and read here off the render thread the first time a feature asks for it. Until it is
 * on disk {@link #get} returns null and the caller keeps its own formula turn.
 *
 * <p>{@link #pick} chooses a path for one turn: amplitude within 15% (then 30%), direction within 11.25 degrees (then
 * 22.5; no mirroring, the direction changes how a hand moves), an entry time for the target's width class, and a natural
 * landing miss that, scaled and with 0.71 of a mouse count, still lands inside the target. Weighted by {@link #weight},
 * the hook for matching his own recorded turns later. No allocation.
 */
public final class TurnBank {

    private static final Logger LOGGER = ModLog.get("killer560smod-aimbank");
    /** The theme-asset name of the 7 ms bank (gzip). */
    public static final String ASSET = "turns-7ms.kmab.gz";
    private static final int NEVER = 65535;
    private static final long RETRY_NANOS = 120_000_000_000L;

    private static volatile TurnBank loaded;
    private static final AtomicBoolean LOADING = new AtomicBoolean();

    /** The on-demand download store the recorded turns come from. */
    public interface Assets {
        void request(String name);

        void runInBackground(Runnable task);

        /** The cached file, or null while it is not downloaded. */
        Path cachedNow(String name);
    }

    /** Null in a jar without the store: turns use the formula. */
    public static volatile Assets assets;
    private static volatile long lastTry;
    private static volatile boolean tried;
    private static volatile boolean saidMissing;

    private final ByteBuffer b;
    private final int n;
    private final int grid;
    private final double unit;
    private final int index;
    private final int data;
    private final int maxSamples;
    /** Per-path pick weight (all 1 for now). */
    public final float[] weight;

    private TurnBank(byte[] raw) throws IOException {
        b = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        if (raw.length < 32 || !"KMAB".equals(new String(raw, 0, 4, StandardCharsets.US_ASCII))
                || b.getShort(4) != 1 || b.getShort(14) != 32) {
            throw new IOException("not a version 1 KMAB file");
        }
        n = b.getInt(8);
        grid = b.getShort(12) & 0xFFFF;
        unit = b.getDouble(16);
        index = b.getInt(24);
        data = b.getInt(28);
        if (n <= 0 || grid <= 0 || data != index + 32 * n || data > raw.length) {
            throw new IOException("bad KMAB header");
        }
        int max = 1;
        for (int i = 0; i < n; i++) {
            max = Math.max(max, samples(i));
        }
        maxSamples = max;
        weight = new float[n];
        Arrays.fill(weight, 1f);
    }

    /**
     * The bank, or null while it is not loaded: the first call (and one every 2 minutes after a miss) queues the read on
     * the theme-asset thread. A field read otherwise, safe on the render thread.
     */
    public static TurnBank get() {
        TurnBank t = loaded;
        if (t != null || assets == null || LOADING.get()) {
            return t;
        }
        long now = System.nanoTime();
        if (tried && now - lastTry < RETRY_NANOS) {
            return null;
        }
        if (LOADING.compareAndSet(false, true)) {
            tried = true;
            lastTry = now;
            assets.request(ASSET); // downloads it once its release is published; a cached copy is used either way
            assets.runInBackground(TurnBank::loadNow);
        }
        return null;
    }

    private static void loadNow() {
        try {
            Path p = assets.cachedNow(ASSET);
            if (p == null) {
                if (!saidMissing) {
                    saidMissing = true;
                    LOGGER.info("[AimBank] the human turn paths are not downloaded yet: turns use the formula meanwhile");
                }
                return;
            }
            loaded = read(p);
            LOGGER.info("[AimBank] loaded {} human turn paths ({} ms grid)", loaded.n, loaded.grid);
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("[AimBank] could not read the human turn paths ({}): turns use the formula", e.toString());
        } finally {
            LOADING.set(false);
        }
    }

    /** Reads a .kmab or .kmab.gz file. Blocking. */
    static TurnBank read(Path p) throws IOException {
        byte[] raw;
        if (p.getFileName().toString().endsWith(".gz")) {
            try (InputStream in = new GZIPInputStream(Files.newInputStream(p), 1 << 16)) {
                raw = in.readAllBytes();
            }
        } else {
            raw = Files.readAllBytes(p);
        }
        return new TurnBank(raw);
    }

    public int size() { return n; }

    /** Sample spacing, ms. */
    public int gridMs() { return grid; }

    /** The longest path, in samples (a {@link BankTurn}'s capacity). */
    public int maxSamples() { return maxSamples; }

    private int entry(int i) { return index + 32 * i; }

    int samples(int i) { return b.getShort(entry(i) + 4) & 0xFFFF; }

    /** The path's own amplitude, degrees. */
    public double amplitude(int i) { return (b.getShort(entry(i) + 6) & 0xFFFF) / 100.0; }

    /** The path's own direction, degrees, 0 = yaw right, 90 = up, counter-clockwise. */
    public double direction(int i) { return (b.getShort(entry(i) + 8) & 0xFFFF) / 100.0; }

    /**
     * Decodes path {@code i} into {@code x}/{@code y} (degrees, x = yaw right, y = up, cumulative from 0). Returns the
     * sample count.
     */
    int decode(int i, double[] x, double[] y) {
        int count = samples(i);
        int pos = data + b.getInt(entry(i));
        long ax = 0;
        long ay = 0;
        for (int k = 0; k < count; k++) {
            for (int axis = 0; axis < 2; axis++) {
                long v = 0;
                int shift = 0;
                int c;
                do {
                    c = b.get(pos++) & 0xFF;
                    v |= (long) (c & 0x7F) << shift;
                    shift += 7;
                } while ((c & 0x80) != 0);
                long d = (v >>> 1) ^ -(v & 1);
                if (axis == 0) {
                    ax += d;
                } else {
                    ay += d;
                }
            }
            x[k] = ax * unit;
            y[k] = ay * unit;
        }
        return count;
    }

    /**
     * A path for a turn of {@code amp} degrees toward {@code dirDeg} (0 = right, 90 = up) into a target {@code widthDeg}
     * wide, at {@code dpc} degrees per mouse count; -1 when none fits (the caller keeps its own turn).
     */
    public int pick(double amp, double dirDeg, double widthDeg, double dpc, RandomGenerator r) {
        for (int stage = 0; stage < 3; stage++) {
            double sum = scan(stage, amp, dirDeg, widthDeg, dpc, -1);
            if (sum > 0) {
                return (int) scan(stage, amp, dirDeg, widthDeg, dpc, r.nextDouble() * sum);
            }
        }
        return -1;
    }

    /** Testkit: how many paths pass {@link #pick}'s filter at {@code stage} (0: 15% / 11.25, 1: 30% / 11.25, 2: 30% / 22.5). */
    public int candidates(int stage, double amp, double dirDeg, double widthDeg, double dpc) {
        int count = 0;
        double at = stage == 0 ? 0.15 : 0.30;
        int lo = lowerBound((int) Math.floor(amp / (1 + at) * 100) - 1);
        for (int i = lo; i < n && amplitude(i) <= amp * (1 + at) + 0.01; i++) {
            if (fits(i, stage, amp, dirDeg, widthDeg, dpc)) {
                count++;
            }
        }
        return count;
    }

    /** {@code target < 0}: the weight sum of the stage's paths; else the index where the running sum passes it. */
    private double scan(int stage, double amp, double dirDeg, double widthDeg, double dpc, double target) {
        double at = stage == 0 ? 0.15 : 0.30;
        int lo = lowerBound((int) Math.floor(amp / (1 + at) * 100) - 1);
        double sum = 0;
        int last = -1;
        for (int i = lo; i < n && amplitude(i) <= amp * (1 + at) + 0.01; i++) {
            if (!fits(i, stage, amp, dirDeg, widthDeg, dpc)) {
                continue;
            }
            sum += weight[i];
            last = i;
            if (target >= 0 && sum > target) {
                return i;
            }
        }
        return target >= 0 ? last : sum;
    }

    private boolean fits(int i, int stage, double amp, double dirDeg, double widthDeg, double dpc) {
        double at = stage == 0 ? 0.15 : 0.30;
        double dt = stage == 2 ? 22.5 : 11.25;
        double s = amp / amplitude(i);
        if (Math.abs(Math.log(s)) > Math.log1p(at)) {
            return false;
        }
        double dd = (direction(i) - dirDeg + 180) % 360;
        if (dd < 0) {
            dd += 360;
        }
        if (Math.abs(dd - 180) > dt) {
            return false;
        }
        int e = entry(i);
        int enterOff = widthDeg >= 8 ? 14 : widthDeg >= 4 ? 12 : 10;
        if ((b.getShort(e + enterOff) & 0xFFFF) == NEVER) {
            return false;
        }
        double miss = Math.hypot(b.getShort(e + 22) / 1000.0, b.getShort(e + 24) / 1000.0);
        return miss * s + 0.71 * dpc < widthDeg / 2;
    }

    /** First index whose amplitude (0.01 degrees) is at least {@code amp100}. */
    private int lowerBound(int amp100) {
        int lo = 0;
        int hi = n;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if ((b.getShort(entry(mid) + 6) & 0xFFFF) < amp100) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    // ---- testkit (1127-logic-aimbank-*, 1127-hx-*-aimbank)

    /** Loads {@code file} (.kmab or .kmab.gz) now, in place of the download. */
    public static void loadForTest(Path file) throws IOException {
        loaded = read(file);
    }

    /** Forgets the bank (the next {@link #get} looks for the download again at once). */
    public static void resetForTest() {
        loaded = null;
        tried = false;
        saidMissing = false;
    }

    public static boolean isLoadedForTest() { return loaded != null; }
}
