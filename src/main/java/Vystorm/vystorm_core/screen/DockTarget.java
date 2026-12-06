package Vystorm.vystorm_core.screen;

/**
 * The target view at the top left of the HUD (since 0.82.0): a head or stand-in figure, the name, health and armour of
 * what the player fights or looks at. Fed by plugins such as Vystorm Mobs through {@link Dock#target}.
 *
 * @param name      shown name (plain text)
 * @param icon      a {@code Player}/{@code OfflinePlayer} (head), an {@code EntityType} (spawn egg as stand-in figure) or a
 *                  {@code Material}; null for none
 * @param health    current health
 * @param maxHealth maximum health (bar scale)
 * @param armor     armour points (0 hides the armour row)
 * @param nameColour colour of the name (bosses gold, elites purple ...)
 */
public record DockTarget(String name, Object icon, double health, double maxHealth, double armor, DockColor nameColour) {
    public DockTarget {
        name = name == null ? "" : name;
        maxHealth = Double.isNaN(maxHealth) || maxHealth <= 0 ? 1 : maxHealth;
        health = Double.isNaN(health) ? 0 : Math.max(0, Math.min(maxHealth, health));
        armor = Double.isNaN(armor) ? 0 : Math.max(0, armor);
        nameColour = nameColour == null ? DockColor.TEXT : nameColour;
    }

    public static DockTarget of(String name, Object icon, double health, double maxHealth, double armor) {
        return new DockTarget(name, icon, health, maxHealth, armor, DockColor.TEXT);
    }

    public DockTarget colour(DockColor colour) { return new DockTarget(name, icon, health, maxHealth, armor, colour); }
}
