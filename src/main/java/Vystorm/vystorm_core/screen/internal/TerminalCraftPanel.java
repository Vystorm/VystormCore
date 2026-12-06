package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.screen.*;
import Vystorm.vystorm_core.screen.TerminalCrafting.*;
import Vystorm.vystorm_core.screen.internal.TerminalLayout.Rect;
import java.util.*;
import java.util.function.Consumer;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

final class TerminalCraftPanel {
    private static final NamespacedKey EXPANDED = Objects.requireNonNull(NamespacedKey.fromString("vystorm_core:terminal_crafting_expanded"));
    private final TerminalSession session;
    private final TerminalCrafting provider;
    boolean expanded;
    int width;

    TerminalCraftPanel(TerminalSession session, TerminalCrafting provider) {
        this.session = session;
        this.provider = provider;
        expanded = session.player.getPersistentDataContainer().getOrDefault(EXPANDED,PersistentDataType.BYTE,(byte)0) != 0;
    }

    void toggle() {
        expanded = !expanded;
        session.player.getPersistentDataContainer().set(EXPANDED,PersistentDataType.BYTE,(byte)(expanded ? 1 : 0));
        session.refresh();
    }

    static List<Integer> cells(int width) {
        return width == 3 ? List.of(0,1,2,3,4,5,6,7,8) : List.of(0,1,3,4);
    }

    int liveWidth() { return ScreenDispatch.ask(() -> provider.width(session.player)) == 3 ? 3 : 2; }

    void reconcile() {
        width = liveWidth();
        if (width == 2) drain(session.grid,List.of(2,5,6,7,8),stack -> give(session.player,stack));
    }

    List<ScreenWidget> widgets(TerminalLayout.Frame frame) {
        List<ScreenWidget> out = new ArrayList<>();
        session.line(out,"grid-size",frame.gridTitle(),session.text("grid-size","size",width+"×"+width),19,ScreenWidget.Align.START);
        for (int slot : cells(width)) {
            Rect r = frame.craftCell(slot);
            var stack = session.grid.getItem(slot);
            String id = "craft-"+slot;
            TerminalSession.tile(out,id,r,ContainerClick.empty(stack) ? null : stack,ContainerClick.empty(stack) ? "" : Integer.toString(stack.getAmount()));
            session.clicks.put(id,() -> { if (width == liveWidth()) session.slot(slot); else session.refresh(); });
            if (!ContainerClick.empty(stack)) session.hints.put(id,InventoryScreenLayout.hint(InventoryScreens.slot(slot,stack)));
        }
        session.line(out,"result-title",frame.resultTitle(),session.text("result"),19,ScreenWidget.Align.CENTER);
        session.line(out,"craft-arrow",frame.arrow(width),"→",22,ScreenWidget.Align.CENTER);
        var result = ScreenDispatch.ask(() -> provider.result(session.player,session.grid));
        TerminalSession.tile(out,"result",frame.result(width),ContainerClick.empty(result) ? null : result,ContainerClick.empty(result) ? "" : Integer.toString(result.getAmount()));
        session.clicks.put("result",() -> act(null));
        session.hints.put("result",session.text("craft-hint"));
        var nav = session.nav;
        String searchKey = nav.recipeQuery.isBlank() ? "recipe-search-empty" : "recipe-search";
        session.button(out,"recipe-search",frame.recipeSearch(),session.text(searchKey,"query",nav.recipeQuery),() ->
                session.prompt(searchKey,nav.recipeQuery,q -> { nav.recipeQuery=q; nav.recipeOffset=0; }));
        String needle = nav.recipeQuery.toLowerCase(Locale.ROOT);
        List<CountedRecipe> recipes = ScreenDispatch.ask(() -> provider.recipes(session.player)).stream().filter(r -> (r.key()+" "+r.searchText()+" "+
                InventoryScreenLayout.plain(r.name())).toLowerCase(Locale.ROOT).contains(needle))
                .map(r -> new CountedRecipe(r,ScreenDispatch.ask(() -> provider.count(session.player,session.grid,r.key()))))
                .sorted(CountedRecipe.ORDER).toList();
        nav.recipeOffset = TerminalLayout.row(recipes.size(),1,5,nav.recipeOffset);
        for (int n=0;n<5;n++) {
            int index = nav.recipeOffset+n;
            Rect r = frame.recipeRow(n);
            String id = "recipe-"+n;
            if (index >= recipes.size()) {
                session.button(out,id,r,"",() -> {});
                continue;
            }
            CountedRecipe row = recipes.get(index);
            Recipe recipe = row.recipe();
            session.button(out,id,r,"",() -> act(recipe.key()));
            Rect icon = r.part(.02,.08,.2,.84);
            out.add(ScreenWidget.icon(id+"-icon",icon.x(),icon.y(),icon.w(),icon.h(),recipe.icon()));
            session.line(out,id+"-name",r.part(.22,.04,.76,.46),recipe.name(),19,ScreenWidget.Align.START);
            session.line(out,id+"-count",r.part(.22,.52,.76,.44),session.text("craftable","count",TerminalLayout.amount(row.count(),session.locale())),16,ScreenWidget.Align.START);
            session.hints.put(id,session.text("recipe-hint"));
        }
        return out;
    }

