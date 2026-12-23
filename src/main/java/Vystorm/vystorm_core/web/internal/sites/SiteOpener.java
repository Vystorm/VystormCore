package Vystorm.vystorm_core.web.internal.sites;

import Vystorm.vystorm_core.web.WebSite;
import Vystorm.vystorm_core.web.WebSiteOpenEvent;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.net.URI;
import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Opens a connected website for a player: permission check, {@link WebSiteOpenEvent}, claim contributors, sealing,
 * the link. Call on the player's thread. The token and the link are never logged.
 */
public final class SiteOpener {
    /** What touches Bukkit: the event bus and the chat link. */
    public interface Hooks {
        void fire(WebSiteOpenEvent event);

        void sendLink(Player player, WebSite site, String url);

        void sendFailure(Player player, WebSite site);
    }

    private record Contributor(Plugin owner, BiFunction<Player, WebSite, Map<String, String>> claims) { }

    private enum Outcome { NOT_ALLOWED, CANCELLED, FAILED }

    private final SiteStore store;
    private final Supplier<String> serverId;
    private final Clock clock;
    private final BooleanSupplier postQuantum;
    private final Hooks hooks;
    private final Logger log;
    private final List<Contributor> contributors = new CopyOnWriteArrayList<>();
    private final IssuedTokens issued;

    public SiteOpener(SiteStore store, Supplier<String> serverId, Clock clock, BooleanSupplier postQuantum, Hooks hooks, Logger log) {
        this.store = store;
        this.serverId = serverId;
        this.clock = clock;
        this.postQuantum = postQuantum;
        this.hooks = hooks;
        this.log = log;
        this.issued = new IssuedTokens(clock);
    }

    /** Handovers sealed here, for the online exchange. */
    public IssuedTokens issued() { return issued; }

    private final java.util.Set<String> warned = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private void warnOnce(String key, String message) { if (warned.add(key)) log.warning(message); }

    /** {@code configured} (Core's player-handoff.server-id), else the network name, else "". */
    public static String serverId(String configured, Supplier<String> network) {
        if (configured != null && !configured.isBlank()) return configured.strip();
        String name = network.get();
        return name == null ? "" : name.strip();
    }

    /** {@code vystorm.site.use}, and {@code vystorm.site.<id>} where it is set for the player. */
    public boolean allowed(Player player, String siteId) {
        if (!player.hasPermission("vystorm.site.use")) return false;
        String node = "vystorm.site." + siteId;
        return !player.isPermissionSet(node) || player.hasPermission(node);
    }

    public List<String> permittedIds(Player player) {
        List<String> out = new ArrayList<>();
        for (WebSite site : store.list()) if (allowed(player, site.id())) out.add(site.id());
        return out;
    }

    /** Extra claims from a plugin, asked after the event; skipped while the plugin is disabled. */
    public void addClaims(Plugin owner, BiFunction<Player, WebSite, Map<String, String>> claims) {
        contributors.add(new Contributor(owner, claims));
    }

    public Optional<String> handoverUrl(Player player, String siteId) {
        Object result = build(player, siteId);
        return result instanceof String url ? Optional.of(url) : Optional.empty();
    }

    /** Sends the player a clickable link; false when the site is unknown, not permitted, cancelled or failed. */
    public boolean open(Player player, String siteId) {
        Object result = build(player, siteId);
        if (result instanceof String url) {
            hooks.sendLink(player, store.get(siteId).orElseThrow(), url);
            return true;
        }
        if (result == Outcome.FAILED) hooks.sendFailure(player, store.get(siteId).orElseThrow());
        return false;
    }

    private Object build(Player player, String siteId) {
        Optional<WebSite> found = siteId == null ? Optional.empty() : store.get(siteId);
        Optional<SiteKeys> keys = found.isEmpty() ? Optional.empty() : store.keys(siteId);
        if (found.isEmpty() || keys.isEmpty() || found.get().landingUrls().isEmpty() || !allowed(player, siteId)) return Outcome.NOT_ALLOWED;
        WebSite site = found.get();
        Map<String, String> eventClaims = new LinkedHashMap<>();
        WebSiteOpenEvent event = new WebSiteOpenEvent(player, site, eventClaims);
        hooks.fire(event);
        if (event.isCancelled()) return Outcome.CANCELLED;
        Map<String, String> claims = new LinkedHashMap<>(eventClaims);
        claims.values().removeIf(java.util.Objects::isNull);
        if (HandoverCrypto.claimsBytes(claims) > HandoverCrypto.MAX_CLAIMS_BYTES) {
            warnOnce("event", "[Sites] WebSiteOpenEvent listeners put more than " + HandoverCrypto.MAX_CLAIMS_BYTES
                    + " bytes of claims; they are left out of handovers");
            claims.clear();
        }
        for (Contributor c : contributors) {
            if (c.owner() != null && !c.owner().isEnabled()) continue;
            try {
                Map<String, String> more = c.claims().apply(player, site);
                if (more == null) continue;
                Map<String, String> next = new LinkedHashMap<>(claims);
                more.forEach((k, v) -> { if (k != null && v != null) next.put(k, v); });
                if (HandoverCrypto.claimsBytes(next) > HandoverCrypto.MAX_CLAIMS_BYTES) {
                    String name = c.owner() == null ? "?" : c.owner().getName();
                    warnOnce("claims:" + name, "[Sites] Claims from " + name + " would exceed " + HandoverCrypto.MAX_CLAIMS_BYTES
                            + " bytes; they are left out of handovers");
                    continue;
                }
                claims = next;
            } catch (RuntimeException e) {
                log.log(Level.WARNING, "[Sites] Claims from " + (c.owner() == null ? "?" : c.owner().getName())
                        + " failed for site " + siteId + ": " + e);
            }
        }
        try {
            var assertion = HandoverCrypto.assertion(siteId, serverId.get(), player.getUniqueId(), player.getName(), clock.instant(), claims);
            String token = HandoverCrypto.seal(siteId, keys.get(), assertion, postQuantum.getAsBoolean());
            issued.remember(token, assertion);
            if (keys.get().kemPublicKey() != null && token.startsWith("vs1." + siteId + ".h."))
                warnOnce("kem:" + siteId, postQuantum.getAsBoolean()
                        ? "[Sites] The ML-KEM key stored for " + siteId + " cannot be used; handovers use mode h. Register it again with /vadmin sites kem."
                        : "[Sites] " + siteId + " has an ML-KEM key, but this server's Java has no ML-KEM (needs Java 24+); handovers use mode h.");
            return withToken(site.landingUrls().getFirst(), token);
        } catch (RuntimeException e) {
            log.warning("[Sites] Cannot hand " + player.getName() + " over to " + siteId + ": " + e.getMessage());
            return Outcome.FAILED;
        }
    }

    /** {@code landing} + {@code ?vystorm=<token>} ({@code &} when it has a query), before any {@code #fragment}. */
    static String withToken(URI landing, String token) {
        String url = landing.toString();
        String fragment = "";
        int hash = url.indexOf('#');
        if (hash >= 0) { fragment = url.substring(hash); url = url.substring(0, hash); }
        return url + (url.contains("?") ? "&" : "?") + "vystorm=" + token + fragment;
    }
}
