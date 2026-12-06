package Vystorm.vystorm_core.panel.internal;

import Vystorm.vystorm_core.panel.MapMarker;
import Vystorm.vystorm_core.panel.MapView;
import Vystorm.vystorm_core.screen.ScreenWidget;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A situation map as the written panel document carries it (0.76.0, capability {@code panel-map}): the screen-only
 * field {@code map} of a {@code text} element whose {@code look} is {@code map}. Plain data only (no labels: those
 * are the element's fallback lines), so the layout and the runtime read it back without the plugin's objects. Pure.
 * Core-internal.
 */
record PanelMapSpec(String world, double x, double z, double scale, boolean terrain, Float facing, boolean distances, int cols, int rows,
                    List<Marker> markers) {
    static final int MAX_TILES = 3;

    record Marker(double x, double z, MapMarker.Shape shape, int rgb) {}

    PanelMapSpec { markers = List.copyOf(markers); }

    static PanelMapSpec of(MapView view, int cols, int rows) {
        List<Marker> out = new ArrayList<>(view.markers().size());
        for (MapMarker m : view.markers()) out.add(new Marker(m.x(), m.z(), m.shape(), m.rgb()));
        return new PanelMapSpec(view.world(), view.x(), view.z(), view.scale(), view.terrain(), view.facing(), view.distances(), cols, rows, out);
    }

    /**
     * The screen widget id of the map element {@code elementId}: stable across renders so pixels can be compared, and
     * new when the tile count changes (the runtime keeps a widget's pixels by id, sized for its grid).
     */
    static String widgetId(String elementId, ScreenWidget.MapGrid grid) { return "map:" + elementId + "@" + grid.columns() + "x" + grid.rows(); }

    ScreenWidget.MapGrid grid() { return new ScreenWidget.MapGrid(cols, rows); }

    JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("world", world);
        o.addProperty("x", x);
        o.addProperty("z", z);
        o.addProperty("scale", scale);
        o.addProperty("terrain", terrain);
        if (facing != null) o.addProperty("facing", facing);
        o.addProperty("distances", distances);
        o.addProperty("cols", cols);
        o.addProperty("rows", rows);
        JsonArray a = new JsonArray();
        for (Marker m : markers) {
            JsonObject k = new JsonObject();
            k.addProperty("x", m.x());
            k.addProperty("z", m.z());
            k.addProperty("shape", m.shape().name().toLowerCase(Locale.ROOT));
            k.addProperty("rgb", m.rgb());
            a.add(k);
        }
        o.add("markers", a);
        return o;
    }

    /** The spec of a written {@code map} field, or null when it is missing or not one Core wrote. */
    static PanelMapSpec fromJson(JsonElement e) {
        if (!(e instanceof JsonObject o)) return null;
        try {
            String world = o.get("world").getAsString();
            double x = finite(o, "x"), z = finite(o, "z"), scale = finite(o, "scale");
            if (scale < MapView.MIN_SCALE || scale > MapView.MAX_SCALE) return null;
            int cols = o.get("cols").getAsInt(), rows = o.get("rows").getAsInt();
            if (cols < 1 || rows < 1 || cols > MAX_TILES || rows > MAX_TILES) return null;
            Float facing = o.get("facing") instanceof JsonPrimitive p && p.isNumber() ? p.getAsFloat() : null;
            List<Marker> markers = new ArrayList<>();
            if (o.get("markers") instanceof JsonArray a) {
                if (a.size() > MapView.MAX_MARKERS) return null;
                for (JsonElement m : a) {
                    JsonObject k = m.getAsJsonObject();
                    markers.add(new Marker(finite(k, "x"), finite(k, "z"),
                            MapMarker.Shape.valueOf(k.get("shape").getAsString().toUpperCase(Locale.ROOT)), k.get("rgb").getAsInt() & 0xFFFFFF));
                }
            }
            return new PanelMapSpec(world, x, z, scale, flag(o, "terrain", true), facing, flag(o, "distances", true), cols, rows, markers);
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    private static double finite(JsonObject o, String f) {
        double v = o.get(f).getAsDouble();
        if (!Double.isFinite(v)) throw new IllegalArgumentException(f);
        return v;
    }

    private static boolean flag(JsonObject o, String f, boolean fallback) {
        return o.get(f) instanceof JsonPrimitive p && p.isBoolean() ? p.getAsBoolean() : fallback;
    }
}
