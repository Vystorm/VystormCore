package Vystorm.vystorm_core.pack;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Baut aus den Modulen ein deterministisches Pack-ZIP (sortierte Einträge, feste Zeitstempel) samt SHA-1.
 * Reine Byte-Arbeit ohne Bukkit-Zugriff, daher off-thread zulässig.
 */
public final class PackBuilder {
    public record Built(byte[] zip, String sha1, int files, List<String> conflicts) {}

    private PackBuilder() {}

    /**
     * Lowest value of the highest resource format the pack claims: the newest client Core has shaders for (26.2 = 88,
     * 26.3 = 97, 26.4 = 104 since 0.84.0). A newer server raises it to its own format (see {@link #maxFormat}).
     */
    static final int MAX_FORMAT = 104;

    /**
     * The pack's {@code max_format}: at least {@link #MAX_FORMAT}, the configured format, and the running server's
     * resource format, so a 26.4 server (104) does not mark the pack incompatible for its own clients. Clients newer
     * than the server (proxies) still see "made for an older version" as before.
     */
    static int maxFormat(int packFormat, int serverFormat) {
        return Math.max(Math.max(MAX_FORMAT, packFormat), serverFormat);
    }

    /**
     * pack.mcmeta: ab Format 65 verlangt Minecraft {@code min_format}/{@code max_format} (sonst verwirft der Client die
     * Metadaten und der Pack lädt nicht richtig); ältere Formate behalten {@code pack_format}.
     */
    static String mcmeta(int packFormat, String description) { return mcmeta(packFormat, description, java.util.Set.of()); }

    /**
     * An overlay folder in the pack: its files replace the base files on clients with resource format
     * {@code minFormat} up to {@code maxFormat} (and never above the pack's highest format). Module files under
     * {@code <directory>/assets/...} belong to it. The ranges do not overlap, so exactly one overlay applies per client.
     */
    record Overlay(String directory, int minFormat, int maxFormat) {
        Overlay(String directory, int minFormat) { this(directory, minFormat, Integer.MAX_VALUE); }
    }

    /**
     * 26.3 (format 97.1) compiles core shaders differently: shaders for it live in vystorm_26_3 (since 0.65.1). 26.4
     * (format 104, 0.84.0) changed the text pipelines (no IS_GUI / IS_SEE_THROUGH defines, fog and lightmap only with
     * AFFECTED_BY_FOG_AND_LIGHT): its shaders live in vystorm_26_4, and vystorm_26_3 ends below it. vystorm_26_2
     * (0.90.0) holds the HTML-screen fragment shader, which only 26.2 clients get (newer ones keep their own).
     */
    static final List<Overlay> OVERLAYS = List.of(new Overlay("vystorm_26_2", 88, 96), new Overlay("vystorm_26_3", 97, 103),
            new Overlay("vystorm_26_4", 104));

    /** The overlay a pack path belongs to, or null for a base file. */
    static Overlay overlayOf(String path) {
        for (Overlay overlay : OVERLAYS) if (path.startsWith(overlay.directory() + "/")) return overlay;
        return null;
    }

    /** pack.mcmeta with an {@code overlays} entry for every used overlay that the pack's format range reaches. */
    static String mcmeta(int packFormat, String description, java.util.Set<String> usedOverlays) {
        return mcmeta(packFormat, ServerPackFormat.resourceMajor(), description, usedOverlays);
    }

    /** pack.mcmeta for a server of resource format {@code serverFormat} (0 = unknown). 0.84.0 */
    static String mcmeta(int packFormat, int serverFormat, String description, java.util.Set<String> usedOverlays) {
        String escaped = description.replace("\\", "\\\\").replace("\"", "\\\"");
        int max = maxFormat(packFormat, serverFormat);
        String formats = packFormat > 64
                ? "\"min_format\":" + packFormat + ",\"max_format\":" + max
                : "\"pack_format\":" + packFormat;
        StringBuilder entries = new StringBuilder();
        if (packFormat > 64) for (Overlay overlay : OVERLAYS) {
            int top = Math.min(overlay.maxFormat(), max), bottom = Math.max(overlay.minFormat(), packFormat);
            if (!usedOverlays.contains(overlay.directory()) || bottom > top) continue;
            if (!entries.isEmpty()) entries.append(',');
            entries.append("{\"min_format\":").append(bottom).append(",\"max_format\":").append(top)
                    .append(",\"directory\":\"").append(overlay.directory()).append("\"}");
        }
        String overlays = entries.isEmpty() ? "" : ",\"overlays\":{\"entries\":[" + entries + "]}";
        return "{\"pack\":{" + formats + ",\"description\":\"" + escaped + "\"}" + overlays + "}";
    }

    public static Built build(List<AssetRegistry.Module> modules, int packFormat, String description) throws IOException {
        List<String> conflicts = new java.util.ArrayList<>();
        Map<String, byte[]> merged = files(modules, packFormat, description, conflicts);
        return zip(merged, conflicts);
    }

    /** The pack's files (with pack.mcmeta) before zipping; conflicts between modules are added to {@code conflicts}. 0.74.0 */
    static Map<String, byte[]> files(List<AssetRegistry.Module> modules, int packFormat, String description, List<String> conflicts) {
        Map<String, byte[]> merged = new TreeMap<>();
        Map<String, String> source = new TreeMap<>();
        List<AssetRegistry.Module> ordered = modules.stream().sorted(Comparator.comparingInt(AssetRegistry.Module::priority).thenComparing(AssetRegistry.Module::id)).toList();
        for (AssetRegistry.Module module : ordered) {
            for (Map.Entry<String, byte[]> file : module.files().entrySet()) {
                String previous = source.put(file.getKey(), module.id());
                if (previous != null) conflicts.add(file.getKey() + ": " + previous + " → " + module.id());
                merged.put(file.getKey(), file.getValue());
            }
        }
        java.util.Set<String> used = new java.util.TreeSet<>();
        for (String path : merged.keySet()) { Overlay overlay = overlayOf(path); if (overlay != null) used.add(overlay.directory()); }
        merged.put("pack.mcmeta", mcmeta(packFormat, description, used).getBytes(StandardCharsets.UTF_8));
        return merged;
    }

    /** Deterministic zip (sorted entries, fixed time stamps) of a file map, with its SHA-1. 0.74.0 */
    static Built zip(Map<String, byte[]> files, List<String> conflicts) throws IOException {
        Map<String, byte[]> merged = new TreeMap<>(files);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            for (Map.Entry<String, byte[]> file : merged.entrySet()) {
                ZipEntry entry = new ZipEntry(file.getKey());
                entry.setTime(315532800000L);
                zip.putNextEntry(entry);
                zip.write(file.getValue());
                zip.closeEntry();
            }
        }
        byte[] zip = bytes.toByteArray();
        return new Built(zip, sha1(zip), merged.size(), List.copyOf(conflicts));
    }

    public static String sha1(byte[] data) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data)); }
        catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
