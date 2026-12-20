package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenProfile;
import Vystorm.vystorm_core.screen.ScreenWidget;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * Layout of a chest menu shown as a screen (since 0.58.0): the slots as a grid of tiles (icon, count, short name) in the
 * Vystorm look, title and close button on top, a hint line at the bottom that shows the full name and lore of the tile
 * under the pointer. Filler panes (glass panes without a name) stay empty. Pure, tested without a server.
 */
public final class InventoryScreenLayout {
    public static final int TEXT = 0xF2F2F2, MUTED = 0x9AA3B2, LINE = 0xFF343B47, TILE = 0x70252A33, TILE_LIT = 0xF03A4352, EMPTY = 0x30252A33;
    /** 0.89.0: header and footer separators, a step above the panel slate. */
    public static final int FRAME_LINE = 0xFF2A303A;
    public static final String CLOSE = "close", HINT = "hint", SLOT = "s";
    /** Button that shows the menu as the real chest (0.61.0), for moving items and shift-clicks. */
    public static final String CHEST = "chest";

    /** One slot as the layout sees it; {@code icon} is the ItemStack (or Material), null = empty slot. */
    public record Slot(int index, Object icon, Component name, List<Component> lore, int amount, boolean filler) {
        public Slot { lore = lore == null ? List.of() : List.copyOf(lore); }
        public boolean empty() { return icon == null || filler; }
    }

    public record Result(ScreenLayout layout, Map<String, Component> hints, Component hint) {}

    private InventoryScreenLayout() {}

    /** Widget id of a slot tile. */
    public static String slotId(int index) { return SLOT + index; }

    /** Slot of a widget id, or -1. */
    public static int slotOf(String widgetId) {
        if (widgetId == null || !widgetId.startsWith(SLOT)) return -1;
        try { return Integer.parseInt(widgetId.substring(SLOT.length())); } catch (NumberFormatException no) { return -1; }
    }

    /**
     * @param columns 9 for chests, 5 for hoppers, 3 for dispensers
     * @param closeLabel text of the close button
     * @param idleHint hint line when the pointer is on nothing
     */
    public static Result layout(Component title, List<Slot> slots, int columns, ScreenProfile profile, Component closeLabel, Component idleHint) {
        return layout(title, slots, columns, profile, closeLabel, idleHint, null, null);
    }

    /**
     * {@link #layout(Component, List, int, ScreenProfile, Component, Component)} with a button left of Close that opens
     * the real chest ({@code chestLabel}, null = no button); {@code chestHint} is shown while the pointer is on it.
     */
    public static Result layout(Component title, List<Slot> slots, int columns, ScreenProfile profile, Component closeLabel, Component idleHint,
                                Component chestLabel, Component chestHint) {
        Grid grid = Grid.of(slots.size(), columns, profile);
        Map<String, Component> hints = new HashMap<>();
        List<String> ids = chestLabel == null ? List.of(CLOSE) : List.of(CHEST, CLOSE);
        List<Component> labels = chestLabel == null ? List.of(closeLabel) : List.of(chestLabel, closeLabel);
        if (chestLabel != null && chestHint != null) hints.put(CHEST, chestHint);
        List<ScreenWidget> out = new ArrayList<>(header(grid, title, ids, labels));
        for (Slot slot : slots) {
            if (slot.index() / grid.columns() >= grid.rows()) continue;
            if (slot.empty()) {
                out.add(empty(grid, "e" + slot.index(), slot.index()));
                continue;
            }
            String id = slotId(slot.index());
            out.addAll(tile(grid, id, "i" + slot.index(), "n" + slot.index(), "t" + slot.index(), slot));
            hints.put(id, hint(slot));
        }
        out.addAll(footer(grid, idleHint));
        return new Result(new ScreenLayout(grid.width(), grid.height(), out), hints, idleHint);
    }

