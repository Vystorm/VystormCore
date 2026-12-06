package Vystorm.vystorm_core.packet.internal.looks;

import java.util.*;

/**
 * Pure mapping of a shaped look: every real state (wire id and properties) to the carrier state with the same
 * properties, and optionally to the fallback block's state with the same properties. Sorted real ids for a binary
 * search on the Netty thread (no boxing per cell).
 */
public record ShapeMap(int[] reals, int[] shown, int[] noPack) {
    /**
     * @param real     real wire id to its properties ({@code facing=east,...})
     * @param carrier  carrier properties to {wire id, stand-in wire id}
     * @param fallback fallback properties to wire id, or null (players without the pack see the real block)
     * @throws IllegalArgumentException when a real state has no carrier state with the same properties
     */
    public static ShapeMap of(Map<Integer, String> real, Map<String, int[]> carrier, Map<String, Integer> fallback) {
        int[] reals = real.keySet().stream().mapToInt(Integer::intValue).sorted().toArray();
        int[] shown = new int[reals.length];
        int[] noPack = fallback == null ? null : new int[reals.length];
        for (int i = 0; i < reals.length; i++) {
            String props = real.get(reals[i]);
            int[] c = carrier.get(props);
            if (c == null) throw new IllegalArgumentException("Carrier has no state " + props);
            shown[i] = c[0];
            if (noPack != null) {
                Integer f = fallback.get(props);
                noPack[i] = f == null ? reals[i] : f;
            }
        }
        return new ShapeMap(reals, shown, noPack);
    }

    /** Shown wire id of a real one, or -1 when the real state is not of the mapped block. */
    public int shown(int real, boolean pack) {
        int i = Arrays.binarySearch(reals, real);
        if (i < 0) return -1;
        return pack ? shown[i] : noPack == null ? -1 : noPack[i];
    }

    public ShapeMap withFallback(Map<Integer, String> real, Map<String, Integer> fallback) {
        int[] np = null;
        if (fallback != null) {
            np = new int[reals.length];
            for (int i = 0; i < reals.length; i++) {
                Integer f = fallback.get(real.get(reals[i]));
                np[i] = f == null ? reals[i] : f;
            }
        }
        return new ShapeMap(reals, shown, np);
    }
}
