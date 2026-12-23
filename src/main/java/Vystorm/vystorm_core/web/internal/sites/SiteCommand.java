package Vystorm.vystorm_core.web.internal.sites;

import Vystorm.vystorm_core.lang.Localization;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;

/** {@code /site <id>}: opens a connected website for the player (clickable link with the handover). */
public final class SiteCommand implements TabExecutor {
    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        var lang = Localization.get().core();
        SiteOpener opener = SitesRuntime.opener();
        if (opener == null) { lang.send(sender, "web.sites.not-enabled"); return true; }
        if (!(sender instanceof Player player)) { lang.send(sender, "web.sites.players-only"); return true; }
        if (args.length == 0) {
            lang.send(player, "web.sites.open-usage", "sites", String.join(", ", opener.permittedIds(player)));
            return true;
        }
        String id = args[0].toLowerCase(Locale.ROOT);
        if (!opener.allowed(player, id) || SitesRuntime.store().get(id).isEmpty()) {
            lang.send(player, "web.sites.open-unknown", "id", args[0]);
            return true;
        }
        opener.open(player, id);
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        SiteOpener opener = SitesRuntime.opener();
        if (args.length != 1 || !(sender instanceof Player player) || opener == null) return List.of();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        return opener.permittedIds(player).stream().filter(id -> id.startsWith(prefix)).toList();
    }
}
