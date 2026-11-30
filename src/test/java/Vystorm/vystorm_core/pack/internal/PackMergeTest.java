package Vystorm.vystorm_core.pack.internal;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 0.74.0 pack merge: every merge rule with tiny fixture packs, the zip reader, the fetch guards and the source list. */
class PackMergeTest {
    private static final String CORE_META = "{\"pack\":{\"min_format\":88,\"max_format\":99,\"description\":\"Vystorm\"},\"overlays\":{\"entries\":[{\"min_format\":97,\"max_format\":99,\"directory\":\"vystorm_26_3\"}]}}";
    private static final String TEXT_VSH = "assets/minecraft/shaders/core/text.vsh";

    private static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static String s(byte[] b) { return new String(b, StandardCharsets.UTF_8); }

    /** Files from alternating path/content strings. */
    private static Map<String, byte[]> files(String... pc) {
        Map<String, byte[]> m = new TreeMap<>();
        for (int i = 0; i < pc.length; i += 2) m.put(pc[i], b(pc[i + 1]));
        return m;
    }

    private static Map<String, byte[]> core() {
        return files("pack.mcmeta", CORE_META, TEXT_VSH, "core shader", "vystorm_26_3/" + TEXT_VSH, "core shader 26.3",
                "assets/minecraft/textures/gui/sprites/boss_bar/white_progress.png", "core bar", "assets/vystorm_screens/font/screen.json", "{\"providers\":[{\"type\":\"bitmap\",\"file\":\"vystorm_screens:p.png\",\"chars\":[\"\\uE000\"]}]}");
    }

    private static PackMerger.Layer layer(String key, String... pc) {
        Map<String, byte[]> f = files(pc);
        f.putIfAbsent("pack.mcmeta", b("{\"pack\":{\"pack_format\":34,\"description\":\"" + key + "\"}}"));
        return new PackMerger.Layer(key, key + ".zip", f);
    }

    private static PackMerger.Merged merge(PackMerger.Layer... foreign) {
        Map<String, byte[]> core = core();
        return PackMerger.merge(List.of(foreign), core, PackMerger.protectedPaths(core));
    }

    private static PackMerger.Line line(PackMerger.Merged m, String path) {
        return m.report().stream().filter(l -> l.path().equals(path)).findFirst().orElse(null);
    }

    private static JsonObject json(PackMerger.Merged m, String path) { return JsonParser.parseString(s(m.files().get(path))).getAsJsonObject(); }

    @Test
    void differentPathsCoexistAndIdenticalCopiesAreSilent() {
        var m = merge(layer("a", "assets/a/textures/x.png", "A"), layer("b", "assets/b/textures/y.png", "B", "assets/minecraft/textures/block/dirt.png", "same"),
                layer("c", "assets/minecraft/textures/block/dirt.png", "same"));
        assertEquals("A", s(m.files().get("assets/a/textures/x.png")));
        assertEquals("B", s(m.files().get("assets/b/textures/y.png")));
        assertEquals("same", s(m.files().get("assets/minecraft/textures/block/dirt.png")));
        assertTrue(m.report().isEmpty(), m.report().toString());
        assertTrue(m.selfCheck().isEmpty());
        assertEquals("core shader", s(m.files().get(TEXT_VSH)));
    }

    @Test
    void protectedCoreFilesAlwaysWinAndAreReported() {
        var m = merge(layer("emoji", TEXT_VSH, "emoji shader", "vystorm_26_3/" + TEXT_VSH, "emoji 26.3",
                "assets/minecraft/textures/gui/sprites/boss_bar/white_progress.png", "their bar"));
        assertEquals("core shader", s(m.files().get(TEXT_VSH)));
        assertEquals("core shader 26.3", s(m.files().get("vystorm_26_3/" + TEXT_VSH)));
        assertEquals("core bar", s(m.files().get("assets/minecraft/textures/gui/sprites/boss_bar/white_progress.png")));
        var l = line(m, TEXT_VSH);
        assertEquals(PackMerger.Outcome.PROTECTED, l.outcome());
        assertEquals(PackMerger.CORE, l.winner());
        assertEquals(List.of("emoji"), l.losers());
        assertTrue(l.note().contains("shader effects do not run"), l.note());
        assertEquals(3, m.count(PackMerger.Outcome.PROTECTED));
        assertTrue(m.selfCheck().isEmpty(), m.selfCheck().toString());
    }

