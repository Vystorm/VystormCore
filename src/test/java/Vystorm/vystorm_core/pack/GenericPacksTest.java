package Vystorm.vystorm_core.pack;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.pack.internal.StablePng;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 0.88.0: generic packs for vystorm.net are the same bytes for the same plugin version. */
class GenericPacksTest {

    @Test
    void givenImage_whenStablePng_thenSameBytesAndImageIoReadsSamePixels() throws Exception {
        BufferedImage image = new BufferedImage(5, 3, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, 0xFFFFFFFF);
        image.setRGB(4, 2, 0x80FF0000);
        byte[] a = StablePng.encode(image), b = StablePng.encode(image);
        assertArrayEquals(a, b);
        BufferedImage read = javax.imageio.ImageIO.read(new ByteArrayInputStream(a));
        assertEquals(5, read.getWidth());
        assertEquals(3, read.getHeight());
        for (int y = 0; y < 3; y++) for (int x = 0; x < 5; x++) assertEquals(image.getRGB(x, y), read.getRGB(x, y), x + "," + y);
    }

    @Test
    void givenLargeImage_whenStablePng_thenSeveralStoredBlocksStillDecode() throws Exception {
        BufferedImage image = new BufferedImage(200, 100, BufferedImage.TYPE_INT_ARGB); // > 65535 raw bytes
        for (int y = 0; y < 100; y++) for (int x = 0; x < 200; x++) image.setRGB(x, y, 0xFF000000 | (x * 1000 + y));
        BufferedImage read = javax.imageio.ImageIO.read(new ByteArrayInputStream(StablePng.encode(image)));
        assertEquals(image.getRGB(199, 99), read.getRGB(199, 99));
        assertEquals(image.getRGB(3, 50), read.getRGB(3, 50));
    }

    @Test
    void givenCoreFiles_whenBuiltTwice_thenSameSha1StoredEntriesAndOverlaysInMcmeta() throws Exception {
        ClassLoader loader = getClass().getClassLoader();
        GenericPacks.Pack a = GenericPacks.build(GenericPacks.CORE, "0.88.0", GenericPacks.coreFiles(loader, false), GenericPacks.CORE_MODULES);
        GenericPacks.Pack b = GenericPacks.build(GenericPacks.CORE, "0.88.0", GenericPacks.coreFiles(loader, false), GenericPacks.CORE_MODULES);
        assertEquals(a.sha1(), b.sha1());
        assertArrayEquals(a.zip(), b.zip());
        Map<String, byte[]> files = unzip(a.zip(), true);
        assertTrue(files.containsKey("assets/minecraft/shaders/core/text.vsh"));
        assertTrue(files.containsKey("vystorm_26_3/assets/minecraft/shaders/core/text.vsh"));
        assertTrue(files.containsKey("vystorm_26_4/assets/minecraft/shaders/core/text.vsh"));
        assertTrue(files.containsKey("assets/vystorm_screens/font/screen.json"));
        assertTrue(files.containsKey("assets/vystorm_core/items/hub.json"));
        assertFalse(files.containsKey("assets/minecraft/shaders/core/gui.vsh"), "the chat look is its own pack");
        String meta = new String(files.get("pack.mcmeta"), StandardCharsets.UTF_8);
        assertTrue(meta.contains("\"directory\":\"vystorm_26_3\"") && meta.contains("\"directory\":\"vystorm_26_4\""), meta);
        assertTrue(meta.contains("\"min_format\":" + ResourcePacks.DEFAULT_PACK_FORMAT + ",\"max_format\":" + PackBuilder.MAX_FORMAT), meta);
        assertEquals("vystorm_core/0.88.0/" + a.sha1() + ".zip", a.path());
        assertEquals("https://vystorm.net/packs/vystorm_core/0.88.0/" + a.sha1() + ".zip", a.url("https://vystorm.net/packs/"));
        assertEquals(ResourcePacks.packId(), a.id());

        GenericPacks.Pack chat = GenericPacks.build(GenericPacks.CORE_CHAT, "0.88.0", GenericPacks.coreFiles(loader, true), List.of(GenericPacks.CHAT_MODULE));
        assertTrue(unzip(chat.zip(), true).containsKey("assets/minecraft/shaders/core/gui.vsh"));
        assertNotEquals(ResourcePacks.packId(), chat.id());
    }

