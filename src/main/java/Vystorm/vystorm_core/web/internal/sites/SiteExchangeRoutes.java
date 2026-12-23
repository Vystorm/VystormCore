package Vystorm.vystorm_core.web.internal.sites;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@code POST /core/sites/exchange} and {@code GET /core/sites/public-key} on Core's web platform. The website posts
 * {@code {"site","time","token","auth"}} with {@code auth = base64url(HMAC-SHA256(secret, "POST\n/core/sites/exchange\n"
 * + site + "\n" + time + "\n" + token))}; Core answers {@code {"assertion","canonical","signature"}} once per handover
 * (409 after that). Auth travels in the body because the gateway forwards only browser headers.
 */
public final class SiteExchangeRoutes {
    public static final String PATH = "/core/sites/exchange";
    static final int MAX_BODY = 8192;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().serializeNulls().create();

    /** Status and JSON body. */
    public record Response(int status, String json) { }

    private final SiteStore store;
    private final IssuedTokens issued;
    private final SigningKey signing;
    private final Clock clock;
    private final Map<String, Long> used = new ConcurrentHashMap<>();

    public SiteExchangeRoutes(SiteStore store, IssuedTokens issued, SigningKey signing, Clock clock) {
        this.store = store;
        this.issued = issued;
        this.signing = signing;
        this.clock = clock;
    }

    public Response exchange(byte[] body) {
        if (body == null || body.length == 0 || body.length > MAX_BODY) return error(400, "bad-request");
        String site, token, auth;
        long time;
        try {
            JsonObject o = JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
            site = o.get("site").getAsString();
            token = o.get("token").getAsString();
            auth = o.get("auth").getAsString();
            time = o.get("time").getAsLong();
        } catch (RuntimeException e) {
            return error(400, "bad-request");
        }
        long now = clock.instant().getEpochSecond();
        Optional<SiteKeys> keys = store.keys(site);
        if (keys.isEmpty() || Math.abs(now - time) > HandoverCrypto.SKEW_SECONDS) return error(401, "unauthorized");
        byte[] secret;
        if (authOk(keys.get().secret(), site, time, token, auth)) secret = keys.get().secret();
        else if (keys.get().previousSecret() != null && authOk(keys.get().previousSecret(), site, time, token, auth)) secret = keys.get().previousSecret();
        else return error(401, "unauthorized");
        HandoverCrypto.Assertion a;
        Optional<HandoverCrypto.Assertion> known = issued.find(token);
        if (known.isPresent()) {
            a = known.get();
            if (!site.equals(a.site())) return error(403, "wrong-site");
            if (now > a.exp() + HandoverCrypto.SKEW_SECONDS) return error(410, "expired");
        } else {
            try {
                a = HandoverCrypto.open(token, site, keys.get(), null, clock.instant());
            } catch (HandoverException e) {
                return switch (e.code()) {
                    case "expired" -> error(410, "expired");
                    case "wrong-site" -> error(403, "wrong-site");
                    default -> error(400, e.code());
                };
            }
        }
        used.values().removeIf(until -> until < now);
        if (used.putIfAbsent(site + ":" + a.nonce(), a.exp() + HandoverCrypto.SKEW_SECONDS) != null) return error(409, "used");
        String canonical = HandoverCrypto.json(a);
        JsonObject out = new JsonObject();
        out.add("assertion", JsonParser.parseString(canonical));
        out.addProperty("canonical", canonical);
        out.addProperty("mac", responseMac(secret, canonical));
        Optional<String> signature = signing.signBase64url(canonical.getBytes(StandardCharsets.UTF_8));
        if (signature.isPresent()) out.addProperty("signature", signature.get());
        else out.add("signature", JsonNull.INSTANCE);
        return new Response(200, GSON.toJson(out));
    }

    public Response publicKey() {
        Optional<String> key = signing.publicKeyBase64url();
        if (key.isEmpty()) return error(404, "not-available");
        JsonObject out = new JsonObject();
        out.addProperty("algorithm", "ML-DSA-65");
        out.addProperty("key", key.get());
        return new Response(200, GSON.toJson(out));
    }

    /** What a website sends as {@code auth}: base64url(HMAC-SHA256(secret, "POST\n/core/sites/exchange\n" + site + "\n" + time + "\n" + token)). */
    public static String auth(byte[] secret, String site, long time, String token) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac(secret, site, time, token));
    }

    /**
     * The answer's {@code mac}: base64url(HMAC-SHA256(secret, "vystorm-exchange-response\n" + canonical)). Websites
     * check it, so an answer from anyone without the secret (plain http on the way) is refused.
     */
    public static String responseMac(byte[] secret, String canonical) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    mac.doFinal(("vystorm-exchange-response\n" + canonical).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    private static byte[] mac(byte[] secret, String site, long time, String token) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(("POST\n" + PATH + "\n" + site + "\n" + time + "\n" + token).getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    private static boolean authOk(byte[] secret, String site, long time, String token, String auth) {
        try {
            return MessageDigest.isEqual(mac(secret, site, time, token), Base64.getUrlDecoder().decode(auth));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static Response error(int status, String code) {
        JsonObject o = new JsonObject();
        o.addProperty("error", code);
        return new Response(status, GSON.toJson(o));
    }
}
