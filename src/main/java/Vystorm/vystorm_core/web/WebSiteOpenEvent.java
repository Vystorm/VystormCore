package Vystorm.vystorm_core.web;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

import java.util.Map;

/**
 * A player is about to be handed over to a connected website (since 0.90.0). Fired on the player's thread before the
 * handover is sealed. Put extra fields into {@link #claims()} (strings, 1024 bytes as JSON in all); cancel to send
 * nothing.
 */
public final class WebSiteOpenEvent extends PlayerEvent implements Cancellable {
    private static final HandlerList HANDLERS = new HandlerList();
    private final WebSite site;
    private final Map<String, String> claims;
    private boolean cancelled;

    public WebSiteOpenEvent(Player player, WebSite site, Map<String, String> claims) {
        super(player);
        this.site = site;
        this.claims = claims;
    }

    public WebSite site() { return site; }

    /** Mutable: what is in here when the event ends is sealed into the handover. */
    public Map<String, String> claims() { return claims; }

    @Override public boolean isCancelled() { return cancelled; }

    @Override public void setCancelled(boolean cancel) { cancelled = cancel; }

    @Override public HandlerList getHandlers() { return HANDLERS; }

    public static HandlerList getHandlerList() { return HANDLERS; }
}
