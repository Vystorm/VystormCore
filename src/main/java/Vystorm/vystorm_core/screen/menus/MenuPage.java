package Vystorm.vystorm_core.screen.menus;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * What one page (player or admin) of a command menu shows for one player, before it becomes a screen or a chest.
 * Pure: permissions and live options come in as functions, so tests can check exactly which buttons a player gets.
 *
 * <ul>
 *   <li>{@link Quick}: one click sends the command (no values, or one player picked from Core's player picker);</li>
 *   <li>{@link Entries}: one LIST param with live options, one button per option (home, warp, world ...);</li>
 *   <li>{@link Form}: several values; CHOICE and available LIST params are choices, the rest are typed.</li>
 * </ul>
 */
record MenuPage(CommandMenu menu, boolean admin, List<Block> blocks) {
    /** Up to this many options are shown as buttons; more become one searchable choice. */
    static final int MAX_BUTTONS = 24;

    sealed interface Block permits Quick, Entries, Form { CommandAction action(); }
    record Quick(CommandAction action, boolean pickPlayer) implements Block {}
    record Entries(CommandAction action, List<String> values) implements Block {}
    /** {@code options}: per param, the options to choose from, or empty when the value is typed. */
    record Form(CommandAction action, Map<String, Optional<List<String>>> options) implements Block {}

    static MenuPage of(CommandMenu menu, boolean admin, Predicate<String> has, Sources sources, org.bukkit.entity.Player player) {
        return of(menu, admin, has, plugin -> true, sources, player);
    }

    static MenuPage of(CommandMenu menu, boolean admin, Predicate<String> has, Predicate<String> installed, Sources sources, org.bukkit.entity.Player player) {
        List<Block> blocks = new ArrayList<>();
        for (CommandAction action : menu.visible(has, admin, installed)) {
            List<CommandAction.Param> params = action.params();
            if (params.isEmpty()) { blocks.add(new Quick(action, false)); continue; }
            // a dangerous action with one player (delete all claims of ...) stays a form: the picker sends at once, the
            // form asks the confirmation first
            if (params.size() == 1 && params.get(0).kind() == CommandAction.Param.Kind.PLAYER && !params.get(0).optional() && !action.confirm()) {
                blocks.add(new Quick(action, true));
                continue;
            }
            Map<String, Optional<List<String>>> options = new LinkedHashMap<>();
            for (CommandAction.Param param : params) options.put(param.id(), options(param, has, sources, player));
            if (params.size() == 1 && params.get(0).kind() == CommandAction.Param.Kind.LIST) {
                Optional<List<String>> values = options.get(params.get(0).id());
                if (values.isPresent() && !values.get().isEmpty() && values.get().size() <= MAX_BUTTONS) {
                    blocks.add(new Entries(action, values.get()));
                    continue;
                }
            }
            blocks.add(new Form(action, options));
        }
        return new MenuPage(menu, admin, List.copyOf(blocks));
    }

    /**
     * True when a field label only repeats the label of its section or chest title ("Home" over "Home"): then only one
     * of them is shown. Compared without case, spaces and punctuation.
     */
    static boolean repeats(String title, String label) {
        if (title == null || label == null) return false;
        String a = title.replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(java.util.Locale.ROOT);
        String b = label.replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(java.util.Locale.ROOT);
        return !a.isEmpty() && a.equals(b);
    }

    /**
     * The options of a param: CHOICE its fixed options; LIST the live values that pass the param's pattern and, if
     * set, its entry permission (an empty list when the source has none); empty Optional = typed.
     */
    static Optional<List<String>> options(CommandAction.Param param, Predicate<String> has, Sources sources, org.bukkit.entity.Player player) {
        return switch (param.kind()) {
            case CHOICE -> Optional.of(param.options());
            case LIST -> sources.values(param.source(), player).map(values -> {
                List<String> allowed = new ArrayList<>();
                for (String value : values) {
                    if (!param.accepts(value)) continue;
                    if (!param.entryPermission().isEmpty() && !entryAllowed(param.entryPermission(), value, has)) continue;
                    allowed.add(value);
                }
                return List.copyOf(allowed);
            });
            default -> Optional.empty();
        };
    }

    /** Any of the {@code |}-separated entry permission templates, with {@code {value}} as the lower-case value. */
    static boolean entryAllowed(String templates, String value, Predicate<String> has) {
        for (String template : templates.split("\\|"))
            if (has.test(template.replace("{value}", value.toLowerCase(java.util.Locale.ROOT)))) return true;
        return false;
    }
}
