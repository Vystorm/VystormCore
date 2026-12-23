package Vystorm.vystorm_core.web;

import java.net.URI;
import java.time.Instant;
import java.util.List;

/**
 * A website the server admin connected to Core (since 0.90.0, capability {@code web-sites}). Opening it through
 * {@code api.web().sites()} hands the player over to it. The secret key is never part of this record.
 *
 * @param id          short id ({@code [a-z0-9-]}, used in commands and in the handover token)
 * @param name        display name
 * @param landingUrls where players land; the first one is used
 * @param pqCapable   whether the site registered an ML-KEM-768 key (post-quantum handover on Java 24+ servers)
 * @param created     when the admin connected it
 */
public record WebSite(String id, String name, List<URI> landingUrls, boolean pqCapable, Instant created) {
    public WebSite { landingUrls = List.copyOf(landingUrls); }
}
