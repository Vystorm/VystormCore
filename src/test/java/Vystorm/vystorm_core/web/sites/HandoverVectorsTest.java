package Vystorm.vystorm_core.web.sites;

import Vystorm.vystorm_core.web.internal.sites.HandoverCrypto;
import Vystorm.vystorm_core.web.internal.sites.PostQuantum;
import Vystorm.vystorm_core.web.internal.sites.SiteKeys;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Shared test vectors for the website libraries ({@code website-sdk/test-vectors.json}). Mode h vectors are exact
 * (fixed secret, nonces, times); the mode q vector carries the site's ML-KEM private key so a library can open it.
 * Regenerate with {@code -PvectorsUpdate=true}.
 */
class HandoverVectorsTest {
    static final Path FILE = Path.of("website-sdk/test-vectors.json");
    static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    static byte[] bytes(int start, int n) { byte[] b = new byte[n]; for (int i = 0; i < n; i++) b[i] = (byte) (start + i); return b; }

    static String b64(byte[] b) { return Base64.getUrlEncoder().withoutPadding().encodeToString(b); }

    static JsonObject hVector(String name, String site, Map<String, String> claims, byte[] secret, int seed) {
        Instant iat = Instant.parse("2026-12-23T12:00:00Z");
        var a = HandoverCrypto.assertion(site, "lobby-1", UUID.fromString("11111111-2222-3333-4444-555555555555"), "Esoren_Test",
                iat, claims, b64(bytes(seed, 16)));
        String token = HandoverCrypto.seal(site, new SiteKeys(secret, null, null, null), a, false, bytes(seed + 50, 12));
        JsonObject v = new JsonObject();
        v.addProperty("name", name);
        v.addProperty("site", site);
        v.addProperty("secret", b64(secret));
        v.addProperty("now", iat.getEpochSecond() + 10);
        v.addProperty("token", token);
        v.addProperty("assertion", HandoverCrypto.json(a));
        return v;
    }

    static JsonObject generate() throws Exception {
        JsonObject root = new JsonObject();
        root.addProperty("format", "vs1");
        root.addProperty("salt", "vystorm-site-v1");
        JsonArray list = new JsonArray();
        list.add(hVector("plain", "shop", Map.of(), bytes(0, 32), 1));
        Map<String, String> claims = new LinkedHashMap<>();
        claims.put("rank", "vip");
        claims.put("note", "\"quoted\" <tag> & #hash. äöü 😀");
        list.add(hVector("claims-escaping", "forum-2", claims, bytes(7, 32), 2));
        root.add("h", list);
        JsonObject exchange = new JsonObject();
        JsonObject first = list.get(0).getAsJsonObject();
        exchange.addProperty("site", first.get("site").getAsString());
        exchange.addProperty("secret", first.get("secret").getAsString());
        exchange.addProperty("time", first.get("now").getAsLong());
        exchange.addProperty("token", first.get("token").getAsString());
        exchange.addProperty("auth", Vystorm.vystorm_core.web.internal.sites.SiteExchangeRoutes.auth(bytes(0, 32),
                first.get("site").getAsString(), first.get("now").getAsLong(), first.get("token").getAsString()));
        exchange.addProperty("canonical", first.get("assertion").getAsString());
        exchange.addProperty("responseMac", Vystorm.vystorm_core.web.internal.sites.SiteExchangeRoutes.responseMac(bytes(0, 32),
                first.get("assertion").getAsString()));
        root.add("exchange", exchange);
        // 0.90.0: website commands
        JsonObject command = new JsonObject();
        Map<String, String> values = new LinkedHashMap<>();
        values.put("item", "diamond");
        values.put("amount", "5");
        command.addProperty("site", "shop");
        command.addProperty("secret", b64(bytes(0, 32)));
        command.addProperty("time", 1798027210L);
        command.addProperty("id", "order-1");
        command.addProperty("command", "reward");
        command.addProperty("player", "Steve");
        JsonObject v = new JsonObject();
        values.forEach(v::addProperty);
        command.add("values", v);
        command.addProperty("canonicalValues", Vystorm.vystorm_core.web.internal.sites.SiteCommandTemplate.canonical(values));
        command.addProperty("auth", Vystorm.vystorm_core.web.internal.sites.SiteCommandRoutes.auth(bytes(0, 32), "shop", 1798027210L, "order-1", "reward", "Steve", values));
        command.addProperty("status", "done");
        command.addProperty("responseMac", Vystorm.vystorm_core.web.internal.sites.SiteCommandRoutes.responseMac(bytes(0, 32), "shop", "order-1", "done"));
        root.add("command", command);
        if (PostQuantum.available()) {
            var site = PostQuantum.kemKeyPair();
            byte[] secret = bytes(40, 32);
            var a = HandoverCrypto.assertion("shop", "lobby-1", UUID.fromString("11111111-2222-3333-4444-555555555555"), "Esoren_Test",
                    Instant.parse("2026-12-23T12:00:00Z"), Map.of(), b64(bytes(3, 16)));
            JsonObject q = new JsonObject();
            q.addProperty("site", "shop");
            q.addProperty("secret", b64(secret));
            q.addProperty("kemPrivateKeyPkcs8", b64(site.getPrivate().getEncoded()));
            q.addProperty("kemPublicKeyX509", b64(site.getPublic().getEncoded()));
            q.addProperty("now", a.iat() + 10);
            q.addProperty("token", HandoverCrypto.seal("shop", new SiteKeys(secret, null, null, site.getPublic().getEncoded()), a, true));
            q.addProperty("assertion", HandoverCrypto.json(a));
            root.add("q", q);
        }
        return root;
    }

    @Test
    void vectorsMatchFile() throws Exception {
        if ("true".equals(System.getProperty("vectors.update")) || !Files.exists(FILE)) {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(generate()) + "\n", StandardCharsets.UTF_8);
        }
        JsonObject file = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), JsonObject.class);
        JsonObject fresh = generate();
        assertEquals(fresh.get("h"), file.get("h"), "mode h vectors are deterministic and must not drift");
        assertEquals(fresh.get("exchange"), file.get("exchange"), "exchange auth vector");
        assertEquals(fresh.get("command"), file.get("command"), "website command vector");
        for (var e : file.getAsJsonArray("h")) {
            JsonObject v = e.getAsJsonObject();
            var keys = new SiteKeys(Base64.getUrlDecoder().decode(v.get("secret").getAsString()), null, null, null);
            var opened = HandoverCrypto.open(v.get("token").getAsString(), v.get("site").getAsString(), keys, null,
                    Instant.ofEpochSecond(v.get("now").getAsLong()));
            assertEquals(v.get("assertion").getAsString(), HandoverCrypto.json(opened));
        }
        if (file.has("q") && PostQuantum.available()) {
            JsonObject q = file.getAsJsonObject("q");
            var priv = KeyFactory.getInstance("ML-KEM").generatePrivate(new PKCS8EncodedKeySpec(Base64.getUrlDecoder().decode(q.get("kemPrivateKeyPkcs8").getAsString())));
            var keys = new SiteKeys(Base64.getUrlDecoder().decode(q.get("secret").getAsString()), null, null,
                    Base64.getUrlDecoder().decode(q.get("kemPublicKeyX509").getAsString()));
            var opened = HandoverCrypto.open(q.get("token").getAsString(), "shop", keys, priv, Instant.ofEpochSecond(q.get("now").getAsLong()));
            assertEquals(q.get("assertion").getAsString(), HandoverCrypto.json(opened));
        }
    }
}
