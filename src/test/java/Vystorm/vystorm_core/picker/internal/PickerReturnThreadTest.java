package Vystorm.vystorm_core.picker.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core.schedule.internal.Dispatchers;
import Vystorm.vystorm_core.schedule.internal.FoliaDispatch;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Logger;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * 0.88.1: the way back from a picker to the calling menu (and the delayed picker open) runs on the viewer's thread.
 * On Folia it ran on the global region thread, so the reopened menu read the world off its thread
 * ("Cannot read world asynchronously" in ScreenRuntime.refusal).
 */
class PickerReturnThreadTest {
    @AfterEach
    void restore() { Dispatchers.useForTests(null, null); }

    @Test
    @SuppressWarnings("unchecked")
    void givenFolia_whenPickerReturnsLater_thenThePlayersEntitySchedulerRunsItNotTheGlobalOne() {
        Plugin core = mock(Plugin.class);
        when(core.getName()).thenReturn("vystorm_core");
        when(core.getLogger()).thenReturn(Logger.getLogger("PickerReturnThreadTest"));
        Server server = mock(Server.class);
        GlobalRegionScheduler global = mock(GlobalRegionScheduler.class);
        when(server.getGlobalRegionScheduler()).thenReturn(global);
        Dispatchers.useForTests(p -> new FoliaDispatch(p, server), true);

        Player viewer = mock(Player.class);
        EntityScheduler own = mock(EntityScheduler.class);
        when(viewer.getScheduler()).thenReturn(own);
        ArgumentCaptor<Consumer<ScheduledTask>> body = ArgumentCaptor.forClass(Consumer.class);
        when(own.runDelayed(eq(core), body.capture(), any(), anyLong())).thenAnswer(i -> mock(ScheduledTask.class));

        AtomicInteger ran = new AtomicInteger();
        new PickerRuntime(core).later(viewer, ran::incrementAndGet);

        verify(own).runDelayed(eq(core), any(), any(), eq(PickerRuntime.RETURN_TICKS));
        verify(global, never()).runDelayed(any(), any(), anyLong());
        verify(global, never()).run(any(), any());
        body.getValue().accept(mock(ScheduledTask.class));
        assertEquals(1, ran.get());
    }
}