    /** Reserve a strip to the left of the complete menu and shrink both to fit the same viewport. */
    static Result withSidebar(Result menu, Vystorm.vystorm_core.hub.internal.SidebarView side, ScreenProfile profile) {
        if (side.slots().isEmpty()) return menu;
        var layout = menu.layout();
        double strip = Math.min(.38 * profile.scale(), layout.width() * .30);
        double scale = Math.min(1, profile.viewWidth() * .92 / (layout.width() + strip));
        var widgets = new ArrayList<ScreenWidget>();
        for (var w : layout.widgets()) {
            widgets.add(new ScreenWidget(w.id(),w.kind(),(strip+w.u())*scale,w.v()*scale,w.width()*scale,
                    w.height()*scale,w.text(),w.enabled(),w.icon(),w.textHeight()*scale,w.fill(),w.align(),w.selected(),w.highlight()));
        }
        var hints = new HashMap<>(menu.hints());
        sidebar(widgets,hints,side,0,layout.height()*.10*scale,strip*scale,layout.height()*.78*scale);
        return new Result(new ScreenLayout((layout.width()+strip)*scale,layout.height()*scale,widgets),hints,menu.hint());
    }

    static void sidebar(List<ScreenWidget> widgets, Map<String,Component> hints, Vystorm.vystorm_core.hub.internal.SidebarView view,
                        double x, double y, double width, double height) {
        double w = width/2, h = Math.min(w*.55,height/6);
        if (view.slots().isEmpty()) return;
        for (int i=0; i<12; i++) {
            var slot = i < view.slots().size() ? view.slots().get(i) : null;
            String id = "equipment-"+i;
            double left = x+i%2*w, top = y+i/2*h;
            var icon = slot == null ? null : slot.item()!=null ? slot.item() : slot.placeholderIcon();
            sidebarCell(widgets,id,new TerminalLayout.Rect(left,top,w*.96,h*.92),icon,
                    slot == null ? null : slot.label(),slot != null);
            if (slot != null) hints.put(id,slot.label());
        }
    }

    static void sidebarCell(List<ScreenWidget> out, String id, TerminalLayout.Rect box, org.bukkit.inventory.ItemStack icon,
                            Component label, boolean enabled) {
        sidebarCell(out,id,box,icon,label,enabled,0);
    }

    static void sidebarCell(List<ScreenWidget> out, String id, TerminalLayout.Rect box, org.bukkit.inventory.ItemStack icon,
                            Component label, boolean enabled, double minBorder) {
        var cell = TerminalSession.framed(out,id,box,LINE,minBorder);
        out.add(ScreenWidget.button(id,cell.x(),cell.y(),cell.w(),cell.h(),"").withFill(0xFF252A33).withEnabled(enabled));
        double size = cell.h()*.62;
        if (icon != null) out.add(ScreenWidget.icon(id+"-icon",cell.x()+cell.h()*.08,cell.y()+(cell.h()-size)/2,size,size,icon));
        if (icon != null && icon.getAmount()>1)
            TerminalSession.label(out,id+"-count",cell.part(0,.68,.32,.28),Component.text(icon.getAmount()));
        if (label != null) {
            double inset = cell.h()*.76;
            double line = cell.h()*.37;
            out.add(ScreenWidget.label(id+"-name",cell.x()+inset,cell.y()+(cell.h()-line)/2,
                    cell.w()-inset,line,label).withAlign(ScreenWidget.Align.START).withTextHeight(line));
        }
    }

    static final String CARRIED = "inventory-carried";

    /** Both grids use the same square cell size. Narrow containers are centred over the nine player columns. */
    static Result combo(Component title, List<Slot> top, int columns, List<Slot> player, ScreenProfile profile,
                        Component close, Component idle, Component chest, Component chestHint, Object cursor) {
        int rows = (top.size() + columns - 1) / columns;
        double scale = Math.min(profile.scale(), profile.viewWidth() * 0.92 / 0.9);
        Grid frame = Grid.of((rows + 4) * 9, 9, profile, scale);
        List<ScreenWidget> widgets = new ArrayList<>(header(frame, title, List.of(CHEST, CLOSE), List.of(chest, close)));
        Map<String, Component> hints = new HashMap<>();
        hints.put(CHEST, chestHint);
        double y = frame.gridY();
        for (int i = 0; i < top.size(); i++)
            cell(widgets, hints, top.get(i), frame.width() / 2 + (i % columns - columns / 2.0) * frame.tile(),
                    y + i / columns * frame.tile(), frame.tile(), frame.gap());
        playerRows(widgets, hints, player, frame.width(), y + rows * frame.tile(), frame.tile(), frame.gap());
        widgets.addAll(footer(frame, idle));
        carried(widgets, cursor, frame.tile());
        return new Result(new ScreenLayout(frame.width(), frame.height(), widgets), hints, idle);
    }

    static void carried(List<ScreenWidget> widgets, Object cursor, double tile) {
        if (cursor != null) widgets.add(ScreenWidget.icon(CARRIED, 0, 0, tile * 0.55, tile * 0.55, cursor));
    }

