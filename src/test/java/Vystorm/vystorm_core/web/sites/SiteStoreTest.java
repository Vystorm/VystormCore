package Vystorm.vystorm_core.web.sites;

import Vystorm.vystorm_core.web.WebSite;
import Vystorm.vystorm_core.web.internal.sites.SiteStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.*;

class SiteStoreTest {
    @TempDir Path dir;
    private final Instant t0 = Instant.parse("2026-12-23T10:00:00Z");

    private SiteStore store(Instant now) { return new SiteStore(dir.resolve("web/sites.yml"), Clock.fixed(now, ZoneOffset.UTC)); }

    @Test
    void createStoresSecretAndShowsItOnce() throws Exception {
        SiteStore store = store(t0);
        var created = store.create("shop", "My Shop", URI.create("https://shop.example.net/vystorm"));
        assertEquals(32, Base64.getUrlDecoder().decode(created.secretBase64url()).length);
        WebSite site = store.get("shop").orElseThrow();
        assertEquals("My Shop", site.name());
        assertEquals(java.util.List.of(URI.create("https://shop.example.net/vystorm")), site.landingUrls());
        assertFalse(site.toString().contains(created.secretBase64url()), "the public record never carries the secret");
        assertArrayEquals(Base64.getUrlDecoder().decode(created.secretBase64url()), store.keys("shop").orElseThrow().secret());
    }

    @Test
    void httpUrlRejectedExceptLocalhost() {
        SiteStore store = store(t0);
        assertThrows(IllegalArgumentException.class, () -> store.create("a", "A", URI.create("http://shop.example.net/")));
        assertDoesNotThrow(() -> store.create("b", "B", URI.create("http://localhost:3000/")));
        assertDoesNotThrow(() -> store.create("c", "C", URI.create("http://127.0.0.1/x")));
        assertThrows(IllegalArgumentException.class, () -> store.create("d", "D", URI.create("ftp://example.net/")));
    }

    @Test
    void invalidIdRejected() {
        SiteStore store = store(t0);
        for (String id : new String[] {"", "Shop", "a b", "../x", "x".repeat(33), "ä"})
            assertThrows(IllegalArgumentException.class, () -> store.create(id, "n", URI.create("https://e.net/")), id);
        assertDoesNotThrow(() -> store.create("shop-2", "n", URI.create("https://e.net/")));
        assertThrows(IllegalArgumentException.class, () -> store.create("shop-2", "again", URI.create("https://e.net/")), "duplicate");
    }

    @Test
    void rotateKeepsPreviousFor150Seconds() throws Exception {
        SiteStore store = store(t0);
        String first = store.create("shop", "S", URI.create("https://e.net/")).secretBase64url();
        String second = store.rotate("shop");
        assertNotEquals(first, second);
        var keys = store.keys("shop").orElseThrow();
        assertArrayEquals(Base64.getUrlDecoder().decode(second), keys.secret());
        assertArrayEquals(Base64.getUrlDecoder().decode(first), keys.previousSecret());
        assertEquals(t0.plus(Duration.ofSeconds(150)), keys.previousUntil());
        var later = store(t0.plus(Duration.ofSeconds(151))).keys("shop").orElseThrow();
        assertNull(later.previousSecret(), "previous secret expired");
    }

    @Test
    void kemKeyMustBeMlKem768X509() throws Exception {
        SiteStore store = store(t0);
        store.create("shop", "S", URI.create("https://e.net/"));
        assertThrows(IllegalArgumentException.class, () -> store.setKemKey("shop", new byte[] {1, 2, 3}));
        boolean pq;
        try { java.security.KeyPairGenerator.getInstance("ML-KEM-768"); pq = true; } catch (java.security.NoSuchAlgorithmException e) { pq = false; }
        if (!pq) return;
        byte[] k512 = java.security.KeyPairGenerator.getInstance("ML-KEM-512").generateKeyPair().getPublic().getEncoded();
        assertThrows(IllegalArgumentException.class, () -> store.setKemKey("shop", k512), "only ML-KEM-768");
        byte[] x509 = java.security.KeyPairGenerator.getInstance("ML-KEM-768").generateKeyPair().getPublic().getEncoded();
        store.setKemKey("shop", x509);
        assertArrayEquals(x509, store.keys("shop").orElseThrow().kemPublicKey());
        assertTrue(store.get("shop").orElseThrow().pqCapable());
    }

    @Test
    void fileReloadSurvivesRestartAndIsOwnerOnly() throws Exception {
        String secret = store(t0).create("shop", "S", URI.create("https://e.net/")).secretBase64url();
        SiteStore again = store(t0);
        assertArrayEquals(Base64.getUrlDecoder().decode(secret), again.keys("shop").orElseThrow().secret());
        Path file = dir.resolve("web/sites.yml");
        if (Files.getFileStore(file).supportsFileAttributeView("posix"))
            assertEquals(java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(file));
        assertTrue(again.remove("shop"));
        assertTrue(store(t0).get("shop").isEmpty());
    }
}
