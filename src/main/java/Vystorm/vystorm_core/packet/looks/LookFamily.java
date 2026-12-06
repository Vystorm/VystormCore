package Vystorm.vystorm_core.packet.looks;

/** Client-side physics and sound of a reserved state. The server still uses the real carrier. */
public enum LookFamily {
    NOTE_BLOCK(true, false, "Full cube, wood sound, hardness 0.8", "wood"),
    MUSHROOM(true, false, "Full cube, wood sound, hardness 0.2", "wood"),
    LEAVES(true, true, "Leaf cube, grass sound, hardness 0.2", "grass"),
    TRIPWIRE(false, true, "Flat string, no collision, breaks instantly", "none"),
    WAXED_COPPER(true, false, "Copper sound; match the assigned block shape", "copper"),
    /**
     * Full cube with stone sound: the infested stone blocks (9 states), whose real blocks are shown as the identical
     * plain stone block. Client hardness 0.75 (half of stone), so correct the mining speed like for note blocks.
     *
     * @since 0.82.0
     */
    STONE(true, false, "Full cube, stone sound, hardness 0.75 (infested stone)", "stone");

    private final boolean solid, transparent;
    private final String hint, sound;
    LookFamily(boolean solid, boolean transparent, String hint, String sound) {
        this.solid = solid;
        this.transparent = transparent;
        this.hint = hint;
        this.sound = sound;
    }
    public boolean solid() { return solid; }
    public boolean transparent() { return transparent; }
    public String carrierHint() { return hint; }
    /**
     * The sound group the client plays for this family's states when they are dug, walked on or hit: {@code wood},
     * {@code stone}, {@code grass}, {@code copper} or {@code none}. Those sounds are chosen by the client from the state
     * it was sent, so no packet rewrite can change them; pick the family by the sound you want.
     *
     * @since 0.82.0
     */
    public String sound() { return sound; }
}
