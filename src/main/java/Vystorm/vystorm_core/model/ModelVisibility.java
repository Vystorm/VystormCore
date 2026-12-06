package Vystorm.vystorm_core.model;

import Vystorm.vystorm_core.item.look.Looks;
import Vystorm.vystorm_core.pack.PackState;

/**
 * What one player sees of a modelled mob: the model (Core's pack loaded) or the plain vanilla mob (no pack, declined,
 * failed or still loading), never an invisible mob or floating base items. Servers before Minecraft 1.21.4 show the
 * vanilla mob to everyone ({@link #forViewer(PackState, Looks.Mode)}).
 *
 * @since 0.75.0
 */
public enum ModelVisibility {
    VISIBLE_MODEL, VANILLA_HITBOX;

    public static ModelVisibility forViewer(PackState state) {
        return state != null && state.usable() ? VISIBLE_MODEL : VANILLA_HITBOX;
    }

    /** Like {@link #forViewer(PackState)}, but before 1.21.4 ({@link Looks.Mode#LEGACY}) always the vanilla mob. */
    public static ModelVisibility forViewer(PackState state, Looks.Mode mode) {
        return mode == Looks.Mode.ITEM_MODEL ? forViewer(state) : VANILLA_HITBOX;
    }
}
