package Vystorm.vystorm_core.offer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

class OffersTest {
    public interface Greeter { default String greet() { return "nobody"; } }
    static final Contract<Greeter> GREETER = Contract.of("test:greeter", Greeter.class, new Greeter() {});

    private final List<Event> fired = new ArrayList<>();
    private final OffersInterface offers = OfferTesting.detached(fired::add);

    static Plugin plugin(String name) {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn(name);
        when(plugin.isEnabled()).thenReturn(true);
        return plugin;
    }

    static Greeter says(String text) { return new Greeter() { @Override public String greet() { return text; } }; }

    /** Another class than {@link #says}, so one plugin can offer both. */
    static Greeter other(String text) { return new Greeter() { @Override public String greet() { return text; } }; }

    @Test void withoutAProviderTheConsumerGetsTheNeutralAnswer() {
        assertFalse(offers.has(GREETER));
        assertTrue(offers.all(GREETER).isEmpty());
        assertTrue(offers.first(GREETER).isEmpty());
        assertEquals("nobody", offers.any(GREETER).greet());
    }

    @Test void severalProvidersAnswerInPriorityThenRegistrationOrder() {
        offers.offer(plugin("A"), GREETER, says("a"));
        offers.offer(plugin("B"), GREETER, says("b"), 10, null);
        offers.offer(plugin("C"), GREETER, says("c"));
        assertEquals(List.of("b", "a", "c"), offers.all(GREETER).stream().map(Greeter::greet).toList());
        assertEquals("b", offers.any(GREETER).greet());
    }

    @Test void loadOrderDoesNotMatterAndDisablingEndsTheOfferEvenForAKeptReference() {
        Plugin late = plugin("Late"), consumer = plugin("Consumer");
        offers.uses(consumer, GREETER, "greets", null);
        assertFalse(offers.links().getFirst().active());
        offers.offer(late, GREETER, says("hi"));
        assertTrue(offers.links().getFirst().active());
        Greeter kept = offers.first(GREETER).orElseThrow();
        assertEquals("hi", kept.greet());
        when(late.isEnabled()).thenReturn(false);
        assertEquals("nobody", kept.greet());
        assertFalse(offers.has(GREETER));
        offers.release(late);
        assertTrue(offers.offers().isEmpty());
        // the plugin comes back with a new instance
        offers.offer(plugin("Late"), GREETER, says("again"));
        assertEquals("again", offers.any(GREETER).greet());
        offers.release(consumer);
        assertTrue(offers.links().isEmpty());
    }

    @Test void offeringAgainReplacesTheOldOfferButKeepsAnotherProviderOfTheSamePlugin() {
        Plugin plugin = plugin("A");
        OfferHandle first = offers.offer(plugin, GREETER, says("old"));
        offers.offer(plugin, GREETER, other("second"));
        offers.offer(plugin, GREETER, says("new"));
        assertFalse(first.active());
        assertEquals(List.of("second", "new"), offers.all(GREETER).stream().map(Greeter::greet).toList());
        offers.withdraw(plugin, GREETER);
        assertFalse(offers.has(GREETER));
    }

    @Test void theAvailabilityCheckIsAskedAtEveryLookupAndAFailureMeansUnavailable() {
        AtomicBoolean on = new AtomicBoolean();
        offers.offer(plugin("A"), GREETER, says("a"), 0, on::get);
        offers.offer(plugin("B"), GREETER, says("b"), 0, () -> { throw new IllegalStateException("broken"); });
        assertFalse(offers.has(GREETER));
        on.set(true);
        assertEquals(1, offers.all(GREETER).size());
        assertEquals(2, offers.offers().size(), "admin views list unavailable offers too");
    }

    @Test void aThrowingProviderAnswersNeutrally() {
        offers.offer(plugin("A"), GREETER, new Greeter() { @Override public String greet() { throw new IllegalStateException("broken"); } });
        assertEquals("nobody", offers.any(GREETER).greet());
    }

    @Test void anOlderProviderVersionIsLeftOutAndAForeignTypeIsRefused() {
        offers.offer(plugin("A"), GREETER, says("v1"));
        assertFalse(offers.has(Contract.of("test:greeter", Greeter.class, says("n"), 2)));
        assertThrows(IllegalArgumentException.class, () -> offers.offer(plugin("B"),
                Contract.of("test:greeter", Runnable.class, () -> { }), () -> { }));
        assertThrows(IllegalArgumentException.class, () -> Contract.of("nocolon", Greeter.class, says("n")));
    }

