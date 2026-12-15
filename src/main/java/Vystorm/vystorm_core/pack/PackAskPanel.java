package Vystorm.vystorm_core.pack;

import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.pack.internal.PackQuestions;
import Vystorm.vystorm_core.pack.internal.PackSources;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;

/**
 * The "Resource packs" menu (0.74.0): every foreign pack Core found with its origin, size, answer and clashes, and the
 * choices merge / leave / ask later (plus check for a URL Core has not downloaded). A Vystorm Screen panel; without
 * screens a 54-slot chest with one row per pack. Core-internal, server thread.
 */
final class PackAskPanel {
    private PackAskPanel() {}

    static Panel render(Player p) {
        Lang l = PackAsk.lang();
        String language = l.language(p);
        Panel page = Panel.page(l.ref("pack.ask.title")).size(Panel.Size.LARGE)
                .subtitle(l.plain(language, "pack.ask.panel-subtitle")).icon(Ui.item(Material.PAINTING));
        List<PackSources.Source> all = PackAsk.shown();
        if (all.isEmpty()) page.child(Ui.text(l.plain(language, "pack.ask.panel-empty")).style(Ui.TextStyle.MUTED));
        else {
            page.child(Ui.text(l.plain(language, "pack.ask.means-merge")).style(Ui.TextStyle.MUTED).small());
            page.child(Ui.text(l.plain(language, "qol.merge-downloads")).style(Ui.TextStyle.MUTED).small());
            page.child(Ui.text(l.plain(language, "pack.ask.means-leave")).style(Ui.TextStyle.MUTED).small());
        }
        for (int i = 0; i < all.size(); i++) {
            PackSources.Source s = all.get(i);
            boolean open = ResourcePacks.decision(s) == PackQuestions.Decision.PENDING;
            Ui.Section section = Ui.section(PackAsk.name(s));
            section.child(Ui.text(PackAsk.where(language, s) + " · " + PackAsk.size(language, s)).small());
            section.child(Ui.text(PackAsk.state(language, s)).style(open ? Ui.TextStyle.WARN : Ui.TextStyle.OK));
            for (String line : PackAsk.conflictLines(language, s)) section.child(Ui.text(line).small());
            String key = s.key;
            List<Ui.Element<?>> buttons = new ArrayList<>();
            buttons.add(Ui.button("merge" + i).label(l.plain(language, "pack.ask.button-merge")).primary()
                    .onClick(a -> { PackAsk.answer(a.player(), key, PackQuestions.Answer.MERGE); a.refresh(); return Result.ok(); }));
            buttons.add(Ui.button("leave" + i).label(l.plain(language, "pack.ask.button-leave"))
                    .onClick(a -> { PackAsk.answer(a.player(), key, PackQuestions.Answer.LEAVE); a.refresh(); return Result.ok(); }));
            if (open) buttons.add(Ui.button("later" + i).label(l.plain(language, "pack.ask.button-later")).ghost()
                    .onClick(a -> { PackAsk.later(a.player(), key); a.refresh(); return Result.ok(); }));
            if (s.conflicts == null && s.zip == null && s.file == null)
                buttons.add(Ui.button("check" + i).label(l.plain(language, "pack.ask.button-check")).ghost()
                        .onClick(a -> { PackAsk.check(a.player(), key); return Result.ok(); }));
            section.child(Ui.buttons(buttons.toArray(new Ui.Element<?>[0])));
            page.child(section);
        }
        return page;
    }

    // ------------------------------------------------------------------ chest

    private static final Map<UUID, Inventory> OPEN = new java.util.concurrent.ConcurrentHashMap<>();   // Folia: players on many region threads

