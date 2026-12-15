package Vystorm.vystorm_core.hub.internal;

import Vystorm.vystorm_core.compat.InventoryCompat;
import Vystorm.vystorm_core.compat.PlatformCompat;
import Vystorm.vystorm_core.screen.internal.ChestSlots;
import Vystorm.vystorm_core.screen.internal.ContainerClick;
import Vystorm.vystorm_core._uiMethods.settings.SettingScope;
import Vystorm.vystorm_core.hub.*;
import Vystorm.vystorm_core.lifecycle.ProviderFailures;
import Vystorm.vystorm_core.main;
import java.util.*;
import java.util.function.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.*;

/** A hub has one real backing chest, mirrored by InventoryScreens when the viewer supports it. */
public final class HubScreen implements InventoryHolder, HubCanvas {
    static final String MENU = "vystorm_core:menu";
    static final String INVENTORY = "vystorm_core:inventory";
    static final String SETTINGS = "vystorm_core:settings";
    /** 0.82.0: every HUD dock tile with pin/X and side; only for players whose client draws the dock. */
    static final String DOCK = "vystorm_core:dock";
    static final HubRegistry registry = HubRegistry.INSTANCE;
    private final Player player;
    boolean viewer(org.bukkit.entity.HumanEntity who) { return who == player; }
    private final Inventory inventory;
    private final boolean compact;
    private String selected;
    private Component selectedLabel;
    private HubRegistry.Entry entry;
    private int tabPage, directoryPage;
    private List<String> visible;
    private SidebarView sidebar;
    private Boolean dockPin;
    public record Cell(Component label, ItemStack icon, Consumer<ClickType> click, Component value) {
        public Cell(Component label, ItemStack icon, Consumer<ClickType> click) { this(label,icon,click,null); }
    }
    private boolean screen;
    private Cell[] bodyCells;
    public Cell bodyCell(int index) { return bodyCells[index]; }

    /** The screen can display a wider body than a six-row Bukkit chest. */
    public void screen(boolean active) {
        if (screen != active) {
            screen = active;
            refresh(false);
        }
    }

    public void clickBody(int index, boolean right) {
        if (!live() || !screen || index < 0 || index >= bodyCells.length) return;
        var cell = bodyCells[index];
        if (cell == null || cell.click() == null) return;
        var type = right ? ClickType.RIGHT : ClickType.LEFT;
        // A provider can open a different inventory. Leave the screen input callback before handing over.
        Vystorm.vystorm_core.schedule.TaskGroup.of(main.getPlugin(), "hub").entity(player, () -> {
            if (live() && screen && bodyCells[index] == cell) click(cell,type);
        });
    }
    private final Cell[] cells = new Cell[54];
    private int revision;
    private long registryRevision;

    private HubScreen(Player player, String selected) {
        this.player = player;
        this.selected = selected;
        compact = registry.visible(player).isEmpty() && registry.sidebar() == null;
        inventory = PlatformCompat.createInventory(this, compact ? 27 : 54, text("title"));
    }

    public static void open(Player player, String tabId) {
        if (player == null || !player.isOnline()) return;
        var hub = new HubScreen(player, tabId);
        hub.refresh(true);
        player.openInventory(hub.inventory);
    }

    public static void refresh(Player player, String tabId) {
        if (player == null || !player.isOnline()) return;
        var top = InventoryCompat.top(player.getOpenInventory());
        if (InventoryCompat.menuHolder(top) instanceof HubScreen hub && hub.viewer(player)
                && hub.inventory == top && (tabId == null || tabId.equals(hub.selected))) hub.refresh(false);
    }

    public Inventory getInventory() { return inventory; }
    public int width() { return screen ? 11 : 7; }
    public int height() { return screen ? 7 : compact ? 2 : 5; }
    public boolean compact() { return compact; }
    public boolean inventoryTab() { return INVENTORY.equals(selected); }
    public boolean vanillaSidebar() { return sidebar.provider() == VanillaEquipment.INSTANCE; }
    public int revision() { return revision; }
    public Cell cell(int raw) { return cells[raw]; }
    public Component selectedLabel() { return selectedLabel; }

