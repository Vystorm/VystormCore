package Vystorm.vystorm_core.pack;

/** Test access to Core's pack overlay table. */
public final class PackOverlaysAccess {
    private PackOverlaysAccess() { }

    public static boolean has(String directory, int min, int max) {
        return PackBuilder.OVERLAYS.stream().anyMatch(o -> o.directory().equals(directory) && o.minFormat() == min && o.maxFormat() == max);
    }
}