    @Test void aSwitchedOffOrBrokenLinkIsNotActive() {
        offers.offer(plugin("A"), GREETER, says("a"));
        offers.uses(plugin("Off"), GREETER, "", () -> false);
        offers.uses(plugin("Sick"), GREETER, "", () -> { throw new IllegalStateException("broken"); });
        assertTrue(offers.links().stream().noneMatch(LinkInfo::active));
    }

    // ---- region members ----

    private final Location here = new Location(mock(World.class), 1, 2, 3);
    private final UUID owner = UUID.randomUUID(), member = UUID.randomUUID(), second = UUID.randomUUID(), stranger = UUID.randomUUID();

    private List<RegionMembers> plot(Set<UUID> owners, Set<UUID> members) {
        return List.of(new RegionMembers() {
            @Override public List<MemberArea> at(Location location) { return List.of(new MemberArea("plot:1", null, owners, members)); }
        });
    }

    @Test void onlyTheAreaOwnersThingsAreOpenToMembers() {
        var plot = plot(Set.of(owner), Set.of(member, second));
        assertTrue(RegionMembers.trusts(plot, here, owner, member));
        assertFalse(RegionMembers.trusts(plot, here, owner, stranger));
        assertFalse(RegionMembers.trusts(plot, here, member, second), "members keep their own things private");
        assertFalse(RegionMembers.trusts(plot, here, member, owner), "the owner does not get into a member's things either");
        assertFalse(RegionMembers.trusts(plot, here, owner, owner));
        assertFalse(RegionMembers.trusts(List.of(), here, owner, member));
        assertFalse(RegionMembers.trusts(plot, here, null, member));
    }

    @Test void leavingTheAreaEndsTheTrustAtOnce() {
        assertTrue(RegionMembers.trusts(plot(Set.of(owner), Set.of(member)), here, owner, member));
        assertFalse(RegionMembers.trusts(plot(Set.of(owner), Set.of()), here, owner, member));
    }

    // ---- work places ----

    @Test void workPlacesAreFoundAcrossProvidersByTargetAndDistance() {
        World world = here.getWorld();
        var mill = new WorkPlaces.WorkPlace("snap:t1/p3", "t1", "mill", "miller", here, here, null, null,
                List.of("minecraft:wheat"), null, null, null, true);
        WorkPlaces provider = new WorkPlaces() { @Override public List<WorkPlace> all() { return List.of(mill); } };
        var providers = List.of(new WorkPlaces() {}, provider);
        assertSame(provider, WorkPlaces.ownerOf(providers, "SNAP:T1/p3").orElseThrow());
        assertTrue(WorkPlaces.ownerOf(providers, "snap:none").isEmpty());
        assertEquals(List.of(mill), WorkPlaces.near(providers, new Location(world, 3, 2, 3), 2.5));
        assertTrue(WorkPlaces.near(providers, new Location(world, 9, 2, 3), 2.5).isEmpty());
        assertTrue(WorkPlaces.near(providers, new Location(mock(World.class), 1, 2, 3), 2.5).isEmpty());
        assertEquals(0, provider.deliver("snap:t1/p3", "minecraft:wheat", 4));
    }

    // ---- gather ----

    @Test void gatheredFiresOneEventForSeveralBlocksAndNothingWithoutWork() {
        Player player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);
        Plugin trees = plugin("CustomTrees");
        assertNull(offers.gathered(trees, player, GatherEvent.Kind.CHOP, Material.OAK_LOG, List.of()));
        assertNull(offers.gathered(trees, player, GatherEvent.Kind.HARVEST, Material.APPLE, 0));
        assertNull(offers.gathered(trees, null, GatherEvent.Kind.HARVEST, Material.APPLE, 1));
        assertTrue(fired.isEmpty());
        GatherEvent event = offers.gathered(trees, player, GatherEvent.Kind.CHOP, Material.OAK_LOG, List.of(here, here));
        assertEquals(List.of(event), fired);
        assertEquals(2, event.amount());
        assertEquals("CustomTrees", event.source());
        assertEquals(3, offers.gathered(trees, player, GatherEvent.Kind.HARVEST, Material.APPLE, 3).amount());
        when(player.isOnline()).thenReturn(false);
        assertNull(offers.gathered(trees, player, GatherEvent.Kind.HARVEST, Material.APPLE, 1));
    }
}