    @Test
    void protectedPathsAreMcmetaAndCoresMinecraftFiles() {
        assertEquals(Set.of("pack.mcmeta", TEXT_VSH, "vystorm_26_3/" + TEXT_VSH, "assets/minecraft/textures/gui/sprites/boss_bar/white_progress.png"),
                PackMerger.protectedPaths(core()));
    }

    @Test
    void sameNonMergeableFileUpperWinsWithConsequence() {
        var m = merge(layer("low", "assets/minecraft/textures/block/stone.png", "low", "assets/x/items/ruby.json", "{\"model\":{\"type\":\"minecraft:model\",\"model\":\"x:a\"}}"),
                layer("high", "assets/minecraft/textures/block/stone.png", "high", "assets/x/items/ruby.json", "{\"model\":{\"type\":\"minecraft:model\",\"model\":\"x:b\"}}"));
        assertEquals("high", s(m.files().get("assets/minecraft/textures/block/stone.png")));
        var tex = line(m, "assets/minecraft/textures/block/stone.png");
        assertEquals(PackMerger.Outcome.REPLACED, tex.outcome());
        assertEquals("high", tex.winner());
        assertEquals(List.of("low"), tex.losers());
        assertTrue(tex.note().contains("texture is not shown"));
        var item = line(m, "assets/x/items/ruby.json");
        assertEquals(PackMerger.Outcome.REPLACED, item.outcome(), "item definitions are not merged in this version");
        assertTrue(item.note().contains("item definition"));
    }

    @Test
    void fontProvidersJoinLowerFirstAndCoreLast() {
        String path = "assets/vystorm_screens/font/screen.json";
        var m = merge(layer("emoji", path, "{\"providers\":[{\"type\":\"bitmap\",\"file\":\"e:1.png\",\"chars\":[\"\\uE100\"]}]}",
                "assets/minecraft/font/default.json", "{\"providers\":[{\"type\":\"space\",\"advances\":{\" \":4}}]}"),
                layer("icons", "assets/minecraft/font/default.json", "{\"providers\":[{\"type\":\"bitmap\",\"file\":\"i:1.png\",\"chars\":[\"\\uE200\"]}]}"));
        JsonArray p = json(m, path).getAsJsonArray("providers");
        assertEquals(2, p.size());
        assertEquals("e:1.png", p.get(0).getAsJsonObject().get("file").getAsString());
        assertEquals("vystorm_screens:p.png", p.get(1).getAsJsonObject().get("file").getAsString(), "Core's provider last: it wins its characters, as on top of a stack");
        JsonArray d = json(m, "assets/minecraft/font/default.json").getAsJsonArray("providers");
        assertEquals("space", d.get(0).getAsJsonObject().get("type").getAsString());
        assertEquals("i:1.png", d.get(1).getAsJsonObject().get("file").getAsString());
        assertEquals(PackMerger.Outcome.MERGED, line(m, "assets/minecraft/font/default.json").outcome());
    }

    @Test
    void atlasSourcesJoin() {
        String path = "assets/minecraft/atlases/blocks.json";
        var m = merge(layer("a", path, "{\"sources\":[{\"type\":\"directory\",\"source\":\"a\",\"prefix\":\"a/\"}]}"),
                layer("b", path, "{\"sources\":[{\"type\":\"single\",\"resource\":\"b:x\"}]}"));
        JsonArray src = json(m, path).getAsJsonArray("sources");
        assertEquals(2, src.size());
        assertEquals("directory", src.get(0).getAsJsonObject().get("type").getAsString());
    }

