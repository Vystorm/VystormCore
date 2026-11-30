package Vystorm.vystorm_core.pack.internal;

import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;

/**
 * Downloads a foreign pack for merging (0.74.0), never on the server thread. Rules:
 * <ul>
 *   <li>only {@code http} and {@code https}; at most {@link #MAX_REDIRECTS} redirects, each one checked again;</li>
 *   <li>the address guard: loopback (the server machine itself) is allowed; private, link-local (cloud metadata),
 *       carrier-grade NAT, unique-local, multicast and "any" addresses only for hosts the owner allowed (the server's
 *       own {@code server-ip}, Core's {@code http.public-host}, {@code merge.allow-hosts});</li>
 *   <li>a size cap (Content-Length and the bytes really read), connect and request timeouts;</li>
 *   <li>the SHA-1 must match when the source gave one;</li>
 *   <li>the result is cached by SHA-1 in {@code resource-pack/cache/<sha1>.zip}; a known hash is read from the cache
 *       without downloading.</li>
 * </ul>
 */
public final class PackFetcher {
    public static final int MAX_REDIRECTS = 3;

    /** Bytes and SHA-1 of a fetched pack, or why it was not fetched. */
    public record Fetched(byte[] bytes, String sha1, boolean fromCache, String failure) {
        public boolean ok() { return failure == null; }
        static Fetched fail(String why) { return new Fetched(null, null, false, why); }
    }

    /** Host name resolution, replaceable in tests. */
    public interface Resolver { InetAddress[] resolve(String host) throws UnknownHostException; }

    /** One HTTP GET without following redirects: status, Location header, body stream, Content-Length (-1 unknown). */
    public interface Http {
        record Response(int status, String location, long length, InputStream body) {}
        Response get(URI uri, Duration timeout) throws IOException, InterruptedException;
    }

    private final Path cache;
    private final long maxBytes;
    private final Set<String> allowedHosts;
    private final Resolver resolver;
    private final Http http;

    public PackFetcher(Path cache, long maxBytes, Set<String> allowedHosts, Resolver resolver, Http http) {
        this.cache = cache;
        this.maxBytes = maxBytes;
        this.allowedHosts = allowedHosts;
        this.resolver = resolver;
        this.http = http;
    }

