package Vystorm.vystorm_core.web.internal.sites;

import Vystorm.vystorm_core.web.WebSite;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Connected websites and their secrets in {@code plugins/vystorm_core/web/sites.yml} (owner-only file permissions
 * where the file system has them). Never in the shared database. Thread-safe (synchronized); every change is written
 * at once, atomically.
 */
public final class SiteStore {
    /** How long the key before a rotation still opens handovers (token lifetime 120 s + 30 s clock skew). */
    public static final Duration ROTATION_GRACE = Duration.ofSeconds(150);
    private static final Pattern ID = Pattern.compile("[a-z0-9-]{1,32}");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** A new site and its secret, shown to the admin once. */
    public record Created(WebSite site, String secretBase64url) { }

    private final Path file;
    private final Clock clock;
    private final YamlConfiguration yaml;

    public SiteStore(Path file, Clock clock) {
        this.file = file;
        this.clock = clock;
        this.yaml = Files.isRegularFile(file) ? YamlConfiguration.loadConfiguration(file.toFile()) : new YamlConfiguration();
    }

    public synchronized Created create(String id, String name, URI landing) {
        if (id == null || !ID.matcher(id).matches()) throw new IllegalArgumentException("id must be 1-32 of a-z, 0-9 and -");
        if (yaml.isConfigurationSection("sites." + id)) throw new IllegalArgumentException("site " + id + " exists");
        checkUrl(landing);
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        String path = "sites." + id;
        yaml.set(path + ".name", name == null || name.isBlank() ? id : name.strip());
        yaml.set(path + ".urls", List.of(landing.toString()));
        yaml.set(path + ".secret", encode(secret));
        yaml.set(path + ".created", clock.instant().toString());
        save();
        return new Created(get(id).orElseThrow(), encode(secret));
    }

    /** Only https, except plain http to localhost for testing. */
    static void checkUrl(URI url) {
        if (url == null || url.getHost() == null) throw new IllegalArgumentException("landing URL needs a host");
        String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
        String host = url.getHost().toLowerCase(Locale.ROOT);
        boolean local = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]");
        if (scheme.equals("https") || (scheme.equals("http") && local)) return;
        throw new IllegalArgumentException("landing URL must be https:// (http only for localhost)");
    }

    public synchronized Optional<WebSite> get(String id) {
        ConfigurationSection s = yaml.getConfigurationSection("sites." + id);
        if (s == null) return Optional.empty();
        List<URI> urls = new ArrayList<>();
        for (String u : s.getStringList("urls")) urls.add(URI.create(u));
        Instant created = Instant.parse(s.getString("created", Instant.EPOCH.toString()));
        return Optional.of(new WebSite(id, s.getString("name", id), urls, s.isString("kem-key"), created));
    }

    public synchronized List<WebSite> list() {
        ConfigurationSection root = yaml.getConfigurationSection("sites");
        List<WebSite> out = new ArrayList<>();
        if (root != null) for (String id : root.getKeys(false)) get(id).ifPresent(out::add);
        return out;
    }

    public synchronized Optional<SiteKeys> keys(String id) {
        ConfigurationSection s = yaml.getConfigurationSection("sites." + id);
        if (s == null || !s.isString("secret")) return Optional.empty();
        byte[] previous = null;
        Instant until = null;
        if (s.isString("previous-secret") && s.isString("previous-until")) {
            Instant end = Instant.parse(s.getString("previous-until"));
            if (clock.instant().isBefore(end)) { previous = decode(s.getString("previous-secret")); until = end; }
        }
        byte[] kem = s.isString("kem-key") ? decode(s.getString("kem-key")) : null;
        return Optional.of(new SiteKeys(decode(s.getString("secret")), previous, until, kem));
    }

    /** A new secret; the old one stays valid for {@link #ROTATION_GRACE}. Returns the new secret (shown once). */
    public synchronized String rotate(String id) {
        ConfigurationSection s = yaml.getConfigurationSection("sites." + id);
        if (s == null) throw new IllegalArgumentException("no site " + id);
        byte[] secret = new byte[32];
        RANDOM.nextBytes(secret);
        s.set("previous-secret", s.getString("secret"));
        s.set("previous-until", clock.instant().plus(ROTATION_GRACE).toString());
        s.set("secret", encode(secret));
        save();
        return encode(secret);
    }

    /** Registers the site's ML-KEM-768 public key (X.509); refuses anything else. */
    public synchronized void setKemKey(String id, byte[] x509) {
        ConfigurationSection s = yaml.getConfigurationSection("sites." + id);
        if (s == null) throw new IllegalArgumentException("no site " + id);
        String parameters;
        try {
            var key = java.security.KeyFactory.getInstance("ML-KEM").generatePublic(new java.security.spec.X509EncodedKeySpec(x509));
            // AsymmetricKey#getParams exists from Java 22 on; Core builds for 21, so it is read reflectively
            Object params = Class.forName("java.security.AsymmetricKey").getMethod("getParams").invoke(key);
            parameters = params instanceof java.security.spec.NamedParameterSpec named ? named.getName() : "";
        } catch (java.security.GeneralSecurityException | ReflectiveOperationException | RuntimeException e) {
            throw new IllegalArgumentException("not an ML-KEM public key (X.509), or this server's Java has no ML-KEM", e);
        }
        if (!parameters.equalsIgnoreCase("ML-KEM-768")) throw new IllegalArgumentException("ML-KEM-768 needed, got " + parameters);
        s.set("kem-key", encode(x509));
        save();
    }

    /** Writes a new secret into {@code web/secret-<id>.txt} (owner-only before any byte is written) and returns the path. */
    public synchronized Path writeSecretFile(String id, String secret) {
        Path out = file.resolveSibling("secret-" + id + ".txt");
        try {
            Files.createDirectories(out.getParent());
            Files.writeString(out, "", StandardCharsets.UTF_8);
            ownerOnly(out);
            Files.writeString(out, "# Secret key for website " + id + ". Put it into your website, then delete this file.\n" + secret + "\n",
                    StandardCharsets.UTF_8);
            return out;
        } catch (IOException e) {
            throw new IllegalArgumentException("cannot write " + out + ": " + e.getMessage(), e);
        }
    }

    public synchronized boolean remove(String id) {
        if (!yaml.isConfigurationSection("sites." + id)) return false;
        yaml.set("sites." + id, null);
        save();
        return true;
    }

    private void save() {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(tmp, yaml.saveToString(), StandardCharsets.UTF_8);
            ownerOnly(tmp);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new IllegalStateException("cannot write " + file + ": " + e.getMessage(), e);
        }
    }

    private static void ownerOnly(Path path) {
        try {
            if (Files.getFileStore(path).supportsFileAttributeView("posix"))
                Files.setPosixFilePermissions(path, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (IOException | UnsupportedOperationException ignored) {
            // Windows: the plugin folder's own permissions apply
        }
    }

    private static String encode(byte[] bytes) { return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }

    private static byte[] decode(String text) { return Base64.getUrlDecoder().decode(text); }
}
