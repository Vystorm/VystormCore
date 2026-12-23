package Vystorm.vystorm_core.web.internal.sites;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * The handover token {@code vs1.<siteId>.<h|q>.<kemCiphertext|->.<nonce>.<ciphertext>} (segments 4-6 base64url
 * without padding). The ciphertext is AES-256-GCM (128-bit tag) of the assertion JSON; AAD = the first four segments
 * joined with {@code .}. Key: HKDF-SHA256(secret, salt "vystorm-site-v1", info siteId); in mode q the ML-KEM-768
 * shared secret is put in front of the secret ({@code ss || secret}). Tokens live 120 s; 30 s clock skew is accepted.
 */
public final class HandoverCrypto {
    public static final int LIFETIME_SECONDS = 120;
    public static final int SKEW_SECONDS = 30;
    /** Most bytes the claims may take as JSON, so the link stays under 4096 characters even in mode q. */
    public static final int MAX_CLAIMS_BYTES = 1024;
    private static final byte[] SALT = "vystorm-site-v1".getBytes(StandardCharsets.US_ASCII);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private HandoverCrypto() { }

    /** Who is handed over. Field names are the JSON names. */
    public record Assertion(int v, String site, String server, UUID uuid, String name, long iat, long exp, String nonce,
                            Map<String, String> claims) {
        public Assertion { claims = claims == null ? Map.of() : java.util.Collections.unmodifiableMap(new TreeMap<>(claims)); }
    }

    /** A fresh assertion issued {@code now}, expiring after {@link #LIFETIME_SECONDS}, with a random 16-byte nonce. */
    public static Assertion assertion(String site, String server, UUID uuid, String name, Instant now, Map<String, String> claims) {
        byte[] nonce = new byte[16];
        RANDOM.nextBytes(nonce);
        return assertion(site, server, uuid, name, now, claims, B64.encodeToString(nonce));
    }

    /** As above with a given nonce (test vectors). */
    public static Assertion assertion(String site, String server, UUID uuid, String name, Instant now, Map<String, String> claims, String nonce) {
        long iat = now.getEpochSecond();
        return new Assertion(1, site, server, uuid, name, iat, iat + LIFETIME_SECONDS, nonce, claims);
    }

    /** The assertion as JSON, fields in a fixed order, claims sorted by key. */
    public static String json(Assertion a) {
        JsonObject o = new JsonObject();
        o.addProperty("v", a.v());
        o.addProperty("site", a.site());
        o.addProperty("server", a.server());
        o.addProperty("uuid", a.uuid().toString());
        o.addProperty("name", a.name());
        o.addProperty("iat", a.iat());
        o.addProperty("exp", a.exp());
        o.addProperty("nonce", a.nonce());
        o.add("claims", claimsJson(a.claims()));
        return GSON.toJson(o);
    }

    /** Size of the claims as JSON (UTF-8 bytes), the quantity {@link #MAX_CLAIMS_BYTES} limits. */
    public static int claimsBytes(Map<String, String> claims) {
        return GSON.toJson(claimsJson(new TreeMap<>(claims))).getBytes(StandardCharsets.UTF_8).length;
    }

    private static JsonObject claimsJson(Map<String, String> claims) {
        JsonObject c = new JsonObject();
        for (var e : claims.entrySet()) c.addProperty(e.getKey(), e.getValue());
        return c;
    }

    /**
     * Seals {@code a} for the site. Mode q when {@code pqAllowed}, the site registered a KEM key and this Java has
     * ML-KEM; otherwise (or if the stored key is unusable) mode h. Throws IllegalArgumentException for claims over
     * {@link #MAX_CLAIMS_BYTES}.
     */
    public static String seal(String siteId, SiteKeys keys, Assertion a, boolean pqAllowed) {
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        return seal(siteId, keys, a, pqAllowed, nonce);
    }

