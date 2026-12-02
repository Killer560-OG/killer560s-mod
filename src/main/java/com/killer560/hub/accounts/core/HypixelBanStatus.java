package com.killer560.hub.accounts.core;

import java.time.Instant;

/**
 * Result of actually connecting to mc.hypixel.net and reading whatever kick message comes back -
 * there is no public API for Hypixel ban status, so this is the only legitimate way to learn it
 * (the same way a real player finds out: by trying to connect).
 */
public record HypixelBanStatus(Status status, String rawMessage, Instant estimatedExpiry) {

    public enum Status {
        NOT_BANNED,
        BANNED,
        UNKNOWN
    }

    public static HypixelBanStatus notBanned() {
        return new HypixelBanStatus(Status.NOT_BANNED, null, null);
    }

    public static HypixelBanStatus unknown(String reason) {
        return new HypixelBanStatus(Status.UNKNOWN, reason, null);
    }

    /** Classifies a login/configuration/play disconnect message and best-effort extracts a ban length. */
    public static HypixelBanStatus fromKickMessage(String message) {
        if (message == null) {
            return new HypixelBanStatus(Status.UNKNOWN, null, null);
        }
        String lower = message.toLowerCase(java.util.Locale.US);
        if (!lower.contains("ban")) {
            return new HypixelBanStatus(Status.UNKNOWN, message, null);
        }
        Instant expiry = estimateExpiry(message);
        return new HypixelBanStatus(Status.BANNED, message, expiry);
    }

    /** The clock the ban length is added to (a test sets it; real time otherwise). */
    public static volatile java.util.function.LongSupplier clock = System::currentTimeMillis;

    private static final java.util.regex.Pattern FOR_SEGMENT = java.util.regex.Pattern
            .compile("banned for\\s+(.+?)\\s+from", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern SHORT_UNIT = java.util.regex.Pattern
            .compile("(\\d+)\\s*(d|h|m|s)(?:ays?|ours?|ins?|inutes?|ecs?|econds?)?\\b", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern WORD_UNIT = java.util.regex.Pattern
            .compile("(\\d+)\\s*(day|hour|minute|second)s?\\b", java.util.regex.Pattern.CASE_INSENSITIVE);

    /**
     * Hypixel writes "You are temporarily banned for 29d 23h 59m 58s from this server!" (older text: "Length: 29 days 23
     * hours"). Days, hours, minutes and seconds are added to now; null (permanent, or no length found) rather than guessing.
     */
    private static Instant estimateExpiry(String message) {
        java.util.regex.Matcher seg = FOR_SEGMENT.matcher(message);
        java.util.regex.Matcher m = seg.find() ? SHORT_UNIT.matcher(seg.group(1)) : WORD_UNIT.matcher(message);
        long totalSeconds = 0;
        boolean found = false;
        while (m.find()) {
            long n = Long.parseLong(m.group(1));
            totalSeconds += n * switch (Character.toLowerCase(m.group(2).charAt(0))) {
                case 'd' -> 86400L;
                case 'h' -> 3600L;
                case 'm' -> 60L;
                default -> 1L;
            };
            found = true;
        }
        return found ? Instant.ofEpochMilli(clock.getAsLong()).plusSeconds(totalSeconds) : null;
    }

    /** Whether a stored status is a ban still in force at {@code nowMs}: no known end (permanent) or an end in the future. */
    public static boolean inForce(StoredBanStatus s, long nowMs) {
        return s != null && s.status() == Status.BANNED
                && (s.estimatedExpiryEpochMillis() == null || s.estimatedExpiryEpochMillis() > nowMs);
    }
}
