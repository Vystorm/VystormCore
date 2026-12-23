package Vystorm.vystorm_core.web;

import java.util.List;
import java.util.Optional;

/**
 * Manager view of {@link WebSites}, reached through {@code api.web().sites()} (since 0.90.0). Default bodies delegate
 * to the static methods of the same name.
 */
public interface WebSitesInterface {
    /** The delegating default. */
    WebSitesInterface DEFAULT = new WebSitesInterface() { };

    /** See {@link WebSites#list}. */
    default List<WebSite> list() { return WebSites.list(); }

    /** See {@link WebSites#get}. */
    default Optional<WebSite> get(String id) { return WebSites.get(id); }

    /** See {@link WebSites#handoverUrl}. */
    default Optional<String> handoverUrl(org.bukkit.entity.Player player, String siteId) { return WebSites.handoverUrl(player, siteId); }

    /** See {@link WebSites#open}. */
    default boolean open(org.bukkit.entity.Player player, String siteId) { return WebSites.open(player, siteId); }

    /** See {@link WebSites#addClaims}. */
    default void addClaims(org.bukkit.plugin.Plugin owner,
                           java.util.function.BiFunction<org.bukkit.entity.Player, WebSite, java.util.Map<String, String>> claims) {
        WebSites.addClaims(owner, claims);
    }
}
