package com.killer560.hub.crashreport;

import com.sun.management.HotSpotDiagnosticMXBean;

import java.lang.management.ManagementFactory;

/**
 * Microsoft's Java 25 (the one the Minecraft launcher installs) shrinks the heap from a timer thread without
 * G1's lock, which can abort the game with "master free list MT safety protocol" (microsoft/openjdk#677).
 * A delay no region ever reaches means it never shrinks. Other Javas have no such flag.
 */
public final class HeapShrinkGuard {

    /** Set once {@link #apply} has run. */
    public static volatile boolean ran;

    private HeapShrinkGuard() {
    }

    /** True when this Java has the faulty shrink and it is now held off. */
    public static boolean apply() {
        ran = true;
        try {
            ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class)
                    .setVMOption("G1UncommitDelayMillis", Long.toString(Long.MAX_VALUE));
            return true;
        } catch (Throwable noSuchFlag) {
            return false;
        }
    }
}