    record CountedRecipe(Recipe recipe, long count) {
        static final Comparator<CountedRecipe> ORDER = Comparator
                .comparing((CountedRecipe r) -> r.count() <= 0)
                .thenComparing(r -> InventoryScreenLayout.plain(r.recipe().name()),String.CASE_INSENSITIVE_ORDER)
                .thenComparing(r -> r.recipe().key());
    }

    void scroll(int delta) {
        session.nav.recipeOffset = (int)Math.clamp((long)session.nav.recipeOffset+delta,0,Integer.MAX_VALUE);
        session.refresh();
    }

    static Operation operation(boolean result, boolean shift, boolean right) {
        if (result) return shift ? Operation.RESULT_MAX : Operation.RESULT_ONCE;
        if (!shift) return Operation.FILL;
        return right ? Operation.GOAL : Operation.CRAFT_MAX;
    }

    private void act(String key) {
        Player player = session.player;
        if (liveWidth()!=width || key != null && ScreenDispatch.ask(() -> provider.recipes(player)).stream().noneMatch(r -> r.key().equals(key))) {
            session.refresh();
            return;
        }
        Operation op = operation(key==null,player.isSneaking(),session.right);
        session.move(done -> provider.act(player,session.grid,key,op,done));
    }

    static void settle(Player player,Inventory grid) { drain(grid,cells(3),stack -> give(player,stack)); }

    static void drain(Inventory grid,List<Integer> slots, Consumer<ItemStack> destination) {
        for (int slot : slots) {
            ItemStack stack = grid.getItem(slot);
            if (ContainerClick.empty(stack)) continue;
            grid.setItem(slot,null);
            destination.accept(stack);
        }
    }

    private static void give(Player player,ItemStack stack) {
        for (ItemStack extra : player.getInventory().addItem(stack).values()) {
            var key = Objects.requireNonNull(NamespacedKey.fromString("vystorm_core:craft-overflow/" + java.util.UUID.randomUUID()));
            store(player, key, extra);
            waiting(player, extra);
        }
    }

    private static void store(Player player, org.bukkit.NamespacedKey key, ItemStack stack) {
        player.getPersistentDataContainer().set(key, org.bukkit.persistence.PersistentDataType.BYTE_ARRAY,
                Vystorm.vystorm_core.compat.StorageCompat.serializeAsBytes(stack));
    }

    private static void waiting(Player player, ItemStack stack) {
        Vystorm.vystorm_core.lang.Localization.get().core().send(player, "qol.craft-waiting", "item", stack.getType().getKey().getKey(), "count", stack.getAmount());
    }

    static void collect(Player player) {
        var pdc = player.getPersistentDataContainer();
        String namespace = EXPANDED.getNamespace();
        for (var key : pdc.getKeys()) {
            if (!key.getNamespace().equals(namespace) || !key.getKey().startsWith("craft-overflow/")) continue;
            byte[] data = pdc.get(key, org.bukkit.persistence.PersistentDataType.BYTE_ARRAY);
            if (data == null) continue;
            ItemStack stack = Vystorm.vystorm_core.compat.StorageCompat.deserializeBytes(data);
            var remaining = player.getInventory().addItem(stack);
            if (remaining.isEmpty()) pdc.remove(key);
            else {
                var extra = remaining.values().iterator().next();
                store(player, key, extra);
                waiting(player, extra);
            }
        }
    }
}
