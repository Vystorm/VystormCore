package Vystorm.vystorm_core.web.internal.sites;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Handovers this server sealed in the last 150 s, keyed by the token's SHA-256 (the token itself is not kept). The
 * online exchange answers from here, which is how it can answer for mode q tokens it cannot decrypt itself.
 */
public final class IssuedTokens {
    static final int MAX = 20_000;
    private record Entry(HandoverCrypto.Assertion assertion, long until) { }

    private final Clock clock;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();

    public IssuedTokens(Clock clock) { this.clock = clock; }

    public void remember(String token, HandoverCrypto.Assertion assertion) {
        long now = clock.instant().getEpochSecond();
        if (entries.size() >= MAX) entries.values().removeIf(e -> e.until() < now);
        if (entries.size() >= MAX) return;   // flood: the exchange falls back to decrypting mode h tokens
        entries.put(hash(token), new Entry(assertion, assertion.exp() + HandoverCrypto.SKEW_SECONDS));
    }

    public Optional<HandoverCrypto.Assertion> find(String token) {
        Entry e = entries.get(hash(token));
        if (e == null) return Optional.empty();
        if (e.until() < clock.instant().getEpochSecond()) { entries.remove(hash(token)); return Optional.empty(); }
        return Optional.of(e.assertion());
    }

    static String hash(String token) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
