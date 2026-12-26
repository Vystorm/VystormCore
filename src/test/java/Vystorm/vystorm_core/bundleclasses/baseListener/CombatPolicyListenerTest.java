package Vystorm.vystorm_core.bundleclasses.baseListener;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import Vystorm.vystorm_core.combat.CombatRegistry;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

/**
 * Combat policies: DENY cancels; ALLOW (arena fights, duels) revives a hit cancelled between NORMAL and HIGHEST, but
 * never one that was already cancelled before NORMAL.
 */
class CombatPolicyListenerTest {
    final Plugin duels = EventStageTesting.plugin("Duels");
    final CombatPolicyListener listener = new CombatPolicyListener();
    final Player alex = player(), bob = player();

    @AfterEach void clear() { CombatRegistry.clear(); }

    static Player player() {
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        return p;
    }

    static EntityDamageByEntityEvent hit(Player attacker, Player victim) {
        AtomicBoolean cancelled = new AtomicBoolean();
        EntityDamageByEntityEvent event = mock(EntityDamageByEntityEvent.class);
        when(event.getDamager()).thenReturn(attacker);
        when(event.getEntity()).thenReturn(victim);
        when(event.isCancelled()).thenAnswer(i -> cancelled.get());
        doAnswer(i -> { cancelled.set(i.getArgument(0)); return null; }).when(event).setCancelled(anyBoolean());
        return event;
    }

    void policy(CombatRegistry.Decision decision) {
        CombatRegistry.register(duels, new CombatRegistry.Policy() {
            @Override public String id() { return "test-duels"; }
            @Override public int priority() { return 100; }
            @Override public CombatRegistry.Decision evaluate(CombatRegistry.Context context) { return decision; }
        });
    }

    @Test void givenAllowPolicy_whenAPluginCancelsAfterNormal_thenTheFightGoesOn() {
        policy(CombatRegistry.Decision.ALLOW);
        EntityDamageByEntityEvent event = hit(alex, bob);
        listener.snapshot(event);
        event.setCancelled(true); // e.g. a region plugin at HIGH
        listener.apply(event);
        assertFalse(event.isCancelled());
    }

    @Test void givenAllowPolicy_whenCancelledBeforeNormal_thenItStaysCancelled() {
        policy(CombatRegistry.Decision.ALLOW);
        EntityDamageByEntityEvent event = hit(alex, bob);
        event.setCancelled(true);
        listener.snapshot(event);
        listener.apply(event);
        assertTrue(event.isCancelled());
    }

    @Test void givenDenyPolicy_whenPlayerHitsPlayer_thenCancelledButSelfDamageIsLeftAlone() {
        policy(CombatRegistry.Decision.DENY);
        EntityDamageByEntityEvent event = hit(alex, bob);
        listener.snapshot(event);
        listener.apply(event);
        assertTrue(event.isCancelled());
        EntityDamageByEntityEvent self = hit(alex, alex);
        listener.snapshot(self);
        listener.apply(self);
        assertFalse(self.isCancelled(), "self damage is not PvP");
    }

    @Test void givenManyThreads_whenHitsAreHandledAtOnce_thenNothingBreaks() throws Exception {
        policy(CombatRegistry.Decision.ALLOW);
        Thread[] threads = new Thread[8];
        java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();
        for (int t = 0; t < threads.length; t++) {
            threads[t] = new Thread(() -> {
                try {
                    for (int i = 0; i < 300; i++) {
                        EntityDamageByEntityEvent event = hit(alex, bob);
                        listener.snapshot(event);
                        event.setCancelled(true);
                        listener.apply(event);
                        if (event.isCancelled()) throw new AssertionError("ALLOW lost under concurrency");
                    }
                } catch (Throwable e) { failure.compareAndSet(null, e); }
            });
            threads[t].start();
        }
        for (Thread thread : threads) thread.join();
        assertNull(failure.get());
    }
}
