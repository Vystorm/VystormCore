package Vystorm.vystorm_core.screen.internal;

import Vystorm.vystorm_core.compat.InventoryCompat;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.lifecycle.ProviderFailures;
import Vystorm.vystorm_core.panel.internal.ScreenTextPrompt;
import Vystorm.vystorm_core.screen.*;
import Vystorm.vystorm_core.screen.StorageTerminal.*;
import Vystorm.vystorm_core.screen.internal.TerminalLayout.Rect;
import java.text.NumberFormat;
import java.util.*;
import java.util.function.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.*;
import org.bukkit.plugin.Plugin;

/** One opening owns one top inventory. Every asynchronous response belongs to that opening. */
final class TerminalSession implements InventoryHolder {
    final InventoryScreens service;
    final Plugin owner;
    final Player player;
    final StorageTerminal spec;
    final Inventory grid;
    final Navigation nav;
    InventoryView view;
    ScreenSession screen;
    InventoryClickEvent synthetic;
    final Map<String,Runnable> clicks = new HashMap<>();
    final Map<String,Component> hints = new HashMap<>();
    final TerminalCraftPanel craft;
    private ScreenLayout layout;
    private ScreenProfile profile;
    private double unit;
    private Rect scrollThumb;
    private String hover;
    private Object operation;
    private Object typing;
    private boolean closed;
    private int contentsHash;
    private Vystorm.vystorm_core.hub.internal.SidebarView sidebar = Vystorm.vystorm_core.hub.internal.SidebarView.EMPTY;

    static final class Navigation {
        String category = "ALL", query = "";
        TerminalLayout.Sort sort = TerminalLayout.Sort.AMOUNT;
        int offset, sidePage, recipeOffset;
        String recipeQuery = "";
    }

    TerminalSession(InventoryScreens service, Plugin owner, Player player, StorageTerminal spec, Navigation nav) {
        this.service = service;
        this.owner = owner;
        this.player = player;
        this.spec = spec;
        this.nav = nav;
        grid = Bukkit.createInventory(this, 9);
        craft = spec.crafting() == null ? null : new TerminalCraftPanel(this,spec.crafting());
    }

    public Inventory getInventory() { return grid; }

    boolean live() {
        return !closed && service.current(player) == this && owner.isEnabled() && player.isOnline()
                && view != null && player.getOpenInventory() == view && InventoryCompat.top(view) == grid;
    }

    void guarded(Runnable work) {
        try { work.run(); }
        catch (RuntimeException | LinkageError failure) {
            ProviderFailures.report("StorageTerminal",owner.getName(),"session",failure);
            close();
        }
    }

    void start() {
        if (!live()) { close(); return; }
        TerminalCraftPanel.collect(player);
        refresh();
        if (!live()) return;
        var runtime = ScreenRuntime.get();
        var definition = ScreenSpec.builder("inventory:" + owner.getName(), layout)
                .backdrop(ScreenSpec.Backdrop.BLACK).claim(ScreenInput.Key.SNEAK)
                .onInput((session,input) -> guarded(() -> handle(session,input))).build();
        if (!runtime.open(owner,player,definition,null,false).opened()) chest();
        else {
            ScreenSession opened = runtime.session(player).orElse(null);
            if (opened != null && opened.spec() == definition) {
                if (live()) screen = opened;
                else runtime.closeRemovedContainer(player,opened);
            }
        }
    }

    void physicalClose() { finish(false); }
    void close() {
        if (!closed && typing != null) service.cancelPrompt(this);
        finish(true);
    }

    private void finish(boolean closeView) {
        if (closed) return;
        closed = true;
        operation = null;
        service.release(this);
        try {
            TerminalCraftPanel.settle(player,grid);
        } finally {
            try {
                if (screen != null && screen.isOpen()) {
                    if (closeView) screen.close();
                    else ScreenRuntime.get().closeRemovedContainer(player,screen);
                }
            } finally {
                if (closeView) InventoryScreens.closeContainer(player,grid);
            }
        }
    }

    void chest() {
        if (closed || service.current(player) != this) return;
        service.prompt(this);
        close();
        if (service.takeReturn(this)) spec.actions().chest(player);
    }

