package Vystorm.vystorm_core.packet.looks;

import static org.junit.jupiter.api.Assertions.*;
import Vystorm.vystorm_core.packet.internal.looks.LookPool;
import Vystorm.vystorm_core.packet.internal.looks.LookStore;
import Vystorm.vystorm_core.packet.view.WireStates;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LookPoolTest {
    @TempDir Path dir;
    final List<String> warnings = new ArrayList<>();
    final LookFamily family = LookFamily.NOTE_BLOCK;
    LookPool pool() {
        return new LookPool(List.of(new LookPool.State(family, "note0", 1, 1),
                new LookPool.State(family, "note1", 2, 1), new LookPool.State(family, "note2", 3, 1)),
                new WireStates(new boolean[4], new boolean[4]), new LookStore(dir.resolve("block-looks.yml")), warnings::add);
    }
    @Test void claimIsStableAcrossReload() {
        var p = pool();
        var a = p.claim("a:ore",family); var b = p.claim("b:ore",family);
        var reload = pool();
        assertEquals(b, reload.claim("b:ore",family));
        assertEquals(a, reload.claim("a:ore",family));
    }
    @Test void claimSameKeyTwiceReturnsSame() {
        var p = pool(); assertEquals(p.claim("a:ore",family), p.claim("a:ore",family));
        assertEquals(1,p.free(family));
    }
    @Test void exhaustedFamilyReturnsEmpty() {
        var p = pool(); p.claim("a:one",family); p.claim("a:two",family);
        assertTrue(p.claim("a:three",family).isEmpty()); assertTrue(p.claim("a:four",family).isEmpty());
        assertEquals(1,warnings.size()); assertTrue(warnings.getFirst().contains(family.name()));
    }
    @Test void keptStatesNeverHandedOut() {
        var p = pool(); assertEquals(2,p.free(family));
        assertNotEquals(1,p.claim("a:ore",family).orElseThrow().wireId());
    }
    @Test void twoPluginsGetDisjointStates() {
        var p = pool(); assertNotEquals(p.claim("a:ore",family).orElseThrow().wireId(),p.claim("b:ore",family).orElseThrow().wireId());
    }
}
