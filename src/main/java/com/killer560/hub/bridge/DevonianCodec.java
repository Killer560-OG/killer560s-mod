package com.killer560.hub.bridge;

import com.killer560.hub.util.ModNet;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Collection;
import java.util.HexFormat;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Devonian's party-socket wire format: plain bracketed text frames, not JSON. Pure, no Minecraft classes. */
public final class DevonianCodec {

    /** Plain {@code ws://}, no TLS, despite the host name. */
    public static final String URL = ModNet.url("devonian-ws", "ws://wss.docilelm.top/");
    static final String KEY_NAME = "devonianwebsocket";

    public static final String PARTY_LEAVE = "PartyLeave";
    /** Sent before intentionally dropping the socket. */
    public static final String DISCONNECT = "Disconnect";
    /** Bare server text asking us to re-announce our party. */
    public static final String REANNOUNCE = "3002";

    private static final Pattern ROOM_SECRETS = Pattern.compile("^RoomSecrets\\[(\\d+)/(\\d+), (\\d+)]$");
    private static final Pattern SECRET_TRACKER = Pattern.compile("^SecretTracker\\[(\\w{1,16}), (\\d+)]$");
    private static final Pattern IGN = Pattern.compile("^[A-Za-z0-9_]{1,16}$");

    private static final int MAX_SECRETS = 999;
    private static final int MAX_ROOM_ID = 9_999;

    private DevonianCodec() {
    }

    /** The joinServer serverId: UNSIGNED, unpadded hex of SHA1("devonianwebsocket" + r), unlike vanilla's signed hash. */
    public static String serverIdHash(String r) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1")
                    .digest((KEY_NAME + r).getBytes(StandardCharsets.UTF_8));
            return new BigInteger(1, digest).toString(16);
        } catch (Exception e) {
            throw new IllegalStateException("SHA-1 unavailable", e);
        }
    }

    /** Carries the RAW random {@code r}, not its hash; null if the name is not a plain Minecraft name. */
    public static String authenticate(String ign, String r) {
        if (ign == null || !IGN.matcher(ign).matches() || r == null || r.isEmpty()) {
            return null;
        }
        return "Authenticate[" + ign + ", " + r + "]";
    }

    /**
     * Devonian's {@code Party.hashParty()} (Party.kt, since 2026-09-01, every Modrinth release from 1.33.9 on): the
     * lowercase hex SHA-256 of the distinct member UUIDs, sorted by {@link UUID#compareTo}, as canonical dashed text
     * joined with ",", members = the Hypixel party's UUIDs INCLUDING the local player. (Before that it was the int
     * sum of {@code hashCode()}, spec 1.3: a bridge still sending that sits alone in a room.)
     */
    public static String partyHash(Collection<UUID> members) {
        try {
            String joined = members.stream().distinct().sorted().map(UUID::toString).collect(Collectors.joining(","));
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(joined.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** True for a hash {@link #partyHash} could have made (64 lowercase hex characters). */
    static boolean isPartyHash(String s) {
        return s != null && s.matches("[0-9a-f]{64}");
    }

    /** Spec 1.3 ({@code WebsocketClient.kt}, {@code "Party[${Party.partyHash}]"}). */
    public static String party(String partyHash) {
        return "Party[" + partyHash + "]";
    }

    /** Null if out of range; Devonian would drop it anyway. */
    public static String roomSecrets(int found, int total, int devonianRoomId) {
        if (found < 0 || total < 0 || found > total || total > MAX_SECRETS
                || devonianRoomId < 0 || devonianRoomId > MAX_ROOM_ID) {
            return null;
        }
        return "RoomSecrets[" + found + "/" + total + ", " + devonianRoomId + "]";
    }

    /** Everything Devonian's server can send that we understand. */
    public sealed interface Message permits Reannounce, RoomSecrets, SecretTracker {
    }

    public record Reannounce() implements Message {
    }

    public record RoomSecrets(int found, int total, int devonianRoomId) implements Message {
    }

    public record SecretTracker(String ign, int secrets) implements Message {
    }

    /** Null for anything unknown, malformed or out of range. */
    public static Message decode(String text) {
        if (text == null || text.length() > 256) {
            return null;
        }
        if (REANNOUNCE.equals(text)) {
            return new Reannounce();
        }
        Matcher m = ROOM_SECRETS.matcher(text);
        if (m.matches()) {
            int found = parse(m.group(1), MAX_SECRETS);
            int total = parse(m.group(2), MAX_SECRETS);
            int id = parse(m.group(3), MAX_ROOM_ID);
            return found < 0 || total < 0 || id < 0 || found > total ? null : new RoomSecrets(found, total, id);
        }
        m = SECRET_TRACKER.matcher(text);
        if (m.matches()) {
            int secrets = parse(m.group(2), MAX_SECRETS);
            if (secrets < 0 || !IGN.matcher(m.group(1)).matches()) {
                return null; // \w also matches non-ASCII letters; a real IGN never contains them
            }
            return new SecretTracker(m.group(1), secrets);
        }
        return null;
    }

    /** -1 if it has too many digits or exceeds {@code max}. */
    private static int parse(String digits, int max) {
        if (digits.length() > 6) {
            return -1;
        }
        int v = Integer.parseInt(digits);
        return v > max ? -1 : v;
    }
}
