package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.screen.ScreenInput;
import Vystorm.vystorm_core.screen.ScreenLayout;
import Vystorm.vystorm_core.screen.ScreenSpec;
import Vystorm.vystorm_core.screen.ScreenWidget;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 0.74.0: the vanilla HUD off PINNED screens by a client-only spectator game mode. */
class ScreenHudTest {
    private final World world = PaperPlayerModel.world();
    private final Plugin core = PaperPlayerModel.core();
    private final PaperPlayerModel.Entities entities = new PaperPlayerModel.Entities();
    private final AtomicBoolean classic = new AtomicBoolean();
    private final AtomicBoolean enabled = new AtomicBoolean(true);
    private final List<Runnable> later = new ArrayList<>();
    private final Recording client = new Recording();
    private ScreenRuntime runtime;

    /** The connection: game modes sent, the attack-key hook. */
    static final class Recording implements ScreenHud.Client {
        final List<Integer> sent = new ArrayList<>();
        Runnable attackKey;
        boolean hookable = true, sendable = true;
        @Override public boolean gameMode(Player player, int id) { if (!sendable) return false; sent.add(id); return true; }
        @Override public boolean listen(Player player, Runnable key) { if (!hookable) return false; attackKey = key; return true; }
        final List<String> chat = new ArrayList<>();
        @Override public void holdChat(Player player) { chat.add("hold"); }
        @Override public void releaseChat(Player player) { chat.add("release"); }
    }

    @BeforeEach void setUp() {
        runtime = new ScreenRuntime(core, entities, () -> 100_000L, p -> true, p -> classic.get(), later::add);
        runtime.useHud(client, enabled::get);
    }

    @AfterEach void tearDown() { ScreenRuntime.install(null); }

    private void runLater() { List<Runnable> now = List.copyOf(later); later.clear(); now.forEach(Runnable::run); }

    private final List<ScreenInput> inputs = new ArrayList<>();

    private ScreenSpec spec(String id) {
        ScreenLayout layout = new ScreenLayout(0.9, 0.55, List.of(ScreenWidget.button("ok", 0.35, 0.235, 0.2, 0.08, "OK")));
        return ScreenSpec.builder(id, layout).onInput((s, i) -> inputs.add(i)).fallback(p -> { }).build();
    }

    @Test void givenPinnedScreen_whenOpenedAndClosed_thenOnlyTheClientIsToldSpectatorAndThenItsRealMode() {
        PaperPlayerModel model = new PaperPlayerModel(world);
        runtime.open(core, model.player, spec("test:a"));
        assertEquals(List.of(ScreenHud.SPECTATOR), client.sent, "told at once, before the visuals");
        assertTrue(runtime.hudHidden(model.player));
        verify(model.player, never()).setGameMode(any());

        runtime.close(model.player, ScreenInput.Reason.PLAYER);
        assertEquals(List.of(3, 0), client.sent);
        assertFalse(runtime.hudHidden(model.player));
        verify(model.player).setAllowFlight(false);   // the server's own abilities packet again
        verify(model.player, never()).setGameMode(any());
    }

    @Test void givenPinnedScreen_whenOpenedReplacedAndClosed_thenChatIsHeldOnceAndReleasedAtTheClose() {
        PaperPlayerModel model = new PaperPlayerModel(world);
        runtime.open(core, model.player, spec("test:a"));
        assertEquals(List.of("hold"), client.chat);
        runtime.open(core, model.player, spec("test:b"));
        assertEquals(List.of("hold"), client.chat, "a replacing screen keeps the hold");
        runtime.close(model.player, ScreenInput.Reason.PLAYER);
        assertEquals(List.of("hold", "release"), client.chat);
    }

    @Test void givenSettingOff_whenOpened_thenChatIsNotHeld() {
        enabled.set(false);
        PaperPlayerModel model = new PaperPlayerModel(world);
        runtime.open(core, model.player, spec("test:a"));
        runtime.close(model.player, ScreenInput.Reason.PLAYER);
        assertTrue(client.chat.isEmpty());
    }

    @Test void givenHideHudSetting_whenReadingScreenProjection_thenFovFollowsSetting() {
        ScreenRuntime.install(runtime);
        var profile = Vystorm.vystorm_core.screen.ScreenProfile.DEFAULT;
        assertEquals(2 * Math.tan(Math.toRadians(77) / 2), profile.screenViewHeight(), 1e-12);
        enabled.set(false);
        assertEquals(profile.viewHeight(), profile.screenViewHeight());
    }

    @Test void givenSettingOff_whenOpened_thenNothingIsSent() {
        enabled.set(false);
        PaperPlayerModel model = new PaperPlayerModel(world);
        runtime.open(core, model.player, spec("test:a"));
        runtime.close(model.player, ScreenInput.Reason.PLAYER);
        assertTrue(client.sent.isEmpty());
    }

    @Test void givenConnectionThatCannotBeHooked_whenOpened_thenTheHudStays() {
        client.hookable = false;   // left clicks could not be read: no spectator presentation at all
        PaperPlayerModel model = new PaperPlayerModel(world);
        runtime.open(core, model.player, spec("test:a"));
        assertTrue(client.sent.isEmpty());
        assertFalse(runtime.hudHidden(model.player));
    }

