package com.trendvane.notification;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Locale;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Web Push message encryption (RFC 8291, aes128gcm of RFC 8188) and VAPID tokens (RFC 8292), with the JDK only.
 * Keys are P-256, exchanged as base64url: public keys as the 65-byte uncompressed point, private keys as the 32-byte scalar.
 */
final class WebPush {

    static final ECParameterSpec P256;
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final int RECORD_SIZE = 4096;

    static {
        try {
            AlgorithmParameters p = AlgorithmParameters.getInstance("EC");
            p.init(new ECGenParameterSpec("secp256r1"));
            P256 = p.getParameterSpec(ECParameterSpec.class);
        } catch (GeneralSecurityException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private WebPush() {
    }

    static byte[] b64(String s) {
        return Base64.getUrlDecoder().decode(s.replace('+', '-').replace('/', '_').replace("=", "").strip());
    }

    static String b64(byte[] b) {
        return B64.encodeToString(b);
    }

    /** Parses an uncompressed P-256 point, refusing anything that is not on the curve. */
    static ECPublicKey publicKey(byte[] raw) {
        if (raw.length != 65 || raw[0] != 4) throw new IllegalArgumentException("not an uncompressed P-256 point");
        BigInteger x = new BigInteger(1, Arrays.copyOfRange(raw, 1, 33));
        BigInteger y = new BigInteger(1, Arrays.copyOfRange(raw, 33, 65));
        BigInteger p = ((java.security.spec.ECFieldFp) P256.getCurve().getField()).getP();
        BigInteger rhs = x.pow(3).add(P256.getCurve().getA().multiply(x)).add(P256.getCurve().getB()).mod(p);
        if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0 || !y.modPow(BigInteger.TWO, p).equals(rhs)) {
            throw new IllegalArgumentException("point is not on P-256");
        }
        try {
            return (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(new ECPoint(x, y), P256));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException(e);
        }
    }

    static ECPrivateKey privateKey(byte[] d) {
        if (d.length != 32) throw new IllegalArgumentException("a P-256 private key is 32 bytes");
        try {
            return (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(new BigInteger(1, d), P256));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException(e);
        }
    }

    static byte[] raw(ECPublicKey k) {
        byte[] out = new byte[65];
        out[0] = 4;
        put32(k.getW().getAffineX(), out, 1);
        put32(k.getW().getAffineY(), out, 33);
        return out;
    }

    private static void put32(BigInteger v, byte[] out, int at) {
        byte[] b = v.toByteArray(); // big-endian, maybe with a sign byte or shorter than 32
        int n = Math.min(b.length, 32);
        System.arraycopy(b, b.length - n, out, at + 32 - n, n);
    }

    /** Encrypts a push message for a browser subscription with a fresh key pair and salt. */
    static byte[] encrypt(byte[] plaintext, byte[] uaPublic, byte[] authSecret) {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(P256);
            byte[] salt = new byte[16];
            RANDOM.nextBytes(salt);
            return encrypt(plaintext, uaPublic, authSecret, g.generateKeyPair(), salt);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** RFC 8291 section 3.4 with a given application-server key pair and salt (the RFC's Appendix A is a test of this). */
    static byte[] encrypt(byte[] plaintext, byte[] uaPublic, byte[] authSecret, KeyPair as, byte[] salt) {
        if (authSecret.length != 16) throw new IllegalArgumentException("auth secret must be 16 bytes");
        if (plaintext.length > RECORD_SIZE - 16 - 1 - 86) throw new IllegalArgumentException("push message too long");
        try {
            byte[] asPublic = raw((ECPublicKey) as.getPublic());
            KeyAgreement ka = KeyAgreement.getInstance("ECDH");
            ka.init(as.getPrivate());
            ka.doPhase(publicKey(uaPublic), true);
            byte[] ecdhSecret = ka.generateSecret();
            byte[] prkKey = hmac(authSecret, ecdhSecret);
            byte[] ikm = hmac(prkKey, concat("WebPush: info\0".getBytes(StandardCharsets.US_ASCII), uaPublic, asPublic, new byte[] {1}));
            byte[] prk = hmac(salt, ikm);
            byte[] cek = Arrays.copyOf(hmac(prk, concat("Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII), new byte[] {1})), 16);
            byte[] nonce = Arrays.copyOf(hmac(prk, concat("Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII), new byte[] {1})), 12);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
            byte[] ciphertext = c.doFinal(concat(plaintext, new byte[] {2})); // 0x02: last (and only) record, no padding
            byte[] header = ByteBuffer.allocate(16 + 4 + 1 + 65).put(salt).putInt(RECORD_SIZE).put((byte) 65).put(asPublic).array();
            return concat(header, ciphertext);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A VAPID JWT (ES256) for the push service at {@code audience} (its origin). */
    static String vapidJwt(String audience, String subject, long expiresEpochSecond, ECPrivateKey key) {
        String header = b64("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));
        String claims = b64(("{\"aud\":\"" + audience + "\",\"exp\":" + expiresEpochSecond + ",\"sub\":\"" + subject + "\"}")
            .getBytes(StandardCharsets.UTF_8));
        String signingInput = header + "." + claims;
        return signingInput + "." + b64(sign(signingInput.getBytes(StandardCharsets.US_ASCII), key));
    }

    static byte[] sign(byte[] data, ECPrivateKey key) {
        try {
            Signature s = Signature.getInstance("SHA256withECDSAinP1363Format"); // raw r||s, as JWS ES256 wants
            s.initSign(key);
            s.update(data);
            return s.sign();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static boolean verify(byte[] data, byte[] signature, ECPublicKey key) {
        try {
            Signature s = Signature.getInstance("SHA256withECDSAinP1363Format");
            s.initVerify(key);
            s.update(data);
            return s.verify(signature);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    /**
     * The server POSTs to the endpoint a browser gives it, so only the browsers' own push services are allowed:
     * anything else would let a user make the server call arbitrary URLs.
     */
    static boolean allowedEndpoint(String endpoint) {
        if (endpoint == null || endpoint.length() > 2048) return false;
        try {
            URI u = new URI(endpoint);
            if (!"https".equals(u.getScheme()) || u.getRawUserInfo() != null || u.getHost() == null) return false;
            if (u.getPort() != -1 && u.getPort() != 443) return false;
            String h = u.getHost().toLowerCase(Locale.ROOT);
            return h.equals("fcm.googleapis.com")                      // Chrome, Edge on Android, Brave, Opera
                || h.equals("updates.push.services.mozilla.com")       // Firefox
                || h.endsWith(".notify.windows.com")                    // Edge on Windows
                || h.equals("web.push.apple.com") || h.endsWith(".push.apple.com"); // Safari
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }

    static String origin(String endpoint) {
        URI u = URI.create(endpoint);
        return u.getScheme() + "://" + u.getHost();
    }

    private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(key, "HmacSHA256"));
        return m.doFinal(data);
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.writeBytes(p);
        return out.toByteArray();
    }
}
