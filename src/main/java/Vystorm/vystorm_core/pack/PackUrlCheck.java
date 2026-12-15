package Vystorm.vystorm_core.pack;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code packs check-url <url>} (0.88.0): asks a pack address the way the Minecraft client does, so an owner can see
 * before a release whether a CDN or firewall (Cloudflare bot protection, a WAF rule, a redirect to https) lets the
 * client through. Read from the 26.3 client ({@code DownloadedPackSource}, {@code HttpUtil.downloadFile}):
 * <ul>
 *   <li>a plain GET through Java's {@code HttpURLConnection}, redirects followed, but never from http to https or back
 *       (Java does not follow a redirect that changes the protocol);</li>
 *   <li>headers {@code X-Minecraft-Username}, {@code X-Minecraft-UUID}, {@code X-Minecraft-Version},
 *       {@code X-Minecraft-Version-ID}, {@code X-Minecraft-Pack-Format} (written as {@code PackFormat[major=97, minor=1]})
 *       and {@code User-Agent: Minecraft Java/<version>}; no cookies, no browser headers, no JavaScript;</li>
 *   <li>at most 250 MiB; the SHA-1 of the file must be the one the server sent, else the client refuses it.</li>
 * </ul>
 * The same request with curl is {@link #curl}. The check itself needs the network; the tests cover only the request and
 * the verdict.
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class PackUrlCheck {
    /** The client's size limit for one pack (262144000 bytes). */
    static final long MAX_SIZE = 250L * 1024 * 1024;
    static final String DEFAULT_VERSION = "26.3";
    static final int DEFAULT_MAJOR = 97, DEFAULT_MINOR = 1;
    private static final Pattern SHA1_IN_NAME = Pattern.compile("([0-9a-fA-F]{40})\\.zip$");

    private PackUrlCheck() {}

    /** The headers the client sends, in its order (the user name and id are the player's; any value works). */
    static Map<String, String> clientHeaders(String version, int major, int minor, String user, UUID id) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("X-Minecraft-Username", user);
        h.put("X-Minecraft-UUID", id.toString().replace("-", ""));
        h.put("X-Minecraft-Version", version);
        h.put("X-Minecraft-Version-ID", version);
        h.put("X-Minecraft-Pack-Format", "PackFormat[major=" + major + ", minor=" + minor + "]");
        h.put("User-Agent", "Minecraft Java/" + version);
        return h;
    }

    /**
     * The curl line that asks {@code url} like the client: same User-Agent and version headers, redirects only within
     * the same protocol, no cookies; prints the status, content type, size and final address.
     */
    static String curl(String url, String version) {
        String scheme = URI.create(url).getScheme();
        return "curl -sS -o pack.zip -L --proto-redir =" + scheme + " -A \"Minecraft Java/" + version + "\""
                + " -H \"X-Minecraft-Version: " + version + "\" -H \"X-Minecraft-Version-ID: " + version + "\""
                + " -w \"%{http_code} %{content_type} %{size_download} %{url_effective}\\n\" \"" + url + "\"";
    }

    /** The SHA-1 in a pack file name ({@code .../<sha1>.zip} or {@code vystorm-pack-<sha1>.zip}), or null. */
    static String sha1InName(String url) {
        String path = URI.create(url).getPath();
        Matcher m = SHA1_IN_NAME.matcher(path == null ? "" : path);
        return m.find() ? m.group(1).toLowerCase(Locale.ROOT) : null;
    }

    /**
     * What the client would make of the answer. First line {@code OK} or {@code PROBLEM}, then one reason per line.
     *
     * @param headers response headers, names lower case
     * @param bodySha1 SHA-1 of the body (null when there was none)
     * @param expectedSha1 the SHA-1 the server sends with the pack (null: not checked)
     */
    static List<String> verdict(String url, int status, Map<String, String> headers, long size, String bodySha1, String expectedSha1) {
        List<String> problems = new ArrayList<>();
        List<String> notes = new ArrayList<>();
        boolean cloudflare = headers.containsKey("cf-ray") || "cloudflare".equalsIgnoreCase(headers.getOrDefault("server", ""));
        String type = headers.getOrDefault("content-type", "").toLowerCase(Locale.ROOT);
        if (status >= 300 && status < 400) {
            String location = headers.getOrDefault("location", "");
            String from = URI.create(url).getScheme();
            String to = location.contains("://") ? location.substring(0, location.indexOf("://")).toLowerCase(Locale.ROOT) : from;
            problems.add("HTTP " + status + " redirect to " + (location.isBlank() ? "(no Location)" : location)
                    + (!to.equals(from) ? ": the client does not follow a redirect from " + from + " to " + to + "; use the " + to + " address directly"
                    : ": followed by the client, but this check stops here (check the target)"));
        } else if (status != 200) {
            problems.add("HTTP " + status + (cloudflare && (status == 403 || status == 429 || status == 503)
                    ? ": Cloudflare refused the Minecraft client (bot protection, WAF or rate limit). Let requests with User-Agent"
                    + " \"Minecraft Java/\" through for the pack path (for example a WAF skip rule), or serve the packs from a host without the check"
                    : status == 404 ? ": the file is not there (not uploaded yet, or a wrong address)" : ""));
        } else {
            if (type.startsWith("text/html")) problems.add("an HTML page instead of a zip" + (cloudflare ? " (most likely a Cloudflare challenge page; the client runs no JavaScript)" : ""));
            if (size > MAX_SIZE) problems.add(size + " bytes is more than the client's limit of " + MAX_SIZE);
            if (expectedSha1 != null && bodySha1 != null && !expectedSha1.equalsIgnoreCase(bodySha1))
                problems.add("SHA-1 " + bodySha1 + " but the server sends " + expectedSha1.toLowerCase(Locale.ROOT) + ": the client refuses the file");
            if (!type.isBlank() && !type.contains("zip") && !type.contains("octet-stream") && !type.startsWith("text/html"))
                notes.add("content type " + type + " (the client does not check it)");
        }
        if (headers.containsKey("set-cookie")) notes.add("the answer sets a cookie; the client never sends one back, so nothing may depend on it");
        if (cloudflare) notes.add("served through Cloudflare");
        List<String> out = new ArrayList<>();
        out.add(problems.isEmpty() ? "OK" : "PROBLEM");
        for (String p : problems) out.add("  problem: " + p);
        for (String n : notes) out.add("  note: " + n);
        return out;
    }

    /** Asks {@code url} like the client (network). Returns the lines to print; the first is OK, PROBLEM or ERROR. */
    static List<String> check(String url, String version, int major, int minor, String expectedSha1) {
        List<String> out = new ArrayList<>();
        out.add("GET " + url + " as Minecraft Java/" + version);
        try {
            HttpURLConnection c = (HttpURLConnection) URI.create(url).toURL().openConnection();
            c.setInstanceFollowRedirects(true);
            c.setConnectTimeout(10_000);
            c.setReadTimeout(20_000);
            clientHeaders(version, major, minor, "PackCheck", new UUID(0, 0)).forEach(c::setRequestProperty);
            int status = c.getResponseCode();
            Map<String, String> headers = new LinkedHashMap<>();
            c.getHeaderFields().forEach((k, v) -> { if (k != null && v != null && !v.isEmpty()) headers.put(k.toLowerCase(Locale.ROOT), String.join(", ", v)); });
            long size = 0;
            String sha1 = null;
            if (status == 200) {
                MessageDigest digest = MessageDigest.getInstance("SHA-1");
                try (InputStream in = c.getInputStream()) {
                    byte[] buffer = new byte[65536];
                    int n;
                    while ((n = in.read(buffer)) > 0 && size <= MAX_SIZE) { digest.update(buffer, 0, n); size += n; }
                }
                sha1 = HexFormat.of().formatHex(digest.digest());
            }
            out.add("  HTTP " + status + ", final address " + c.getURL() + ", " + size + " bytes"
                    + (sha1 == null ? "" : ", SHA-1 " + sha1) + ", content type " + headers.getOrDefault("content-type", "-"));
            c.disconnect();
            List<String> verdict = verdict(url, status, headers, size, sha1, expectedSha1);
            out.addFirst(verdict.getFirst());
            out.addAll(verdict.subList(1, verdict.size()));
        } catch (IOException | IllegalArgumentException | NoSuchAlgorithmException failure) {
            out.addFirst("ERROR");
            out.add("  " + failure + " (the client gets FAILED_DOWNLOAD)");
        }
        out.add("  the same with curl: " + curl(url, version));
        return out;
    }
}