    private int hash() {
        return Objects.hash(Arrays.hashCode(grid.getContents()), Arrays.hashCode(player.getInventory().getStorageContents()),
                player.getItemOnCursor());
    }

    void poll() {
        if (!live()) { close(); return; }
        if (screen != null && (contentsHash != hash() || !sidebar.equals(InventoryScreens.sidebar(grid,player)) || craft != null && craft.liveWidth()!=craft.width || !Screens.of(owner).profile(player).equals(profile))) refresh();
    }

    Component text(String key, Object... args) {
        return Localization.get().core().component(player,"screen.terminal."+key,args);
    }

    Locale locale() {
        return locale(Localization.get().language(player));
    }

    static Locale locale(String language) {
        return Locale.forLanguageTag(language.replace('_','-'));
    }

    void refresh() {
        if (!live()) return;
        Stock stock = ScreenDispatch.ask(() -> spec.actions().stock(player));
        if (!live()) return;
        profile = Screens.of(owner).profile(player);
        if (craft != null) craft.reconcile();
        sidebar = InventoryScreens.sidebar(grid,player);
        var frame = TerminalLayout.frame(profile,craft != null && craft.expanded,!sidebar.slots().isEmpty());
        unit = frame.unit();
        contentsHash = hash();
        clicks.clear();
        hints.clear();
        hover = null;
        List<ScreenWidget> widgets = new ArrayList<>();
        widgets.add(ScreenWidget.fill("terminal-base",0,0,frame.width(),frame.height(),0xFF1B1F27));
        if (frame.sidebar()) {
            InventoryScreenLayout.sidebar(widgets, hints, sidebar, 8*unit,54*unit,208*unit,320*unit);
            for (int i=0; i<sidebar.slots().size(); i++) {
                int index = i;
                clicks.put("equipment-"+i, () -> {
                    sidebar.click(Vystorm.vystorm_core.hub.internal.HubRegistry.INSTANCE,player,index,
                            right ? org.bukkit.event.inventory.ClickType.RIGHT : org.bukkit.event.inventory.ClickType.LEFT);
                    if (live()) refresh();
                });
            }
        }
        Locale language = locale();
        NumberFormat numbers = NumberFormat.getNumberInstance(language);
        var lang = Localization.get().core();
        line(widgets,"title",frame.title(),stock.title(),21,ScreenWidget.Align.START);
        button(widgets,"chest",frame.chest(),lang.component(player,"screen.inventory.chest"),this::chest);
        button(widgets,"close",frame.close(),lang.component(player,"menu.screen.close"),this::close);
        var categories = stock.categories().isEmpty() ? List.of("ALL") : stock.categories();
        if (!categories.contains(nav.category)) nav.category = categories.getFirst();
        button(widgets,"category",frame.category(),Component.text(nav.category).append(Component.text(" ▾",TextColor.color(0xE3B04B))),() -> {
            nav.category = categories.get((categories.indexOf(nav.category)+1)%categories.size());
            nav.offset = 0;
            refresh();
        });
        button(widgets,"search",frame.search(),nav.query.isEmpty() ? text("placeholder") : Component.text(nav.query),0xFF11141A,() ->
                prompt("search",nav.query,q -> { nav.query = q; nav.offset = 0; }));
        button(widgets,"sort",frame.sort(),text(nav.sort == TerminalLayout.Sort.NAME ? "sort-name" : "sort-amount"),() -> {
            nav.sort = nav.sort == TerminalLayout.Sort.NAME ? TerminalLayout.Sort.AMOUNT : TerminalLayout.Sort.NAME;
            nav.offset = 0;
            refresh();
        });
        Capacity cap = stock.capacity();
        if (cap != null) {
            line(widgets,"capacity-label",frame.capacityLabel(),cap.label(),16,ScreenWidget.Align.START);
            line(widgets,"capacity-value",frame.capacityValue(),TerminalLayout.compactNumber(cap.usedText(),locale())+" / "+TerminalLayout.compactNumber(cap.maxText(),locale()),16,ScreenWidget.Align.END);
            Rect r = frame.capacityBar();
            fill(widgets,"capacity-bg",r,0xFF11141A);
            double fraction = TerminalLayout.fraction(cap.used(),cap.max());
            if (fraction > 0) fill(widgets,"capacity-fill",r.part(0,0,fraction,1),0xFFE3B04B);
        }
        var entries = TerminalLayout.select(stock.entries(),nav.category,nav.query,nav.sort);
        int last = TerminalLayout.row(entries.size(),9,TerminalLayout.STOCK_ROWS,Long.MAX_VALUE);
        nav.offset = Math.clamp(nav.offset,0,last);
        for (int n=0; n<9*TerminalLayout.STOCK_ROWS; n++) {
            long index = (long)nav.offset*9+n;
            Entry entry = index < entries.size() ? entries.get((int)index) : null;
            String id = "stock-"+n;
            Rect r = frame.stockCell(n);
            tile(widgets,id,r,entry == null ? null : entry.icon(),entry == null ? "" : TerminalLayout.amount(entry.amount(),language));
            clicks.put(id,() -> {
                if (ContainerClick.empty(player.getItemOnCursor()) && right && player.isSneaking() && entry != null) {
                    spec.actions().entryAction(player,entry.key());
                    if (live()) refresh();
                } else move(done -> stockClick(spec.actions(),player,entry,right,done));
            });
            if (entry != null) {
                Component hint = text("entry","name",entry.name(),"amount",numbers.format(entry.amount()));
                hints.put(id,entryHint(hint,entry.lore()));
            }
        }
        if (entries.isEmpty()) label(widgets,"empty",frame.stock().part(0,.4,1,.2),text("empty"));
        Rect track = frame.scrollbar();
        widgets.add(ScreenWidget.button("scroll-track",track.x(),track.y(),track.w(),track.h(),"")
                .withFill(0xFF11141A).withHighlight(0xFF252A33));
        scrollThumb = track.part(.1,last == 0 ? 0 : .8*nav.offset/last,.8,last == 0 ? 1 : .2);
        fill(widgets,"thumb",scrollThumb,0xFFE3B04B);
        scrollArrow(widgets,"up",frame.scrollArrow(false),-1);
        scrollArrow(widgets,"down",frame.scrollArrow(true),1);
        drawSides(widgets,frame,stock.sides());
        Rect divider = frame.divider();
        fill(widgets,"inventory-rule-left",divider.part(0,.47,.40,.06),0xFFE3B04B);
        line(widgets,"inventory-title",divider.part(.40,0,.20,1),text("your-inventory"),16,ScreenWidget.Align.CENTER);
        fill(widgets,"inventory-rule-right",divider.part(.60,.47,.40,.06),0xFFE3B04B);
        for (int n=0;n<36;n++) {
            int raw = 9+n;
            var slot = InventoryScreens.slot(raw,player.getInventory().getItem(ContainerClick.playerSlot(n)));
            String id = InventoryScreenLayout.slotId(raw);
            tile(widgets,id,frame.playerCell(n),slot.icon(),slot.amount()>1 ? Integer.toString(slot.amount()) : "");
            if (slot.icon()!=null) hints.put(id,InventoryScreenLayout.hint(slot));
            clicks.put(id,() -> slot(raw));
        }
        if (frame.craft() != null) widgets.addAll(craft.widgets(frame));
        line(widgets,"hint",frame.footer(),text("idle"),16,ScreenWidget.Align.START);
        ItemStack cursor = player.getItemOnCursor();
        InventoryScreenLayout.carried(widgets,ContainerClick.empty(cursor) ? null : cursor.clone(),frame.stockCell(0).w());
        layout = new ScreenLayout(frame.width(),frame.height(),widgets);
        if (screen != null && screen.isOpen()) screen.setLayout(layout);
    }

