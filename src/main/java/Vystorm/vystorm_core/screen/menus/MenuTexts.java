package Vystorm.vystorm_core.screen.menus;

import Vystorm.vystorm_core.lang.Lang;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.inventory.ItemStack;

/**
 * The texts of one menu add-on: its own keys (the menu's {@code cmd.<key>.*} in the add-on's bundle) first, the
 * shared framework texts from Core's bundle under {@link #PREFIX} otherwise ({@code cmd.run} is Core's
 * {@code menu-addons.cmd.run}). Without an add-on bundle ({@code own} null) every key is Core's.
 */
final class MenuTexts {
    static final String PREFIX = "menu-addons.";

    private final Lang own;
    private final Lang core;

    MenuTexts(Lang own, Lang core) {
        this.own = own;
        this.core = core;
    }

    private boolean mine(String key) { return own != null && own.has(key); }

    private String coreKey(String key) { return PREFIX + key; }

    boolean has(String key) { return mine(key) || core.has(coreKey(key)); }

    String ref(String key) { return mine(key) ? own.ref(key) : core.ref(coreKey(key)); }

    String plain(CommandSender viewer, String key, Object... placeholders) {
        return mine(key) ? own.plain(viewer, key, placeholders) : core.plain(viewer, coreKey(key), placeholders);
    }

    void send(CommandSender viewer, String key, Object... placeholders) {
        if (mine(key)) own.send(viewer, key, placeholders); else core.send(viewer, coreKey(key), placeholders);
    }

    Component component(CommandSender viewer, String key, Object... placeholders) {
        return mine(key) ? own.component(viewer, key, placeholders) : core.component(viewer, coreKey(key), placeholders);
    }

    ItemStack name(ItemStack item, CommandSender viewer, String key, Object... placeholders) {
        return mine(key) ? own.name(item, viewer, key, placeholders) : core.name(item, viewer, coreKey(key), placeholders);
    }

    ItemStack lore(ItemStack item, CommandSender viewer, String key, Object... placeholders) {
        return mine(key) ? own.lore(item, viewer, key, placeholders) : core.lore(item, viewer, coreKey(key), placeholders);
    }
}