    /** 0.82.0: empty when the selected tab offers no HUD dock tile, else whether its tiles are pinned (pin/X at the top right). */
    public java.util.Optional<Boolean> dockPin() { return java.util.Optional.ofNullable(dockPin); }

    /** The pin/X control of the selected tab: pins its dock tiles or removes them. */
    public void clickDockPin() {
        if (!live() || dockPin == null) return;
        String tab = selected;
        Vystorm.vystorm_core.schedule.TaskGroup.of(main.getPlugin(), "hub").entity(player, () -> {
            if (!live() || !tab.equals(selected)) return;
            Vystorm.vystorm_core.screen.internal.DockRuntime.toggleLinked(player, tab);
            refresh(false);
        });
    }

    private Component dockPinLabel() {
        return main.getApi().lang().core().component(player, Boolean.TRUE.equals(dockPin) ? "hub.dock-unpin" : "hub.dock-pin");
    }
    public boolean selectedSlot(int raw) {
        int position = visible.indexOf(selected) - tabPage * tabCapacity();
        return position >= 0 && position < tabCapacity() && raw == HubChestFallback.tabSlot(position);
    }
    boolean live() { return player.isOnline() && InventoryCompat.top(player.getOpenInventory()) == inventory; }

    public static List<String> tabs(HubRegistry registry, Player p) {
        var ids = new ArrayList<>(registry.visible(p));
        List<String> builtIn = Vystorm.vystorm_core.screen.internal.DockRuntime.offers(p) ? List.of(INVENTORY, MENU, DOCK, SETTINGS) : List.of(INVENTORY, MENU, SETTINGS);
        for (String id : builtIn) {
            ids.remove(id);
            ids.add(id);
        }
        return List.copyOf(ids);
    }

    private Component text(String key) { return main.getApi().lang().core().component(player,"hub." + key); }
    private int tabCapacity() { return visible.size() > 7 ? 6 : 7; }

    private Component label(String id, HubRegistry.Entry tab) {
        if (tab == null) return text(id.substring(id.indexOf(':') + 1) + "-tab");
        try { return Objects.requireNonNull(tab.tab().label(player)); }
        catch (RuntimeException | LinkageError failure) {
            ProviderFailures.report("Hub", id, "label", failure);
            return tab.tab().label();
        }
    }

    boolean inventoryClick(int raw, ItemStack current, ItemStack cursor, ClickType type) {
        if (inventoryTab() && live()) {
            if (player.getGameMode() == org.bukkit.GameMode.SPECTATOR) return true;
            if (type == ClickType.DOUBLE_CLICK) {
                if (!HubItem.marked(cursor)) ContainerClick.collectPlayer(player);
                return true;
            }
            if (type == ClickType.SHIFT_LEFT || type == ClickType.SHIFT_RIGHT) {
                int offset = raw - inventory.getSize();
                if (offset >= 0 && offset < 36 && !HubItem.marked(current)) {
                    int slot = (offset+9)%36;
                    if (!vanillaSidebar() || !VanillaEquipment.equipFrom(player,slot))
                        ContainerClick.quickMovePlayer(player.getInventory(),slot);
                }
                return true;
            }
        }
        if (entry == null || !live() || registry.entry(selected,player) != entry) return false;
        try { return entry.tab().content().inventoryClick(player, raw, current, cursor, type); }
        catch (RuntimeException | LinkageError failure) {
            ProviderFailures.report("Hub", selected, "inventoryClick", failure);
            return true;
        }
    }

    void poll() {
        if (compact && (registry.sidebar() != null || !registry.visible(player).isEmpty())) {
            open(player, selected);
            return;
        }
        var next = tabs(registry,player);
        if (registryRevision != registry.revision() || !next.equals(visible) || registry.entry(selected,player) != entry
                || !SidebarView.forHub(registry,player).equals(sidebar)) refresh(false);
    }

