package Vystorm.vystorm_core.schedule;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.schedule.internal.BukkitDispatch;
import Vystorm.vystorm_core.schedule.internal.Dispatchers;
import Vystorm.vystorm_core.schedule.internal.FoliaDispatch;
import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.RegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The dispatch of every task kind to fake Folia schedulers, and the Bukkit fallback for entities. */
@SuppressWarnings("unchecked")
class TaskGroupFoliaTest {
    private final Plugin plugin = mock(Plugin.class);
    private final Server server = mock(Server.class);
    private final GlobalRegionScheduler global = mock(GlobalRegionScheduler.class);
    private final RegionScheduler region = mock(RegionScheduler.class);
    private final AsyncScheduler async = mock(AsyncScheduler.class);
    private final List<ScheduledTask> handles = new ArrayList<>();

    @BeforeEach
    void fakeFolia() {
        when(plugin.getName()).thenReturn("Test");
        when(plugin.getLogger()).thenReturn(Logger.getLogger("TaskGroupFoliaTest"));
        when(server.getGlobalRegionScheduler()).thenReturn(global);
        when(server.getRegionScheduler()).thenReturn(region);
        when(server.getAsyncScheduler()).thenReturn(async);
        when(global.run(any(), any())).thenAnswer(i -> handle());
        when(global.runDelayed(any(), any(), anyLong())).thenAnswer(i -> handle());
        when(global.runAtFixedRate(any(), any(), anyLong(), anyLong())).thenAnswer(i -> handle());
        when(region.run(any(), any(World.class), anyInt(), anyInt(), any())).thenAnswer(i -> handle());
        when(region.runDelayed(any(), any(World.class), anyInt(), anyInt(), any(), anyLong())).thenAnswer(i -> handle());
        when(region.runAtFixedRate(any(), any(World.class), anyInt(), anyInt(), any(), anyLong(), anyLong())).thenAnswer(i -> handle());
        when(async.runNow(any(), any())).thenAnswer(i -> handle());
        when(async.runDelayed(any(), any(), anyLong(), any())).thenAnswer(i -> handle());
        when(async.runAtFixedRate(any(), any(), anyLong(), anyLong(), any())).thenAnswer(i -> handle());
        Dispatchers.useForTests(p -> new FoliaDispatch(p, server), true);
    }

    @AfterEach
    void restore() { Dispatchers.useForTests(null, null); }

    private ScheduledTask handle() {
        ScheduledTask task = mock(ScheduledTask.class);
        handles.add(task);
        return task;
    }

    @Test
    void givenFolia_whenGlobalKindsScheduled_thenGlobalRegionSchedulerGetsFoliaDelays() {
        TaskGroup group = TaskGroup.of(plugin, "g");
        group.now(() -> {});
        group.later(0, () -> {});
        group.later(5, () -> {});
        group.timer(0, 20, () -> {});
        verify(global, times(2)).run(eq(plugin), any());
        verify(global).runDelayed(eq(plugin), any(), eq(5L));
        verify(global).runAtFixedRate(eq(plugin), any(), eq(1L), eq(20L));   // Folia needs an initial delay of at least 1
        assertTrue(TaskGroup.regionThreaded());
    }

    @Test
    void givenFolia_whenRegionScheduledAtLocation_thenOwningChunkIsUsed() {
        World world = mock(World.class);
        TaskGroup group = TaskGroup.of(plugin, "r");
        group.region(new Location(world, -1, 64, 33), () -> {});
        group.regionLater(new Location(world, 16, 0, -17), 3, () -> {});
        group.regionTimer(new Location(world, 0, 0, 0), 0, 10, () -> {});
        group.region(world, 7, -8, () -> {});
        verify(region).run(eq(plugin), eq(world), eq(-1), eq(2), any());
        verify(region).runDelayed(eq(plugin), eq(world), eq(1), eq(-2), any(), eq(3L));
        verify(region).runAtFixedRate(eq(plugin), eq(world), eq(0), eq(0), any(), eq(1L), eq(10L));
        verify(region).run(eq(plugin), eq(world), eq(7), eq(-8), any());
    }