    /** The real network: Java's HTTP client, redirects off, 10 s connect timeout. */
    public static Http javaHttp() {
        HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(10)).build();
        return (uri, timeout) -> {
            HttpRequest request = HttpRequest.newBuilder(uri).timeout(timeout).header("User-Agent", "VystormCore-pack-merge").GET().build();
            HttpResponse<InputStream> r = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            return new Http.Response(r.statusCode(), r.headers().firstValue("location").orElse(null), r.headers().firstValueAsLong("content-length").orElse(-1), r.body());
        };
    }

    /** Fetches {@code url}; {@code sha1} (40 hex, may be null or blank) is checked and used as cache key. */
    public Fetched fetch(String url, String sha1) {
        String want = sha1 == null ? "" : sha1.trim().toLowerCase(Locale.ROOT);
        if (!want.isEmpty() && !want.matches("[0-9a-f]{40}")) want = "";
        if (!want.isEmpty()) {
            Path cached = cache.resolve(want + ".zip");
            try {
                if (Files.isRegularFile(cached)) {
                    byte[] bytes = Files.readAllBytes(cached);
                    if (sha1(bytes).equals(want)) return new Fetched(bytes, want, true, null);
                }
            } catch (IOException ignored) { /* download again */ }
        }
        URI uri;
        try { uri = URI.create(url.trim()); } catch (RuntimeException bad) { return Fetched.fail("not a URL"); }
        try {
            for (int hop = 0; ; hop++) {
                String why = check(uri);
                if (why != null) return Fetched.fail(why);
                Http.Response r = http.get(uri, Duration.ofSeconds(60));
                if (r.status() >= 300 && r.status() < 400 && r.location() != null) {
                    try (InputStream ignored = r.body()) { }
                    if (hop >= MAX_REDIRECTS) return Fetched.fail("more than " + MAX_REDIRECTS + " redirects");
                    uri = uri.resolve(r.location());
                    continue;
                }
                try (InputStream in = r.body()) {
                    if (r.status() != 200) return Fetched.fail("HTTP " + r.status());
                    if (r.length() > maxBytes) return Fetched.fail("larger than " + (maxBytes >> 20) + " MB (" + (r.length() >> 20) + " MB)");
                    byte[] bytes = in.readNBytes((int) Math.min(Integer.MAX_VALUE - 8, maxBytes + 1));
                    if (bytes.length > maxBytes) return Fetched.fail("larger than " + (maxBytes >> 20) + " MB");
                    String got = sha1(bytes);
                    if (!want.isEmpty() && !got.equals(want)) return Fetched.fail("SHA-1 " + got + " does not match the announced " + want);
                    store(got, bytes);
                    return new Fetched(bytes, got, false, null);
                }
            }
        } catch (IOException failure) {
            return Fetched.fail("download failed: " + failure.getMessage());
        } catch (InterruptedException stop) {
            Thread.currentThread().interrupt();
            return Fetched.fail("interrupted");
        }
    }

    /** Reads a local pack file (owner list, plugin outputs) with the same size cap; also cached by SHA-1. */
    public Fetched file(Path file) {
        try {
            if (!Files.isRegularFile(file)) return Fetched.fail("file not found");
            if (Files.size(file) > maxBytes) return Fetched.fail("larger than " + (maxBytes >> 20) + " MB");
            byte[] bytes = Files.readAllBytes(file);
            return new Fetched(bytes, sha1(bytes), false, null);
        } catch (IOException failure) {
            return Fetched.fail("not readable: " + failure.getMessage());
        }
    }

    private void store(String sha1, byte[] bytes) {
        try {
            Files.createDirectories(cache);
            Path tmp = cache.resolve(sha1 + ".zip.part");
            Files.write(tmp, bytes);
            Files.move(tmp, cache.resolve(sha1 + ".zip"), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ignored) { /* the cache is a convenience */ }
    }

    /** Why this URL may not be fetched, or null. */
    String check(URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) return "only http and https URLs are fetched";
        String host = uri.getHost();
        if (host == null || host.isBlank()) return "no host in the URL";
        if (uri.getUserInfo() != null) return "URLs with a user name or password are not fetched";
        String h = host.toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]")) h = h.substring(1, h.length() - 1);
        boolean allowed = allowedHosts.contains(h);
        InetAddress[] addresses;
        try { addresses = resolver.resolve(h); } catch (UnknownHostException unknown) { return "host " + host + " is unknown"; }
        if (addresses.length == 0) return "host " + host + " is unknown";
        for (InetAddress a : addresses) {
            String kind = restricted(a);
            if (kind != null && !allowed) return host + " is a " + kind + " address (" + a.getHostAddress() + "); add it to merge.allow-hosts if it is your own";
        }
        return null;
    }

    /** The kind of a non-public address that needs the owner's allowance, or null (public or loopback). */
    static String restricted(InetAddress a) {
        if (a.isLoopbackAddress()) return null; // the server machine itself
        if (a.isAnyLocalAddress()) return "wildcard";
        if (a.isLinkLocalAddress()) return "link-local";
        if (a.isSiteLocalAddress()) return "private";
        if (a.isMulticastAddress()) return "multicast";
        byte[] b = a.getAddress();
        if (a instanceof Inet4Address) {
            int x = b[0] & 0xff, y = b[1] & 0xff;
            if (x == 100 && y >= 64 && y <= 127) return "carrier-grade NAT";
            if (x == 0) return "reserved";
        }
        if (a instanceof Inet6Address && (b[0] & 0xfe) == 0xfc) return "unique-local";
        return null;
    }

    public static String sha1(byte[] data) {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-1").digest(data)); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }

    /** Default resolver: the system's DNS. */
    public static Resolver dns() { return InetAddress::getAllByName; }
}