    @Test
    void givenPluginFiles_whenProblems_thenOnlyOwnNamespacesFontsAndAtlasesPass() {
        Map<String, byte[]> ok = Map.of("assets/myplugin/font/icons.json", new byte[1], "assets/minecraft/font/default.json", new byte[1],
                "assets/minecraft/atlases/blocks.json", new byte[1]);
        assertEquals(List.of(), GenericPacks.problems(ok));
        assertEquals(List.of("myplugin"), GenericPacks.namespaces(ok));
        List<String> bad = GenericPacks.problems(Map.of("vystorm_26_3/assets/x/a.json", new byte[1],
                "assets/minecraft/shaders/core/text.vsh", new byte[1], "pack.png", new byte[1]));
        assertEquals(3, bad.size(), bad.toString());
    }

    @Test
    void givenOddNames_whenSegment_thenUrlSafe() {
        assertEquals("0.87.0-Vystorm-Core-26.2", GenericPacks.segment("0.87.0-Vystorm-Core-26.2"));
        assertEquals("1.0_beta_", GenericPacks.segment("1.0 beta/"));
        assertEquals("_..", GenericPacks.segment(".."));
        assertEquals("https://x.example/p", GenericPacks.trimBase("https://x.example/p//"));
    }

    @Test
    void givenPluginJar_whenExport_thenPackFileWithSha1AndJsonLine(@TempDir Path dir) throws Exception {
        Path jar = dir.resolve("p.jar");
        jar(jar, Map.of("plugin.yml", "name: MyPlugin\nversion: '1.2.3'\nmain: x.Y\n",
                "vystorm-pack/assets/myplugin/font/icons.json", "{\"providers\":[]}"));
        Path out = dir.resolve("out");
        ByteArrayOutputStream stdout = new ByteArrayOutputStream(), stderr = new ByteArrayOutputStream();
        int code = PackExport.run(new String[]{"packs", "export", "--out", out.toString(), jar.toString()},
                new PrintStream(stdout, true, StandardCharsets.UTF_8), new PrintStream(stderr, true, StandardCharsets.UTF_8));
        assertEquals(0, code, stderr.toString(StandardCharsets.UTF_8));
        String line = stdout.toString(StandardCharsets.UTF_8).trim();
        GenericPacks.Pack expected = GenericPacks.build("MyPlugin", "1.2.3", Map.of("assets/myplugin/font/icons.json",
                "{\"providers\":[]}".getBytes(StandardCharsets.UTF_8)), List.of("generic-myplugin"));
        assertTrue(line.contains("\"sha1\":\"" + expected.sha1() + "\""), line);
        Path file = out.resolve("MyPlugin/1.2.3/" + expected.sha1() + ".zip");
        assertArrayEquals(expected.zip(), Files.readAllBytes(file));
        assertEquals(expected.sha1(), PackBuilder.sha1(Files.readAllBytes(file)));

        Path plain = dir.resolve("plain.jar");
        jar(plain, Map.of("plugin.yml", "name: Plain\nversion: 2.0\n"));
        stdout.reset();
        assertEquals(0, PackExport.run(new String[]{"export", "--out", out.toString(), plain.toString()},
                new PrintStream(stdout, true, StandardCharsets.UTF_8), new PrintStream(stderr, true, StandardCharsets.UTF_8)));
        assertTrue(stdout.toString(StandardCharsets.UTF_8).contains("\"none\""));
        assertEquals(2, PackExport.run(new String[]{"export"}, new PrintStream(stdout), new PrintStream(stderr)));

        Path broken = dir.resolve("broken.jar");
        jar(broken, Map.of("plugin.yml", "name: Broken\nversion: 1\n", "vystorm-pack/assets/minecraft/textures/block/stone.png", "x"));
        assertEquals(1, PackExport.run(new String[]{"export", "--out", out.toString(), broken.toString()},
                new PrintStream(stdout), new PrintStream(stderr)));
    }

    private static void jar(Path file, Map<String, String> entries) throws Exception {
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(file))) {
            for (var e : new java.util.TreeMap<>(entries).entrySet()) {
                zip.putNextEntry(new ZipEntry(e.getKey()));
                zip.write(e.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
    }

    private static Map<String, byte[]> unzip(byte[] zip, boolean requireStored) throws Exception {
        Map<String, byte[]> out = new java.util.TreeMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) {
                if (requireStored) assertEquals(ZipEntry.STORED, e.getMethod(), e.getName());
                out.put(e.getName(), in.readAllBytes());
            }
        }
        return out;
    }
}
