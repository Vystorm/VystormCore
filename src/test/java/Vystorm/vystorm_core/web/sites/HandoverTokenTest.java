package Vystorm.vystorm_core.web.sites;

import Vystorm.vystorm_core.web.internal.sites.HandoverCrypto;
import Vystorm.vystorm_core.web.internal.sites.HandoverCrypto.Assertion;
import Vystorm.vystorm_core.web.internal.sites.HandoverException;
import Vystorm.vystorm_core.web.internal.sites.PostQuantum;
import Vystorm.vystorm_core.web.internal.sites.SiteKeys;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.security.KeyPair;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class HandoverTokenTest {
    static final Instant NOW = Instant.parse("2026-12-23T12:00:00Z");
    static final byte[] SECRET = new byte[32], OLD = new byte[32];
    static { for (int i = 0; i < 32; i++) { SECRET[i] = (byte) i; OLD[i] = (byte) (100 + i); } }

    static Assertion assertion(Map<String, String> claims) {
        return HandoverCrypto.assertion("shop", "lobby-1", UUID.fromString("11111111-2222-3333-4444-555555555555"), "Esoren_Test", NOW, claims);
    }

    static SiteKeys keys() { return new SiteKeys(SECRET, null, null, null); }

    @Test
    void roundTripModeH() throws Exception {
        String token = HandoverCrypto.seal("shop", keys(), assertion(Map.of("rank", "vip")), false);
        assertTrue(token.startsWith("vs1.shop.h.-."), token);
        Assertion back = HandoverCrypto.open(token, "shop", keys(), null, NOW.plusSeconds(5));
        assertEquals(assertion(Map.of("rank", "vip")).uuid(), back.uuid());
        assertEquals("Esoren_Test", back.name());
        assertEquals("lobby-1", back.server());
        assertEquals(NOW.getEpochSecond() + 120, back.exp());
        assertEquals(Map.of("rank", "vip"), back.claims());
        assertEquals(22, back.nonce().length(), "16 random bytes, base64url");
    }

    @Test
    void roundTripModeQ() throws Exception {
        Assumptions.assumeTrue(PostQuantum.available(), "ML-KEM needs Java 24+");
        KeyPair site = PostQuantum.kemKeyPair();
        SiteKeys keys = new SiteKeys(SECRET, null, null, site.getPublic().getEncoded());
        String token = HandoverCrypto.seal("shop", keys, assertion(Map.of()), true);
        assertTrue(token.startsWith("vs1.shop.q."), token);
        assertEquals("Esoren_Test", HandoverCrypto.open(token, "shop", keys, site.getPrivate(), NOW).name());
        var noPrivate = assertThrows(HandoverException.class, () -> HandoverCrypto.open(token, "shop", keys, null, NOW));
        assertEquals("bad-key", noPrivate.code());
    }

    @Test
    void tamperedSegmentFails() throws Exception {
        String token = HandoverCrypto.seal("shop", keys(), assertion(Map.of()), false);
        String[] parts = token.split("\\.");
        for (int i = 3; i < parts.length; i++) {
            if (parts[i].equals("-")) continue;
            String[] copy = parts.clone();
            char c = copy[i].charAt(5);
            copy[i] = copy[i].substring(0, 5) + (c == 'A' ? 'B' : 'A') + copy[i].substring(6);
            var e = assertThrows(HandoverException.class, () -> HandoverCrypto.open(String.join(".", copy), "shop", keys(), null, NOW));
            assertTrue(e.code().equals("bad-key") || e.code().equals("malformed"), e.code());
        }
        var mode = assertThrows(HandoverException.class, () -> HandoverCrypto.open(token.replace(".h.", ".x."), "shop", keys(), null, NOW));
        assertEquals("malformed", mode.code());
        assertEquals("malformed", assertThrows(HandoverException.class, () -> HandoverCrypto.open("nonsense", "shop", keys(), null, NOW)).code());
    }

    @Test
    void expiredFailsAfter150s() throws Exception {
        String token = HandoverCrypto.seal("shop", keys(), assertion(Map.of()), false);
        assertDoesNotThrow(() -> HandoverCrypto.open(token, "shop", keys(), null, NOW.plusSeconds(150)));
        assertEquals("expired", assertThrows(HandoverException.class, () -> HandoverCrypto.open(token, "shop", keys(), null, NOW.plusSeconds(151))).code());
    }

    @Test
    void wrongSiteFails() throws Exception {
        String token = HandoverCrypto.seal("shop", keys(), assertion(Map.of()), false);
        assertEquals("wrong-site", assertThrows(HandoverException.class, () -> HandoverCrypto.open(token, "forum", keys(), null, NOW)).code());
    }

    @Test
    void previousSecretAcceptedDuringGrace() throws Exception {
        String token = HandoverCrypto.seal("shop", new SiteKeys(OLD, null, null, null), assertion(Map.of()), false);
        SiteKeys rotated = new SiteKeys(SECRET, OLD, NOW.plusSeconds(100), null);
        assertEquals("Esoren_Test", HandoverCrypto.open(token, "shop", rotated, null, NOW).name());
        SiteKeys after = new SiteKeys(SECRET, null, null, null);
        assertEquals("bad-key", assertThrows(HandoverException.class, () -> HandoverCrypto.open(token, "shop", after, null, NOW)).code());
    }

    @Test
    void urlUnder4096WithLongClaimsAndOversizeClaimsRefused() throws Exception {
        String odd = "\"<>&#.äöü😀 ".repeat(60);
        Map<String, String> claims = Map.of("note", odd.substring(0, Math.min(odd.length(), 600)));
        boolean pq = PostQuantum.available();
        SiteKeys keys = pq ? new SiteKeys(SECRET, null, null, PostQuantum.kemKeyPair().getPublic().getEncoded()) : keys();
        String token = HandoverCrypto.seal("shop", keys, assertion(claims), pq);
        assertTrue(("https://shop.example.net/vystorm?vystorm=" + token).length() < 4096, "length " + token.length());
        assertThrows(IllegalArgumentException.class, () -> HandoverCrypto.seal("shop", keys(), assertion(Map.of("big", "x".repeat(2000))), false));
    }

    @Test
    void java21PathNeverTouchesPq() throws Exception {
        SiteKeys keys = new SiteKeys(SECRET, null, null, new byte[] {1, 2, 3});
        String token = HandoverCrypto.seal("shop", keys, assertion(Map.of()), false);
        assertTrue(token.startsWith("vs1.shop.h."), "pqAllowed false means mode h even with a KEM key");
        assertEquals(32, Base64.getUrlDecoder().decode("AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA").length);
    }
}
