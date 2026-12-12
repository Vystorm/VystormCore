package Vystorm.vystorm_core.panel.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.compat.internal.ScreenDialogs;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.main;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.screen.ScreenInput;
import Vystorm.vystorm_core.screen.ScreenProfile;
import Vystorm.vystorm_core.screen.ScreenSession;
import Vystorm.vystorm_core.screen.ScreenWidget;
import Vystorm.vystorm_core.screen.internal.ScreenEntities;
import Vystorm.vystorm_core.screen.internal.ScreenProfiles;
import Vystorm.vystorm_core.screen.internal.ScreenRuntime;
import Vystorm.vystorm_core.web.internal.clientproto.Protocol;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

/**
 * 0.85.3 (T-509): a panel button with {@code confirm} whose action opens another dialog. On Vystorm Screens the panel
 * came back at once and closed that dialog (Estates: a plot could not be bought on the market). Real screens runtime and
 * dialog wrapper, clicks go through the opened screens.
 */
class PanelConfirmNestedTest {
    private final List<DialogRequest> nativeShown = new ArrayList<>();
    private final AtomicInteger bought = new AtomicInteger(), cancelled = new AtomicInteger();
    private final YamlConfiguration config = new YamlConfiguration();
    private MockedStatic<main> core;
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<ScreenProfiles> profiles;
    private MockedConstruction<org.bukkit.inventory.ItemStack> stacks;
    private ScreenDialogs dialogs;
    private ScreenRuntime runtime;
    private PanelHub hub;
    private Player player;
    private Plugin plugin;
    private Inventory top;
    /** Held here: {@link Location} keeps its world only weakly. */
    private final World world = mock(World.class);
    private Function<PanelAction, Result> onBuy = a -> Result.ok();

    private static <T extends Entity> T entity(Class<T> type) {
        T e = mock(type);
        UUID id = UUID.randomUUID();
        when(e.getUniqueId()).thenReturn(id);
        when(e.isValid()).thenReturn(true);
        PersistentDataContainer data = mock(PersistentDataContainer.class);
        when(e.getPersistentDataContainer()).thenReturn(data);
        return e;
    }

