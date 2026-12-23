package Vystorm.vystorm_core.web;

import Vystorm.vystorm_core.web.internal.sites.SiteOpener;
import Vystorm.vystorm_core.web.internal.sites.SiteStore;
import Vystorm.vystorm_core.web.internal.sites.SitesRuntime;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.Optional;

/**
 * Websites the server admin connected to Core with a secret key (since 0.90.0, capability {@code web-sites}); admins
 * manage them with {@code /vadmin sites}. Preferred access: {@code api.web().sites()}. Any thread.
 */
public final class WebSites {
    private WebSites() { }

    /** All connected sites. */
    public static List<WebSite> list() { SiteStore s = SitesRuntime.store(); return s == null ? List.of() : s.list(); }

    /**
     * The link that hands {@code player} over to the site: its landing URL with {@code vystorm=<token>} (single use,
     * 2 minutes). Fires {@link WebSiteOpenEvent}; empty when the site is unknown, not permitted or the event was
     * cancelled. Call on the player's thread. Never log the result.
     */
    public static Optional<String> handoverUrl(Player player, String siteId) {
        SiteOpener o = SitesRuntime.opener();
        return o == null ? Optional.empty() : o.handoverUrl(player, siteId);
    }

    /** Sends the player a clickable link to the site (see {@link #handoverUrl}); false when nothing was sent. */
    public static boolean open(Player player, String siteId) {
        SiteOpener o = SitesRuntime.opener();
        return o != null && o.open(player, siteId);
    }

    /**
     * Adds fields to every handover while {@code owner} is enabled; asked after {@link WebSiteOpenEvent}, on the
     * player's thread. All claims together: 1024 bytes as JSON.
     */
    public static void addClaims(Plugin owner, BiFunction<Player, WebSite, Map<String, String>> claims) {
        SiteOpener o = SitesRuntime.opener();
        if (o == null) throw new IllegalStateException("Vystorm Core is not enabled");
        o.addClaims(owner, claims);
    }

    /** One connected site by id. */
    public static Optional<WebSite> get(String id) { SiteStore s = SitesRuntime.store(); return s == null ? Optional.empty() : s.get(id); }
}
