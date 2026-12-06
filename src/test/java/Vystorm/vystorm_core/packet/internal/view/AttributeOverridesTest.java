package Vystorm.vystorm_core.packet.internal.view;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

class AttributeOverridesTest {
    record Snapshot(Object attribute, double base, Collection<?> modifiers) {}
    record Packet(int entityId, List<Snapshot> values) {
        public Packet(int entityId, Collection<?> instances) { this(entityId, List.of()); }
        public List<Snapshot> getValues() { return values; }
        public int getEntityId() { return entityId; }
    }
    @Test void given1206_whenUsingManager_thenUnsupportedAndOperationsAreNoOps() {
        var runtime = new PacketViewRuntime();
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class); var service = mockStatic(PacketViewRuntime.class)) {
            bukkit.when(org.bukkit.Bukkit::isPrimaryThread).thenReturn(true);
            bukkit.when(org.bukkit.Bukkit::getBukkitVersion).thenReturn("1.20.6-R0.1-SNAPSHOT");
            bukkit.when(org.bukkit.Bukkit::getName).thenReturn("Spigot");
            service.when(PacketViewRuntime::get).thenReturn(runtime);
            var part = Vystorm.vystorm_core.packet.ClientAttributesInterface.DEFAULT;
            assertFalse(part.supported());
            part.set(null, null, 2);
            part.set(null, null, null, 2);
            part.clear(null, null);
            part.clearAll(null);
        }
    }

    static class CraftInstance { private Object handle; }
    @Test void givenOverride_whenServerSendsMixedUpdate_thenOnlyOwnAttributeChangesAndClearRestoresCurrentState() throws Exception {
        var packets = spy(new AttributePackets(Packet.class, Snapshot.class, Object.class, CraftInstance.class));
        var player = mock(Player.class);
        var owner = mock(Plugin.class);
        // The fake packet adapter supplies the holder. Loading Bukkit attribute constants needs a server registry.
        Attribute attribute = null;
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        when(player.getEntityId()).thenReturn(31);
        when(player.isOnline()).thenReturn(true);
        when(owner.isEnabled()).thenReturn(true);
        var server = new Snapshot("speed", 4, List.of("boost"));
        var other = new Snapshot("health", 20, List.of("extra"));
        doReturn(new Packet(31, List.of(server))).when(packets).real(player, attribute);
        var sent = new ArrayList<Object>();
        var overrides = new AttributeOverrides(packets, p -> {}, p -> {}, (p, msg) -> sent.add(msg));
        overrides.set(owner, player, attribute, 7);
        var expected = new Snapshot("speed", 7, List.of());
        assertEquals(new Packet(31, List.of(expected)), sent.getLast());
        var update = new Packet(31, List.of(other, server));
        var router = new ViewRouter(mock(ViewNms.class), mock(ViewEngine.class), new LayerRegistry(e -> {}));
        router.attributes(overrides);
        var viewer = new ViewerSlot(new Vystorm.vystorm_core.packet.view.ViewerRef(id, "viewer", 0), player,
                UUID.randomUUID(), -64, 24, ignored -> {});
        var shown = (Packet) router.decide(viewer, update, viewer.state.world());
        assertSame(other, shown.values().getFirst());
        assertEquals(expected, shown.values().getLast());
        assertSame(server, update.values().getLast());
        var foreign = new Packet(42, update.values());
        assertSame(foreign, overrides.rewrite(id, foreign));
        assertSame(update, overrides.rewrite(UUID.randomUUID(), update));
        var current = new Packet(31, List.of(new Snapshot("speed", 6, List.of("new"))));
        doReturn(current).when(packets).real(player, attribute);
        overrides.clear(player, attribute);
        assertSame(current, sent.getLast());
        assertSame(update, overrides.rewrite(id, update));
        overrides.set(owner, player, attribute, 8);
        overrides.clearAll(mock(Plugin.class));
        assertTrue(overrides.active(id));
        overrides.clearAll(owner);
        assertSame(current, sent.getLast());
        assertFalse(overrides.active(id));
        overrides.set(owner, player, attribute, 9);
        overrides.drop(player, true);
        assertSame(current, sent.getLast());
        assertFalse(overrides.active(id));
        overrides.set(owner, player, attribute, 10);
        int beforeQuit = sent.size();
        overrides.drop(player, false);
        assertEquals(beforeQuit, sent.size());
        assertFalse(overrides.active(id));
    }
}