    @Test void givenFloatingScreen_whenOpened_thenTheHudStays() {
        classic.set(true);
        PaperPlayerModel model = new PaperPlayerModel(world);
        assertEquals(ScreenSpec.Mode.FLOATING, runtime.open(core, model.player, spec("test:a")).mode());
        assertTrue(client.sent.isEmpty());
    }

    @Test void givenSpectator_whenHidden_thenRefused() {
        PaperPlayerModel model = new PaperPlayerModel(world);
        model.gameMode(true);
        ScreenHud hud = new ScreenHud();
        hud.use(client, () -> true, Runnable::run);
        assertFalse(hud.hide(model.player, new Object()));
        assertTrue(client.sent.isEmpty());
    }

    @Test void givenPinnedScreen_whenAnotherReplacesIt_thenTheHudIsNotShownInBetween() {
        PaperPlayerModel model = new PaperPlayerModel(world);
        runtime.open(core, model.player, spec("test:a"));
        runtime.open(core, model.player, spec("test:b"));
        assertEquals(List.of(3), client.sent);
        runtime.close(model.player, ScreenInput.Reason.PLAYER);
        assertEquals(List.of(3, 0), client.sent);
    }

    @Test void givenPinnedScreen_whenReplacedByAFloatingOne_thenTheHudComesBack() {
        PaperPlayerModel model = new PaperPlayerModel(world);
        runtime.open(core, model.player, spec("test:a"));
        classic.set(true);
        runtime.open(core, model.player, spec("test:b"));
        assertEquals(List.of(3, 0), client.sent);
        assertFalse(runtime.hudHidden(model.player));
    }

    @Test void givenHiddenHud_whenTheClientPressesTheAttackKey_thenTheScreenGetsALeftClick() {
        PaperPlayerModel model = new PaperPlayerModel(world);
        runtime.open(core, model.player, spec("test:a"));
        runLater();   // the visuals: a screen nobody sees yet takes no clicks
        client.attackKey.run();
        assertTrue(inputs.stream().anyMatch(i -> i instanceof ScreenInput.Click c && !c.right()), String.valueOf(inputs));
    }

    @Test void givenClosedScreen_whenALateAttackKeyArrives_thenNothingHappens() {
        PaperPlayerModel model = new PaperPlayerModel(world);
        runtime.open(core, model.player, spec("test:a"));
        runLater();
        Runnable key = client.attackKey;
        runtime.close(model.player, ScreenInput.Reason.PLAYER);
        inputs.clear();
        key.run();
        assertTrue(inputs.isEmpty());
    }

    @Test void givenHiddenHud_whenTheServerChangesTheGameMode_thenSpectatorIsSentAgainAfterIt() {
        PaperPlayerModel model = new PaperPlayerModel(world);
        runtime.open(core, model.player, spec("test:a"));
        runLater();
        runtime.onGameMode(model.player, GameMode.CREATIVE);
        assertEquals(List.of(3), client.sent, "not before the server's own packet");
        runLater();
        assertEquals(List.of(3, 3), client.sent);
    }

    @Test void givenHiddenHud_whenThePlayerQuits_thenNothingIsKept() {
        PaperPlayerModel model = new PaperPlayerModel(world);
        runtime.open(core, model.player, spec("test:a"));
        when(model.player.isOnline()).thenReturn(false);
        runtime.close(model.player, ScreenInput.Reason.QUIT);
        assertFalse(runtime.hudHidden(model.player));
        assertEquals(List.of(3), client.sent, "nothing to send to a client that is gone; the next login sends the real mode");
    }

    @Test void givenCreativeFlyer_whenTheScreenCloses_thenFlyingIsAsBefore() {
        Player player = new PaperPlayerModel(world).player;
        when(player.getGameMode()).thenReturn(GameMode.CREATIVE);
        when(player.getAllowFlight()).thenReturn(true);
        boolean[] flying = { true };
        when(player.isFlying()).thenAnswer(i -> flying[0]);
        doAnswer(i -> { flying[0] = i.getArgument(0); return null; }).when(player).setFlying(anyBoolean());
        ScreenHud hud = new ScreenHud();
        hud.use(client, () -> true, Runnable::run);
        Object holder = new Object();
        assertTrue(hud.hide(player, holder));
        flying[0] = false;   // the seat, or the client's flying packet while it thought it was a spectator
        hud.show(player, holder);
        assertEquals(List.of(3, 1), client.sent);
        assertTrue(flying[0]);
    }

    @Test void gameTypeIdsAreTheProtocolIds() {
        assertEquals(0, ScreenHud.gameTypeId(GameMode.SURVIVAL));
        assertEquals(1, ScreenHud.gameTypeId(GameMode.CREATIVE));
        assertEquals(2, ScreenHud.gameTypeId(GameMode.ADVENTURE));
        assertEquals(3, ScreenHud.gameTypeId(GameMode.SPECTATOR));
    }
}