    private void scrollArrow(List<ScreenWidget> out,String id,Rect r,int step) {
        out.add(ScreenWidget.button(id,r.x(),r.y(),r.w(),r.h(),text(id))
                .withFill(0xFF252A33).withTextHeight(r.h()*.72));
        clicks.put(id,() -> scroll(step));
    }

    private void drawSides(List<ScreenWidget> out, TerminalLayout.Frame frame, List<Side> sides) {
        int last = Math.max(0,(sides.size()-1)/6);
        nav.sidePage = Math.clamp(nav.sidePage,0,last);
        if (last > 0) {
            hints.put("previous",text("previous-actions"));
            hints.put("next",text("next-actions"));
            button(out,"previous",frame.pager(false),Localization.get().core().component(player,"common.previous"),() -> { nav.sidePage--; refresh(); });
            button(out,"next",frame.pager(true),Localization.get().core().component(player,"common.next"),() -> { nav.sidePage++; refresh(); });
        }
        int start = nav.sidePage*6;
        for (int n=start;n<Math.min(start+6,sides.size());n++) {
            Side side = sides.get(n);
            String id = "action-"+n;
            Rect r = frame.side(n-start);
            button(out,id,r,"",() -> side(side.id()));
            Rect icon = r.part(.04,.18,.11,.64);
            out.add(ScreenWidget.icon(id+"-icon",icon.x(),icon.y(),icon.w(),icon.h(),side.icon()));
            line(out,id+"-label",r.part(.18,.18,.80,.64),side.label(),19,ScreenWidget.Align.START);
            hints.put(id,side.label());
        }
    }