    private void refresh(boolean reveal) {
        registryRevision = registry.revision();
        visible = tabs(registry,player);
        if (!visible.contains(selected == null ? "" : selected)) {
            selected = visible.getFirst();
            reveal = true;
        }
        entry = registry.entry(selected,player);
        dockPin = Vystorm.vystorm_core.screen.internal.DockRuntime.linkedState(player, selected);
        selectedLabel = label(selected, entry);
        sidebar = SidebarView.forHub(registry,player);
        int capacity = tabCapacity();
        tabPage = reveal ? visible.indexOf(selected)/capacity : Math.min(tabPage,(visible.size()-1)/capacity);
        Arrays.fill(cells,null);
        bodyCells = new Cell[width()*height()];
        for (int i=0; i<capacity && tabPage*capacity+i<visible.size(); i++) {
            String id = visible.get(tabPage*capacity+i);
            var tab = registry.entry(id,player);
            Component tabLabel = id.equals(selected) ? selectedLabel : label(id, tab);
            ItemStack icon = null;
            if (!screen && tab == null) {
                icon = new ItemStack(switch (id) {
                    case INVENTORY -> Material.CHEST;
                    case SETTINGS -> Material.COMPARATOR;
                    default -> Material.BOOK;
                });
            }
            set(HubChestFallback.tabSlot(i), tabLabel, icon, type -> {
                selected = id;
                refresh(true);
            });
        }
        if (capacity == 6) set(8, main.getApi().lang().core().component(player,"common.next"), null, type -> {
            tabPage = (tabPage+1) % ((visible.size()+capacity-1)/capacity);
            refresh(false);
        });
        else if (dockPin != null && !screen) set(8, dockPinLabel(), new ItemStack(dockPin ? Material.BARRIER : Material.ITEM_FRAME), type -> {
            Vystorm.vystorm_core.screen.internal.DockRuntime.toggleLinked(player, selected);
            refresh(false);
        });
        for (int i=0; i<sidebar.slots().size(); i++) {
            var rendered = sidebar;
            var slot = rendered.slots().get(i);
            int index = i;
            ItemStack icon = slot.item()==null ? slot.placeholderIcon() : slot.item();
            if (icon == null && vanillaSidebar()) icon = VanillaEquipment.placeholder(slot.id());
            set(HubChestFallback.sidebarSlot(i), slot.label(), icon,
                    type -> rendered.click(registry,player,index,type));
        }
        if (entry == null) {
            if (MENU.equals(selected)) directory();
            if (DOCK.equals(selected)) dockTab();
            if (SETTINGS.equals(selected)) {
                var api = main.getApi();
                button(0,0,api.lang().core().component(player,"settings.personal"),
                        () -> api.settings().openScope(player, SettingScope.PLAYER));
            }
        } else {
            try { entry.tab().content().render(this,player); }
            catch (RuntimeException | LinkageError failure) { ProviderFailures.report("Hub",selected,"render",failure); }
        }
        ChestSlots.update(inventory, slot -> displayItem(cells[slot]));
        revision++;
    }

    private void directory() {
        var gui = main.getApi().gui();
        var menus = gui.menuEntries(player);
        int pageSize = width()*height()-1;
        directoryPage = Math.min(directoryPage, Math.max(0,(menus.size()-1)/pageSize));
        for (int i=0; i<pageSize && directoryPage*pageSize+i<menus.size(); i++) {
            var menu = menus.get(directoryPage*pageSize+i);
            body(i%width(),i/width(), Component.text(main.getApi().lang().resolve(player,menu.title())),new ItemStack(menu.icon()),
                    type -> gui.openMenu(player,menu.key()));
        }
        if (menus.size()>pageSize) button(width()-1,height()-1,main.getApi().lang().core().component(player,"common.next"),() -> {
            directoryPage = (directoryPage+1)%((menus.size()+pageSize-1)/pageSize);
            refresh(false);
        });
        if (menus.isEmpty()) button(0,0,text("menu"),() -> gui.openDirectory(player,0));
    }

