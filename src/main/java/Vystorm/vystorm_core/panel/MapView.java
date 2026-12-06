package Vystorm.vystorm_core.panel;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What a situation map in a panel shows ({@link Ui#map(String, MapView)}, capability {@code panel-map}): the world
 * around a centre {@code (x, z)}, north up, {@link #scale()} blocks per map pixel, optionally the terrain seen from
 * above, a facing arrow at the centre and up to {@link #MAX_MARKERS} markers. Build it anew for every render, like
 * every panel element; call {@code Panels.refresh(..)} to move the markers (pages with a map redraw only the map
 * pixels on Vystorm Screens when nothing else changed).
 *
 * <p>Terrain comes from a Core cache of loaded chunks only (never a chunk load); unloaded chunks are dark, and newly
 * seen chunks fill in over the next ticks. Immutable. @since 0.76.0
 */
public final class MapView {
    public static final double MIN_SCALE = 0.25, MAX_SCALE = 4;
    public static final int MAX_MARKERS = 32;

    private final String world;
    private final double x, z, scale;
    private final boolean terrain, distances;
    private final Float facing;
    private final List<MapMarker> markers;

    private MapView(Builder b) {
        world = b.world;
        x = b.x;
        z = b.z;
        scale = b.scale;
        terrain = b.terrain;
        distances = b.distances;
        facing = b.facing;
        markers = List.copyOf(b.markers);
    }

    /** A map of {@code world} around {@code (x, z)}. */
    public static Builder around(org.bukkit.World world, double x, double z) {
        return around(Objects.requireNonNull(world, "world").getName(), x, z);
    }

    /** A map of the world with this name (the map draws dark terrain while the world is not loaded). */
    public static Builder around(String worldName, double x, double z) { return new Builder(worldName, x, z); }

    /** A map around a location's x/z, with the facing arrow turned like the location's yaw. */
    public static Builder around(org.bukkit.Location location) {
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(location.getWorld(), "location world");
        return around(location.getWorld(), location.getX(), location.getZ()).facing(location.getYaw());
    }

    public String world() { return world; }
    public double x() { return x; }
    public double z() { return z; }
    /** Blocks per map pixel. */
    public double scale() { return scale; }
    public boolean terrain() { return terrain; }
    /** Whether markers carry their distance in blocks (drawn as small digits beside them). */
    public boolean distances() { return distances; }
    /** Yaw of the facing arrow at the centre (Minecraft yaw: 0 south, 90 west, 180 north), or null for none. */
    public Float facing() { return facing; }
    public List<MapMarker> markers() { return markers; }

    public static final class Builder {
        private final String world;
        private final double x, z;
        private double scale = 1;
        private boolean terrain = true, distances = true;
        private Float facing;
        private final List<MapMarker> markers = new ArrayList<>();

        private Builder(String world, double x, double z) {
            Objects.requireNonNull(world, "world");
            if (world.isBlank() || world.length() > 64) throw new IllegalArgumentException("invalid world name: " + world);
            if (!Double.isFinite(x) || !Double.isFinite(z)) throw new IllegalArgumentException("map centre must be finite");
            this.world = world;
            this.x = x;
            this.z = z;
        }

        /** Blocks per map pixel, {@link #MIN_SCALE} (zoomed in) to {@link #MAX_SCALE}; default 1. */
        public Builder scale(double blocksPerPixel) {
            if (!(blocksPerPixel >= MIN_SCALE && blocksPerPixel <= MAX_SCALE)) throw new IllegalArgumentException("map scale must be 0.25..4: " + blocksPerPixel);
            this.scale = blocksPerPixel;
            return this;
        }

        /** Terrain seen from above (default on); off draws a dark map with the chunk grid. */
        public Builder terrain(boolean on) { this.terrain = on; return this; }

        /** Distance digits beside the markers (default on). */
        public Builder distances(boolean on) { this.distances = on; return this; }

        /** A white arrow at the centre turned like this yaw (a player's {@code getLocation().getYaw()}). */
        public Builder facing(float yaw) {
            if (!Float.isFinite(yaw)) throw new IllegalArgumentException("yaw must be finite");
            this.facing = yaw;
            return this;
        }

        /** Adds a marker; at most {@link #MAX_MARKERS}. */
        public Builder marker(MapMarker marker) {
            if (markers.size() >= MAX_MARKERS) throw new IllegalArgumentException("a map takes at most " + MAX_MARKERS + " markers");
            markers.add(Objects.requireNonNull(marker, "marker"));
            return this;
        }

        public Builder markers(Iterable<MapMarker> all) { for (MapMarker m : all) marker(m); return this; }

        public MapView build() { return new MapView(this); }
    }
}
