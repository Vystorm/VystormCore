package Vystorm.vystorm_core.screen.menus;

import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.picker.PickReturn;
import Vystorm.vystorm_core.picker.PlayerPick;
import Vystorm.vystorm_core.picker.PlayerSource;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * The chest form of a command menu, for players who get no screen (no resource pack, Spigot, Paper 1.20.6, classic
 * mode). Main page: one item per button, the page switch in the bottom row. A button with values asks for them one
 * after the other: options in a chest, typed values through Core's prompt (Paper dialog or chat form), players
 * through Core's player picker; a dangerous action asks through Core's confirm. Server thread only.
 */
final class MenuChests {
    static final int SIZE = 54, PER_PAGE = 45;
    static final int PREVIOUS = 45, PLAYER_PAGE = 47, CLOSE = 49, ADMIN_PAGE = 51, NEXT = 53, TYPE = 48, PICK = 50, SKIP = 52, BACK = 46;

    private final CommandMenuService service;

    MenuChests(CommandMenuService service) { this.service = service; }

    /** {@code admin} null: the player page if the player has one, else the admin page. */
    void open(Player player, CommandMenu menu, Boolean admin) {
        if (!service.canOpen(player, menu)) { service.lang().send(player, "no-permission"); return; }
        boolean hasPlayer = service.hasPage(player, menu, false);
        boolean hasAdmin = service.hasPage(player, menu, true);
        boolean onAdmin = admin == null ? !hasPlayer : admin && hasAdmin || !hasPlayer;
        MenuPage page = service.page(player, menu, onAdmin);
        Map<Integer, Runnable> clicks = new HashMap<>();
        Inventory inv = create(player, service.lang().plain(player, "cmd." + menu.key() + ".title"), clicks);
        int slot = 0;
        for (MenuPage.Block block : page.blocks()) {
            if (slot >= PER_PAGE) break;
            CommandAction action = block.action();
            if (action.window()) inv.setItem(slot, service.lang().lore(service.lang().name(new ItemStack(action.icon()), player, "cmd." + menu.key() + "." + action.id()),
                    player, "cmd.chest.window", "plugin", service.lang().plain(player, "cmd." + menu.key() + ".title")));
            else inv.setItem(slot, item(player, action.icon(), "cmd." + menu.key() + "." + action.id(),
                    action.params().isEmpty() ? (action.confirm() ? "cmd.chest.confirm" : "cmd.chest.run") : "cmd.chest.choose"));
            clicks.put(slot, () -> start(player, menu, action, onAdmin));
            slot++;
        }
        if (hasPlayer && hasAdmin) {
            inv.setItem(PLAYER_PAGE, glint(item(player, Material.PLAYER_HEAD, "cmd.tab.player", null), !onAdmin));
            clicks.put(PLAYER_PAGE, () -> open(player, menu, false));
            inv.setItem(ADMIN_PAGE, glint(item(player, Material.COMMAND_BLOCK, "cmd.tab.admin", null), onAdmin));
            clicks.put(ADMIN_PAGE, () -> open(player, menu, true));
        }
        inv.setItem(CLOSE, item(player, Material.BARRIER, "cmd.chest.close", null));
        clicks.put(CLOSE, player::closeInventory);
        player.openInventory(inv);
    }

    /** Collects the values of {@code action} one by one, then sends it. */
    void start(Player player, CommandMenu menu, CommandAction action, boolean admin) {
        step(player, menu, action, admin, 0, new LinkedHashMap<>(), 0);
    }

    void step(Player player, CommandMenu menu, CommandAction action, boolean admin, int index, Map<String, String> values, int page) {
        if (!player.isOnline()) return;
        if (index >= action.params().size()) { finish(player, menu, action, admin, values); return; }
        CommandAction.Param param = action.params().get(index);
        Optional<List<String>> options = MenuPage.options(param, CommandMenuService.has(player), service.sources(), player);
        boolean pick = param.kind() == CommandAction.Param.Kind.PLAYER && service.core().gui().pickers().available();
        boolean chest = options.isPresent() || param.optional();
        if (!chest) {
            if (pick) pickPlayer(player, menu, action, admin, index, values);
            else prompt(player, menu, action, admin, index, values);
            return;
        }
        List<String> list = options.orElse(List.of());
        Map<Integer, Runnable> clicks = new HashMap<>();
        String actionLabel = service.lang().plain(player, "cmd." + menu.key() + "." + action.id());
        String paramLabel = service.lang().plain(player, "cmd.param." + param.id());
        String title = MenuPage.repeats(actionLabel, paramLabel) ? actionLabel : actionLabel + ": " + paramLabel;
        Inventory inv = create(player, title, clicks);
        int pages = Math.max(1, (list.size() + PER_PAGE - 1) / PER_PAGE);
        int current = Math.max(0, Math.min(page, pages - 1));
        for (int i = 0; i < PER_PAGE && current * PER_PAGE + i < list.size(); i++) {
            String value = list.get(current * PER_PAGE + i);
            ItemStack stack = new ItemStack(action.icon());
            var meta = stack.getItemMeta();
            meta.setDisplayName(service.option(player, param, value));
            stack.setItemMeta(meta);
            inv.setItem(i, stack);
            clicks.put(i, () -> next(player, menu, action, admin, index, values, param.id(), value));
        }
        if (current > 0) { inv.setItem(PREVIOUS, item(player, Material.ARROW, "nav.previous", null)); clicks.put(PREVIOUS, () -> step(player, menu, action, admin, index, values, current - 1)); }
        if (current + 1 < pages) { inv.setItem(NEXT, item(player, Material.ARROW, "nav.next", null)); clicks.put(NEXT, () -> step(player, menu, action, admin, index, values, current + 1)); }
        if (param.kind() != CommandAction.Param.Kind.CHOICE) {
            inv.setItem(TYPE, item(player, Material.NAME_TAG, "cmd.chest.type", null));
            clicks.put(TYPE, () -> { player.closeInventory(); prompt(player, menu, action, admin, index, values); });
        }
        if (pick) {
            inv.setItem(PICK, item(player, Material.PLAYER_HEAD, "cmd.pick-player", null));
            clicks.put(PICK, () -> { player.closeInventory(); pickPlayer(player, menu, action, admin, index, values); });
        }
        if (param.optional()) {
            inv.setItem(SKIP, item(player, Material.STRUCTURE_VOID, "cmd.chest.skip", null));
            clicks.put(SKIP, () -> next(player, menu, action, admin, index, values, param.id(), ""));
        }
        inv.setItem(BACK, item(player, Material.OAK_DOOR, "nav.back", null));
        clicks.put(BACK, () -> open(player, menu, admin));
        inv.setItem(CLOSE, item(player, Material.BARRIER, "cmd.chest.close", null));
        clicks.put(CLOSE, player::closeInventory);
        player.openInventory(inv);
    }

