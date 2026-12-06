package Vystorm.vystorm_core.display;

/** Uniform scale, yaw in degrees, block and sky light (0..15 or -1 for ambient), and billboard mode. */
public record DisplaySpec(float scale, float yaw, int brightnessOrMinus1, String billboard) {
    public DisplaySpec {
        if (!Float.isFinite(scale) || scale <= 0 || !Float.isFinite(yaw))
            throw new IllegalArgumentException("Expected a positive finite scale and finite yaw");
        if (brightnessOrMinus1 < -1 || brightnessOrMinus1 > 15)
            throw new IllegalArgumentException("Brightness must be -1 or 0..15");
        billboard = billboard.toLowerCase(java.util.Locale.ROOT);
        if (!java.util.Set.of("fixed", "vertical", "horizontal", "center").contains(billboard))
            throw new IllegalArgumentException("Unknown billboard mode: " + billboard);
    }
}