    @Test
    void soundEventsAppendUnlessReplace() {
        String path = "assets/minecraft/sounds.json";
        var m = merge(layer("a", path, "{\"block.note\":{\"sounds\":[\"a:one\"]},\"ui.click\":{\"sounds\":[\"a:click\"]}}"),
                layer("b", path, "{\"block.note\":{\"sounds\":[\"b:two\"],\"subtitle\":\"b.sub\"},\"ui.click\":{\"replace\":true,\"sounds\":[\"b:click\"]},\"b.only\":{\"sounds\":[\"b:x\"]}}"));
        JsonObject o = json(m, path);
        assertEquals(2, o.getAsJsonObject("block.note").getAsJsonArray("sounds").size());
        assertEquals("b.sub", o.getAsJsonObject("block.note").get("subtitle").getAsString());
        assertEquals(1, o.getAsJsonObject("ui.click").getAsJsonArray("sounds").size());
        assertEquals("b:click", o.getAsJsonObject("ui.click").getAsJsonArray("sounds").get(0).getAsString());
        assertTrue(o.has("b.only"));
    }

    @Test
    void langKeysJoinUpperWins() {
        String path = "assets/minecraft/lang/en_us.json";
        var m = merge(layer("a", path, "{\"k.one\":\"A1\",\"k.two\":\"A2\"}"), layer("b", path, "{\"k.two\":\"B2\",\"k.three\":\"B3\"}"));
        JsonObject o = json(m, path);
        assertEquals("A1", o.get("k.one").getAsString());
        assertEquals("B2", o.get("k.two").getAsString());
        assertEquals("B3", o.get("k.three").getAsString());
    }

    @Test
    void legacyItemModelOverridesJoin() {
        String path = "assets/minecraft/models/item/paper.json";
        var m = merge(layer("a", path, "{\"parent\":\"item/generated\",\"overrides\":[{\"predicate\":{\"custom_model_data\":1},\"model\":\"a:x\"}]}"),
                layer("b", path, "{\"parent\":\"item/handheld\",\"overrides\":[{\"predicate\":{\"custom_model_data\":2},\"model\":\"b:y\"}]}"));
        JsonObject o = json(m, path);
        assertEquals("item/handheld", o.get("parent").getAsString());
        assertEquals(2, o.getAsJsonArray("overrides").size());
    }

    @Test
    void invalidJsonFallsBackToWinnerRule() {
        String path = "assets/minecraft/font/default.json";
        var m = merge(layer("a", path, "{\"providers\":[]}"), layer("b", path, "not json ]"));
        assertEquals("not json ]", s(m.files().get(path)));
        var l = line(m, path);
        assertEquals(PackMerger.Outcome.REPLACED, l.outcome());
        assertTrue(l.note().contains("could not be merged"), l.note());
    }

    @Test
    void upperFilterHidesLowerFiles() {
        var low = layer("low", "assets/minecraft/textures/block/dirt.png", "d", "assets/minecraft/textures/item/apple.png", "a");
        var high = layer("high", "pack.mcmeta", "{\"pack\":{\"pack_format\":34,\"description\":\"h\"},\"filter\":{\"block\":[{\"namespace\":\"minecraft\",\"path\":\"textures/block/.*\"}]}}",
                "assets/h/x.txt", "x");
        var m = merge(low, high);
        assertFalse(m.files().containsKey("assets/minecraft/textures/block/dirt.png"));
        assertTrue(m.files().containsKey("assets/minecraft/textures/item/apple.png"));
        assertEquals(1, m.count(PackMerger.Outcome.FILTERED));
    }