    @Test
    void givenFolia_whenAsyncScheduled_thenTicksBecomeMilliseconds() {
        TaskGroup group = TaskGroup.of(plugin, "a");
        group.async(() -> {});
        group.asyncLater(3, () -> {});
        group.asyncTimer(0, 20, () -> {});
        verify(async).runNow(eq(plugin), any());
        verify(async).runDelayed(eq(plugin), any(), eq(150L), eq(TimeUnit.MILLISECONDS));
        verify(async).runAtFixedRate(eq(plugin), any(), eq(0L), eq(1000L), eq(TimeUnit.MILLISECONDS));
    }

    @Test
    void givenFolia_whenEntityScheduled_thenItsSchedulerRunsItAndRetiredMarksCancelled() {
        Player player = mock(Player.class);
        EntityScheduler scheduler = mock(EntityScheduler.class);
        when(player.getScheduler()).thenReturn(scheduler);
        ArgumentCaptor<Consumer<ScheduledTask>> body = ArgumentCaptor.forClass(Consumer.class);
        ArgumentCaptor<Runnable> retired = ArgumentCaptor.forClass(Runnable.class);
        when(scheduler.run(eq(plugin), body.capture(), retired.capture())).thenAnswer(i -> handle());
        AtomicInteger ran = new AtomicInteger(), gone = new AtomicInteger();
        TaskGroup group = TaskGroup.of(plugin, "e");
        BukkitTask task = group.entityLater(player, -1, ran::incrementAndGet, gone::incrementAndGet);
        assertNotNull(task);
        body.getValue().accept(handles.getLast());
        assertEquals(1, ran.get());
        retired.getValue().run();
        assertEquals(1, gone.get());
        assertTrue(task.isCancelled());

        when(scheduler.runAtFixedRate(eq(plugin), any(), any(), anyLong(), anyLong())).thenAnswer(i -> handle());
        group.entityTimer(player, 0, 5, () -> {});
        verify(scheduler).runAtFixedRate(eq(plugin), any(), any(Runnable.class), eq(1L), eq(5L));
    }

    @Test
    void givenFolia_whenEntityAlreadyRemoved_thenNothingIsScheduled() {
        Player player = mock(Player.class);
        EntityScheduler scheduler = mock(EntityScheduler.class);
        when(player.getScheduler()).thenReturn(scheduler);
        when(scheduler.run(any(), any(), any())).thenReturn(null);
        TaskGroup group = TaskGroup.of(plugin, "e");
        assertNull(group.entity(player, () -> fail("must not run")));
        assertEquals(0, group.size());
    }

    @Test
    void givenFoliaTasksOfAllKinds_whenGroupCancelled_thenEveryScheduledTaskIsCancelled() {
        Player player = mock(Player.class);
        EntityScheduler scheduler = mock(EntityScheduler.class);
        when(player.getScheduler()).thenReturn(scheduler);
        when(scheduler.runAtFixedRate(any(), any(), any(), anyLong(), anyLong())).thenAnswer(i -> handle());
        World world = mock(World.class);
        TaskGroup group = TaskGroup.of(plugin, "all");
        group.timer(1, 1, () -> {});
        group.asyncTimer(1, 1, () -> {});
        group.regionTimer(new Location(world, 0, 0, 0), 1, 1, () -> {});
        group.entityTimer(player, 1, 1, () -> {});
        assertEquals(4, handles.size());
        group.cancel();
        for (ScheduledTask handle : handles) verify(handle).cancel();
        assertEquals(0, group.size());
    }

    @Test
    void givenCancelBeforeFirstRun_whenFoliaRunsBody_thenActionIsSkippedAndTaskCancelled() {
        ArgumentCaptor<Consumer<ScheduledTask>> body = ArgumentCaptor.forClass(Consumer.class);
        when(global.runDelayed(eq(plugin), body.capture(), anyLong())).thenReturn(null);   // handle not handed back yet
        AtomicInteger ran = new AtomicInteger();
        BukkitTask task = TaskGroup.of(plugin, "c").later(4, ran::incrementAndGet);
        task.cancel();
        ScheduledTask late = mock(ScheduledTask.class);
        body.getValue().accept(late);
        assertEquals(0, ran.get());
        verify(late).cancel();
    }

