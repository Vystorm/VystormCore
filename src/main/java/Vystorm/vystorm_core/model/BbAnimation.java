package Vystorm.vystorm_core.model;

import java.util.Map;

/**
 * One animation.
 *
 * @param name          animation name ({@code idle}, {@code walk}, {@code attack_slam} ...)
 * @param loop          what happens at the end
 * @param lengthSeconds length in seconds
 * @param tracks        keyframes by bone name
 * @since 0.75.0
 */
public record BbAnimation(String name, LoopMode loop, float lengthSeconds, Map<String, BbTrack> tracks) {
    public BbAnimation { tracks = Map.copyOf(tracks); }
}