    static void playerRows(List<ScreenWidget> widgets, Map<String, Component> hints, List<Slot> player,
                           double width, double y, double tile, double gap) {
        double x = (width - 9 * tile) / 2;
        widgets.add(ScreenWidget.fill("inventory-line", x, y, tile * 9, gap / 3, 0xFFE3B04B));
        widgets.add(ScreenWidget.fill("hotbar-line", x, y + 3 * tile, tile * 9, gap / 3, LINE));
        for (int i = 0; i < player.size(); i++)
            cell(widgets, hints, player.get(i), x + i % 9 * tile, y + i / 9 * tile, tile, gap);
    }

    private static void cell(List<ScreenWidget> widgets, Map<String, Component> hints, Slot slot,
                             double x, double y, double tile, double gap) {
        String id = slotId(slot.index());
        widgets.add(ScreenWidget.button(id, x + gap / 2, y + gap / 2, tile - gap, tile - gap, "")
                .withFill(slot.icon() == null ? 0xFF1B1F27 : 0xFF252A33));
        if (slot.icon() == null) return;
        widgets.add(ScreenWidget.icon("i" + slot.index(), x + tile * 0.13, y + tile * 0.13,
                tile * 0.74, tile * 0.74, slot.icon()));
        if (slot.amount() > 1)
            widgets.add(ScreenWidget.label("n" + slot.index(), x + tile * 0.4, y + tile * 0.65,
                    tile * 0.52, tile * 0.27, Component.text(slot.amount())).withAlign(ScreenWidget.Align.END));
        hints.put(id, hint(slot));
    }

    /** Characters of a slot name on its tile. */
    public static final int NAME_CHARS = 14;
    /** Widget ids of the frame besides {@link #CLOSE}, {@link #CHEST} and {@link #HINT}. */
    public static final String TITLE = "title", HEAD_LINE = "head-line", FOOT_LINE = "foot-line";

    /**
     * Sizes of the tile grid for one display (0.65.0, shared with file menus): {@code slots} slots in {@code columns}
     * columns; the tile is at most 0.2 at UI size 1 and shrinks until the panel fits 92 % x 86 % of the view.
     */
    public record Grid(double scale, int columns, int rows, double margin, double head, double foot, double gap, double tile,
                       double width, double height, double gridX, double gridY, double nameHeight, double icon, double buttonWidth) {
        public static Grid of(int slots, int columns, ScreenProfile profile) {
            return of(slots, columns, profile, profile.scale());
        }
        private static Grid of(int slots, int columns, ScreenProfile profile, double s) {
            int cols = Math.max(1, columns);
            int rows = Math.max(1, (slots + cols - 1) / cols);
            double margin = 0.04 * s, head = 0.1 * s, foot = 0.065 * s, gap = 0.008 * s;
            double maxW = profile.viewWidth() * 0.92, maxH = profile.viewHeight() * 0.86;
            double tile = Math.min(0.2 * s, Math.min((maxW - 2 * margin) / cols, (maxH - head - foot - 2 * gap) / rows));
            double w = Math.max(0.9 * s, cols * tile + 2 * margin), h = head + gap + rows * tile + gap + foot;
            return new Grid(s, cols, rows, margin, head, foot, gap, tile, w, h, (w - cols * tile) / 2, head + gap,
                    Math.max(0.018, tile * 0.16), tile * 0.52, 0.2 * s);
        }
        /** Left edge of the cell of slot {@code index}. */
        public double cellU(int index) { return gridX + (index % columns) * tile; }
        /** Top edge of the cell of slot {@code index}. */
        public double cellV(int index) { return gridY + (index / columns) * tile; }
        public int slots() { return columns * rows; }
    }

