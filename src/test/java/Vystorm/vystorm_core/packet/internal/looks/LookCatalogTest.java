package Vystorm.vystorm_core.packet.internal.looks;

import static org.junit.jupiter.api.Assertions.*;
import static Vystorm.vystorm_core.packet.looks.LookFamily.*;
import org.junit.jupiter.api.Test;

class LookCatalogTest {
    @Test void givenRealBlocks_thenFallbackPreservesWaterAndCopperShapeAndNaturallyGeneratedCaps() {
        String leaves = "minecraft:oak_leaves[distance=2,persistent=true,waterlogged=true]";
        assertEquals(leaves.replace("distance=2","distance=7"), LookCatalog.fallback(LEAVES,leaves,""));
        String stairs = "minecraft:waxed_exposed_cut_copper_stairs[facing=west,half=bottom,shape=straight,waterlogged=false]";
        assertEquals(stairs.replace("waxed_",""), LookCatalog.fallback(WAXED_COPPER,stairs,stairs));
        String cap = "minecraft:red_mushroom_block[down=false,east=true,north=true,south=false,up=false,west=false]";
        assertEquals(cap,LookCatalog.fallback(MUSHROOM,cap,"default"));
        assertEquals("default",LookCatalog.fallback(MUSHROOM,cap.replace("down=false","down=true"),"default"));
        String wire = "minecraft:tripwire[attached=true,disarmed=true,east=true,north=false,powered=true,south=false,west=true]";
        assertEquals("minecraft:tripwire[attached=true,disarmed=false,east=true,north=false,powered=false,south=false,west=true]", LookCatalog.fallback(TRIPWIRE,wire,"default"));
        String quiet = "minecraft:tripwire[attached=false,disarmed=false,east=false,north=true,powered=false,south=true,west=false]";
        assertEquals(quiet, LookCatalog.fallback(TRIPWIRE,quiet,"default"));
        assertEquals("default",LookCatalog.fallback(NOTE_BLOCK,"note_3","default"));
        assertEquals("minecraft:deepslate[axis=x]", LookCatalog.fallback(STONE,"minecraft:infested_deepslate[axis=x]",""));
        assertEquals("minecraft:stone_bricks", LookCatalog.fallback(STONE,"minecraft:infested_stone_bricks",""));
        assertEquals(STONE, LookCatalog.family("infested_cobblestone"));
        assertTrue(LookCatalog.shapeCarrier("petrified_oak_slab"));
        assertFalse(LookCatalog.shapeCarrier("stone_stairs"));
        assertEquals("minecraft:oak_slab[type=top,waterlogged=false]", LookCatalog.standInState("minecraft:petrified_oak_slab[type=top,waterlogged=false]", "oak_slab"));
    }

    public static final class NmsState {}
    public static class SpigotCraft { public static SpigotCraft fromData(NmsState s) { return new SpigotCraft(); } }
    public static class PaperCraft { public static PaperCraft createData(NmsState s) { return new PaperCraft(); } }
    public static class OtherCraft { public static OtherCraft make(NmsState s) { return new OtherCraft(); } }

    @Test void stateFactoryFoundOnSpigotPaperAndRenamedServers() throws Exception {
        assertEquals("fromData", LookCatalog.stateToData(SpigotCraft.class, NmsState.class).getName());
        assertEquals("createData", LookCatalog.stateToData(PaperCraft.class, NmsState.class).getName());
        assertEquals("make", LookCatalog.stateToData(OtherCraft.class, NmsState.class).getName());
        assertThrows(NoSuchMethodException.class, () -> LookCatalog.stateToData(String.class, NmsState.class));
    }
}
