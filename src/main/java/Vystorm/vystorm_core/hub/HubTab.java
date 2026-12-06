package Vystorm.vystorm_core.hub;

import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;

/** A server-thread tab provider. Lower order sorts first. */
public record HubTab(String id, Component label, int order, Predicate<Player> visible, HubTabContent content) {
    public HubTab {
        if (!id.matches("[a-z0-9._-]+")) throw new IllegalArgumentException("Invalid local tab id: " + id);
        Objects.requireNonNull(label);
        Objects.requireNonNull(visible);
        Objects.requireNonNull(content);
    }

    /** Resolve the tab label for each viewer. The parameterless label is the local id as plain text. */
    public static HubTab localized(String id, Function<Player, Component> label, int order,
                                   Predicate<Player> visible, HubTabContent content) {
        Component fallback = Component.text(id);
        return new HubTab(id, fallback, order,
                new ViewerPresentation(Objects.requireNonNull(visible), fallback, Objects.requireNonNull(label)), content);
    }

    public Component label(Player player) {
        if (visible instanceof ViewerPresentation presentation && presentation.fallback == label)
            return presentation.label.apply(player);
        return label;
    }

    // Keep the five record components, including their types, for existing record patterns.
    private record ViewerPresentation(Predicate<Player> visible, Component fallback, Function<Player, Component> label)
            implements Predicate<Player> {
        public boolean test(Player player) { return visible.test(player); }
    }
}