    /**
     * Title (bold, left), the header buttons right-aligned in the order given, and the line under the header. Chest
     * menus have Close and sometimes the chest button; the same numbers hold for any count.
     */
    public static List<ScreenWidget> header(Grid g, Component title, List<String> ids, List<? extends Component> labels) {
        double s = g.scale(), w = g.width();
        int n = ids.size();
        double buttons = n * g.buttonWidth() + Math.max(0, n - 1) * g.gap();
        List<ScreenWidget> out = new ArrayList<>();
        out.add(ScreenWidget.label(TITLE, g.margin(), 0.025 * s, w - 2 * g.margin() - buttons - g.gap(), 0.06 * s,
                title.colorIfAbsent(TextColor.color(TEXT)).decorate(TextDecoration.BOLD)).withAlign(ScreenWidget.Align.START));
        for (int i = 0; i < n; i++)
            out.add(ScreenWidget.button(ids.get(i), w - g.margin() - (n - i) * g.buttonWidth() - (n - i - 1) * g.gap(), 0.025 * s, g.buttonWidth(), 0.06 * s,
                    labels.get(i)).withTextHeight(0.034 * s));
        // 0.89.0 (calmer look): a quieter line colour; the geometry stays (the screens editor keeps a copy of these numbers)
        out.add(ScreenWidget.fill(HEAD_LINE, 0, g.head(), w, 0.004 * s, FRAME_LINE));
        return out;
    }

    /** The line above the hint and the hint label. */
    public static List<ScreenWidget> footer(Grid g, Component idleHint) {
        double s = g.scale();
        return List.of(ScreenWidget.fill(FOOT_LINE, 0, g.height() - g.foot(), g.width(), 0.004 * s, FRAME_LINE),
                ScreenWidget.label(HINT, g.margin(), g.height() - g.foot() + 0.016 * s, g.width() - 2 * g.margin(), 0.034 * s, idleHint).withAlign(ScreenWidget.Align.START));
    }

    /** The dark cell of an empty slot. */
    public static ScreenWidget empty(Grid g, String id, int index) {
        double inner = g.tile() - g.gap();
        return ScreenWidget.fill(id, g.cellU(index) + g.gap() / 2, g.cellV(index) + g.gap() / 2, inner, inner, EMPTY);
    }

    /**
     * A filled slot: the clickable box {@code id}, the icon, the amount (only above 1) and the name cut to
     * {@link #NAME_CHARS} characters.
     */
    public static List<ScreenWidget> tile(Grid g, String id, String iconId, String amountId, String nameId, Slot slot) {
        double x = g.cellU(slot.index()), y = g.cellV(slot.index()), tile = g.tile(), gap = g.gap(), inner = tile - gap, icon = g.icon(), nameH = g.nameHeight();
        List<ScreenWidget> out = new ArrayList<>();
        out.add(new ScreenWidget(id, ScreenWidget.Kind.BUTTON, x + gap / 2, y + gap / 2, inner, inner, "", true)
                .withFill(TILE).withHighlight(TILE_LIT));
        out.add(ScreenWidget.icon(iconId, x + (tile - icon) / 2, y + tile * 0.1, icon, icon, slot.icon()));
        if (slot.amount() > 1) {
            out.add(ScreenWidget.label(amountId, x + tile * 0.5, y + tile * 0.1 + icon - nameH, tile * 0.42, nameH,
                    Component.text(Integer.toString(slot.amount())).color(TextColor.color(TEXT))).withAlign(ScreenWidget.Align.END));
        }
        out.add(ScreenWidget.label(nameId, x + gap, y + tile * 0.1 + icon + tile * 0.04, tile - 2 * gap, nameH, shorten(slot.name(), NAME_CHARS)));
        return out;
    }

    /** Full name plus the first lore lines, joined into one line. */
    public static Component hint(Slot slot) {
        Component out = slot.name().colorIfAbsent(TextColor.color(TEXT));
        int shown = 0;
        for (Component line : slot.lore()) {
            String plain = plain(line).strip();
            if (plain.isEmpty()) continue;
            if (shown++ >= 3) { out = out.append(Component.text(" …").color(TextColor.color(MUTED))); break; }
            out = out.append(Component.text("  ·  ").color(TextColor.color(MUTED))).append(line.colorIfAbsent(TextColor.color(MUTED)));
        }
        return out;
    }

    /** Plain name cut to {@code max} characters, keeping the first colour of the name. */
    static Component shorten(Component name, int max) {
        if (name instanceof net.kyori.adventure.text.TranslatableComponent) return name.colorIfAbsent(TextColor.color(TEXT));   // client translates
        String plain = plain(name).strip();
        String cut = plain.length() <= max ? plain : plain.substring(0, max - 1) + "…";
        TextColor color = name.color();
        if (color == null) for (Component child : name.children()) if (child.color() != null) { color = child.color(); break; }
        return Component.text(cut).color(color == null ? TextColor.color(TEXT) : color);
    }

    static String plain(Component c) { return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c); }
}