    /** Core's HUD tab: one row per tile, pin/X on the left, the side beside it when pinned. */
    private void dockTab() {
        var runtime = Vystorm.vystorm_core.screen.internal.DockRuntime.orNull();
        if (runtime == null) return;
        var lang = main.getApi().lang().core();
        var tiles = runtime.tiles();
        for (int i=0; i<tiles.size() && i<height(); i++) {
            var tile = tiles.get(i);
            String key = tile.key();
            boolean pinned = runtime.pinned(player,key);
            button(0,i,Component.text(pinned ? "✕ " : "+ ").append(tile.tile().title()), () -> runtime.toggle(player,key));
            if (pinned) button(1,i,lang.component(player, runtime.side(player,key) == Vystorm.vystorm_core.screen.DockSide.LEFT
                    ? "hub.dock-side-left" : "hub.dock-side-right"), () -> runtime.flip(player,key));
        }
    }

    void click(Cell cell, ClickType type) {
        if (registry.entry(selected,player) != entry) { refresh(true); return; }
        int before = revision;
        try { cell.click().accept(type); }
        catch (RuntimeException | LinkageError failure) { ProviderFailures.report("Hub",selected,"click",failure); }
        if (live() && revision == before) refresh(false);
    }

    private void set(int raw, Component label, ItemStack icon, Consumer<ClickType> click) {
        cells[raw] = new Cell(label,icon,click);
    }

    private static ItemStack displayItem(Cell cell) {
        if (cell == null) return null;
        Component label = cell.label();
        ItemStack icon = cell.icon();
        if (label == null && (icon == null || icon.getType().isAir())) return null;
        ItemStack display = icon == null || icon.getType().isAir() ? new ItemStack(Material.PAPER) : icon.clone();
        if (label != null) {
            var meta = display.getItemMeta();
            PlatformCompat.displayName(meta,label);
            display.setItemMeta(meta);
        }
        return display;
    }

    private void body(int x, int y, Component label, ItemStack icon, Consumer<ClickType> click) {
        if (x<0 || x>=width() || y<0 || y>=height()) return;
        bodyCells[y*width()+x] = new Cell(label,icon,click);
        if (!screen) set(HubChestFallback.bodySlot(x,y),label,icon,click);
    }
    public void grid(int x,int y,int columns,List<ItemStack> items,BiConsumer<Integer,ClickType> click) {
        if (columns<1) throw new IllegalArgumentException("columns must be positive");
        for (int i=0; i<items.size(); i++) {
            int index = i;
            body(x+i%columns,y+i/columns,null,items.get(i),click == null ? null : type -> click.accept(index,type));
        }
        // The last screen row still has slots when the provider supplies a partial or empty list.
        // Padding has no provider index or click action and leaves other canvas content intact.
        if (screen) {
            int row = y + Math.max(0, items.size()-1)/columns;
            int used = items.isEmpty() ? 0 : (items.size()-1)%columns+1;
            if (row >= 0 && row < height()) {
                for (int col=0; col<width(); col++) {
                    long offset = (long) col-x;
                    if (offset >= used && offset < columns && bodyCells[row*width()+col] == null)
                        body(col,row,null,null,null);
                }
            }
        }
    }
    public void label(int x,int y,Component text) { body(x,y,text,null,null); }
    public void button(int x,int y,Component label,Runnable click) { body(x,y,label,null,type -> click.run()); }
    public void statLine(int x,int y,Component label,Component value) {
        if (screen && x>=0 && x<width() && y>=0 && y<height()) bodyCells[y*width()+x] = new Cell(label,null,null,value);
        else label(x,y,label.append(Component.space()).append(value));
    }
}
