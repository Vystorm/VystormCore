package Vystorm.vystorm_core.pack;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 0.88.0: the request the Minecraft client sends for a server pack (read from the 26.3 client: DownloadedPackSource,
 * HttpUtil.downloadFile) and what {@code packs check-url} makes of an answer. No network.
 */
class PackUrlCheckTest {
    private static final String SHA = "0123456789abcdef0123456789abcdef01234567";
    private static final String URL = "https://vystorm.net/packs/vystorm_core/0.88.0/" + SHA + ".zip";

    @Test
    void givenClient263_thenHeadersAsTheClientSendsThem() {
        Map<String, String> h = PackUrlCheck.clientHeaders("26.3", 97, 1, "Steve", UUID.fromString("00000000-0000-0000-0000-00000000000a"));
        assertEquals(List.of("X-Minecraft-Username", "X-Minecraft-UUID", "X-Minecraft-Version", "X-Minecraft-Version-ID",
                "X-Minecraft-Pack-Format", "User-Agent"), List.copyOf(h.keySet()));
        assertEquals("Minecraft Java/26.3", h.get("User-Agent"));
        assertEquals("0000000000000000000000000000000a", h.get("X-Minecraft-UUID"), "undashed like the client");
        assertEquals("PackFormat[major=97, minor=1]", h.get("X-Minecraft-Pack-Format"));
        assertFalse(h.containsKey("Cookie"));
    }

    @Test
    void givenUrl_thenCurlLineLikeTheClient() {
        assertEquals("curl -sS -o pack.zip -L --proto-redir =https -A \"Minecraft Java/26.3\" -H \"X-Minecraft-Version: 26.3\""
                + " -H \"X-Minecraft-Version-ID: 26.3\" -w \"%{http_code} %{content_type} %{size_download} %{url_effective}\\n\" \"" + URL + "\"",
                PackUrlCheck.curl(URL, "26.3"));
        assertTrue(PackUrlCheck.curl("http://h:40075/vystorm-pack-" + SHA + ".zip", "26.3").contains("--proto-redir =http "));
        assertEquals(SHA, PackUrlCheck.sha1InName(URL));
        assertEquals(SHA, PackUrlCheck.sha1InName("http://h:40075/vystorm-pack-" + SHA.toUpperCase() + ".zip"));
        assertNull(PackUrlCheck.sha1InName("https://cdn.example/pack.zip"));
    }

    @Test
    void givenAnswers_thenVerdict() {
        assertEquals(List.of("OK"), PackUrlCheck.verdict(URL, 200, Map.of("content-type", "application/zip"), 1000, SHA, SHA));
        List<String> cf = PackUrlCheck.verdict(URL, 403, Map.of("server", "cloudflare", "cf-ray", "x"), 0, null, SHA);
        assertEquals("PROBLEM", cf.getFirst());
        assertTrue(cf.get(1).contains("Cloudflare refused") && cf.get(1).contains("Minecraft Java/"), cf.toString());
        List<String> challenge = PackUrlCheck.verdict(URL, 200, Map.of("content-type", "text/html; charset=UTF-8", "cf-ray", "x"), 5000, "ff", SHA);
        assertEquals("PROBLEM", challenge.getFirst());
        assertTrue(challenge.toString().contains("challenge page"), challenge.toString());
        List<String> redirect = PackUrlCheck.verdict("http://vystorm.net/packs/a/" + SHA + ".zip", 301, Map.of("location", "https://vystorm.net/packs/a/" + SHA + ".zip"), 0, null, SHA);
        assertTrue(redirect.get(1).contains("does not follow a redirect from http to https"), redirect.toString());
        List<String> hash = PackUrlCheck.verdict(URL, 200, Map.of("content-type", "application/zip"), 10, "aa", SHA);
        assertTrue(hash.get(1).contains("refuses the file"), hash.toString());
        assertTrue(PackUrlCheck.verdict(URL, 404, Map.of(), 0, null, SHA).get(1).contains("not there"));
        assertTrue(PackUrlCheck.verdict(URL, 200, Map.of("content-type", "application/zip"), PackUrlCheck.MAX_SIZE + 1, SHA, SHA).get(1).contains("limit"));
        List<String> cookie = PackUrlCheck.verdict(URL, 200, Map.of("set-cookie", "__cf_bm=1", "cf-ray", "x"), 10, SHA, SHA);
        assertEquals("OK", cookie.getFirst());
        assertTrue(cookie.toString().contains("never sends one back"), cookie.toString());
    }

    @Test
    void givenCommandLine_thenCurlOnlyAndBadArguments() {
        ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
        PrintStream o = new PrintStream(out, true, StandardCharsets.UTF_8), e = new PrintStream(err, true, StandardCharsets.UTF_8);
        assertEquals(0, PackExport.run(new String[]{"packs", "check-url", URL, "--minecraft", "26.4", "--curl"}, o, e));
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("-A \"Minecraft Java/26.4\""), out.toString(StandardCharsets.UTF_8));
        assertEquals(2, PackExport.run(new String[]{"packs", "check-url"}, o, e));
        assertEquals(2, PackExport.run(new String[]{"packs", "check-url", "ftp://x/y.zip"}, o, e));
        assertEquals(2, PackExport.run(new String[]{"packs", "check-url", URL, "--pack-format", "x"}, o, e));
    }
}
