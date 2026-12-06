package Vystorm.vystorm_core.panel.internal;

import Vystorm.vystorm_core.panel.MapMarker;
import Vystorm.vystorm_core.screen.MapColors;
import java.util.Locale;

/**
 * Pixels of a situation map (0.76.0, capability {@code panel-map}): terrain from above (vanilla shading), or a dark
 * map with the chunk grid, then the markers (shape with a dark outline, distance digits beside them; outside the
 * canvas as an arrow at a {@link #INSET} pixel edge pointing towards them) and the facing arrow at the centre. North
 * is up; pixel {@code (px, py)} shows world block {@code centre + (p + 0.5 - size / 2) * scale}. Pure. Core-internal.
 */
final class PanelMapRaster {
    /** Reads the terrain cache: packed height and base colour of a block, or {@link PanelMapTerrain#UNKNOWN}. */
    @FunctionalInterface
    interface Terrain { int at(int x, int z); }

    static final Terrain NO_TERRAIN = (x, z) -> PanelMapTerrain.UNKNOWN;

    static final byte DARK = colour(0x14171C), BACKGROUND = colour(0x22262E), GRID = colour(0x3A404A);
    static final byte OUTLINE = colour(0x0D0D0D), ARROW = colour(0xFFFFFF), LABEL = colour(0xDCDCDC);
    /** Distance of a clamped marker from the canvas edge (half a shape plus its outline). */
    static final int INSET = 4;
    /** Half size of a marker shape (7 x 7 incl. outline: 3 + 1). */
    static final int R = 3;

    /** Where a marker is drawn: inside at its pixel, or clamped to the edge with the direction {@code (dx, dy)} it points to. */
    record Placed(double x, double y, boolean edge, double dx, double dy) {}

    private PanelMapRaster() {}

    static byte colour(int rgb) { return MapColors.table().nearest(rgb); }

    /** Canvas position (pixel units, not floored) of world point {@code (x, z)}. */
    static double[] pixel(PanelMapSpec spec, int w, int h, double x, double z) {
        return new double[] { w / 2.0 + (x - spec.x()) / spec.scale(), h / 2.0 + (z - spec.z()) / spec.scale() };
    }

    /** World block {x, z} that canvas pixel {@code (px, py)} shows. */
    static int[] world(PanelMapSpec spec, int w, int h, int px, int py) {
        return new int[] { (int) Math.floor(spec.x() + (px + 0.5 - w / 2.0) * spec.scale()),
                (int) Math.floor(spec.z() + (py + 0.5 - h / 2.0) * spec.scale()) };
    }

    /** A canvas point clamped to the inset rectangle along the ray from the centre. */
    static Placed place(double[] p, int w, int h) {
        double lo = INSET, hix = w - 1 - INSET, hiy = h - 1 - INSET;
        if (p[0] >= lo && p[0] <= hix && p[1] >= lo && p[1] <= hiy) return new Placed(p[0], p[1], false, 0, 0);
        double cx = w / 2.0, cy = h / 2.0, dx = p[0] - cx, dy = p[1] - cy;
        double t = Double.MAX_VALUE;
        if (dx > 0) t = Math.min(t, (hix - cx) / dx);
        if (dx < 0) t = Math.min(t, (lo - cx) / dx);
        if (dy > 0) t = Math.min(t, (hiy - cy) / dy);
        if (dy < 0) t = Math.min(t, (lo - cy) / dy);
        double len = Math.hypot(dx, dy);
        return new Placed(cx + t * dx, cy + t * dy, true, dx / len, dy / len);
    }

    /** The canvas ({@code w x h} map colour bytes, row-major) of {@code spec}. */
    static byte[] render(PanelMapSpec spec, int w, int h, Terrain terrain) {
        byte[] out = new byte[w * h];
        if (spec.terrain()) terrain(spec, w, h, terrain, out);
        else grid(spec, w, h, out);
        for (PanelMapSpec.Marker m : spec.markers()) {
            double[] p = pixel(spec, w, h, m.x(), m.z());
            Placed at = place(p, w, h);
            byte c = colour(m.rgb());
            if (at.edge()) edgeArrow(out, w, h, at, c);
            else shape(out, w, h, (int) Math.floor(at.x()), (int) Math.floor(at.y()), m.shape(), c);
            if (spec.distances()) {
                int d = (int) Math.round(Math.hypot(m.x() - spec.x(), m.z() - spec.z()));
                tag(out, w, h, (int) Math.floor(at.x()), (int) Math.floor(at.y()), distanceTag(d));
            }
        }
        if (spec.facing() != null) facing(out, w, h, spec.facing());
        return out;
    }

    // ------------------------------------------------------------------ background

