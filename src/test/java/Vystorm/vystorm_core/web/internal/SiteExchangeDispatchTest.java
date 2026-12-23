package Vystorm.vystorm_core.web.internal;

import Vystorm.vystorm_core.web.internal.sites.HandoverCrypto;
import Vystorm.vystorm_core.web.internal.sites.IssuedTokens;
import Vystorm.vystorm_core.web.internal.sites.SiteExchangeRoutes;
import Vystorm.vystorm_core.web.internal.sites.SiteStore;
import Vystorm.vystorm_core.web.internal.sites.SigningKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** /core/sites/* through the real dispatcher (embedded mode). The gateway path is in GatewayInteropTest. */
class SiteExchangeDispatchTest {
    @TempDir Path dir;

    /** A site, a fresh handover for it and the exchange body a website would post. */
    record Setup(SiteExchangeRoutes routes, String body) { }

    static Setup setup(Path dir) throws Exception {
        SiteStore store = new SiteStore(dir.resolve("sites.yml"), Clock.systemUTC());
        String secret = store.create("shop", "Shop", URI.create("https://e.net/")).secretBase64url();
        var a = HandoverCrypto.assertion("shop", "lobby-1", UUID.randomUUID(), "Gate_Player", Instant.now(), Map.of());
        String token = HandoverCrypto.seal("shop", store.keys("shop").orElseThrow(), a, false);
        long time = Instant.now().getEpochSecond();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getUrlDecoder().decode(secret), "HmacSHA256"));
        String auth = Base64.getUrlEncoder().withoutPadding().encodeToString(
                mac.doFinal(("POST\n/core/sites/exchange\nshop\n" + time + "\n" + token).getBytes(StandardCharsets.UTF_8)));
        String body = "{\"site\":\"shop\",\"time\":" + time + ",\"token\":\"" + token + "\",\"auth\":\"" + auth + "\"}";
        var routes = new SiteExchangeRoutes(store, new IssuedTokens(Clock.systemUTC()), new SigningKey(dir.resolve("k"), () -> false), Clock.systemUTC());
        return new Setup(routes, body);
    }

    @Test
    void exchangeThroughEmbeddedDispatcher() throws Exception {
        try (WebFixture f = new WebFixture(dir)) {
            Setup s = setup(dir);
            f.dispatcher.sites(() -> null);
            var none = f.dispatcher.handle(WebFixture.request("POST", "/core/sites/exchange", WebFixture.headers(null, null, null), s.body().getBytes(StandardCharsets.UTF_8)));
            assertEquals(404, none.status(), "not enabled");
            f.dispatcher.sites(s::routes);
            var h = WebFixture.with(WebFixture.headers(null, null, null), "content-type", "application/json");
            var first = f.dispatcher.handle(WebFixture.request("POST", "/core/sites/exchange", h, s.body().getBytes(StandardCharsets.UTF_8)));
            assertEquals(200, first.status(), first.bodyText());
            assertTrue(first.bodyText().contains("Gate_Player"));
            var again = f.dispatcher.handle(WebFixture.request("POST", "/core/sites/exchange", h, s.body().getBytes(StandardCharsets.UTF_8)));
            assertEquals(409, again.status());
            assertEquals(405, f.dispatcher.handle(WebFixture.get("/core/sites/exchange", null)).status());
            assertEquals(404, f.dispatcher.handle(WebFixture.get("/core/sites/public-key", null)).status(), "no ML-DSA in this setup");
            assertEquals(404, f.dispatcher.handle(WebFixture.get("/core/sites/other", null)).status());
        }
    }
}
