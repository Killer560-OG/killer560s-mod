package com.killer560.hub.phonelink;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;

/**
 * The encrypted line to one paired phone. Every connection makes new keys from a fresh nonce of each side, and inside one the counter
 * must rise by exactly one, so nothing recorded can be played again. The keys in use stay until a message under the new ones is valid:
 * a forged hello breaks nothing.
 */
public final class PhoneChannel {

    private static final class Keys {
        private final byte[] in, out;
        private long inCount, outCount;

        private Keys(byte[] root, byte[] salt) {
            in = PhoneCrypto.hkdf(root, salt, "p2c", 32);
            out = PhoneCrypto.hkdf(root, salt, "c2p", 32);
        }
    }

    private final byte[] root;
    private final String room;
    private Keys keys, next;

    public PhoneChannel(byte[] root) {
        this.root = root;
        this.room = PhoneCrypto.linkRoom(root);
    }

    /** The answer to the phone's hello, or null when it is not one. */
    public String hello(JsonObject m) {
        byte[] theirs;
        try {
            theirs = PhoneCrypto.unb64(m.get("n").getAsString());
        } catch (RuntimeException e) {
            return null;
        }
        if (theirs.length != 16) return null;
        byte[] mine = PhoneCrypto.random(16);
        next = new Keys(root, PhoneCrypto.cat(mine, theirs));
        return "{\"t\":\"hi\",\"v\":1,\"n\":\"" + PhoneCrypto.b64(mine) + "\",\"re\":\"" + PhoneCrypto.b64(theirs) + "\"}";
    }

    /** What the phone said, or null when this frame is not its next message. */
    public JsonObject open(JsonObject m) {
        try {
            long c = m.get("c").getAsLong();
            byte[] sealed = PhoneCrypto.unb64(m.get("d").getAsString());
            byte[] plain = open(next, c, sealed);
            if (plain != null) {
                keys = next;
                next = null;
            } else {
                plain = open(keys, c, sealed);
            }
            if (plain == null) return null;
            keys.inCount = c;
            JsonElement body = JsonParser.parseString(new String(plain, StandardCharsets.UTF_8));
            return body.isJsonObject() ? body.getAsJsonObject() : null;
        } catch (RuntimeException | StackOverflowError e) {
            return null;
        }
    }

    private byte[] open(Keys k, long c, byte[] sealed) {
        return k == null || c != k.inCount + 1 ? null : PhoneCrypto.open(k.in, c, aad("p2c", c), sealed);
    }

    private String aad(String dir, long c) { return "k560phone|1|" + dir + "|" + room + "|" + c; }

    /** Whether the phone has proven itself on this connection: nothing may be sent before. */
    public boolean ready() { return keys != null; }

    public String seal(JsonObject body) {
        long c = ++keys.outCount;
        byte[] sealed = PhoneCrypto.seal(keys.out, c, aad("c2p", c), body.toString().getBytes(StandardCharsets.UTF_8));
        return "{\"t\":\"m\",\"c\":" + c + ",\"d\":\"" + PhoneCrypto.b64(sealed) + "\"}";
    }

    /** The connection is gone: the next one starts with a hello. */
    public void reset() { keys = next = null; }
}
