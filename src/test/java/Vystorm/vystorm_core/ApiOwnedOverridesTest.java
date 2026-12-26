package Vystorm.vystorm_core;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import Vystorm.vystorm_core.loot.LootInterface;
import Vystorm.vystorm_core.singeltons.CommandHandlerSingelton;
import Vystorm.vystorm_core.singeltons.ManagerHolder;
import Vystorm.vystorm_core.singeltons.internal.OwnedOverrides;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

/** Owner-aware manager overrides (0.91.0) and the old holders rejecting null. */
class ApiOwnedOverridesTest {
    final Plugin shop = EventStageTesting.plugin("Shop"), other = EventStageTesting.plugin("Other");

    @Test void givenOwnedOverride_whenOwnerDisabled_thenDefaultComesBack() {
        ManagerHolder<String> holder = new ManagerHolder<>("default");
        OwnedOverrides owned = new OwnedOverrides();
        owned.apply(shop, "text", holder::getInstance, holder::override, "shop");
        assertEquals("shop", holder.getInstance());
        assertEquals(java.util.Optional.of(shop), owned.owner("text"));
        assertEquals(0, owned.release(other), "another plugin's disable changes nothing");
        assertEquals(1, owned.release(shop));
        assertEquals("default", holder.getInstance());
        assertEquals(0, owned.release(shop), "released once");
    }

    @Test void givenOwnedOverrideReplacedLater_whenOwnerDisabled_thenTheNewerOneStays() {
        ManagerHolder<String> holder = new ManagerHolder<>("default");
        OwnedOverrides owned = new OwnedOverrides();
        owned.apply(shop, "text", holder::getInstance, holder::override, "shop");
        holder.override("someone else");
        owned.release(shop);
        assertEquals("someone else", holder.getInstance());
        owned.apply(other, "text", holder::getInstance, holder::override, "other");
        owned.apply(shop, "text", holder::getInstance, holder::override, "shop again");
        owned.release(shop);
        assertEquals("default", holder.getInstance(), "always back to the default seen before the first owned override");
    }

    /** The GUI and dialog holders are shared by the whole process: put back what other tests see. */
    static Object swapStatic(Class<?> holder, Object value) throws Exception {
        var field = holder.getDeclaredField("instance");
        field.setAccessible(true);
        Object before = field.get(null);
        field.set(null, value);
        return before;
    }

    @Test void givenApi_whenOverriddenWithOwner_thenReplacedAndBackAfterDisable() throws Exception {
        Object gui = swapStatic(Vystorm.vystorm_core.singeltons.GuiSingelton.class, null);
        Object dialogs = swapStatic(Vystorm.vystorm_core.singeltons.DialogSingelton.class, null);
        try (MockedStatic<main> core = mockStatic(main.class); MockedStatic<org.bukkit.Bukkit> bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            bukkit.when(org.bukkit.Bukkit::isPrimaryThread).thenReturn(true);
            API api = new API("test");
            LootInterface before = api.loot();
            LootInterface mine = new LootInterface() {};
            api.overrideLootHandler(shop, mine);
            assertSame(mine, api.loot());
            assertThrows(NullPointerException.class, () -> api.overrideLootHandler(shop, null));
            assertSame(mine, api.loot());
            api.releaseAdvancedResources(shop);
            assertSame(before, api.loot());
            @SuppressWarnings("deprecation") Runnable old = () -> api.overrideLootHandler(mine);
            old.run();
            assertSame(mine, api.loot(), "the old form still works");
        } finally {
            swapStatic(Vystorm.vystorm_core.singeltons.GuiSingelton.class, gui);
            swapStatic(Vystorm.vystorm_core.singeltons.DialogSingelton.class, dialogs);
        }
    }

    @Test void givenOldHolder_whenOverriddenWithNull_thenTheCurrentHandlerStays() {
        CommandHandlerSingelton holder = new CommandHandlerSingelton();
        var mine = mock(Vystorm.vystorm_core._uiMethods.commands.CommandInterface.class);
        holder.override(mine);
        holder.override(null);
        assertSame(mine, holder.getInstance(), "no fresh default handler behind the caller's back");
    }
}
