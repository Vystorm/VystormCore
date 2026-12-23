package Vystorm.vystorm_core.screen.menus;

import java.util.List;
import java.util.Set;

/**
 * Whether a menu of another plugin is shown as a shader menu, and why. Pure, so every rule is unit tested.
 *
 * @param screen  true: show as a Vystorm screen
 * @param adapter the built-in adapter that took it, or null (other plugins, or kept as chest)
 * @param reason  a short word for logs and /screensbridge status
 */
record Decision(boolean screen, ChestAdapter adapter, String reason) {

    static Decision decide(Settings settings, String owner, List<String> holderChain, String plainTitle, Set<String> learned) {
        return decide(settings, owner, holderChain, plainTitle, learned, Slots.UNKNOWN);
    }

    /**
     * Input windows (a trash bin, an ender chest, a kit editor, a "sell item" slot) need the player's own inventory,
     * which a screen does not have, so they always stay real chests: first the known titles
     * ({@code input-window-titles}, every plugin), then, for menus no built-in adapter recognises, the contents rule
     * {@link Slots#looksLikeInput()}. Both only while {@code chest-for-input-windows} is on.
     */
    static Decision decide(Settings settings, String owner, List<String> holderChain, String plainTitle, Set<String> learned, Slots slots) {
        return decide(settings, owner, holderChain, plainTitle, learned, slots, name -> false);
    }

    /**
     * {@code covered}: whether a Vystorm add-on that shows this owner's chest menus is installed and enabled
     * (VystormMenus-DeluxeMenus for DeluxeMenus). The base plugin then never takes the menu (reason {@code add-on}),
     * so one menu is only ever judged by one plugin and with that add-on's switches.
     */
    static Decision decide(Settings settings, String owner, List<String> holderChain, String plainTitle, Set<String> learned, Slots slots,
                           java.util.function.Predicate<String> covered) {
        if (covered.test(owner)) return new Decision(false, null, "add-on");
        if (!settings.switchedOn(owner)) return new Decision(false, null, "not-switched-on");
        if (settings.alwaysChest(owner)) return new Decision(false, null, "always-chest");
        if (learned.contains(storageKey(owner, holderChain, plainTitle))) return new Decision(false, null, "storage");
        if (settings.chestForInputWindows() && Settings.titleListed(settings.inputWindowTitles(), plainTitle))
            return new Decision(false, null, "input-window");
        ChestAdapter adapter = settings.adapter(owner);
        if (adapter != null && adapter.matches(owner, holderChain)) {
            if (!settings.enabled(adapter)) return new Decision(false, adapter, "switched-off");
            if (Settings.titleListed(settings.excludeTitles().getOrDefault(adapter.plugin(), List.of()), plainTitle))
                return new Decision(false, adapter, "title-excluded");
            return new Decision(true, adapter, "adapter");
        }
        if (adapter != null && !settings.enabled(adapter)) return new Decision(false, adapter, "switched-off");
        if (!settings.otherPlugins()) return new Decision(false, null, "other-plugins-off");
        if (settings.chestForInputWindows() && slots.looksLikeInput()) return new Decision(false, null, "input-slots");
        if (Settings.titleListed(settings.otherExcludeTitles(), plainTitle)) return new Decision(false, null, "title-excluded");
        return new Decision(true, null, "other-plugin");
    }

    /**
     * The key a menu is remembered under once it let an item through: plugin, holder class (or none) and title. The
     * title is always part of it: one plugin often uses one holder class for all its menus (DeluxeMenus), and one
     * storage menu must not turn every other menu of that plugin into a chest.
     */
    static String storageKey(String owner, List<String> holderChain, String plainTitle) {
        return owner + "|" + (holderChain.isEmpty() ? "-" : holderChain.get(0)) + "|" + (plainTitle == null ? "" : plainTitle.strip());
    }

    /**
     * What the top inventory holds when it opens, as far as the input-window rule needs it.
     *
     * @param known       false: contents not looked at (the rule never fires)
     * @param panes       glass panes (menus fill their background with them)
     * @param named       items with a display name or lore (menu buttons always have a name)
     * @param plain       other items: plain items as players carry them
     * @param emptyMiddle empty slots away from the border (rows 2 to n-1, columns 2 to 8; any slot in menus under 3 rows)
     */
    record Slots(boolean known, int panes, int named, int plain, int emptyMiddle) {
        static final Slots UNKNOWN = new Slots(false, 0, 0, 0, 0);

        /**
         * Room to put items in, and either nothing but plain items (a trash bin, an empty backpack) or real items next
         * to the buttons (a kit editor, an inventory editor). A menu of buttons only (named items, panes) is no input
         * window, however many slots it leaves free.
         */
        boolean looksLikeInput() {
            if (!known || emptyMiddle == 0) return false;
            return named == 0 ? panes == 0 : plain > 0;
        }

        /** For the decision log line. */
        String describe() { return known ? panes + " panes, " + named + " named, " + plain + " plain, " + emptyMiddle + " free in the middle" : "contents unknown"; }

        /**
         * Pure: {@code size} slots; {@code empty}, {@code pane} and {@code named} answer per slot (named = display
         * name or lore).
         */
        static Slots of(int size, java.util.function.IntPredicate empty, java.util.function.IntPredicate pane, java.util.function.IntPredicate named) {
            int panes = 0, buttons = 0, plain = 0, emptyMiddle = 0;
            int rows = size % 9 == 0 ? size / 9 : 0;
            for (int slot = 0; slot < size; slot++) {
                if (empty.test(slot)) {
                    if (rows < 3 || (slot / 9 > 0 && slot / 9 < rows - 1 && slot % 9 > 0 && slot % 9 < 8)) emptyMiddle++;
                } else if (pane.test(slot)) panes++;
                else if (named.test(slot)) buttons++;
                else plain++;
            }
            return new Slots(true, panes, buttons, plain, emptyMiddle);
        }
    }
}
