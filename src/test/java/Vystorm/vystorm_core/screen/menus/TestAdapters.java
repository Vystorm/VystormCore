package Vystorm.vystorm_core.screen.menus;

import java.util.List;

/** The five chest adapters of VystormScreensBridge 1.0.0 (now one add-on each), for the decision tests. */
final class TestAdapters {
    private TestAdapters() {}

    static final List<ChestAdapter> BUILT_IN = List.of(
            ChestAdapter.of("DeluxeMenus", "com.extendedclip.deluxemenus.menu.MenuHolder"),
            ChestAdapter.of("Quests"),
            ChestAdapter.of("CrazyAuctions", "com.badbones69.crazyauctions.controllers.AuctionMenu"),
            ChestAdapter.of("BentoBox"),
            ChestAdapter.of("CrazyCrates", "com.badbones69.crazycrates.paper.api.builders.InventoryBuilder"));

    static ChestAdapter of(String owner) {
        for (ChestAdapter adapter : BUILT_IN) if (adapter.owns(owner)) return adapter;
        return null;
    }
}