    @Test
    void foreignOverlaysAreAddedCoresKept() {
        var m = merge(layer("ov", "pack.mcmeta", "{\"pack\":{\"pack_format\":34,\"description\":\"o\"},\"overlays\":{\"entries\":[{\"formats\":[40,99],\"directory\":\"their_new\"},{\"formats\":97,\"directory\":\"vystorm_26_3\"}]}}",
                "their_new/assets/o/x.json", "{}"));
        JsonObject meta = json(m, "pack.mcmeta");
        JsonArray entries = meta.getAsJsonObject("overlays").getAsJsonArray("entries");
        assertEquals(2, entries.size());
        assertEquals("vystorm_26_3", entries.get(0).getAsJsonObject().get("directory").getAsString());
        assertEquals("their_new", entries.get(1).getAsJsonObject().get("directory").getAsString());
        assertEquals(88, meta.getAsJsonObject("pack").get("min_format").getAsInt(), "Core's format range stays");
        assertTrue(m.files().containsKey("their_new/assets/o/x.json"));
        assertTrue(m.selfCheck().isEmpty());
        assertTrue(m.report().stream().anyMatch(l -> l.outcome() == PackMerger.Outcome.OVERLAY && l.path().equals("vystorm_26_3/") && !l.losers().isEmpty()));
    }

