package com.killer560.hub.util;

import java.security.KeyFactory;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/** Ed25519 signature checks against a public key built into the jar; the private keys stay on the owner's PC. */
public final class Ed25519Check {

    private static final byte[] SPKI_PREFIX = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};

    private Ed25519Check() {
    }

    /**
     * True only for a valid signature over exactly {@code msg}; false on anything malformed. {@code key} is SPKI DER or the
     * raw 32 bytes, base64. {@code testKeyProperty} swaps in another key, honored only inside a client gametest.
     */
    public static boolean verify(String key, String testKeyProperty, byte[] msg, String sigB64) {
        if (msg == null || sigB64 == null) {
            return false;
        }
        try {
            String k = key;
            String test = testKeyProperty == null ? null : System.getProperty(testKeyProperty);
            if (test != null && System.getProperty("fabric.client.gametest") != null) {
                k = test;
            }
            byte[] der = Base64.getDecoder().decode(k.trim());
            if (der.length == 32) {
                byte[] full = new byte[SPKI_PREFIX.length + 32];
                System.arraycopy(SPKI_PREFIX, 0, full, 0, SPKI_PREFIX.length);
                System.arraycopy(der, 0, full, SPKI_PREFIX.length, 32);
                der = full;
            }
            Signature s = Signature.getInstance("Ed25519");
            s.initVerify(KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(der)));
            s.update(msg);
            return s.verify(Base64.getDecoder().decode(sigB64.trim()));
        } catch (Exception e) {
            return false;
        }
    }
}
