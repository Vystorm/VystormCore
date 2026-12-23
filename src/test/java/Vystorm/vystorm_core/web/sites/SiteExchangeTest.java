package Vystorm.vystorm_core.web.sites;

import Vystorm.vystorm_core.web.internal.sites.HandoverCrypto;
import Vystorm.vystorm_core.web.internal.sites.IssuedTokens;
import Vystorm.vystorm_core.web.internal.sites.PostQuantum;
import Vystorm.vystorm_core.web.internal.sites.SiteExchangeRoutes;
import Vystorm.vystorm_core.web.internal.sites.SiteStore;
import Vystorm.vystorm_core.web.internal.sites.SigningKey;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SiteExchangeTest {
    static final Instant NOW = Instant.parse("2026-12-23T12:00:00Z");
    @TempDir Path dir;
    final AtomicReference<Instant> now = new AtomicReference<>(NOW);
    final Clock clock = new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now.get(); }
    };
    SiteStore store;
    String secret;

    @BeforeEach
    void setUp() {
        store = new SiteStore(dir.resolve("web/sites.yml"), clock);
        secret = store.create("shop", "Shop", URI.create("https://e.net/")).secretBase64url();
    }

    SiteExchangeRoutes routes(boolean pq, IssuedTokens issued) {
        return new SiteExchangeRoutes(store, issued, new SigningKey(dir.resolve("web/site-signing.key"), () -> pq), clock);
    }

    String token() {
        var a = HandoverCrypto.assertion("shop", "lobby-1", UUID.fromString("11111111-2222-3333-4444-555555555555"), "Esoren_Test", NOW, Map.of("rank", "vip"));
        return HandoverCrypto.seal("shop", store.keys("shop").orElseThrow(), a, false);
    }

    /** What a website sends: site, time, token and the HMAC over them. */
    static String body(String secret, String site, long time, String token) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getUrlDecoder().decode(secret), "HmacSHA256"));
        String signed = "POST\n/core/sites/exchange\n" + site + "\n" + time + "\n" + token;
        String auth = Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(signed.getBytes(StandardCharsets.UTF_8)));
        JsonObject o = new JsonObject();
        o.addProperty("site", site);
        o.addProperty("time", time);
        o.addProperty("token", token);
        o.addProperty("auth", auth);
        return o.toString();
    }

    static JsonObject json(SiteExchangeRoutes.Response r) { return JsonParser.parseString(r.json()).getAsJsonObject(); }

    @Test
    void exchangeReturnsAssertionOnce() throws Exception {
        var routes = routes(false, new IssuedTokens(clock));
        String t = token();
        var first = routes.exchange(body(secret, "shop", NOW.getEpochSecond(), t).getBytes(StandardCharsets.UTF_8));
        assertEquals(200, first.status(), first.json());
        JsonObject a = json(first).getAsJsonObject("assertion");
        assertEquals("Esoren_Test", a.get("name").getAsString());
        assertEquals("vip", a.getAsJsonObject("claims").get("rank").getAsString());
        assertEquals(HandoverCrypto.json(HandoverCrypto.open(t, "shop", store.keys("shop").orElseThrow(), null, NOW)), json(first).get("canonical").getAsString());
        Mac rmac = Mac.getInstance("HmacSHA256");
        rmac.init(new SecretKeySpec(Base64.getUrlDecoder().decode(secret), "HmacSHA256"));
        String expectedMac = Base64.getUrlEncoder().withoutPadding().encodeToString(
                rmac.doFinal(("vystorm-exchange-response\n" + json(first).get("canonical").getAsString()).getBytes(StandardCharsets.UTF_8)));
        assertEquals(expectedMac, json(first).get("mac").getAsString(), "the answer is bound to the site secret");
        var again = routes.exchange(body(secret, "shop", NOW.getEpochSecond() + 1, t).getBytes(StandardCharsets.UTF_8));
        assertEquals(409, again.status(), "replay of the same handover");
        now.set(NOW.plusSeconds(151));
        var late = routes.exchange(body(secret, "shop", NOW.getEpochSecond() + 151, token()).getBytes(StandardCharsets.UTF_8));
        assertEquals(410, late.status(), "expired");
    }

    @Test
    void badHmacRejected() throws Exception {
        var routes = routes(false, new IssuedTokens(clock));
        String other = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);
        assertEquals(401, routes.exchange(body(other, "shop", NOW.getEpochSecond(), token()).getBytes(StandardCharsets.UTF_8)).status());
        assertEquals(401, routes.exchange(body(secret, "forum", NOW.getEpochSecond(), token()).getBytes(StandardCharsets.UTF_8)).status(), "unknown site");
        assertEquals(400, routes.exchange("not json".getBytes(StandardCharsets.UTF_8)).status());
        assertEquals(400, routes.exchange(new byte[9000]).status(), "oversize body");
        String forged = body(secret, "shop", NOW.getEpochSecond(), token()).replace("\"token\":\"vs1", "\"token\":\"vs2");
        assertEquals(401, routes.exchange(forged.getBytes(StandardCharsets.UTF_8)).status(), "token outside the HMAC");
    }

    @Test
    void timestampOutsideSkewRejected() throws Exception {
        var routes = routes(false, new IssuedTokens(clock));
        assertEquals(401, routes.exchange(body(secret, "shop", NOW.getEpochSecond() - 31, token()).getBytes(StandardCharsets.UTF_8)).status());
        assertEquals(401, routes.exchange(body(secret, "shop", NOW.getEpochSecond() + 31, token()).getBytes(StandardCharsets.UTF_8)).status());
        assertEquals(200, routes.exchange(body(secret, "shop", NOW.getEpochSecond() + 30, token()).getBytes(StandardCharsets.UTF_8)).status());
    }

    @Test
    void signatureVerifiesWithPublicKey() throws Exception {
        Assumptions.assumeTrue(PostQuantum.available(), "ML-DSA needs Java 24+");
        var routes = routes(true, new IssuedTokens(clock));
        var key = routes.publicKey();
        assertEquals(200, key.status());
        byte[] x509 = Base64.getUrlDecoder().decode(json(key).get("key").getAsString());
        var pub = KeyFactory.getInstance("ML-DSA").generatePublic(new X509EncodedKeySpec(x509));
        var r = json(routes.exchange(body(secret, "shop", NOW.getEpochSecond(), token()).getBytes(StandardCharsets.UTF_8)));
        byte[] sig = Base64.getUrlDecoder().decode(r.get("signature").getAsString());
        assertTrue(PostQuantum.verify(pub, r.get("canonical").getAsString().getBytes(StandardCharsets.UTF_8), sig));
        Path file = dir.resolve("web/site-signing.key");
        if (Files.getFileStore(file).supportsFileAttributeView("posix"))
            assertEquals(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(file));
        var reloaded = routes(true, new IssuedTokens(clock)).publicKey();
        assertEquals(json(key).get("key"), json(reloaded).get("key"), "the key pair survives a restart");
    }

    @Test
    void noSignatureOnJava21Path() throws Exception {
        var routes = routes(false, new IssuedTokens(clock));
        assertEquals(404, routes.publicKey().status());
        var r = json(routes.exchange(body(secret, "shop", NOW.getEpochSecond(), token()).getBytes(StandardCharsets.UTF_8)));
        assertTrue(r.get("signature").isJsonNull());
        assertFalse(Files.exists(dir.resolve("web/site-signing.key")), "no key file without ML-DSA");
    }

    @Test
    void modeQTokenExchangedFromIssuedCache() throws Exception {
        Assumptions.assumeTrue(PostQuantum.available(), "ML-KEM needs Java 24+");
        store.setKemKey("shop", PostQuantum.kemKeyPair().getPublic().getEncoded());
        IssuedTokens issued = new IssuedTokens(clock);
        var a = HandoverCrypto.assertion("shop", "lobby-1", UUID.randomUUID(), "Q_Player", NOW, Map.of());
        String t = HandoverCrypto.seal("shop", store.keys("shop").orElseThrow(), a, true);
        assertTrue(t.startsWith("vs1.shop.q."));
        var routes = routes(false, issued);
        assertEquals(400, routes.exchange(body(secret, "shop", NOW.getEpochSecond(), t).getBytes(StandardCharsets.UTF_8)).status(),
                "the server cannot open a q token it did not issue");
        issued.remember(t, a);
        var r = routes.exchange(body(secret, "shop", NOW.getEpochSecond(), t).getBytes(StandardCharsets.UTF_8));
        assertEquals(200, r.status(), r.json());
        assertEquals("Q_Player", json(r).getAsJsonObject("assertion").get("name").getAsString());
    }
}
