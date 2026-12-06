package Vystorm.vystorm_core.panel;

import java.util.Objects;

/**
 * One marker on a {@link MapView} (capability {@code panel-map}): a world position {@code (x, z)}, a shape, a colour
 * {@code 0xRRGGBB} (drawn as the nearest map colour) and a label (String, {@code Lang.ref} or Adventure Component).
 * On Vystorm Screens the marker is drawn into the map with its distance from the map's centre; a marker outside the
 * map sits at the edge as a small arrow pointing towards it. Every other route lists it as a text line with label,
 * distance and direction. Immutable. @since 0.76.0
 */
public record MapMarker(double x, double z, Shape shape, int rgb, Object label) {
    /** Marker shapes (7 x 7 map pixels with a dark outline). */
    public enum Shape { DOT, SQUARE, DIAMOND, CROSS }

    /** Danger, enemies, bosses. */
    public static final int RED = 0xE03C3C;
    /** Elites, second bosses, goals. */
    public static final int GOLD = 0xE3B04B;
    /** Own places: a city beacon, a home, a party member. */
    public static final int BLUE = 0x4A80FF;
    /** Friendly or done. */
    public static final int GREEN = 0x6FCF7F;
    public static final int WHITE = 0xF2F2F2;

    public MapMarker {
        if (!Double.isFinite(x) || !Double.isFinite(z)) throw new IllegalArgumentException("map marker needs a finite position");
        Objects.requireNonNull(shape, "shape");
        Objects.requireNonNull(label, "label");
        rgb &= 0xFFFFFF;
    }

    public static MapMarker of(double x, double z, Shape shape, int rgb, Object label) { return new MapMarker(x, z, shape, rgb, label); }

    /** A {@link Shape#DOT} at a location (its world is not checked against the map's). */
    public static MapMarker at(org.bukkit.Location location, int rgb, Object label) {
        Objects.requireNonNull(location, "location");
        return new MapMarker(location.getX(), location.getZ(), Shape.DOT, rgb, label);
    }
}
