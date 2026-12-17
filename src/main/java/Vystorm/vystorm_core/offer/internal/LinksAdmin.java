package Vystorm.vystorm_core.offer.internal;

import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.offer.LinkInfo;
import Vystorm.vystorm_core.offer.OffersInterface;
import java.util.List;
import org.bukkit.command.CommandSender;

/**
 * {@code /vadmin links}: which plugins work together right now, which combination is switched off and which one
 * waits for a partner. Called by the admin dashboard (permission checked there).
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class LinksAdmin {
    private LinksAdmin() {}

    public static void handle(CommandSender sender, OffersInterface offers) {
        Lang lang = Localization.get().core();
        List<LinkInfo> links = offers.links();
        lang.send(sender, links.isEmpty() ? "links.none" : "links.title", "count", links.stream().filter(LinkInfo::active).count(), "total", links.size());
        for (LinkInfo link : links) lang.send(sender, key(link), "plugin", link.consumer(), "text", Localization.get().resolve(sender, link.description()),
                "partners", String.join(", ", link.providers()));
    }

    static String key(LinkInfo link) { return !link.switchedOn() ? "links.switched-off" : link.providers().isEmpty() ? "links.waiting" : "links.active"; }
}
