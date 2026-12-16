package Vystorm.vystorm_core.compat;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.Test;

class PlatformCompatTest {
    @Test void givenBukkitLocaleWhenReadThenRegionalLanguageIsRetained() {
        Player player=mock(Player.class);
        when(player.locale()).thenThrow(new NoSuchMethodError());
        when(player.getLocale()).thenReturn("pt_br");
        assertEquals(Locale.forLanguageTag("pt-BR"),PlatformCompat.locale(player));
    }
    @Test void givenBukkitItemWhenMetadataEditedThenStoredBackOnTheStack() {
        ItemStack stack=mock(ItemStack.class);ItemMeta meta=mock(ItemMeta.class);
        when(stack.editMeta(any())).thenThrow(new NoSuchMethodError());
        when(stack.getItemMeta()).thenReturn(meta);when(stack.setItemMeta(meta)).thenReturn(true);
        doThrow(new NoSuchMethodError()).when(meta).displayName(any());
        assertTrue(PlatformCompat.editMeta(stack,m->PlatformCompat.displayName(m,Component.text("Camera"))));
        verify(meta).setDisplayName("Camera");verify(stack).setItemMeta(meta);
    }
    @Test void givenBukkitExperienceWhenSetAndReadThenBoundaryBalancesRoundTrip() {
        Player player=mock(Player.class);AtomicInteger level=new AtomicInteger();AtomicReference<Float> progress=new AtomicReference<>(0f);
        doAnswer(a->{level.set(a.getArgument(0));return null;}).when(player).setLevel(anyInt());
        doAnswer(a->{progress.set(a.getArgument(0));return null;}).when(player).setExp(anyFloat());
        when(player.getLevel()).thenAnswer(a->level.get());when(player.getExp()).thenAnswer(a->progress.get());
        for(int total:new int[]{0,6,7,351,352,393,394,1394,1395,1506,1507,100000,Integer.MAX_VALUE}) {
            PlatformCompat.bukkitExperience(player,total);
            assertEquals(total,PlatformCompat.bukkitExperience(player),"XP "+total);
            assertTrue(progress.get()>=0 && progress.get()<1,"progress "+total);
        }
    }
    @Test void givenBukkitTeleportCancellationWhenFutureCompletesThenItReportsFalse() {
        Player player=mock(Player.class);Location target=new Location(mock(World.class),10,64,20);
        when(player.teleportAsync(target,TeleportCause.PLUGIN)).thenThrow(new NoSuchMethodError());
        when(player.teleport(target,TeleportCause.PLUGIN)).thenReturn(false);
        try(var bukkit=mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            assertFalse(PlatformCompat.teleportAsync(player,target).join());
            verify(player).teleport(target,TeleportCause.PLUGIN);
        }
    }
    @Test void givenFoliaGlobalThreadWhenCurrentTickAskedThenCoresOwnClockAnswersWithoutTheRegionCounter() {
        // Folia's Bukkit.getCurrentTick() throws "No currently ticking region" off region threads (global region thread)
        Vystorm.vystorm_core.schedule.internal.Dispatchers.useForTests(null,true);
        try(var bukkit=mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getCurrentTick).thenThrow(new IllegalStateException("No currently ticking region"));
            int first=PlatformCompat.getCurrentTick();
            assertEquals(first,PlatformCompat.getCurrentTick(),"stable within one tick");
            bukkit.verify(Bukkit::getCurrentTick,never());
        } finally { Vystorm.vystorm_core.schedule.internal.Dispatchers.useForTests(null,null); }
    }
    @Test void givenFoliaPlayerOnHisThreadWhenTeleportedThenHisScreenClosesBeforeTheTeleportStarts() {
        // Folia dismounts before any teleport event; an open screen refuses that dismount and the teleport answered false
        var dispatch=mock(Vystorm.vystorm_core.schedule.internal.Dispatch.class);
        Player player=mock(Player.class);Location target=new Location(mock(World.class),10,64,20);
        when(dispatch.owns(player)).thenReturn(true);
        when(player.teleportAsync(target,TeleportCause.PLUGIN)).thenReturn(java.util.concurrent.CompletableFuture.completedFuture(true));
        java.util.List<String> order=new java.util.ArrayList<>();
        var before=PlatformCompat.releaseScreen;
        PlatformCompat.releaseScreen=p->order.add("screen closed");
        Vystorm.vystorm_core.schedule.internal.Dispatchers.useForTests(p->dispatch,true);
        try {
            when(player.teleportAsync(target,TeleportCause.PLUGIN)).thenAnswer(a->{order.add("teleport");return java.util.concurrent.CompletableFuture.completedFuture(true);});
            assertTrue(PlatformCompat.teleportAsync(player,target,TeleportCause.PLUGIN).join());
            assertEquals(java.util.List.of("screen closed","teleport"),order);
            order.clear();
            Vystorm.vystorm_core.schedule.internal.Dispatchers.useForTests(null,false);   // Paper: the teleport event closes it
            assertTrue(PlatformCompat.teleportAsync(player,target,TeleportCause.PLUGIN).join());
            assertEquals(java.util.List.of("teleport"),order);
        } finally {
            PlatformCompat.releaseScreen=before;
            Vystorm.vystorm_core.schedule.internal.Dispatchers.useForTests(null,null);
        }
    }
    @Test void givenPaperWhenCurrentTickAskedThenTheServerCounterAnswers() {
        Vystorm.vystorm_core.schedule.internal.Dispatchers.useForTests(null,false);
        try(var bukkit=mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getCurrentTick).thenReturn(4711);
            assertEquals(4711,PlatformCompat.getCurrentTick());
        } finally { Vystorm.vystorm_core.schedule.internal.Dispatchers.useForTests(null,null); }
    }
    @Test void givenNegativeChunkCoordinatesWhenPackedThenBothCoordinatesSurvive() {
        for(int x:new int[]{Integer.MIN_VALUE,-31,0,31,Integer.MAX_VALUE})
            for(int z:new int[]{Integer.MIN_VALUE,-99,0,99,Integer.MAX_VALUE}) {
                long key=PlatformCompat.getChunkKey(x,z);assertEquals(x,(int)key);assertEquals(z,(int)(key>>32));
            }
    }
}
