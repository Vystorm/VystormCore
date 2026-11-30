package Vystorm.vystorm_core.pack;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.bukkit.plugin.Plugin;

/**
 * The owner's own pack files in {@code plugins/vystorm_core/resource-pack/include/} (since 0.73.1): loose files laid
 * out like a pack ({@code assets/<namespace>/...}) and pack zips put there are folded into Core's pack at build, with
 * the LOWEST priority: a file a Core module also has is taken from the module and listed as a conflict
 * ({@code path: include → module}). Only {@code assets/...} (and Core's overlay folders) are taken; {@code pack.mcmeta},
 * {@code pack.png} and anything else are skipped and counted. Files are copied byte for byte, never merged. Pure file
 * work without Bukkit calls: runs on the pack build thread.
 */
final class PackInclude {
    static final String MODULE = "include-folder";
    /** Lower than any module priority, so modules win. */
    static final int PRIORITY = Integer.MIN_VALUE;
    /** Largest single file and largest sum taken from the folder (a mistake should not fill the server's memory). */
    static final long MAX_FILE = 16L * 1024 * 1024;
    static final long MAX_TOTAL = 64L * 1024 * 1024;
    private static final Pattern PATH = Pattern.compile("[a-z0-9_./-]+");

    /** The files taken, and one line per skipped entry or problem. */
    record Result(Map<String, byte[]> files, List<String> skipped) {
        boolean empty() { return files.isEmpty(); }
    }

    private PackInclude() {}

    /** Reads the folder; an absent folder gives an empty result. Never throws for a bad entry: it is skipped. */
    static Result read(Path folder) {
        Map<String, byte[]> files = new TreeMap<>();
        List<String> skipped = new ArrayList<>();
        if (folder == null || !Files.isDirectory(folder)) return new Result(files, skipped);
        long[] total = {0};
        List<Path> entries;
        try (Stream<Path> walk = Files.walk(folder)) {
            entries = walk.filter(Files::isRegularFile).sorted().toList();
        } catch (IOException failure) {
            skipped.add("include folder could not be read: " + failure.getMessage());
            return new Result(files, skipped);
        }
        // loose files first, then zips in name order: a later source replaces an earlier one for the same path
        for (Path file : entries) {
            String rel = folder.relativize(file).toString().replace('\\', '/');
            if (rel.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) continue;
            try {
                if (Files.size(file) > MAX_FILE) { skipped.add(rel + ": larger than " + (MAX_FILE >> 20) + " MB"); continue; }
                take(rel, Files.readAllBytes(file), files, skipped, total, rel);
            } catch (IOException failure) {
                skipped.add(rel + ": " + failure.getMessage());
            }
        }
        for (Path file : entries) {
            String rel = folder.relativize(file).toString().replace('\\', '/');
            if (!rel.toLowerCase(java.util.Locale.ROOT).endsWith(".zip")) continue;
            try (InputStream in = Files.newInputStream(file); ZipInputStream zip = new ZipInputStream(in)) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    if (entry.isDirectory()) continue;
                    byte[] bytes = zip.readNBytes((int) MAX_FILE + 1);
                    if (bytes.length > MAX_FILE) { skipped.add(rel + "!" + entry.getName() + ": larger than " + (MAX_FILE >> 20) + " MB"); continue; }
                    take(entry.getName(), bytes, files, skipped, total, rel + "!" + entry.getName());
                }
            } catch (IOException | RuntimeException failure) {
                skipped.add(rel + ": not a readable zip (" + failure.getMessage() + ")");
            }
        }
        return new Result(files, skipped);
    }

    private static void take(String path, byte[] bytes, Map<String, byte[]> files, List<String> skipped, long[] total, String label) {
        if (!allowed(path)) {
            if (!path.equals("pack.mcmeta") && !path.equals("pack.png")) skipped.add(label + ": not under assets/ or not a pack path");
            return;
        }
        if (total[0] + bytes.length > MAX_TOTAL) { skipped.add(label + ": include folder is over " + (MAX_TOTAL >> 20) + " MB in total"); return; }
        byte[] before = files.put(path, bytes);
        total[0] += bytes.length - (before == null ? 0 : before.length);
    }

    /** A path Core takes: lower case pack path under {@code assets/<namespace>/} or under one of Core's overlays. */
    static boolean allowed(String path) {
        if (path == null || !PATH.matcher(path).matches() || path.contains("..")) return false;
        PackBuilder.Overlay overlay = PackBuilder.overlayOf(path);
        String rest = overlay == null ? path : path.substring(overlay.directory().length() + 1);
        if (!rest.startsWith("assets/")) return false;
        int slash = rest.indexOf('/', 7);
        return slash > 7 && slash < rest.length() - 1;
    }

    /** The include files as a module of the lowest priority, or null when there are none. */
    static AssetRegistry.Module module(Plugin core, Result result) {
        if (result == null || result.empty()) return null;
        return new AssetRegistry.Module(MODULE, core, List.of(), java.util.Collections.unmodifiableMap(result.files()), PRIORITY);
    }
}