    private void next(Player player, CommandMenu menu, CommandAction action, boolean admin, int index, Map<String, String> values, String param, String value) {
        Map<String, String> copy = new LinkedHashMap<>(values);
        copy.put(param, value);
        step(player, menu, action, admin, index + 1, copy, 0);
    }

    private void prompt(Player player, CommandMenu menu, CommandAction action, boolean admin, int index, Map<String, String> values) {
        CommandAction.Param param = action.params().get(index);
        boolean repeated = MenuPage.repeats(service.lang().plain(player, "cmd." + menu.key() + "." + action.id()), service.lang().plain(player, "cmd.param." + param.id()));
        service.core().dialogs().prompt(service.plugin(), player, service.lang().ref("cmd." + menu.key() + "." + action.id()),
                service.lang().ref(repeated ? "cmd.chest.type" : "cmd.param." + param.id()), "", typed -> {
                    String value = typed == null ? "" : typed.trim();
                    if (value.isEmpty() && param.optional()) { next(player, menu, action, admin, index, values, param.id(), ""); return; }
                    if (!param.accepts(value)) { service.lang().send(player, "cmd.invalid"); return; }
                    next(player, menu, action, admin, index, values, param.id(), value);
                }, () -> { }, p -> p.isOnline() && service.canOpen(p, menu));
    }

    private void pickPlayer(Player player, CommandMenu menu, CommandAction action, boolean admin, int index, Map<String, String> values) {
        CommandAction.Param param = action.params().get(index);
        PlayerPick pick = PlayerPick.builder(service.lang().ref("cmd." + menu.key() + "." + action.id()))
                .subtitle(service.lang().ref("cmd.pick-player"))
                .sources(PlayerSource.ONLINE, PlayerSource.NEARBY, PlayerSource.RECENT, PlayerSource.SEARCH)
                .includeSelf(false).single()
                .onPick((viewer, picks) -> {
                    if (!picks.chosen().isEmpty()) {
                        String name = picks.chosen().get(0).name();
                        Bukkit.getScheduler().runTask(service.plugin(), () -> next(viewer, menu, action, admin, index, values, param.id(), name));
                    }
                    return Result.ok();
                }).build();
        service.core().gui().pickers().players(service.plugin(), player, pick, PickReturn.none());
    }

    private void finish(Player player, CommandMenu menu, CommandAction action, boolean admin, Map<String, String> values) {
        player.closeInventory();
        if (!action.confirm()) { service.sendOrTell(player, menu, action, values); return; }
        String label = service.lang().plain(player, "cmd." + menu.key() + "." + action.id());
        List<String> shown = new ArrayList<>();
        for (String value : values.values()) if (!value.isEmpty()) shown.add(value);
        String what = shown.isEmpty() ? label : label + ": " + String.join(" ", shown);
        service.core().dialogs().confirm(service.plugin(), player, label, service.lang().plain(player, "cmd.confirm", "action", what),
                () -> service.sendOrTell(player, menu, action, values), () -> { }, p -> p.isOnline() && service.canOpen(p, menu));
    }

    // ---- chest helpers ----
    private Inventory create(Player player, String title, Map<Integer, Runnable> clicks) {
        return service.core().gui().createInventory(service.plugin(), null, player.getUniqueId(), SIZE, title, new GuiCallbacks() {
            @Override public void click(InventoryClickEvent event) {
                event.setCancelled(true);
                if (event.getRawSlot() < 0 || event.getRawSlot() >= SIZE) return;
                Runnable click = clicks.get(event.getRawSlot());
                if (click == null) return;
                Bukkit.getScheduler().runTask(service.plugin(), () -> {
                    try { click.run(); }
                    catch (RuntimeException failure) { service.plugin().getLogger().log(Level.WARNING, "Menu click failed", failure); }
                });
            }
        });
    }

    private ItemStack item(Player player, Material type, String nameKey, String loreKey) {
        ItemStack stack = service.lang().name(new ItemStack(type), player, nameKey);
        return loreKey == null ? stack : service.lang().lore(stack, player, loreKey);
    }

    private static ItemStack glint(ItemStack stack, boolean on) {
        if (!on) return stack;
        var meta = stack.getItemMeta();
        meta.addEnchant(org.bukkit.enchantments.Enchantment.UNBREAKING, 1, true);
        meta.addItemFlags(org.bukkit.inventory.ItemFlag.HIDE_ENCHANTS);
        stack.setItemMeta(meta);
        return stack;
    }
}