    private void side(String id) {
        if (craft != null && "crafting".equals(id)) craft.toggle();
        else spec.actions().side(player,id);
    }

    static Component entryHint(Component title, List<Component> lore) {
        for (Component line : lore) {
            if (!InventoryScreenLayout.plain(line).isBlank()) title = title.append(Component.text(" · ")).append(line);
        }
        return title;
    }

    void prompt(String key,String initial,Consumer<String> submit) {
        Component title = text(key,"query",initial);
        Object token = new Object();
        typing = token;
        service.prompt(this);
        Consumer<String> finish = value -> {
            if (typing != token) return;
            typing = null;
            if (!service.resumePrompt(this)) return;
            guarded(() -> {
                if (value != null) submit.accept(value);
                if (live()) refresh();
                else service.openTerminal(owner,player,spec,nav);
            });
        };
        ScreenTextPrompt.open(owner,player,title,title,initial,256,finish,() -> finish.accept(null));
    }

    private void scroll(int delta) {
        nav.offset = (int)Math.clamp((long)nav.offset+delta,0,Integer.MAX_VALUE);
        refresh();
    }

    boolean right;
    void handle(ScreenSession session, ScreenInput input) {
        if (input instanceof ScreenInput.Closed) { close(); return; }
        if (!live() || typing != null) return;
        screen = session;
        if (input instanceof ScreenInput.Hover h) {
            hover = h.widgetId();
            screen.setText("hint", operation == null ? hints.getOrDefault(hover,text("idle")) : transferText("pending"));
        } else if (operation == null && input instanceof ScreenInput.Scroll wheel && hover != null && hover.startsWith("stock-")) {
            scroll(wheel.delta());
        } else if (operation == null && input instanceof ScreenInput.Scroll wheel && craft != null && craft.expanded && hover != null && hover.startsWith("recipe-")) {
            craft.scroll(wheel.delta());
        } else if (operation == null && input instanceof ScreenInput.Click click) {
            right = click.right();
            if ("scroll-track".equals(click.widgetId())) {
                double y = layout.height()/2-click.v();
                if (y < scrollThumb.y()) scroll(-TerminalLayout.STOCK_ROWS);
                else if (y > scrollThumb.y()+scrollThumb.h()) scroll(TerminalLayout.STOCK_ROWS);
                return;
            }
            Runnable action = clicks.get(click.widgetId());
            if (action != null) action.run();
        }
    }

    private Component transferText(String suffix) { return Localization.get().core().component(player, "qol.transfer-" + suffix); }

    void move(Consumer<IntConsumer> request) {
        if (operation != null || !live()) return;
        Object token = new Object();
        operation = token;
        if (screen != null) screen.setText("hint", transferText("pending"));
        request.accept(count -> {
            if (operation != token) return;
            operation = null;
            guarded(() -> {
                refresh();
                if (count == 0 && live() && screen != null) screen.setText("hint", transferText("empty"));
            });
        });
    }

