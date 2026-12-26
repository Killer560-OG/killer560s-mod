package com.killer560.hub.phonelink;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;

/** The Phone App's primitives, all of which a phone's WebCrypto has too: P-256, HKDF-SHA256, AES-256-GCM. */
public final class PhoneCrypto {

    static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    static final int CODE_LENGTH = 10;
    static final byte[] NONE = new byte[0];
    private static final SecureRandom RANDOM = new SecureRandom();

    private PhoneCrypto() {
    }

    public static byte[] random(int n) {
        byte[] b = new byte[n];
        RANDOM.nextBytes(b);
        return b;
    }

    static String newCode() {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < CODE_LENGTH; i++) {
            s.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return s.toString();
    }

    public static String b64(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }

    /** @throws IllegalArgumentException when it is not base64url */
    public static byte[] unb64(String s) { return Base64.getUrlDecoder().decode(s); }

    public static byte[] cat(Object... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (Object p : parts) {
            out.writeBytes(p instanceof byte[] b ? b : ((String) p).getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }

    public static byte[] sha(Object... parts) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(cat(parts));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The relay room a pairing code names: the code itself never leaves the PC. */
    public static String pairRoom(String code) { return HexFormat.of().formatHex(sha("k560phone-rv-v1", code)).substring(0, 32); }

    public static String linkRoom(byte[] root) { return HexFormat.of().formatHex(hkdf(root, NONE, "room", 16)); }

    private static byte[] hmac(byte[] key, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.length == 0 ? new byte[32] : key, "HmacSHA256"));
            return mac.doFinal(data);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** HKDF-SHA256 for up to 32 bytes: one expand block. */
    public static byte[] hkdf(byte[] key, byte[] salt, String info, int bytes) {
        return Arrays.copyOf(hmac(hmac(salt, key), cat(info, new byte[]{1})), bytes);
    }

    static byte[] iv(long counter) { return ByteBuffer.allocate(12).putLong(4, counter).array(); }

    public static byte[] seal(byte[] key, long counter, String aad, byte[] plain) {
        try {
            return gcm(Cipher.ENCRYPT_MODE, key, counter, aad, plain);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The plain bytes, or null when the text was not made with this key, counter and {@code aad}. */
    public static byte[] open(byte[] key, long counter, String aad, byte[] sealed) {
        try {
            return gcm(Cipher.DECRYPT_MODE, key, counter, aad, sealed);
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    private static byte[] gcm(int mode, byte[] key, long counter, String aad, byte[] in) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv(counter)));
        c.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
        return c.doFinal(in);
    }

    public static KeyPair keyPair() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"), RANDOM);
            return g.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** 65 bytes: 4, X, Y. */
    public static byte[] rawPublic(KeyPair pair) {
        ECPoint w = ((ECPublicKey) pair.getPublic()).getW();
        byte[] out = new byte[65];
        out[0] = 4;
        put(w.getAffineX(), out, 1);
        put(w.getAffineY(), out, 33);
        return out;
    }

    private static void put(BigInteger v, byte[] out, int at) {
        byte[] b = v.toByteArray();
        int skip = Math.max(0, b.length - 32), n = b.length - skip;
        System.arraycopy(b, skip, out, at + 32 - n, n);
    }

    /** The shared X. A point that is not on the curve is refused: agreeing on one gives the private key away. */
    public static byte[] agree(KeyPair mine, byte[] theirs) throws GeneralSecurityException {
        if (theirs.length != 65 || theirs[0] != 4) {
            throw new GeneralSecurityException("not an uncompressed point");
        }
        AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
        params.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec spec = params.getParameterSpec(ECParameterSpec.class);
        BigInteger p = ((ECFieldFp) spec.getCurve().getField()).getP();
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(theirs, 1, 33)), y = new BigInteger(1, Arrays.copyOfRange(theirs, 33, 65));
        BigInteger right = x.modPow(BigInteger.valueOf(3), p).add(spec.getCurve().getA().multiply(x)).add(spec.getCurve().getB()).mod(p);
        if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0 || !y.multiply(y).mod(p).equals(right)) {
            throw new GeneralSecurityException("not a point of the curve");
        }
        KeyAgreement ka = KeyAgreement.getInstance("ECDH");
        ka.init(mine.getPrivate());
        ka.doPhase(KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), spec)), true);
        return ka.generateSecret();
    }

    static String digits(byte[] z, byte[] t) {
        return String.format(Locale.ROOT, "%06d", Integer.toUnsignedLong(ByteBuffer.wrap(hkdf(z, t, "digits", 4)).getInt()) % 1_000_000);
    }
}
