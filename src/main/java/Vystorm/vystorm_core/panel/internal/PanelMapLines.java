package Vystorm.vystorm_core.panel.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The text fallback of a situation map (0.76.0): one entry per marker with its distance from the map's centre and
 * the compass direction, nearest first. Dialog, chest, client mod, web page and screens without map support show
 * these lines instead of the map. Pure. Core-internal.
 */
final class PanelMapLines {
    /** Marker lines before "… and N more". */
    static final int MAX_LINES = 16;
    /** Closer than this (blocks) counts as "here". */
    static final int HERE = 3;

    enum Dir { N, NE, E, SE, S, SW, W, NW }

    /** {@code index}: position of the marker in the view's list. {@code dir} is null when {@link #here}. */
    record Entry(int index, int distance, Dir dir) {
        boolean here() { return dir == null; }
    }

    private PanelMapLines() {}

    /** Entries for markers at {@code xz[i] = {x, z}} seen from {@code (cx, cz)}, nearest first (stable for equal distances). */
    static List<Entry> entries(double cx, double cz, List<double[]> xz) {
        List<Entry> out = new ArrayList<>(xz.size());
        for (int i = 0; i < xz.size(); i++) {
            double dx = xz.get(i)[0] - cx, dz = xz.get(i)[1] - cz;
            int d = (int) Math.round(Math.hypot(dx, dz));
            out.add(new Entry(i, d, d < HERE ? null : direction(dx, dz)));
        }
        out.sort(Comparator.comparingInt(Entry::distance));
        return out;
    }

    /** 8-point compass direction of a world offset; north is -z, east is +x. */
    static Dir direction(double dx, double dz) {
        double angle = Math.toDegrees(Math.atan2(dx, -dz));   // 0 = north, 90 = east
        int octant = (int) Math.floorMod(Math.round(angle / 45.0), 8L);
        return Dir.values()[octant];
    }
}
