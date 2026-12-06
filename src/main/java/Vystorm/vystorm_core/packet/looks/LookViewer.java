package Vystorm.vystorm_core.packet.looks;

import Vystorm.vystorm_core.packet.view.ViewerRef;

/**
 * The viewer a {@link LookSource} is asked for (Netty thread). {@code viewer} is null for Core's own checks;
 * {@code pack} is true when this client has Core's resource pack with the look models loaded (players without it are
 * shown each look's vanilla fallback, see {@link BlockLooks#fallback}).
 *
 * @since 0.82.0
 */
public record LookViewer(ViewerRef viewer, boolean pack) {}