    @Test
    void givenFolia_whenEachPlayer_thenOwnedPlayersRunAtOnceAndOthersOnTheirThread() {
        Player here = mock(Player.class), there = mock(Player.class);
        EntityScheduler thereScheduler = mock(EntityScheduler.class);
        when(there.getScheduler()).thenReturn(thereScheduler);
        when(thereScheduler.run(any(), any(), any())).thenAnswer(i -> handle());
        when(server.isOwnedByCurrentRegion(here)).thenReturn(true);
        when(server.isOwnedByCurrentRegion(there)).thenReturn(false);
        List<Player> seen = new ArrayList<>();
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn((java.util.Collection) List.of(here, there));
            TaskGroup.of(plugin, "each").eachPlayer(seen::add);
        }
        assertEquals(List.of(here), seen);
        verify(thereScheduler).run(eq(plugin), any(), any());
    }

    @Test
    void givenFolia_whenFeaturesAsked_thenMainThreadFeaturesAreMissingAndUnsupportedLogsOnce() {
        assertFalse(TaskGroup.supports(TaskGroup.ServerFeature.RUNTIME_WORLDS));
        assertFalse(TaskGroup.supports(TaskGroup.ServerFeature.BUKKIT_SCHEDULER));
        assertFalse(TaskGroup.supports("no-such-feature"));
        Logger logger = mock(Logger.class);
        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.getName()).thenReturn("OnceTest");
        assertFalse(TaskGroup.unsupported(plugin, TaskGroup.ServerFeature.RUNTIME_WORLDS, "Creating the world x"));
        TaskGroup.unsupported(plugin, TaskGroup.ServerFeature.RUNTIME_WORLDS, "Creating the world x");
        verify(logger, times(1)).warning(contains("Creating the world x"));
        assertTrue(TaskGroupInterface.DEFAULT.regionThreaded());
    }

    @Test
    void givenNotFolia_whenFeaturesAsked_thenAllPresent() {
        Dispatchers.useForTests(null, false);
        assertTrue(TaskGroup.supports(TaskGroup.ServerFeature.RUNTIME_WORLDS));
        assertTrue(TaskGroup.supports(TaskGroup.ServerFeature.SYNC_TELEPORT));
        assertFalse(TaskGroup.regionThreaded());
    }

    @Test
    void givenBukkit_whenEntityTaskRunsAfterPlayerLeft_thenRetiredRunsInsteadAndTimerStops() {
        BukkitScheduler scheduler = mock(BukkitScheduler.class);
        List<Runnable> queued = new ArrayList<>();
        BukkitTask bukkitTask = mock(BukkitTask.class);
        when(scheduler.runTask(eq(plugin), any(Runnable.class))).thenAnswer(i -> { queued.add(i.getArgument(1)); return bukkitTask; });
        when(scheduler.runTaskTimer(eq(plugin), any(Runnable.class), anyLong(), anyLong())).thenAnswer(i -> { queued.add(i.getArgument(1)); return bukkitTask; });
        when(scheduler.runTaskLater(eq(plugin), any(Runnable.class), anyLong())).thenAnswer(i -> { queued.add(i.getArgument(1)); return bukkitTask; });
        Dispatchers.useForTests(p -> new BukkitDispatch(p, scheduler), false);
        Player player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);
        AtomicInteger ran = new AtomicInteger(), gone = new AtomicInteger();
        TaskGroup group = TaskGroup.of(plugin, "b");
        group.entityLater(player, -1, ran::incrementAndGet, gone::incrementAndGet);
        group.entityTimer(player, 1, 1, ran::incrementAndGet);
        group.region(new Location(mock(World.class), 0, 0, 0), ran::incrementAndGet);
        verify(scheduler, times(2)).runTask(eq(plugin), any(Runnable.class));   // entity + region: main thread
        queued.get(0).run();
        assertEquals(1, ran.get());
        when(player.isOnline()).thenReturn(false);
        queued.get(1).run();
        assertEquals(1, ran.get());
        verify(bukkitTask).cancel();   // the timer stopped itself
        group.entityLater(player, -1, ran::incrementAndGet, gone::incrementAndGet);
        queued.getLast().run();
        assertEquals(1, gone.get());
        assertEquals(1, ran.get());
    }

    @Test
    void givenWorkOnOtherThread_whenCallUsed_thenValueComesFromGlobalThread() throws Exception {
        ArgumentCaptor<Consumer<ScheduledTask>> body = ArgumentCaptor.forClass(Consumer.class);
        when(global.run(eq(plugin), body.capture())).thenAnswer(i -> handle());
        when(server.isGlobalTickThread()).thenReturn(false);
        var future = TaskGroup.of(plugin, "call").call(() -> 42);
        assertFalse(future.isDone());
        body.getValue().accept(handles.getLast());
        assertEquals(42, future.get());
    }
}