    static void stockClick(Actions actions, Player player, Entry entry, boolean right, IntConsumer done) {
        ItemStack cursor = player.getItemOnCursor();
        if (!ContainerClick.empty(cursor)) actions.deposit(player,-1,right ? 1 : cursor.getAmount(),done);
        else if (entry == null) done.accept(0);
        else if (right && player.isSneaking()) {
            actions.entryAction(player,entry.key());
            done.accept(0);
        } else actions.withdraw(player,entry.key(),right ? 1 : entry.icon().getMaxStackSize(),player.isSneaking(),done);
    }

    void slot(int raw) {
        ContainerClick.dispatch(player,view,grid,raw,right,true,event -> {
            synthetic = event;
            try { Bukkit.getPluginManager().callEvent(event); }
            finally { synthetic = null; }
        },() -> live() && (raw >= 9 || craft != null && craft.liveWidth() == craft.width),() -> {
            int slot = ContainerClick.playerSlot(raw-grid.getSize());
            int count = player.getInventory().getItem(slot).getAmount();
            move(done -> spec.actions().deposit(player,slot,count,done));
        });
        if (live() && operation == null && hash()!=contentsHash) refresh();
    }

    void button(List<ScreenWidget> out,String id,Rect r,Object text,Runnable action) {
        button(out,id,r,text,0xFF252A33,action);
    }

    private void button(List<ScreenWidget> out,String id,Rect r,Object text,int color,Runnable action) {
        out.add(ScreenWidget.button(id,r.x(),r.y(),r.w(),r.h(),text).withFill(color).withTextHeight(19*unit));
        clicks.put(id,action);
    }

    static void label(List<ScreenWidget> out,String id,Rect r,Object text) {
        out.add(ScreenWidget.label(id,r.x(),r.y(),r.w(),r.h(),text));
    }

    void line(List<ScreenWidget> out,String id,Rect r,Object text,double size,ScreenWidget.Align align) {
        out.add(ScreenWidget.label(id,r.x(),r.y(),r.w(),r.h(),text).withTextHeight(size*unit).withAlign(align));
    }

    static void fill(List<ScreenWidget> out,String id,Rect r,int color) {
        out.add(ScreenWidget.fill(id,r.x(),r.y(),r.w(),r.h(),color));
    }

    static void tile(List<ScreenWidget> out,String id,Rect r,Object icon,String count) {
        tile(out,id,r,icon,count,true);
    }

    static Rect framed(List<ScreenWidget> out, String id, Rect box, int color) {
        return framed(out,id,box,color,0);
    }

    /**
     * {@code minBorder}: the frame is at least this wide (panel units; the hub passes one and a half screen pixels). A thinner
     * one can be a strip below a pixel, which the rasteriser drops on some edges: in a 1920 x 505 window the hub's hotbar
     * row lost its bottom edge and looked cut off. Capped at a quarter of the box.
     */
    static Rect framed(List<ScreenWidget> out, String id, Rect box, int color, double minBorder) {
        fill(out,id+"-frame",box,color);
        double inset = Math.min(Math.max(Math.min(box.w(),box.h())*.035, minBorder), Math.min(box.w(),box.h())*.25);
        return new Rect(box.x()+inset,box.y()+inset,box.w()-2*inset,box.h()-2*inset);
    }

    static void tile(List<ScreenWidget> out,String id,Rect r,Object icon,String count,boolean enabled) {
        out.add(ScreenWidget.button(id,r.x(),r.y(),r.w(),r.h(),"").withFill(icon == null ? 0xFF1F232B : 0xFF252A33)
                .withEnabled(enabled));
        if (icon != null) {
            Rect image = r.part(.14,.08,.72,.72);
            out.add(ScreenWidget.icon(id+"-icon",image.x(),image.y(),image.w(),image.h(),icon));
            // full tile width (right aligned): at one pixel per texel "942" must not shrink to "9..."
            label(out,id+"-count",r.part(.04,.68,.92,.28),count);
        }
    }
}
