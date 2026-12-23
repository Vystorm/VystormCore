package Vystorm.vystorm_core.web.internal.sites;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * The server's ML-DSA-65 key pair for signing exchanged handovers, in {@code web/site-signing.key} (private key as
 * PKCS#8 and public key as X.509, base64url, one per line; owner-only). Created on first use where Java has ML-DSA.
 */
public final class SigningKey {
    private final Path file;
    private final BooleanSupplier available;
    private KeyPair pair;

    public SigningKey(Path file, BooleanSupplier available) {
        this.file = file;
        this.available = available;
    }

    /** X.509 public key, base64url; empty without ML-DSA. */
    public synchronized Optional<String> publicKeyBase64url() {
        return pair().map(p -> Base64.getUrlEncoder().withoutPadding().encodeToString(p.getPublic().getEncoded()));
    }

    /** ML-DSA-65 signature over {@code data}, base64url; empty without ML-DSA. */
    public synchronized Optional<String> signBase64url(byte[] data) {
        Optional<KeyPair> p = pair();
        if (p.isEmpty()) return Optional.empty();
        try {
            return Optional.of(Base64.getUrlEncoder().withoutPadding().encodeToString(PostQuantum.sign(p.get().getPrivate(), data)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("ML-DSA signing failed", e);
        }
    }

    private Optional<KeyPair> pair() {
        if (pair != null) return Optional.of(pair);
        if (!available.getAsBoolean()) return Optional.empty();
        try {
            pair = Files.isRegularFile(file) ? load() : create();
            return Optional.of(pair);
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            throw new IllegalStateException("cannot read or create " + file.getFileName() + ": " + e.getMessage(), e);
        }
    }

    private KeyPair load() throws IOException, GeneralSecurityException {
        String priv = null, pub = null;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            if (line.startsWith("private ")) priv = line.substring(8).strip();
            if (line.startsWith("public ")) pub = line.substring(7).strip();
        }
        if (priv == null || pub == null) throw new GeneralSecurityException("incomplete key file");
        KeyFactory kf = KeyFactory.getInstance("ML-DSA");
        return new KeyPair(kf.generatePublic(new X509EncodedKeySpec(Base64.getUrlDecoder().decode(pub))),
                kf.generatePrivate(new PKCS8EncodedKeySpec(Base64.getUrlDecoder().decode(priv))));
    }

    private KeyPair create() throws IOException, GeneralSecurityException {
        KeyPair p = PostQuantum.dsaKeyPair();
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String text = "# Vystorm website handover signing key (ML-DSA-65). Keep it private; delete it to make a new one.\n"
                + "private " + b64.encodeToString(p.getPrivate().getEncoded()) + "\n"
                + "public " + b64.encodeToString(p.getPublic().getEncoded()) + "\n";
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, "", StandardCharsets.UTF_8);
        try {
            if (Files.getFileStore(tmp).supportsFileAttributeView("posix"))
                Files.setPosixFilePermissions(tmp, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ignored) {
            // Windows: the plugin folder's own permissions apply
        }
        Files.writeString(tmp, text, StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return p;
    }
}
