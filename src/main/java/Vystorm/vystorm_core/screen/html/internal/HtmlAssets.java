package Vystorm.vystorm_core.screen.html.internal;

import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;

/**
 * The only way an HTML screen gets images, stylesheets and fonts: {@code data:} URIs, files below the owning plugin's
 * data folder, and resources of its jar. Network URLs, {@code file:}/{@code jar:} URIs, absolute paths and paths with
 * {@code ..} load nothing. Any thread.
 */
public final class HtmlAssets {
    /** Largest single asset (bytes). */
    static final int MAX_BYTES = 8 * 1024 * 1024;

    private final ClassLoader resources;
    private final Path dataFolder;

    private HtmlAssets(ClassLoader resources, Path dataFolder) {
        this.resources = resources;
        this.dataFolder = dataFolder == null ? null : dataFolder.toAbsolutePath().normalize();
    }

    /** Assets of {@code owner}: its jar and its data folder. */
    public static HtmlAssets of(Plugin owner) { return new HtmlAssets(owner.getClass().getClassLoader(), owner.getDataFolder().toPath()); }

    /** Assets from {@code resources} (jar) and {@code dataFolder}; either may be null. */
    public static HtmlAssets of(ClassLoader resources, Path dataFolder) { return new HtmlAssets(resources, dataFolder); }

    /** The bytes behind {@code uri}, or empty when it is not allowed or not found. */
    public Optional<byte[]> load(String uri) {
        if (uri == null) return Optional.empty();
        String text = uri.trim();
        if (text.isEmpty()) return Optional.empty();
        if (text.regionMatches(true, 0, "data:", 0, 5)) return dataUri(text);
        int cut = indexOfAny(text, '?', '#');
        String path = cut < 0 ? text : text.substring(0, cut);
        try {
            path = URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8).replace('\\', '/');
        } catch (IllegalArgumentException badEscape) {
            return Optional.empty();
        }
        if (path.isEmpty() || path.startsWith("/") || path.indexOf(':') >= 0 || path.indexOf('\0') >= 0) return Optional.empty();
        for (String segment : path.split("/")) if (segment.equals("..")) return Optional.empty();
        if (dataFolder != null) {
            Path file;
            try {
                file = dataFolder.resolve(path).normalize();
            } catch (java.nio.file.InvalidPathException invalid) {
                return Optional.empty();
            }
            if (file.startsWith(dataFolder) && Files.isRegularFile(file) && insideReal(file)) {
                try {
                    if (Files.size(file) > MAX_BYTES) return Optional.empty();
                    return Optional.of(Files.readAllBytes(file));
                } catch (IOException e) {
                    return Optional.empty();
                }
            }
        }
        if (resources != null) {
            try (InputStream in = resources.getResourceAsStream(path)) {
                if (in != null) {
                    byte[] bytes = in.readNBytes(MAX_BYTES + 1);
                    return bytes.length > MAX_BYTES ? Optional.empty() : Optional.of(bytes);
                }
            } catch (IOException e) {
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    /** Symbolic links must not lead out of the data folder. */
    private boolean insideReal(Path file) {
        try {
            return file.toRealPath().startsWith(dataFolder.toRealPath());
        } catch (IOException e) {
            return false;
        }
    }

    private static Optional<byte[]> dataUri(String uri) {
        int comma = uri.indexOf(',');
        if (comma < 0) return Optional.empty();
        String meta = uri.substring(5, comma).toLowerCase(Locale.ROOT);
        String payload = uri.substring(comma + 1);
        try {
            byte[] bytes = meta.endsWith(";base64")
                    ? Base64.getMimeDecoder().decode(payload)
                    : URLDecoder.decode(payload, StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8);
            return bytes.length > MAX_BYTES ? Optional.empty() : Optional.of(bytes);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static int indexOfAny(String s, char a, char b) {
        int i = s.indexOf(a), j = s.indexOf(b);
        return i < 0 ? j : j < 0 ? i : Math.min(i, j);
    }
}
