package Vystorm.vystorm_core.web.internal.sites;

import javax.crypto.KEM;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;

/**
 * ML-KEM-768 and ML-DSA-65 through plain JCA names. Both exist from Java 24 on; on older Java {@link #available()} is
 * false and nothing else here is called. Only JCA names are used (no Java-24-only classes), so this loads on Java 21.
 */
public final class PostQuantum {
    private static volatile Boolean available;

    private PostQuantum() { }

    /** Whether this Java has ML-KEM and ML-DSA (checked once). */
    public static boolean available() {
        Boolean known = available;
        if (known != null) return known;
        boolean ok;
        try {
            KEM.getInstance("ML-KEM");
            KeyPairGenerator.getInstance("ML-KEM-768");
            Signature.getInstance("ML-DSA");
            ok = true;
        } catch (GeneralSecurityException | RuntimeException e) {
            ok = false;
        }
        available = ok;
        return ok;
    }

    /** A shared secret and the ciphertext that carries it to the key's owner. */
    public record Encapsulated(byte[] secret, byte[] ciphertext) { }

    public static KeyPair kemKeyPair() throws GeneralSecurityException { return KeyPairGenerator.getInstance("ML-KEM-768").generateKeyPair(); }

    public static Encapsulated encapsulate(byte[] publicKeyX509) throws GeneralSecurityException {
        PublicKey key = KeyFactory.getInstance("ML-KEM").generatePublic(new X509EncodedKeySpec(publicKeyX509));
        KEM.Encapsulated enc = KEM.getInstance("ML-KEM").newEncapsulator(key).encapsulate();
        return new Encapsulated(enc.key().getEncoded(), enc.encapsulation());
    }

    public static byte[] decapsulate(PrivateKey key, byte[] ciphertext) throws GeneralSecurityException {
        return KEM.getInstance("ML-KEM").newDecapsulator(key).decapsulate(ciphertext).getEncoded();
    }

    public static KeyPair dsaKeyPair() throws GeneralSecurityException { return KeyPairGenerator.getInstance("ML-DSA-65").generateKeyPair(); }

    public static byte[] sign(PrivateKey key, byte[] data) throws GeneralSecurityException {
        Signature s = Signature.getInstance("ML-DSA");
        s.initSign(key);
        s.update(data);
        return s.sign();
    }

    public static boolean verify(PublicKey key, byte[] data, byte[] signature) throws GeneralSecurityException {
        Signature s = Signature.getInstance("ML-DSA");
        s.initVerify(key);
        s.update(data);
        return s.verify(signature);
    }
}
