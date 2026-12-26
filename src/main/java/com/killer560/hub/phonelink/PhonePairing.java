package com.killer560.hub.phonelink;

import com.google.gson.JsonObject;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;

/**
 * The PC's side of one pairing. The PC commits to its key before it sees the phone's, so whoever sits between the two cannot search for
 * keys that give the same six digits; the player types the digits his phone shows, once, and that is what lets the phone in.
 */
public final class PhonePairing {

    public final String code;
    private final KeyPair mine = PhoneCrypto.keyPair();
    private final byte[] pub = PhoneCrypto.rawPublic(mine), nonce = PhoneCrypto.random(16);
    private final byte[] commit = PhoneCrypto.sha("k560phone-commit-v1", pub, nonce);
    private byte[] root;
    private String digits;
    private boolean over;

    public PhonePairing(String code) { this.code = code; }

    public String first() { return "{\"t\":\"p1\",\"v\":1,\"h\":\"" + PhoneCrypto.b64(commit) + "\"}"; }

    /** The answer to the phone's key, or null: only its first valid one counts. */
    public String answer(JsonObject m) {
        if (root != null || over) return null;
        try {
            byte[] theirs = PhoneCrypto.unb64(m.get("pub").getAsString()), n = PhoneCrypto.unb64(m.get("n").getAsString());
            if (n.length != 16) return null;
            byte[] z = PhoneCrypto.agree(mine, theirs);
            byte[] t = PhoneCrypto.sha("k560phone-pair-v1", code, commit, theirs, n, pub, nonce);
            root = PhoneCrypto.hkdf(z, t, "root", 32);
            digits = PhoneCrypto.digits(z, t);
        } catch (GeneralSecurityException | RuntimeException e) {
            return null;
        }
        return "{\"t\":\"p3\",\"v\":1,\"pub\":\"" + PhoneCrypto.b64(pub) + "\",\"n\":\"" + PhoneCrypto.b64(nonce) + "\"}";
    }

    public boolean waitsForDigits() { return root != null && !over; }

    /** One try: right or wrong, this pairing is over. */
    public boolean typed(String text) {
        if (!waitsForDigits()) return false;
        over = true;
        return MessageDigest.isEqual(digits.getBytes(StandardCharsets.UTF_8), text.getBytes(StandardCharsets.UTF_8));
    }

    /** The phone's proof that the digits were right. */
    public String done() {
        byte[] sealed = PhoneCrypto.seal(PhoneCrypto.hkdf(root, PhoneCrypto.NONE, "p4", 32), 0, "", PhoneCrypto.cat("ok"));
        return "{\"t\":\"p4\",\"d\":\"" + PhoneCrypto.b64(sealed) + "\"}";
    }

    public byte[] root() { return root; }
}
