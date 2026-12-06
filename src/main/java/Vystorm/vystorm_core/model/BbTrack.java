package Vystorm.vystorm_core.model;

import java.util.List;

/**
 * The keyframes of one bone in one animation, each list sorted by time. Values as in Blockbench: rotation in degrees
 * (X and Y are mirrored against the rest rotation, as Blockbench shows them), position in pixels (X mirrored), scale
 * as a factor.
 *
 * @since 0.75.0
 */
public record BbTrack(List<Keyframe> rotation, List<Keyframe> position, List<Keyframe> scale) {
    public BbTrack {
        rotation = List.copyOf(rotation);
        position = List.copyOf(position);
        scale = List.copyOf(scale);
    }
}