    private static void terrain(PanelMapSpec spec, int w, int h, Terrain terrain, byte[] out) {
        int step = Math.max(1, (int) Math.ceil(spec.scale()));
        for (int py = 0; py < h; py++) {
            for (int px = 0; px < w; px++) {
                int[] b = world(spec, w, h, px, py);
                int v = terrain.at(b[0], b[1]);
                int base = v == PanelMapTerrain.UNKNOWN ? 0 : PanelMapTerrain.base(v);
                if (base <= 0 || base > 61) { out[py * w + px] = DARK; continue; }
                int n = terrain.at(b[0], b[1] - step);
                int shade = 1;
                if (n != PanelMapTerrain.UNKNOWN) {
                    int hv = PanelMapTerrain.height(v), hn = PanelMapTerrain.height(n);
                    shade = hv > hn ? 2 : hv < hn ? 0 : 1;
                }
                out[py * w + px] = (byte) (base * 4 + shade);
            }
        }
    }

    private static void grid(PanelMapSpec spec, int w, int h, byte[] out) {
        for (int py = 0; py < h; py++) {
            for (int px = 0; px < w; px++) {
                int[] b = world(spec, w, h, px, py);
                boolean line = false;
                if (px > 0) line = Math.floorDiv(b[0], 16) != Math.floorDiv(world(spec, w, h, px - 1, py)[0], 16);
                if (!line && py > 0) line = Math.floorDiv(b[1], 16) != Math.floorDiv(world(spec, w, h, px, py - 1)[1], 16);
                out[py * w + px] = line ? GRID : BACKGROUND;
            }
        }
    }

    // ------------------------------------------------------------------ markers

    static boolean inside(MapMarker.Shape shape, int dx, int dy) {
        int ax = Math.abs(dx), ay = Math.abs(dy);
        return switch (shape) {
            case DOT -> dx * dx + dy * dy <= 6;
            case SQUARE -> ax <= 2 && ay <= 2;
            case DIAMOND -> ax + ay <= 3;
            case CROSS -> ax <= 3 && ay <= 3 && Math.abs(ax - ay) <= 0 || ax <= 1 && ay <= 1 && ax == ay;
        };
    }

    private static void shape(byte[] out, int w, int h, int x, int y, MapMarker.Shape shape, byte c) {
        for (int dy = -R - 1; dy <= R + 1; dy++) {
            for (int dx = -R - 1; dx <= R + 1; dx++) {
                int px = x + dx, py = y + dy;
                if (px < 0 || py < 0 || px >= w || py >= h) continue;
                if (inside(shape, dx, dy)) out[py * w + px] = c;
                else if (inside(shape, dx - 1, dy) || inside(shape, dx + 1, dy) || inside(shape, dx, dy - 1) || inside(shape, dx, dy + 1))
                    out[py * w + px] = OUTLINE;
            }
        }
    }

    /** A small arrow at a clamped marker, pointing along {@code (dx, dy)}. */
    private static void edgeArrow(byte[] out, int w, int h, Placed at, byte c) {
        double ux = at.dx(), uy = at.dy(), qx = -uy, qy = ux;
        double[] tip = { at.x() + 3 * ux, at.y() + 3 * uy };
        double[] l = { at.x() - 3 * ux + 3 * qx, at.y() - 3 * uy + 3 * qy };
        double[] r = { at.x() - 3 * ux - 3 * qx, at.y() - 3 * uy - 3 * qy };
        fill(out, w, h, c, new double[][][] { { tip, l, r } });
    }

    /** The white facing arrow at the centre; Minecraft yaw: 0 south, 90 west, 180 north, -90 east. */
    private static void facing(byte[] out, int w, int h, float yaw) {
        double rad = Math.toRadians(yaw);
        double ux = -Math.sin(rad), uy = Math.cos(rad), qx = -uy, qy = ux;
        double cx = w / 2.0, cy = h / 2.0;
        double[] tip = { cx + 5 * ux, cy + 5 * uy };
        double[] l = { cx - 3 * ux + 3.5 * qx, cy - 3 * uy + 3.5 * qy };
        double[] r = { cx - 3 * ux - 3.5 * qx, cy - 3 * uy - 3.5 * qy };
        double[] notch = { cx - 0.5 * ux, cy - 0.5 * uy };
        fill(out, w, h, ARROW, new double[][][] { { tip, l, notch }, { tip, notch, r } });
    }

