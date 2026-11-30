package Vystorm.vystorm_core.pack.internal;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

/**
 * Reads a foreign resource pack zip into memory for merging (0.74.0). Refuses a pack it cannot read honestly instead of
 * merging half of it: encrypted entries, a broken zip (some pack plugins "protect" their zip on purpose so it only
 * loads in the client), too many entries, too many bytes, or a pack without {@code pack.mcmeta}. Entries whose path the
 * client would not load either (upper case, spaces, {@code ..}) are skipped and counted. Pure, no Bukkit.
 */
public final class PackZip {
    /** Same character set as vanilla resource locations, plus the folder slashes. */
    private static final Pattern PATH = Pattern.compile("[a-z0-9_.\\-/]+");

    /** Limits for one pack: entries, bytes of one entry, bytes of all entries (uncompressed). */
    public record Caps(int maxEntries, long maxEntry, long maxTotal) {
        public static Caps forDownload(long maxDownload) { return new Caps(65_536, Math.max(maxDownload, 1 << 20), Math.max(maxDownload, 1 << 20) * 4); }
    }

    /** The files read, the entries skipped (with why), or the reason the whole pack was refused. */
    public record Read(Map<String, byte[]> files, List<String> skipped, String refused) {
        public boolean ok() { return refused == null; }
        static Read refuse(String why) { return new Read(Map.of(), List.of(), why); }
    }

    private PackZip() {}

    public static Read read(byte[] zip, Caps caps) {
        Map<String, byte[]> files = new TreeMap<>();
        List<String> skipped = new ArrayList<>();
        long total = 0;
        int entries = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                if (++entries > caps.maxEntries()) return Read.refuse("more than " + caps.maxEntries() + " entries");
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                byte[] bytes = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, caps.maxEntry() + 1));
                if (bytes.length > caps.maxEntry()) return Read.refuse(name + " is larger than " + (caps.maxEntry() >> 20) + " MB");
                total += bytes.length;
                if (total > caps.maxTotal()) return Read.refuse("more than " + (caps.maxTotal() >> 20) + " MB unpacked");
                if (!PATH.matcher(name).matches() || name.contains("..") || name.startsWith("/")) { skipped.add(name + ": not a path the client loads"); continue; }
                if (files.put(name, bytes) != null) skipped.add(name + ": twice in the zip, the later copy is used");
            }
        } catch (ZipException broken) {
            return Read.refuse("not a readable zip (" + broken.getMessage() + "); protected or broken packs are not merged");
        } catch (IOException | RuntimeException broken) {
            return Read.refuse("not a readable zip (" + broken + ")");
        }
        if (entries == 0) return Read.refuse("not a zip or empty");
        if (!files.containsKey("pack.mcmeta")) return Read.refuse("no pack.mcmeta at the top of the zip (a pack inside a folder of the zip, or not a resource pack)");
        return new Read(files, skipped, null);
    }
}
