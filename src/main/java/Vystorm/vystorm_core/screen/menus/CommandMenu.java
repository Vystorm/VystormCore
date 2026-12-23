package Vystorm.vystorm_core.screen.menus;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Material;

/**
 * A Vystorm menu for a plugin that only has commands (since 0.90.0, capability {@code menu-addons}). Register it from
 * the add-on with {@code api.gui().screens().commandMenu(addon, menu, sources)}.
 *
 * <p>{@code plugin} is the target's name in its plugin.yml (the menu exists only while it is enabled),
 * {@code key} the panel id and the prefix of the add-on's texts ({@code cmd.<key>.title}, {@code .desc},
 * {@code .switch}, one per action id), {@code namespace} the prefix the target's commands are registered under
 * ({@code essentials:home}; empty: lines are sent without a prefix, for plugins that register commands under
 * changing names), {@code command} the add-on's own plugin.yml command that opens the menu, {@code category}
 * a {@code MenuCategory} name for Core's main menu ({@code ADMIN}, {@code BUILDING}, {@code CHARACTER}, {@code WORLD}).
 * Every button sends the target's own command AS THE PLAYER; see {@link CommandAction}.
 */
public record CommandMenu(String plugin, String key, String namespace, String command, Material icon, String category,
                   List<CommandAction> actions) {
    public CommandMenu {
        actions = List.copyOf(actions);
        if (!key.matches("[a-z0-9-]{1,24}")) throw new IllegalArgumentException("menu key " + key);
    }

    /** Panel name and lang prefix. */
    String panel() { return "menu-" + key; }

    String configPath() { return "command-menus." + plugin; }

    /** This menu without the buttons that open the plugin's own windows ({@code command-menus.own-windows} off). */
    CommandMenu withoutWindows() {
        return new CommandMenu(plugin, key, namespace, command, icon, category, actions.stream().filter(a -> !a.window()).toList());
    }

    CommandAction action(String id) {
        for (CommandAction action : actions) if (action.id().equals(id)) return action;
        return null;
    }

    /** The buttons this player may see on the player page ({@code admin} false) or the admin page. */
    List<CommandAction> visible(Predicate<String> has, boolean admin) { return visible(has, admin, plugin -> true); }

    /** {@code installed}: whether a companion plugin an action needs is there (see {@link CommandAction#plugin()}). */
    List<CommandAction> visible(Predicate<String> has, boolean admin, Predicate<String> installed) {
        List<CommandAction> result = new ArrayList<>();
        for (CommandAction action : actions) if (action.admin() == admin && action.visible(has, installed)) result.add(action);
        return result;
    }

    boolean anyVisible(Predicate<String> has) { return anyVisible(has, plugin -> true); }

    boolean anyVisible(Predicate<String> has, Predicate<String> installed) {
        for (CommandAction action : actions) if (action.visible(has, installed)) return true;
        return false;
    }

    /** A line {@code wait <ticks>} is no command: the following lines are sent that many ticks later. */
    static final String WAIT = "wait ";

    private static final Pattern OPTIONAL = Pattern.compile("\\[([^\\[\\]]*)]");
    private static final Pattern VALUE = Pattern.compile("\\{([a-z]+)}");

    /**
     * The command lines the action sends, with the namespace in front when {@code namespaced}. Every value is checked
     * against its param; a missing required value, an unknown key or a value that does not pass gives empty, so
     * nothing is sent.
     */
    Optional<List<String>> lines(CommandAction action, Map<String, String> values, boolean namespaced) {
        for (CommandAction.Param param : action.params()) {
            String value = values.get(param.id());
            boolean empty = value == null || value.isBlank();
            if (empty && !param.optional()) return Optional.empty();
            if (!empty && !param.accepts(value.trim())) return Optional.empty();
        }
        List<String> result = new ArrayList<>();
        for (String template : action.lines()) {
            if (template.startsWith(WAIT)) { result.add(template); continue; }
            StringBuilder out = new StringBuilder();
            Matcher optional = OPTIONAL.matcher(template);
            int last = 0;
            while (optional.find()) {
                out.append(template, last, optional.start());
                String part = optional.group(1);
                Matcher inside = VALUE.matcher(part);
                boolean filled = true;
                while (inside.find()) {
                    String v = values.get(inside.group(1));
                    if (v == null || v.isBlank()) filled = false;
                }
                if (filled) out.append(part);
                last = optional.end();
            }
            out.append(template.substring(last));
            Matcher value = VALUE.matcher(out.toString());
            StringBuilder line = new StringBuilder();
            while (value.find()) {
                CommandAction.Param param = action.param(value.group(1));
                if (param == null) return Optional.empty();
                String v = values.get(param.id());
                value.appendReplacement(line, Matcher.quoteReplacement(v == null ? "" : v.trim()));
            }
            value.appendTail(line);
            String text = line.toString().trim().replaceAll(" {2,}", " ");
            String label = text.split(" ", 2)[0];
            if (label.contains(":")) result.add(namespaced ? text : text.substring(label.indexOf(':') + 1));   // own namespace in the line
            else result.add(namespaced && !namespace.isEmpty() ? namespace + ":" + text : text);
        }
        return Optional.of(List.copyOf(result));
    }
}
