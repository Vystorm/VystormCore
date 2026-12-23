package Vystorm.vystorm_core.screen.menus;

import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;
import org.bukkit.Material;

/**
 * One button of a command menu: the plugin's own command lines it sends AS THE PLAYER (so the plugin's permission
 * checks apply), the values it asks for first, and the permissions that make it visible (any of them; empty = always).
 *
 * <p>Lines are templates: {@code {param}} is replaced by the checked value, {@code [u:{user}]} is an optional part that
 * is left out when the optional value is empty. Lines never start with a slash; the menu adds the plugin's namespace
 * unless the line names its own ({@code essentialsspawn:spawn}).
 */
public record CommandAction(String id, Material icon, boolean admin, List<String> permissions, List<String> lines,
                     List<Param> params, boolean confirm, String plugin, boolean window) {
    public CommandAction {
        permissions = List.copyOf(permissions);
        lines = List.copyOf(lines);
        params = List.copyOf(params);
        if (!id.matches("[a-z0-9-]{1,24}")) throw new IllegalArgumentException("action id " + id);
    }

    /** An action of the menu's own plugin. */
    public CommandAction(String id, Material icon, boolean admin, List<String> permissions, List<String> lines, List<Param> params, boolean confirm) {
        this(id, icon, admin, permissions, lines, params, confirm, "", false);
    }

    /** An action that needs a companion plugin (see {@link #visible(Predicate, Predicate)}). */
    public CommandAction(String id, Material icon, boolean admin, List<String> permissions, List<String> lines, List<Param> params, boolean confirm, String plugin) {
        this(id, icon, admin, permissions, lines, params, confirm, plugin, false);
    }

    /**
     * A node ending in {@code .**} means "any permission below this prefix" ({@code libsdisguises.disguise.**}: the
     * player may disguise as at least one type); the menu service resolves it against the player's granted nodes.
     */
    public static final String ANY_BELOW = ".**";

    /** A player button: one permission, one line. */
    public static CommandAction use(String id, Material icon, String permission, String line, Param... params) {
        return new CommandAction(id, icon, false, List.of(permission), List.of(line), List.of(params), false);
    }

    /** An admin-page button: any of {@code permissions}, one line. */
    public static CommandAction admin(String id, Material icon, List<String> permissions, String line, Param... params) {
        return new CommandAction(id, icon, true, permissions, List.of(line), List.of(params), false);
    }

    /** A player command the plugin gives everyone (no permission node of its own). */
    public static CommandAction free(String id, Material icon, String line, Param... params) {
        return new CommandAction(id, icon, false, List.of(), List.of(line), List.of(params), false);
    }

    /**
     * A button that opens the plugin's OWN window: it runs the plugin's GUI command as the player, shown only with that
     * command's permission (none listed = the plugin gives it to everyone). The window then goes through the chest
     * bridges like any menu of that plugin. Hidden while the add-on's {@code own-windows} is off.
     */
    public static CommandAction window(String id, Material icon, boolean admin, List<String> permissions, String line) {
        return new CommandAction(id, icon, admin, permissions, List.of(line), List.of(), false, "", true);
    }

    /** The same button, asking for a confirmation first (delete, roll back, regenerate ...). */
    public static CommandAction confirmed(CommandAction action) {
        return new CommandAction(action.id(), action.icon(), action.admin(), action.permissions(), action.lines(), action.params(), true, action.plugin(), action.window());
    }

    /**
     * {@code window}: the button opens the plugin's OWN window (CMI kits, PlotSquared jukebox ...) by running its GUI
     * command as the player; that chest then goes through the chest bridge. Hidden when {@code command-menus.own-windows}
     * is off.
     *
     * <p>{@code plugin}: a companion plugin this action needs besides the menu's plugin (EssentialsSpawn has /spawn), empty
     * for none. Such an action's lines name the companion's namespace themselves ({@code essentialsspawn:spawn}).
     */
    boolean visible(Predicate<String> has, Predicate<String> installed) {
        return (plugin.isEmpty() || installed.test(plugin)) && visible(has);
    }

    /** True when the player may see this button: no permission listed, or the player has one of them. */
    boolean visible(Predicate<String> has) {
        if (permissions.isEmpty()) return true;
        for (String node : permissions) if (has.test(node)) return true;
        return false;
    }

    Param param(String id) {
        for (Param param : params) if (param.id().equals(id)) return param;
        return null;
    }

    /**
     * What the action asks for. NAME, PLAYER and NODE are typed (checked against a strict pattern), CHOICE has fixed
     * options, LIST takes its options from a live source (homes, warps, regions ...) and falls back to typing a NAME
     * when the source is not available.
     */
    public record Param(String id, Kind kind, List<String> options, String source, boolean optional, String entryPermission) {
        public enum Kind { NAME, PLAYER, NODE, CHOICE, LIST }

        public Param {
            options = List.copyOf(options);
            if (!id.matches("[a-z]{1,16}")) throw new IllegalArgumentException("param id " + id);
        }

        public static Param name(String id) { return new Param(id, Kind.NAME, List.of(), "", false, ""); }
        public static Param player(String id) { return new Param(id, Kind.PLAYER, List.of(), "", false, ""); }
        public static Param optionalPlayer(String id) { return new Param(id, Kind.PLAYER, List.of(), "", true, ""); }
        public static Param node(String id) { return new Param(id, Kind.NODE, List.of(), "", false, ""); }
        public static Param choice(String id, String... options) { return new Param(id, Kind.CHOICE, List.of(options), "", false, ""); }
        public static Param list(String id, String source) { return new Param(id, Kind.LIST, List.of(), source, false, ""); }
        /** A list whose entries each need a permission, e.g. {@code essentials.kits.{value}}. */
        /**
         * {@code entryPermission}: one or more templates separated by {@code |} (any of them lets the entry show), e.g.
         * {@code libsdisguises.disguise.{value}|libsdisguises.disguise.*}.
         */
        public static Param list(String id, String source, String entryPermission) { return new Param(id, Kind.LIST, List.of(), source, false, entryPermission); }

        /** The lang key of the option label for CHOICE params. */
        String optionKey(String option) { return "cmd.option." + option.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", ""); }

        /** Typed values (and list values from a source, which also end up in a command line) must match this. */
        boolean accepts(String value) {
            if (value == null) return false;
            return switch (kind) {
                case CHOICE -> options.contains(value);
                case PLAYER -> value.matches("[.*]?[A-Za-z0-9_]{1,16}");
                case NODE -> value.matches("[A-Za-z0-9_.*\\-]{1,128}");
                case NAME, LIST -> value.matches("[A-Za-z0-9_.\\-]{1,48}");
            };
        }
    }
}