    /** As above with a given 12-byte GCM nonce (test vectors only; a nonce must never repeat under one key). */
    public static String seal(String siteId, SiteKeys keys, Assertion a, boolean pqAllowed, byte[] nonce) {
        if (claimsBytes(a.claims()) > MAX_CLAIMS_BYTES)
            throw new IllegalArgumentException("claims over " + MAX_CLAIMS_BYTES + " bytes");
        String mode = "h";
        String kemSegment = "-";
        byte[] ikm = keys.secret();
        if (pqAllowed && keys.kemPublicKey() != null && PostQuantum.available()) {
            try {
                PostQuantum.Encapsulated enc = PostQuantum.encapsulate(keys.kemPublicKey());
                ikm = concat(enc.secret(), keys.secret());
                mode = "q";
                kemSegment = B64.encodeToString(enc.ciphertext());
            } catch (GeneralSecurityException | RuntimeException e) {
                ikm = keys.secret();   // stored key unusable: mode h, never fail the player's click
            }
        }
        String head = "vs1." + siteId + "." + mode + "." + kemSegment;
        try {
            Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
            gcm.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(hkdf(ikm, siteId), "AES"), new GCMParameterSpec(128, nonce));
            gcm.updateAAD(head.getBytes(StandardCharsets.UTF_8));
            byte[] ct = gcm.doFinal(json(a).getBytes(StandardCharsets.UTF_8));
            return head + "." + B64.encodeToString(nonce) + "." + B64.encodeToString(ct);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM unavailable", e);
        }
    }

    /** Opens a token for {@code siteId}; the previous secret is tried while its rotation grace lasts. */
    public static Assertion open(String token, String siteId, SiteKeys keys, PrivateKey kemPrivateKeyOrNull, Instant now) throws HandoverException {
        String[] p = token == null ? new String[0] : token.split("\\.", -1);
        if (p.length != 6 || !p[0].equals("vs1") || !(p[2].equals("h") || p[2].equals("q"))) throw new HandoverException("malformed");
        if (!p[1].equals(siteId)) throw new HandoverException("wrong-site");
        boolean q = p[2].equals("q");
        if (q == p[3].equals("-")) throw new HandoverException("malformed");
        byte[] nonce = decode(p[4]);
        byte[] ct = decode(p[5]);
        if (nonce.length != 12 || ct.length < 16) throw new HandoverException("malformed");
        byte[] shared = null;
        if (q) {
            if (kemPrivateKeyOrNull == null) throw new HandoverException("bad-key");
            try {
                shared = PostQuantum.decapsulate(kemPrivateKeyOrNull, decode(p[3]));
            } catch (GeneralSecurityException | RuntimeException e) {
                throw new HandoverException("bad-key");
            }
        }
        byte[] head = (p[0] + "." + p[1] + "." + p[2] + "." + p[3]).getBytes(StandardCharsets.UTF_8);
        byte[] plain = decrypt(keys.secret(), shared, siteId, head, nonce, ct);
        if (plain == null && keys.previousSecret() != null) plain = decrypt(keys.previousSecret(), shared, siteId, head, nonce, ct);
        if (plain == null) throw new HandoverException("bad-key");
        Assertion a = parse(new String(plain, StandardCharsets.UTF_8));
        if (!siteId.equals(a.site())) throw new HandoverException("wrong-site");
        long t = now.getEpochSecond();
        if (t > a.exp() + SKEW_SECONDS || a.iat() > t + SKEW_SECONDS) throw new HandoverException("expired");
        return a;
    }

    private static byte[] decrypt(byte[] secret, byte[] shared, String siteId, byte[] aad, byte[] nonce, byte[] ct) throws HandoverException {
        try {
            Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
            byte[] ikm = shared == null ? secret : concat(shared, secret);
            gcm.init(Cipher.DECRYPT_MODE, new SecretKeySpec(hkdf(ikm, siteId), "AES"), new GCMParameterSpec(128, nonce));
            gcm.updateAAD(aad);
            return gcm.doFinal(ct);
        } catch (AEADBadTagException e) {
            return null;
        } catch (GeneralSecurityException e) {
            throw new HandoverException("malformed");
        }
    }

    private static Assertion parse(String text) throws HandoverException {
        try {
            JsonObject o = JsonParser.parseString(text).getAsJsonObject();
            Map<String, String> claims = new LinkedHashMap<>();
            if (o.has("claims")) for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("claims").entrySet()) claims.put(e.getKey(), e.getValue().getAsString());
            Assertion a = new Assertion(o.get("v").getAsInt(), o.get("site").getAsString(), o.get("server").getAsString(),
                    UUID.fromString(o.get("uuid").getAsString()), o.get("name").getAsString(), o.get("iat").getAsLong(),
                    o.get("exp").getAsLong(), o.get("nonce").getAsString(), claims);
            if (a.v() != 1) throw new HandoverException("malformed");
            return a;
        } catch (RuntimeException e) {
            throw new HandoverException("malformed");
        }
    }

    /** HKDF-SHA256 (RFC 5869) with salt "vystorm-site-v1" and info = the site id, 32 bytes. */
    static byte[] hkdf(byte[] ikm, String siteId) throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SALT, "HmacSHA256"));
        byte[] prk = mac.doFinal(ikm);
        mac.init(new SecretKeySpec(prk, "HmacSHA256"));
        mac.update(siteId.getBytes(StandardCharsets.UTF_8));
        mac.update((byte) 1);
        return java.util.Arrays.copyOf(mac.doFinal(), 32);
    }

    private static byte[] decode(String segment) throws HandoverException {
        try {
            return Base64.getUrlDecoder().decode(segment);
        } catch (IllegalArgumentException e) {
            throw new HandoverException("malformed");
        }
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
