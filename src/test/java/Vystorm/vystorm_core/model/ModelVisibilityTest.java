package Vystorm.vystorm_core.model;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.item.look.Looks;
import Vystorm.vystorm_core.pack.PackState;
import org.junit.jupiter.api.Test;

class ModelVisibilityTest {
    @Test void givenPackStates_whenViewerDecided_thenOnlyLoadedPackSeesTheModel() {
        assertEquals(ModelVisibility.VISIBLE_MODEL, ModelVisibility.forViewer(PackState.LOADED));
        for (PackState state : PackState.values()) {
            if (state == PackState.LOADED) continue;
            assertEquals(ModelVisibility.VANILLA_HITBOX, ModelVisibility.forViewer(state), state.name());
        }
        assertEquals(ModelVisibility.VANILLA_HITBOX, ModelVisibility.forViewer(null));
    }

    @Test void givenServerBefore1214_whenViewerDecided_thenVanillaHitboxForEveryone() {
        Looks.Mode old = Looks.Mode.forVersion("1.21.3");
        assertEquals(Looks.Mode.LEGACY, Looks.Mode.forVersion("1.20.6"));
        for (PackState state : PackState.values())
            assertEquals(ModelVisibility.VANILLA_HITBOX, ModelVisibility.forViewer(state, old), state.name());
        assertEquals(ModelVisibility.VANILLA_HITBOX, ModelVisibility.forViewer(null, old));
        assertEquals(ModelVisibility.VISIBLE_MODEL, ModelVisibility.forViewer(PackState.LOADED, Looks.Mode.forVersion("1.21.4")));
    }
}
