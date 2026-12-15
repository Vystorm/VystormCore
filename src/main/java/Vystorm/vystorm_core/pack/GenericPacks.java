package Vystorm.vystorm_core.pack;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Generic packs (0.88.0): fixed resource packs per plugin and version that vystorm.net hosts at
 * {@code <base>/<plugin>/<version>/<sha1>.zip}. Core sends them when players cannot download its own merged pack (a host
 * that filters HTTP on the game port). The same plugin version always gives the same bytes: no server setting goes in,
 * entries are stored uncompressed in sorted order with a fixed time, generated pictures use {@code StablePng}.
 *
 * <p>What goes where: Core's pack {@value #CORE} holds the screen shaders, their overlays per client version and the
 * menu item ({@link #CORE_MODULES}); the chat look (its own gui shader) is the separate pack {@value #CORE_CHAT}, sent only
 * where the chat look is on. A plugin's generic pack is the folder {@value #FOLDER} of its jar; it may use its own
 * namespaces and add to fonts and atlases (the client joins those across packs), nothing else in {@code minecraft} and no
 * overlays (those belong to Core's pack, where only one pack may have a path). Server-specific content (the include
 * folder, merged foreign packs, Items/mob content, block looks) has no generic pack.
 *
 * <p>Pure; no Bukkit access, usable from the export command without a server.
 */
final class GenericPacks {
    static final String CORE = "vystorm_core";
    static final String CORE_CHAT = "vystorm_core-chat";
    static final String FOLDER = "vystorm-pack/";
    static final String DEFAULT_BASE = "https://vystorm.net/packs";
    /** Core modules in the generic pack {@value #CORE}. */
    static final List<String> CORE_MODULES = List.of("vystorm_screens", "menu-hub");
    /** Core module in the generic pack {@value #CORE_CHAT}. */
    static final String CHAT_MODULE = "vystorm_chat";
    /** Module id of a plugin's generic folder. */
    static String moduleOf(String plugin) { return "generic-" + segment(plugin); }

    /** One generic pack. {@code modules}: the module ids it stands for. */
    record Pack(String plugin, String version, byte[] zip, String sha1, int files, List<String> modules) {
        String path() { return segment(plugin) + "/" + segment(version) + "/" + sha1 + ".zip"; }
        String url(String base) { return trimBase(base) + "/" + path(); }
        UUID id() { return packId(plugin); }
    }

    private GenericPacks() {}

    /** A URL path segment: letters, digits, dot, minus and underscore; everything else becomes {@code _}. */
    static String segment(String value) {
        String s = value == null ? "" : value.trim().replaceAll("[^A-Za-z0-9._-]", "_");
        if (s.isEmpty() || s.equals(".") || s.equals("..")) s = "_" + s;
        return s;
    }

    static String trimBase(String base) {
        String b = base.trim();
        while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
        return b;
    }

    /** Core's pack keeps Core's pack id (its status is Core's pack state); the others get their own fixed id. */
    static UUID packId(String plugin) {
        if (CORE.equals(plugin)) return UUID.nameUUIDFromBytes("vystorm-core-pack".getBytes(StandardCharsets.UTF_8));
        return UUID.nameUUIDFromBytes(("vystorm-generic:" + plugin).getBytes(StandardCharsets.UTF_8));
    }

    /** Builds the pack: the files plus pack.mcmeta for the default pack format, stored in a deterministic zip. */
    static Pack build(String plugin, String version, Map<String, byte[]> files, List<String> modules) {
        Map<String, byte[]> all = new TreeMap<>(files);
        java.util.Set<String> used = new java.util.TreeSet<>();
        for (String path : all.keySet()) { PackBuilder.Overlay overlay = PackBuilder.overlayOf(path); if (overlay != null) used.add(overlay.directory()); }
        all.put("pack.mcmeta", PackBuilder.mcmeta(ResourcePacks.DEFAULT_PACK_FORMAT, 0, "Vystorm " + plugin + " " + version, used)
                .getBytes(StandardCharsets.UTF_8));
        byte[] zip = storedZip(all);
        return new Pack(plugin, version, zip, PackBuilder.sha1(zip), all.size(), List.copyOf(modules));
    }

    /** Zip without compression (the same bytes with every zlib), sorted entries, fixed time. */
    static byte[] storedZip(Map<String, byte[]> files) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            zip.setMethod(ZipOutputStream.STORED);
            for (Map.Entry<String, byte[]> file : new TreeMap<>(files).entrySet()) {
                ZipEntry entry = new ZipEntry(file.getKey());
                entry.setTime(315532800000L);
                entry.setMethod(ZipEntry.STORED);
                byte[] data = file.getValue();
                CRC32 crc = new CRC32();
                crc.update(data);
                entry.setSize(data.length);
                entry.setCompressedSize(data.length);
                entry.setCrc(crc.getValue());
                zip.putNextEntry(entry);
                zip.write(data);
                zip.closeEntry();
            }
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return bytes.toByteArray();
    }

    /**
     * Paths a plugin's generic pack may not have: overlays and {@code minecraft} files other than fonts and atlases.
     * Empty when the files are fine.
     */
    static List<String> problems(Map<String, byte[]> files) {
        List<String> out = new ArrayList<>();
        for (String path : new TreeMap<>(files).keySet()) {
            if (PackBuilder.overlayOf(path) != null) out.add(path + ": overlays belong to Core's pack");
            else if (!path.startsWith("assets/") || path.contains("..")) out.add(path + ": not under assets/");
            else if (path.startsWith("assets/minecraft/") && !path.startsWith("assets/minecraft/font/")
                    && !path.startsWith("assets/minecraft/atlases/")) out.add(path + ": only fonts and atlases may be added to minecraft");
        }
        return out;
    }

    /** Namespaces used by a plugin's generic files (without {@code minecraft}), sorted. */
    static List<String> namespaces(Map<String, byte[]> files) {
        java.util.Set<String> out = new java.util.TreeSet<>();
        for (String path : files.keySet()) {
            if (!path.startsWith("assets/")) continue;
            String rest = path.substring(7);
            int slash = rest.indexOf('/');
            String ns = slash < 0 ? rest : rest.substring(0, slash);
            if (!ns.equals("minecraft")) out.add(ns);
        }
        return List.copyOf(out);
    }

    /** The files of the jar's {@value #FOLDER} folder, as pack paths (without the folder). Empty when there is none. */
    static Map<String, byte[]> folder(Path jar) throws IOException {
        Map<String, byte[]> out = new TreeMap<>();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || !entry.getName().startsWith(FOLDER)) continue;
                String path = entry.getName().substring(FOLDER.length());
                if (path.isEmpty()) continue;
                try (InputStream in = zip.getInputStream(entry)) { out.put(path, in.readAllBytes()); }
            }
        }
        return out;
    }

    /**
     * Core's generic files, read through {@code loader} (Core's own class loader on a server, the loader of another
     * Core jar in the export): {@code chat} false = screens and menu item, true = the chat look.
     */
    static Map<String, byte[]> coreFiles(ClassLoader loader, boolean chat) throws ReflectiveOperationException {
        Map<String, byte[]> out = new TreeMap<>();
        if (chat) {
            out.putAll(call(loader, "Vystorm.vystorm_core.screen.internal.ChatLookPack"));
            return out;
        }
        out.putAll(call(loader, "Vystorm.vystorm_core.screen.internal.ScreenShader"));
        for (String file : List.of("items/hub.json", "models/item/hub.json", "textures/item/hub.png")) {
            try (InputStream in = loader.getResourceAsStream("hub-pack/" + file)) {
                if (in != null) out.put("assets/vystorm_core/" + file, in.readAllBytes());
            } catch (IOException failure) { throw new UncheckedIOException(failure); }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, byte[]> call(ClassLoader loader, String type) throws ReflectiveOperationException {
        return (Map<String, byte[]>) Class.forName(type, true, loader).getMethod("packFiles").invoke(null);
    }

    /** {@code name} and {@code version} from a jar's plugin.yml (or paper-plugin.yml); null when there is none. */
    static String[] pluginYml(Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry("plugin.yml");
            if (entry == null) entry = zip.getEntry("paper-plugin.yml");
            if (entry == null) return null;
            String text;
            try (InputStream in = zip.getInputStream(entry)) { text = new String(in.readAllBytes(), StandardCharsets.UTF_8); }
            String name = null, version = null;
            for (String line : text.split("\\R")) {
                if (line.startsWith("name:")) name = unquote(line.substring(5));
                else if (line.startsWith("version:")) version = unquote(line.substring(8));
            }
            return name == null || version == null ? null : new String[]{name, version};
        }
    }

    private static String unquote(String value) {
        String v = value.trim();
        int hash = v.indexOf(" #");
        if (hash >= 0 && !v.startsWith("'") && !v.startsWith("\"")) v = v.substring(0, hash).trim();
        if (v.length() >= 2 && (v.startsWith("'") && v.endsWith("'") || v.startsWith("\"") && v.endsWith("\""))) v = v.substring(1, v.length() - 1);
        return v;
    }
}