    @BeforeEach void setUp() {
        PanelRegistry.clear();
        stacks = mockConstruction(org.bukkit.inventory.ItemStack.class, (s, c) -> when(s.getType()).thenReturn(Material.AIR));
        plugin = mock(Plugin.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getName()).thenReturn("vystorm_core");
        when(plugin.namespace()).thenReturn("vystorm_core");
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.getConfig()).thenReturn(config);
        Block air = mock(Block.class);
        when(air.getType()).thenReturn(Material.AIR);
        when(world.getBlockAt(any(Location.class))).thenReturn(air);
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getLocation()).thenReturn(new Location(world, 10, 64, 10, 0, 0));
        when(player.getEyeLocation()).thenReturn(new Location(world, 10, 65.62, 10, 0, 0));
        when(player.isOnGround()).thenReturn(true);
        when(player.isOnline()).thenReturn(true);
        top = mock(org.bukkit.inventory.CraftingInventory.class);
        when(top.getSize()).thenReturn(5);
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenAnswer(i -> top);
        when(player.getOpenInventory()).thenReturn(view);

        var nativeDialogs = mock(Vystorm.vystorm_core._uiMethods.dialog.DialogInterface.class);
        doAnswer(i -> nativeShown.add(i.getArgument(2))).when(nativeDialogs).open(any(), any(), any(DialogRequest.class));
        dialogs = new ScreenDialogs(nativeDialogs);
        API api = mock(API.class);
        when(api.dialogs()).thenReturn(dialogs);
        core = mockStatic(main.class);
        core.when(main::getPlugin).thenReturn(plugin);
        core.when(main::getApi).thenReturn(api);
        profiles = mockStatic(ScreenProfiles.class, CALLS_REAL_METHODS);
        profiles.when(() -> ScreenProfiles.load(any())).thenReturn(ScreenProfile.DEFAULT);
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);

        runtime = new ScreenRuntime(plugin, new ScreenEntities() {
            @Override public Entity mount(Player viewer, Location at) { return entity(Entity.class); }
            @Override public TextDisplay text(Player viewer, Location at, Consumer<TextDisplay> setup) { TextDisplay d = entity(TextDisplay.class); setup.accept(d); return d; }
            @Override public ItemDisplay item(Player viewer, Location at, Consumer<ItemDisplay> setup) { return entity(ItemDisplay.class); }
            @Override public Interaction interaction(Player viewer, Location at, float w, float h) { return entity(Interaction.class); }
            @Override public void remove(Entity entity) { }
        }, () -> 100_000L, p -> true, p -> false);
        ScreenRuntime.install(runtime);

        PanelChannel channel = new PanelChannel(PanelChannel.Settings.defaults(), uuid -> Protocol.CAP_PANELS, (p, d) -> { },
                Logger.getAnonymousLogger(), System::nanoTime);
        hub = new PanelHub(channel, System::nanoTime, Logger.getAnonymousLogger(), e -> { }, Runnable::run, Runnable::run);
        hub.dialogs(plugin, () -> dialogs);
        platform(hub);
        PanelRegistry.register(plugin, "example:market", PanelSpec.builder("Market").dialogFallback(true).render(ctx -> Panel.page("Market").children(
                Ui.button("buy").label("Buy").confirm("Buy it?", "For 50").onClick(a -> onBuy.apply(a)),
                Ui.form("f", "Send").confirm("Send it?", "").onSubmit((a, v) -> onBuy.apply(a)).child(Ui.input("name", "Name")))).build());
    }

    private static void platform(PanelHub value) {
        try {
            var field = PanelPlatform.class.getDeclaredField("hub");
            field.setAccessible(true);
            field.set(null, value);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    @AfterEach void tearDown() {
        platform(null);
        ScreenRuntime.uninstall();
        bukkit.close();
        profiles.close();
        core.close();
        stacks.close();
        PanelRegistry.clear();
    }

    private ScreenSession screen() { return runtime.session(player).orElseThrow(() -> new AssertionError("no screen open")); }
    private static String plain(Object text) {
        return text instanceof Component c ? PlainTextComponentSerializer.plainText().serialize(c) : String.valueOf(text);
    }
    private List<String> texts() { return screen().spec().layout().widgets().stream().filter(w -> w.text() != null).map(w -> plain(w.text())).toList(); }
    private boolean shows(String text) { return texts().contains(text); }

    /** A click on the widget with this text, or the one button under it. */
    private void click(String text) {
        ScreenSession session = screen();
        ScreenWidget widget = session.spec().layout().widgets().stream()
                .filter(w -> w.kind() == ScreenWidget.Kind.BUTTON && w.text() != null && plain(w.text()).equals(text)).findFirst()
                .orElseThrow(() -> new AssertionError(text + " not in " + texts()));
        session.spec().onInput().accept(session, new ScreenInput.Click(widget.id(), 0, 0, false));
    }

    private void openMarket() {
        assertTrue(hub.openScreen(player, PanelRegistry.find("example:market").orElseThrow(), ""));
        assertTrue(shows("Market"), () -> texts().toString());
    }

    private String yes() { return Localization.get().core().plain(player, "panel.dialog.yes"); }

    private DialogRequest second() {
        return new DialogRequest(Component.text("Really?"), List.of(), List.of(),
                List.of(new DialogButton(Component.text("Pay"), (p, r) -> bought.incrementAndGet())), Player::isOnline, cancelled::incrementAndGet);
    }

    private void openSecond() { dialogs.open(plugin, player, second()); }

    @Test void givenConfirmedButtonThatHandsOverToAnotherDialog_whenYes_thenThatDialogStaysAndWorks() {
        onBuy = a -> { a.closeAndThen(p -> openSecond()); return Result.ok(); };
        openMarket();
        click("Buy");
        assertTrue(shows("Buy it?"), () -> texts().toString());
        click(yes());
        assertTrue(shows("Really?"), () -> "covered by " + texts());
        assertEquals(0, cancelled.get(), "the second dialog was closed by Core");
        click("Pay");
        assertEquals(1, bought.get());
    }

    @Test void givenConfirmedButtonThatOpensAnotherDialogDirectly_whenYes_thenThatDialogStays() {
        onBuy = a -> { openSecond(); return Result.ok(); };
        openMarket();
        click("Buy");
        click(yes());
        assertTrue(shows("Really?"), () -> "covered by " + texts());
        assertEquals(0, cancelled.get());
    }

    @Test void givenConfirmedForm_whenItsHandlerOpensAnotherDialog_thenThatDialogStays() {
        onBuy = a -> { a.closeAndThen(p -> openSecond()); return Result.ok(); };
        openMarket();
        click("Send");
        assertTrue(shows("Send it?"), () -> texts().toString());
        click(yes());
        assertTrue(shows("Really?"), () -> "covered by " + texts());
    }

    @Test void givenDialogsAsNativeOnes_whenTheActionOpensASecondOne_thenThePanelDoesNotComeBackOverIt() {
        config.set("screens.dialogs", false);
        for (boolean handover : new boolean[] { true, false }) {
            nativeShown.clear();
            onBuy = a -> { if (handover) a.closeAndThen(p -> openSecond()); else openSecond(); return Result.ok(); };
            openMarket();
            ScreenSession panel = screen();
            click("Buy");
            assertEquals(1, nativeShown.size());
            nativeShown.getFirst().buttons().getFirst().action().accept(player, null);
            assertEquals(2, nativeShown.size());
            // handed over: the panel is gone; opened over the panel: the panel waits behind it, not opened anew
            if (handover) assertTrue(runtime.session(player).isEmpty(), "the panel came back over the second dialog");
            else assertSame(panel, runtime.session(player).orElse(null));
            runtime.close(player, ScreenInput.Reason.PLUGIN);
        }
    }

    @Test void givenConfirmedButtonThatOpensAChest_whenYes_thenThePanelDoesNotCloseIt() {
        Inventory chest = mock(Inventory.class);
        onBuy = a -> { top = chest; return Result.ok(); };
        openMarket();
        click("Buy");
        click(yes());
        assertTrue(runtime.session(player).isEmpty(), "the panel replaced the chest");
    }

    @Test void givenConfirmedButtonThatOpensNothing_whenYesOrNo_thenThePanelComesBack() {
        onBuy = a -> { bought.incrementAndGet(); return Result.ok(); };
        openMarket();
        click("Buy");
        click(yes());
        assertEquals(1, bought.get());
        assertTrue(shows("Market"), () -> texts().toString());
        click("Buy");
        screen().close();
        assertTrue(shows("Market"), () -> "No goes back to the panel: " + texts());
        assertEquals(1, bought.get());
    }

    @Test void givenTheDialogRoute_whenAConfirmedActionOpensAnotherDialog_thenThatOneIsTheLastShown() {
        config.set("screens.dialogs", false);
        for (boolean handover : new boolean[] { true, false }) {
            nativeShown.clear();
            onBuy = a -> { if (handover) a.closeAndThen(p -> openSecond()); else openSecond(); return Result.ok("saved"); };
            assertTrue(hub.openDialog(player, PanelRegistry.find("example:market").orElseThrow(), ""));
            press("Buy");
            press(yes());
            assertEquals("Really?", plain(nativeShown.getLast().title()), "handover=" + handover);
        }
    }

    @Test void givenTheConfirmationOpen_whenAnotherScreenOpens_thenThatScreenStays() {
        openMarket();
        click("Buy");
        openSecond();
        assertTrue(shows("Really?"), () -> "covered by " + texts());
    }

    @Test void givenTheDialogRoute_whenAConfirmedActionOpensNothing_thenThePanelDialogComesBack() {
        config.set("screens.dialogs", false);
        assertTrue(hub.openDialog(player, PanelRegistry.find("example:market").orElseThrow(), ""));
        press("Buy");
        press(yes());
        assertEquals("Market", plain(nativeShown.getLast().title()));
        press("Buy");
        nativeShown.getLast().cancel().run();
        assertEquals("Market", plain(nativeShown.getLast().title()));
    }

    private void press(String label) {
        nativeShown.getLast().buttons().stream().filter(b -> plain(b.label()).equals(label)).findFirst()
                .orElseThrow(() -> new AssertionError(label + " not in " + plain(nativeShown.getLast().title()))).action().accept(player, null);
    }
}