    @Test
    void describeHasSummaryFirst() {
        var m = merge(layer("emoji", TEXT_VSH, "x"));
        List<String> lines = PackMerger.describe(m, Map.of());
        assertTrue(lines.getFirst().startsWith("files "), lines.getFirst());
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("protected " + TEXT_VSH + ": vystorm-core over emoji")), lines.toString());
    }

    // ---- zip reader

    private static byte[] zip(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bytes)) {
            for (var e : entries.entrySet()) { z.putNextEntry(new ZipEntry(e.getKey())); z.write(b(e.getValue())); z.closeEntry(); }
        }
        return bytes.toByteArray();
    }

    private static Map<String, String> pack(String... pc) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("pack.mcmeta", "{\"pack\":{\"pack_format\":34,\"description\":\"t\"}}");
        for (int i = 0; i < pc.length; i += 2) m.put(pc[i], pc[i + 1]);
        return m;
    }

    @Test
    void zipReaderTakesPackAndRefusesWhatItCannotRead() throws IOException {
        var ok = PackZip.read(zip(pack("assets/a/x.json", "{}", "Assets/Bad Name.png", "x")), PackZip.Caps.forDownload(1 << 20));
        assertTrue(ok.ok());
        assertTrue(ok.files().containsKey("assets/a/x.json"));
        assertEquals(1, ok.skipped().size());
        assertFalse(PackZip.read(zip(Map.of("assets/a/x.json", "{}")), PackZip.Caps.forDownload(1 << 20)).ok(), "no pack.mcmeta");
        assertFalse(PackZip.read(b("not a zip at all"), PackZip.Caps.forDownload(1 << 20)).ok());
        assertFalse(PackZip.read(zip(pack("a", "1", "b", "2", "c", "3")), new PackZip.Caps(2, 1 << 20, 1 << 20)).ok(), "entry cap");
        assertFalse(PackZip.read(zip(pack("assets/a/big.bin", "x".repeat(5000))), new PackZip.Caps(100, 1000, 1 << 20)).ok(), "entry size cap");
        // encrypted: set bit 0 of the general purpose flag in the first local header
        byte[] enc = zip(pack("assets/a/x.json", "{}"));
        enc[6] |= 1;
        var refused = PackZip.read(enc, PackZip.Caps.forDownload(1 << 20));
        assertFalse(refused.ok());
        assertTrue(refused.refused().contains("not a readable zip"), refused.refused());
    }

    // ---- fetch guards

    private record Page(int status, String location, byte[] body, long length) {}

    private static PackFetcher fetcher(Path cache, long max, Set<String> allowed, Map<String, String> dns, Map<String, Page> web, AtomicInteger calls) {
        PackFetcher.Resolver resolver = host -> {
            String ip = dns.get(host);
            if (ip == null) throw new UnknownHostException(host);
            return new InetAddress[] {InetAddress.getByName(ip)};
        };
        PackFetcher.Http http = (URI uri, Duration t) -> {
            calls.incrementAndGet();
            Page p = web.get(uri.toString());
            if (p == null) return new PackFetcher.Http.Response(404, null, 0, new ByteArrayInputStream(new byte[0]));
            InputStream in = new ByteArrayInputStream(p.body() == null ? new byte[0] : p.body());
            return new PackFetcher.Http.Response(p.status(), p.location(), p.length(), in);
        };
        return new PackFetcher(cache, max, allowed, resolver, http);
    }

    @Test
    void fetchGuardsAndCache(@TempDir Path cache) throws IOException {
        byte[] packZip = zip(pack("assets/a/x.json", "{}"));
        String sha = PackFetcher.sha1(packZip);
        Map<String, String> dns = Map.of("packs.example.net", "203.0.113.5", "lan.host", "192.168.1.20", "meta", "169.254.169.254", "localhost", "127.0.0.1",
                "cgnat", "100.64.1.1", "v6ula", "fd00::1");
        Map<String, Page> web = new TreeMap<>();
        web.put("http://packs.example.net/p.zip", new Page(200, null, packZip, packZip.length));
        web.put("http://packs.example.net/to-lan", new Page(302, "http://lan.host/p.zip", null, 0));
        web.put("http://packs.example.net/loop1", new Page(302, "http://packs.example.net/loop2", null, 0));
        web.put("http://packs.example.net/loop2", new Page(302, "http://packs.example.net/loop1", null, 0));
        web.put("http://packs.example.net/big.zip", new Page(200, null, new byte[3000], -1));
        web.put("http://packs.example.net/liar.zip", new Page(200, null, packZip, 10L << 30));
        web.put("http://lan.host/p.zip", new Page(200, null, packZip, packZip.length));
        web.put("http://localhost/p.zip", new Page(200, null, packZip, packZip.length));
        AtomicInteger calls = new AtomicInteger();
        PackFetcher f = fetcher(cache, 2048 + packZip.length, Set.of(), dns, web, calls);

        var ok = f.fetch("http://packs.example.net/p.zip", sha);
        assertTrue(ok.ok(), ok.failure());
        assertFalse(ok.fromCache());
        assertTrue(Files.isRegularFile(cache.resolve(sha + ".zip")));
        int before = calls.get();
        var again = f.fetch("http://packs.example.net/p.zip", sha.toUpperCase());
        assertTrue(again.fromCache());
        assertEquals(before, calls.get(), "a known hash is read from the cache without a download");

        assertTrue(f.fetch("ftp://packs.example.net/p.zip", null).failure().contains("only http"));
        assertTrue(f.fetch("file:///etc/passwd", null).failure().contains("only http"));
        assertTrue(f.fetch("http://user:pw@packs.example.net/p.zip", null).failure().contains("user name"));
        assertTrue(f.fetch("http://lan.host/p.zip", null).failure().contains("private"));
        assertTrue(f.fetch("http://meta/latest", null).failure().contains("link-local"));
        assertTrue(f.fetch("http://cgnat/p.zip", null).failure().contains("carrier-grade"));
        assertTrue(f.fetch("http://v6ula/p.zip", null).failure().contains("unique-local"));
        assertTrue(f.fetch("http://localhost/p.zip", null).ok(), "loopback is the server machine itself");
        assertTrue(f.fetch("http://packs.example.net/to-lan", null).failure().contains("private"), "a redirect is checked again");
        assertTrue(f.fetch("http://packs.example.net/loop1", null).failure().contains("redirects"));
        assertTrue(f.fetch("http://packs.example.net/big.zip", null).failure().contains("larger"));
        assertTrue(f.fetch("http://packs.example.net/liar.zip", null).failure().contains("larger"));
        assertTrue(f.fetch("http://packs.example.net/p.zip", "0".repeat(40)).failure().contains("does not match"));
        assertTrue(f.fetch("http://packs.example.net/missing.zip", null).failure().contains("HTTP 404"));
        assertTrue(f.fetch("http://nowhere.invalid/p.zip", null).failure().contains("unknown"));
        PackFetcher allowed = fetcher(cache, 1 << 20, Set.of("lan.host"), dns, web, calls);
        assertTrue(allowed.fetch("http://lan.host/p.zip", null).ok(), "merge.allow-hosts");
    }

    // ---- sources

    @Test
    void sourcesDetectChangesPerPlayerPacksAndOrder() throws IOException {
        PackSources src = new PackSources();
        UUID id = UUID.randomUUID(), p1 = UUID.randomUUID(), p2 = UUID.randomUUID();
        assertTrue(src.pushed(p1, id, "http://h/a.zip", "AA", false), "new");
        assertFalse(src.pushed(p1, id, "http://h/a.zip", "aa", false), "same (hash case ignored)");
        assertTrue(src.pushed(p1, id, "http://h/a2.zip", "bb", false), "an update for everyone");
        assertFalse(src.pushed(p2, id, "http://h/other.zip", "cc", false));
        assertEquals(PackSources.Status.PER_PLAYER, src.get("push:" + id).status);
        assertTrue(src.serverProperties("http://h/sp.zip", "", true));
        assertFalse(src.serverProperties("http://h/sp.zip", null, true));

        var settings = new PackSources.MergeSettings(true, true, true, true, List.of(), Set.of(), List.of("server.properties"), 1 << 20, Set.of());
        // two ready sources with the same content are used once
        UUID other = UUID.randomUUID();
        src.pushed(p1, other, "http://h/o.zip", "", false);
        byte[] z = zip(pack("assets/o/x.json", "{}"));
        for (String key : List.of("server.properties", "push:" + other)) {
            var s = src.get(key);
            s.zip = z;
            s.sha1 = PackFetcher.sha1(z);
            s.status = PackSources.Status.READY;
        }
        var layers = src.layers(settings);
        assertEquals(1, layers.size());
        assertEquals("server.properties", layers.getFirst().key());
        var excluding = new PackSources.MergeSettings(true, true, true, true, List.of(), Set.of("server.properties"), List.of(), 1 << 20, Set.of());
        assertEquals("push:" + other, src.layers(excluding).getFirst().key());
        src.markMerged(Set.of("server.properties"));
        assertEquals(PackSources.Status.MERGED, src.get("server.properties").status);
        assertEquals(PackSources.Status.READY, src.get("push:" + other).status);
        src.markMerged(Set.of());
        assertEquals(PackSources.Status.READY, src.get("server.properties").status);
    }

    @Test
    void fetchMarksUnreadablePacksAsNotMergeable(@TempDir Path dir) throws IOException {
        PackSources src = new PackSources();
        Files.write(dir.resolve("good.zip"), zip(pack("assets/g/x.json", "{}")));
        Files.write(dir.resolve("bad.zip"), b("protected"));
        src.owner("good.zip", dir);
        src.owner("bad.zip", dir);
        var settings = new PackSources.MergeSettings(true, true, true, true, List.of(), Set.of(), List.of(), 1 << 20, Set.of());
        PackFetcher f = new PackFetcher(dir.resolve("cache"), 1 << 20, Set.of(), PackFetcher.dns(), (u, t) -> { throw new IOException("no network in tests"); });
        for (var s : src.list()) PackSources.fetch(s, f, settings);
        assertEquals(PackSources.Status.READY, src.get("owner:good.zip").status);
        assertEquals(PackSources.Status.NOT_MERGEABLE, src.get("owner:bad.zip").status);
        assertTrue(src.get("owner:bad.zip").note.contains("stays a separate pack"));
        List<String> keys = new ArrayList<>();
        for (var l : src.layers(settings)) keys.add(l.key());
        assertEquals(List.of("owner:good.zip"), keys);
        assertTrue(src.pluginOutput("ItemsAdder", dir));
        assertEquals(dir.resolve("ItemsAdder/output/generated.zip"), src.get("plugin:ItemsAdder").file);
        assertFalse(src.pluginOutput("Unknown", dir));
    }
}