    /** Fills the pixels whose centre lies in any triangle with {@code c}, and their 4-neighbours outside with the outline. */
    private static void fill(byte[] out, int w, int h, byte c, double[][][] triangles) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (double[][] t : triangles) for (double[] p : t) { minX = Math.min(minX, p[0]); minY = Math.min(minY, p[1]); maxX = Math.max(maxX, p[0]); maxY = Math.max(maxY, p[1]); }
        int x0 = (int) Math.floor(minX) - 1, y0 = (int) Math.floor(minY) - 1, x1 = (int) Math.ceil(maxX) + 1, y1 = (int) Math.ceil(maxY) + 1;
        int bw = x1 - x0 + 1, bh = y1 - y0 + 1;
        boolean[] in = new boolean[bw * bh];
        for (int y = y0; y <= y1; y++)
            for (int x = x0; x <= x1; x++)
                for (double[][] t : triangles) if (inTriangle(x + 0.5, y + 0.5, t[0], t[1], t[2])) { in[(y - y0) * bw + (x - x0)] = true; break; }
        for (int y = y0; y <= y1; y++) {
            for (int x = x0; x <= x1; x++) {
                if (x < 0 || y < 0 || x >= w || y >= h) continue;
                int i = (y - y0) * bw + (x - x0);
                if (in[i]) { out[y * w + x] = c; continue; }
                boolean edge = (x > x0 && in[i - 1]) || (x < x1 && in[i + 1]) || (y > y0 && in[i - bw]) || (y < y1 && in[i + bw]);
                if (edge) out[y * w + x] = OUTLINE;
            }
        }
    }

    private static boolean inTriangle(double px, double py, double[] a, double[] b, double[] c) {
        double d1 = cross(px, py, a, b), d2 = cross(px, py, b, c), d3 = cross(px, py, c, a);
        boolean neg = d1 < 0 || d2 < 0 || d3 < 0, pos = d1 > 0 || d2 > 0 || d3 > 0;
        return !(neg && pos);
    }

    private static double cross(double px, double py, double[] a, double[] b) {
        return (px - b[0]) * (a[1] - b[1]) - (a[0] - b[0]) * (py - b[1]);
    }

    // ------------------------------------------------------------------ distance digits

    /** "30m", "1.5k" (from 1000 blocks), "12k" (from 10 000). */
    static String distanceTag(int blocks) {
        if (blocks < 1000) return blocks + "m";
        if (blocks < 10_000) return String.format(Locale.ROOT, "%.1fk", blocks / 1000.0);
        return Math.round(blocks / 1000.0) + "k";
    }

    /** 3 x 5 glyphs, rows top to bottom, bit 2 = left column. */
    private static int[] glyph(char ch) {
        return switch (ch) {
            case '0' -> new int[] { 7, 5, 5, 5, 7 };
            case '1' -> new int[] { 2, 6, 2, 2, 7 };
            case '2' -> new int[] { 7, 1, 7, 4, 7 };
            case '3' -> new int[] { 7, 1, 7, 1, 7 };
            case '4' -> new int[] { 5, 5, 7, 1, 1 };
            case '5' -> new int[] { 7, 4, 7, 1, 7 };
            case '6' -> new int[] { 7, 4, 7, 5, 7 };
            case '7' -> new int[] { 7, 1, 1, 1, 1 };
            case '8' -> new int[] { 7, 5, 7, 5, 7 };
            case '9' -> new int[] { 7, 5, 7, 1, 7 };
            case 'm' -> new int[] { 0, 6, 7, 5, 5 };
            case 'k' -> new int[] { 4, 5, 6, 5, 5 };
            case '.' -> new int[] { 0, 0, 0, 0, 2 };
            default -> new int[] { 0, 0, 0, 0, 0 };
        };
    }

    /** Draws {@code text} on a dark box right of the marker at {@code (x, y)}, or left of it when that runs off the canvas. */
    private static void tag(byte[] out, int w, int h, int x, int y, String text) {
        int tw = text.length() * 4 - 1;
        int left = x + R + 2;
        if (left + tw + 1 >= w) left = x - R - 2 - tw;
        int top = Math.max(1, Math.min(h - 6, y - 2));
        if (left < 1) left = 1;
        for (int yy = top - 1; yy <= top + 5; yy++)
            for (int xx = left - 1; xx <= left + tw; xx++)
                if (xx >= 0 && yy >= 0 && xx < w && yy < h) out[yy * w + xx] = OUTLINE;
        for (int i = 0; i < text.length(); i++) {
            int[] g = glyph(text.charAt(i));
            for (int row = 0; row < 5; row++)
                for (int col = 0; col < 3; col++)
                    if ((g[row] >> (2 - col) & 1) != 0) {
                        int xx = left + i * 4 + col, yy = top + row;
                        if (xx >= 0 && yy >= 0 && xx < w && yy < h) out[yy * w + xx] = LABEL;
                    }
        }
    }
}