    /** Up to six packs, one row each: info, merge, leave, ask later, check. */
    static void openChest(Player p) {
        Inventory inv;
        try {
            inv = Vystorm.vystorm_core.main.getApi().gui().createInventory(Vystorm.vystorm_core.main.getPlugin(), null, p.getUniqueId(), 54,
                    PackAsk.lang().plain(p, "pack.ask.title"), new GuiCallbacks() {
                        @Override public void click(InventoryClickEvent event) { PackAsk.chestClick(event); }
                        @Override public void close(InventoryCloseEvent event) {
                            OPEN.remove(event.getPlayer().getUniqueId());
                            PackAsk.CHEST_ACTIONS.remove(event.getPlayer().getUniqueId());
                        }
                    });
        } catch (RuntimeException failure) {
            PackAsk.list(p);
            return;
        }
        fill(p, inv);
        OPEN.put(p.getUniqueId(), inv);
        p.openInventory(inv);
    }

    static void redrawChests() {
        for (var e : new ArrayList<>(OPEN.entrySet())) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) { OPEN.remove(e.getKey()); continue; }
            fill(p, e.getValue());
        }
    }

    private static void fill(Player p, Inventory inv) {
        Lang l = PackAsk.lang();
        String language = l.language(p);
        inv.clear();
        Map<Integer, Runnable> actions = new HashMap<>();
        List<PackSources.Source> all = PackAsk.shown();
        if (all.isEmpty()) inv.setItem(22, PackAsk.item(Material.PAPER, Component.text(l.plain(language, "pack.ask.panel-empty")), List.of()));
        for (int row = 0; row < Math.min(6, all.size()); row++) {
            PackSources.Source s = all.get(row);
            String key = s.key;
            boolean open = ResourcePacks.decision(s) == PackQuestions.Decision.PENDING;
            List<Component> lore = new ArrayList<>();
            lore.add(Component.text(PackAsk.where(language, s) + " · " + PackAsk.size(language, s), NamedTextColor.GRAY));
            lore.add(Component.text(PackAsk.state(language, s), open ? NamedTextColor.YELLOW : NamedTextColor.GREEN));
            for (String line : PackAsk.conflictLines(language, s)) lore.add(Component.text(line, NamedTextColor.DARK_GRAY));
            int base = row * 9;
            inv.setItem(base, PackAsk.item(Material.PAINTING, Component.text(PackAsk.name(s), NamedTextColor.WHITE), lore));
            inv.setItem(base + 2, PackAsk.item(Material.LIME_DYE, Component.text(l.plain(language, "pack.ask.button-merge"), NamedTextColor.GREEN),
                    List.of(Component.text(l.plain(language, "pack.ask.means-merge"), NamedTextColor.GRAY),
                            Component.text(l.plain(language, "qol.merge-downloads"), NamedTextColor.GRAY))));
            actions.put(base + 2, () -> { PackAsk.answer(p, key, PackQuestions.Answer.MERGE); fill(p, inv); });
            inv.setItem(base + 3, PackAsk.item(Material.RED_DYE, Component.text(l.plain(language, "pack.ask.button-leave"), NamedTextColor.RED),
                    List.of(Component.text(l.plain(language, "pack.ask.means-leave"), NamedTextColor.GRAY))));
            actions.put(base + 3, () -> { PackAsk.answer(p, key, PackQuestions.Answer.LEAVE); fill(p, inv); });
            if (open) {
                inv.setItem(base + 4, PackAsk.item(Material.CLOCK, Component.text(l.plain(language, "pack.ask.button-later"), NamedTextColor.GRAY),
                        List.of(Component.text(l.plain(language, "pack.ask.hover-later"), NamedTextColor.GRAY))));
                actions.put(base + 4, () -> { PackAsk.later(p, key); fill(p, inv); });
            }
            if (s.conflicts == null && s.zip == null && s.file == null) {
                inv.setItem(base + 5, PackAsk.item(Material.SPYGLASS, Component.text(l.plain(language, "pack.ask.button-check"), NamedTextColor.AQUA),
                        List.of(Component.text(l.plain(language, "pack.ask.hover-check"), NamedTextColor.GRAY))));
                actions.put(base + 5, () -> PackAsk.check(p, key));
            }
        }
        if (all.size() > 6) inv.setItem(53, PackAsk.item(Material.BOOK, Component.text(l.plain(language, "pack.ask.chest-more", "count", all.size() - 6)), List.of()));
        PackAsk.CHEST_ACTIONS.put(p.getUniqueId(), actions);
    }
}
