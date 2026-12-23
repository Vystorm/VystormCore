package Vystorm.vystorm_core.web.internal.sites;

import java.time.Instant;

/**
 * The secrets of one connected site. {@code previousSecret} is the key before the last rotation, still accepted until
 * {@code previousUntil} (null when none or expired). {@code kemPublicKey} is the site's ML-KEM-768 public key in X.509
 * form, or null.
 */
public record SiteKeys(byte[] secret, byte[] previousSecret, Instant previousUntil, byte[] kemPublicKey) { }
