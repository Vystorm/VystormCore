package Vystorm.vystorm_core.packet.looks;

import java.util.UUID;

/** Netty callbacks. Publish immutable arrays and handles; never call Bukkit here. */
public interface LookSource {
    /** Null or 4096 unsigned indices, y << 8 | z << 4 | x. Zero means no custom cell. */
    short[] section(UUID world, int chunkX, int sectionY, int chunkZ);
    BlockLook byIndex(int index);

    /** Netty thread. Test membership in an immutable set of real wire IDs prepared for this look. */
    default boolean carrier(int lookIndex, int realWireId) { return true; }

    /**
     * Viewer-aware form of {@link #section(UUID, int, int, int)}: Core calls this one; the default asks the plain form.
     * Override it to mark cells differently per viewer. Players without the pack are shown each look's
     * {@link BlockLooks#fallback fallback} (or the real block) by Core itself, so most sources need no override.
     *
     * @since 0.82.0
     */
    default short[] section(LookViewer viewer, UUID world, int chunkX, int sectionY, int chunkZ) {
        return section(world, chunkX, sectionY, chunkZ);
    }

    /** Viewer-aware form of {@link #byIndex(int)}: Core calls this one; the default asks the plain form. @since 0.82.0 */
    default BlockLook byIndex(LookViewer viewer, int index) { return byIndex(index); }
}
