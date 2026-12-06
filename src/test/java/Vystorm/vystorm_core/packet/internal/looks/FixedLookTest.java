package Vystorm.vystorm_core.packet.internal.looks;

import Vystorm.vystorm_core.main;
import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.packet.looks.*;
import Vystorm.vystorm_core.packet.view.*;
import org.bukkit.Bukkit;
import org.bukkit.block.data.BlockData;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FixedLookTest {
    @org.junit.jupiter.api.io.TempDir java.nio.file.Path folder;

    @Test void givenFixedOnly_whenPublished_thenExactWireWithoutPoolReservation() {
        var owner = mock(Plugin.class);
        when(owner.getName()).thenReturn("Example");
        when(owner.isEnabled()).thenReturn(true);
        var api = mock(API.class, RETURNS_DEEP_STUBS);
        var view = api.packages().packetView();
        when(view.supported()).thenReturn(true);
        when(view.wireStates()).thenReturn(new WireStates(new boolean[4],new boolean[4]));
        var data = mock(BlockData.class);
        when(view.wireId(data)).thenReturn(3);
        when(data.getAsString()).thenReturn("minecraft:barrier");
        var host = mock(Plugin.class);
        when(host.getDataFolder()).thenReturn(folder.toFile());
        when(host.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        var family = LookFamily.NOTE_BLOCK;
        try (var catalog = mockStatic(LookCatalog.class); var core = mockStatic(main.class); var bukkit = mockStatic(Bukkit.class)) {
            catalog.when(() -> LookCatalog.build(view)).thenReturn(java.util.List.of(new LookPool.State(family, "test", 2, 1)));
            core.when(main::getPlugin).thenReturn(host);
            core.when(main::getApi).thenReturn(api);
            bukkit.when(Bukkit::isPrimaryThread).thenReturn(true);
            var runtime = new LookRuntime();
            assertEquals(1,runtime.free(family));
            var fixed = runtime.fixed(owner,"hitbox",data);
            assertEquals(3,fixed.wireId());
            assertEquals(fixed,runtime.look("example:hitbox").orElseThrow());
            assertEquals(1,runtime.free(family));
            assertFalse(java.nio.file.Files.exists(folder.resolve("block-looks.yml")));
            var layer = org.mockito.ArgumentCaptor.forClass(ChunkLayer.class);
            verify(view).register(eq(host),any(),layer.capture());
            var source = mock(LookSource.class, CALLS_REAL_METHODS);
            short[] indices = new short[4096];
            indices[0] = 1;
            when(source.section(null,0,0,0)).thenReturn(indices);
            when(source.byIndex(1)).thenReturn(fixed);
            runtime.source(owner,source);
            assertEquals(3,layer.getValue().replace(null,null,0,0,0,1));
            assertEquals(1,layer.getValue().replace(null,null,1,0,0,1));
            runtime.releaseOwner(owner);
            assertTrue(runtime.look("example:hitbox").isEmpty());
        }
    }
}
