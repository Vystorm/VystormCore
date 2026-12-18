package Vystorm.vystorm_core._uiMethods.settings;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * The guided first-run setup a plugin ships as {@code setup.yml} in its jar. Parsed with plain SnakeYAML because targets
 * such as {@code config.yml:cold.damage} contain dots, which Bukkit would turn into nested keys. Every target is checked
 * against the jar defaults; a running server leaves out single invalid questions (see {@link #parse(String, Function,
 * Predicate, java.util.function.Consumer)}), plugin tests parse strictly. @since 0.54.0
 */
public record SetupDefinition(Map<String, String> intro, List<Question> questions, Gameplay gameplay, Map<String, String> title) {
    public static final String FILE = "setup.yml";
    /** Choices every plugin with gameplay groups understands, besides its own presets. @since 0.84.0 */
    public static final String ALL = "all", RECOMMENDED = "recommended", NONE = "none";
    private static final Set<String> RESERVED = Set.of(ALL, RECOMMENDED, NONE, "choose");

    /** A setup without a {@code gameplay} section (the form before 0.84.0). */
    public SetupDefinition(Map<String, String> intro, List<Question> questions) { this(intro, questions, Gameplay.NONE); }
    /** A setup without its own {@code title}: dialogs name the plugin by its prettified plugin.yml name. @since 0.84.0 */
    public SetupDefinition(Map<String, String> intro, List<Question> questions, Gameplay gameplay) { this(intro, questions, gameplay, Map.of()); }

    /**
     * The name dialogs and messages show for the plugin: the optional {@code title} of setup.yml in the viewer's
     * language, else the plugin.yml name made readable ({@code VystormRails} → {@code Vystorm Rails}). @since 0.84.0
     */
    public String displayName(String pluginName, String language) {
        return title.isEmpty() ? prettyName(pluginName) : text(title, language);
    }
    /** {@code VystormRails} → {@code Vystorm Rails}, {@code vystorm-rails} → {@code Vystorm Rails}, {@code XPVaultEconomy} → {@code XP Vault Economy}. @since 0.84.0 */
    public static String prettyName(String name) {
        if (name == null || name.isBlank()) return "";
        String spaced = name.strip().replace('_', ' ').replace('-', ' ')
                .replaceAll("(?<=[a-z0-9])(?=[A-Z])", " ").replaceAll("(?<=[A-Z])(?=[A-Z][a-z])", " ");
        StringBuilder out = new StringBuilder();
        for (String word : spaced.trim().split("\\s+")) {
            if (!out.isEmpty()) out.append(' ');
            out.append(Character.toUpperCase(word.charAt(0))).append(word, 1, word.length());
        }
        return out.toString();
    }

    /**
     * The questions still worth asking once the Features step chose the groups in {@code on} (0.84.0): a question is
     * left out when every value it sets belongs to a gameplay group that is OFF (switch or inert value), or when it is
     * a plain on/off of one switch whose group is ON (the Features step already answered it). Questions that set any
     * other value stay.
     */
    public List<Question> questionsFor(Set<String> on) {
        if (!gameplay.declared() || on == null) return questions;
        return questions.stream().filter(q -> !answeredBy(q, on)).toList();
    }
    /** This setup with only {@link #questionsFor} as its questions. @since 0.84.0 */
    public SetupDefinition forFeatures(Set<String> on) {
        List<Question> kept = questionsFor(on);
        return kept.size() == questions.size() ? this : new SetupDefinition(intro, kept, gameplay, title);
    }
    private boolean answeredBy(Question q, Set<String> on) {
        Set<Target> targets = new java.util.LinkedHashSet<>();
        if (q.type() == Type.CHOICE) for (Option o : q.options()) targets.addAll(o.set().keySet());
        else if (q.target() != null) targets.add(q.target());
        if (targets.isEmpty()) return false;
        boolean allOff = true;
        for (Target t : targets) {
            Group g = gameplay.groupOf(t);
            if (g == null || on.contains(g.id())) { allOff = false; break; }
        }
        if (allOff) return true;
        if (q.type() != Type.CHOICE || targets.size() != 1) return false;
        Target only = targets.iterator().next();
        Group g = gameplay.groupOf(only);
        return g != null && on.contains(g.id()) && g.switches().contains(only)
                && q.options().stream().allMatch(o -> o.set().get(only) instanceof Boolean);
    }

    /**
     * One wizard toggle of the {@code gameplay} section: boolean switches that are {@code false} while the group is off,
     * and non-boolean "inert" values that make the part inactive. Switched on, every target gets its jar default.
     * @since 0.84.0
     */
    public record Group(String id, Map<String, String> label, Map<String, String> description, boolean recommended,
                        List<Target> switches, Map<Target, Object> inert, boolean world) {
        /** A group that does not change world generation. */
        public Group(String id, Map<String, String> label, Map<String, String> description, boolean recommended,
                     List<Target> switches, Map<Target, Object> inert) { this(id, label, description, recommended, switches, inert, false); }
    }
    /** A plugin preset: the groups that are on, every other group off. @since 0.84.0 */
    public record Preset(String id, Map<String, String> label, List<String> groups) {}

    /**
     * The gameplay features of a plugin ({@code setup.yml} section {@code gameplay}): they start switched off on a fresh
     * install until the admin chooses them in the setup. {@code inert} at the top level is restored when any group is on.
     * @since 0.84.0
     */
    public record Gameplay(List<Group> groups, Map<Target, Object> inert, List<Preset> presets) {
        public static final Gameplay NONE = new Gameplay(List.of(), Map.of(), List.of());
        /** Whether the plugin declares anything to switch off. */
        public boolean declared() { return !groups.isEmpty(); }
        /** Every gameplay switch, in declaration order. */
        public Set<Target> switches() {
            Set<Target> out = new java.util.LinkedHashSet<>();
            for (Group g : groups) out.addAll(g.switches());
            return out;
        }
        public Group group(String id) { return groups.stream().filter(g -> g.id().equals(id)).findFirst().orElse(null); }
        /** The group a target belongs to (as switch or inert value), null for other values. @since 0.84.0 */
        public Group groupOf(Target target) {
            for (Group g : groups) if (g.switches().contains(target) || g.inert().containsKey(target)) return g;
            return null;
        }
        /** Whether any group changes world generation ({@code world: true}): only then the setup mentions new chunks. @since 0.84.0 */
        public boolean changesWorld() { return groups.stream().anyMatch(Group::world); }
        public Preset preset(String id) { return presets.stream().filter(p -> p.id().equals(id)).findFirst().orElse(null); }
        /** The values of a fresh install: every switch false and every inert value set. */
        public Map<Target, Object> inertValues() { return values(Set.of(), t -> null); }
        /**
         * The values for the given groups being on: switches and inert targets of an ON group get their jar default
         * ({@code defaults}), those of an OFF group {@code false} / their inert value. Top-level inert values are
         * restored when at least one group is on.
         */
        public Map<Target, Object> values(Set<String> on, Function<Target, Object> defaults) {
            Map<Target, Object> out = new LinkedHashMap<>();
            for (Group g : groups) {
                boolean enabled = on.contains(g.id());
                for (Target t : g.switches()) out.put(t, enabled ? defaults.apply(t) : Boolean.FALSE);
                for (var e : g.inert().entrySet()) out.put(e.getKey(), enabled ? defaults.apply(e.getKey()) : e.getValue());
            }
            boolean any = groups.stream().anyMatch(g -> on.contains(g.id()));
            for (var e : inert.entrySet()) out.put(e.getKey(), any ? defaults.apply(e.getKey()) : e.getValue());
            out.values().removeIf(java.util.Objects::isNull);
            return out;
        }
        /** The groups that are on for a choice ({@code all}, {@code recommended}, {@code none} or a preset id); null if unknown. */
        public Set<String> groupsOf(String choice) {
            if (choice == null) return null;
            String id = choice.toLowerCase(Locale.ROOT);
            Set<String> out = new java.util.LinkedHashSet<>();
            switch (id) {
                case ALL -> groups.forEach(g -> out.add(g.id()));
                case RECOMMENDED -> groups.stream().filter(Group::recommended).forEach(g -> out.add(g.id()));
                case SetupDefinition.NONE -> {}
                default -> {
                    Preset p = preset(id);
                    if (p == null) return null;
                    out.addAll(p.groups());
                }
            }
            return out;
        }
    }

    /**
     * Every value a console choice ({@code all} / {@code recommended} / {@code none} / preset id) writes: the gameplay
     * values and, for {@code recommended}, the recommended answers of the questions (they win). Null if the choice is
     * unknown for this plugin. @since 0.84.0
     */
    public Map<Target, Object> choice(String choice, Function<Target, Object> defaults) {
        Set<String> on = gameplay.groupsOf(choice);
        if (on == null) return null;
        Map<Target, Object> out = new LinkedHashMap<>(gameplay.values(on, defaults));
        // only questions the chosen groups leave open: a recommended "on" must not switch on a group that stays off
        if (RECOMMENDED.equalsIgnoreCase(choice)) out.putAll(forFeatures(on).recommended());
        return out;
    }

    /**
     * Parses {@code setup.yml} of a resources folder against the default files next to it (for plugin unit tests:
     * {@code SetupDefinition.fromResources(Path.of("src/main/resources"))}). @since 0.84.0
     */
    public static SetupDefinition fromResources(java.nio.file.Path resources) throws Invalid {
        String text;
        try { text = java.nio.file.Files.readString(resources.resolve(FILE)); }
        catch (java.io.IOException e) { throw new Invalid("setup.yml not readable: " + e.getMessage()); }
        Map<String, org.bukkit.configuration.file.YamlConfiguration> files = new java.util.HashMap<>();
        return parse(text, target -> {
            var yaml = files.computeIfAbsent(target.file(), name -> {
                java.nio.file.Path file = resources.resolve(name);
                if (!java.nio.file.Files.isRegularFile(file)) return null;
                return org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file.toFile());
            });
            return yaml == null || yaml.isConfigurationSection(target.path()) ? null : yaml.get(target.path());
        }, ConfigEditorService::secret);
    }
    public enum Type { CHOICE, NUMBER, TEXT }
    public record Target(String file, String path) {
        @Override public String toString() { return file + ":" + path; }
    }
    public record Option(String id, Map<String, String> label, Map<Target, Object> set) {}
    public record Question(String id, Map<String, String> text, Type type, String recommended, List<Option> options,
                           Target target, boolean whole, double min, double max) {
        public Option option(String id) { return options.stream().filter(o -> o.id().equals(id)).findFirst().orElse(null); }
        /** The value of a typed number answer, {@code null} if it is not valid for this question. */
        public Number number(String raw) {
            double value;
            try { value = Double.parseDouble(raw.trim().replace(',', '.')); } catch (NumberFormatException e) { return null; }
            if (!Double.isFinite(value) || value < min || value > max) return null;
            if (!whole) return value;
            if (value != Math.rint(value)) return null;
            return Math.abs(value) <= Integer.MAX_VALUE ? (Number) (int) value : (Number) (long) value;
        }
        /**
         * The longest answer a text question accepts: its {@code max} in setup.yml (characters), else
         * {@link SetupDefinition#TEXT_LIMIT}. Meaningless for other types. @since 0.88.3
         */
        public int maxLength() { return type == Type.TEXT && max >= 1 && max < TEXT_LIMIT ? (int) max : TEXT_LIMIT; }
        /**
         * A typed text answer as it is stored (0.88.3): on one line (line breaks and tabs become spaces) and trimmed;
         * {@code ""} means "keep the current value", {@code null} that it is longer than {@link #maxLength()}.
         */
        public String typed(String raw) {
            if (raw == null) return "";
            String line = raw.replaceAll("[\\r\\n\\t]+", " ").strip();
            return line.length() > maxLength() ? null : line;
        }
    }
    /** The longest text a setup text question can take. @since 0.88.3 */
    public static final int TEXT_LIMIT = 256;
    public static final class Invalid extends Exception {
        Invalid(String message) { super(message); }
    }

    /** Strict parse (plugin unit tests): any invalid question, intro or title rejects the whole file. */
    public static SetupDefinition parse(String text, Function<Target, Object> defaults, Predicate<String> secret) throws Invalid {
        return parse(text, defaults, secret, null);
    }

    /**
     * Parse as a running server does (0.84.0): with a {@code dropped} receiver, an invalid question (also a duplicate
     * id or a question that is not a mapping), intro or title is left out and reported there by one message naming it,
     * and the rest of the file still applies. Broken YAML, a wrong version, an invalid {@code gameplay} section or a
     * file left without questions and gameplay still reject the whole file. {@code dropped == null} is {@link #parse(String, Function, Predicate) strict}.
     * @since 0.84.0
     */
    public static SetupDefinition parse(String text, Function<Target, Object> defaults, Predicate<String> secret,
                                        java.util.function.Consumer<String> dropped) throws Invalid {
        Object root;
        try { root = new Yaml(new SafeConstructor(new LoaderOptions())).load(text); }
        catch (RuntimeException e) { throw new Invalid("not valid YAML: " + e.getMessage()); }
        if (!(root instanceof Map<?, ?> map)) throw new Invalid("no settings found");
        if (!Integer.valueOf(1).equals(map.get("version"))) throw new Invalid("unsupported version " + map.get("version"));
        Gameplay gameplay = map.get("gameplay") == null ? Gameplay.NONE : gameplay(map.get("gameplay"), defaults, secret);
        List<?> raw = map.get("questions") instanceof List<?> list ? list : null;
        if ((raw == null || raw.isEmpty()) && !gameplay.declared()) throw new Invalid("no questions");
        Map<String, String> intro = Map.of(), title = Map.of();
        try { if (map.get("intro") != null) intro = texts(map.get("intro"), "intro"); }
        catch (Invalid bad) { drop(dropped, "intro", bad); }
        Object rawTitle = map.get("title");
        try {
            if (rawTitle != null) title = rawTitle instanceof String plain && !plain.isBlank() ? Map.of("en", plain.strip()) : texts(rawTitle, "title");
        } catch (Invalid bad) { drop(dropped, "title", bad); }
        List<Question> questions = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        int index = 0;
        for (Object entry : raw == null ? List.of() : raw) {
            index++;
            String name = entry instanceof Map<?, ?> m && m.get("id") != null ? "question " + m.get("id") : "question #" + index;
            try {
                if (!(entry instanceof Map<?, ?> q)) throw new Invalid("a question is not a mapping");
                Question question = question(q, defaults, secret);
                if (!ids.add(question.id())) throw new Invalid("duplicate question " + question.id());
                questions.add(question);
            } catch (Invalid bad) { drop(dropped, name, bad); }
        }
        if (questions.isEmpty() && !gameplay.declared()) throw new Invalid("no valid questions");
        return new SetupDefinition(intro, List.copyOf(questions), gameplay, title);
    }
    private static void drop(java.util.function.Consumer<String> dropped, String what, Invalid bad) throws Invalid {
        if (dropped == null) throw bad;
        dropped.accept(what + " left out: " + bad.getMessage());
    }

    private static Gameplay gameplay(Object raw, Function<Target, Object> defaults, Predicate<String> secret) throws Invalid {
        if (!(raw instanceof Map<?, ?> map)) throw new Invalid("gameplay: not a mapping");
        List<Group> groups = new ArrayList<>();
        Set<String> groupIds = new HashSet<>();
        Set<Target> seen = new HashSet<>();
        Object rawGroups = map.get("groups");
        if (rawGroups != null && !(rawGroups instanceof List<?>)) throw new Invalid("gameplay: groups is not a list");
        for (Object entry : rawGroups == null ? List.of() : (List<?>) rawGroups) {
            if (!(entry instanceof Map<?, ?> g)) throw new Invalid("gameplay: a group is not a mapping");
            String id = id(g.get("id"), "gameplay group");
            if (!groupIds.add(id)) throw new Invalid("gameplay: duplicate group " + id);
            List<Target> switches = new ArrayList<>();
            Object rawSwitches = g.get("switches");
            if (rawSwitches != null && !(rawSwitches instanceof List<?>)) throw new Invalid("gameplay/" + id + ": switches is not a list");
            for (Object s : rawSwitches == null ? List.of() : (List<?>) rawSwitches) {
                Target target = gameplayTarget(s, "gameplay/" + id);
                if (!(known(target, defaults, secret, "gameplay/" + id) instanceof Boolean)) throw new Invalid("gameplay/" + id + ": " + target + " is not a boolean");
                if (!seen.add(target)) throw new Invalid("gameplay/" + id + ": " + target + " is listed twice");
                switches.add(target);
            }
            Map<Target, Object> inert = inert(g.get("inert"), defaults, secret, "gameplay/" + id, seen);
            if (switches.isEmpty() && inert.isEmpty()) throw new Invalid("gameplay/" + id + ": no switches");
            Map<String, String> description = g.get("description") == null ? Map.of() : texts(g.get("description"), "gameplay/" + id + " description");
            Object world = g.get("world");
            if (world != null && !(world instanceof Boolean)) throw new Invalid("gameplay/" + id + ": world must be true or false");
            groups.add(new Group(id, texts(g.get("label"), "gameplay/" + id + " label"), description,
                    Boolean.TRUE.equals(g.get("recommended")), List.copyOf(switches), inert, Boolean.TRUE.equals(world)));
        }
        Map<Target, Object> inert = inert(map.get("inert"), defaults, secret, "gameplay", seen);
        List<Preset> presets = new ArrayList<>();
        Set<String> presetIds = new HashSet<>();
        Object rawPresets = map.get("presets");
        if (rawPresets != null && !(rawPresets instanceof List<?>)) throw new Invalid("gameplay: presets is not a list");
        for (Object entry : rawPresets == null ? List.of() : (List<?>) rawPresets) {
            if (!(entry instanceof Map<?, ?> p)) throw new Invalid("gameplay: a preset is not a mapping");
            String id = id(p.get("id"), "gameplay preset");
            if (RESERVED.contains(id)) throw new Invalid("gameplay: preset id " + id + " is reserved");
            if (!presetIds.add(id)) throw new Invalid("gameplay: duplicate preset " + id);
            if (!(p.get("groups") instanceof List<?> on)) throw new Invalid("gameplay preset " + id + ": groups is missing");
            List<String> names = new ArrayList<>();
            for (Object o : on) {
                String name = String.valueOf(o);
                if (!groupIds.contains(name)) throw new Invalid("gameplay preset " + id + ": unknown group " + name);
                names.add(name);
            }
            presets.add(new Preset(id, texts(p.get("label"), "gameplay preset " + id), List.copyOf(names)));
        }
        if (!inert.isEmpty() && groups.isEmpty()) throw new Invalid("gameplay: inert values without groups");
        return new Gameplay(List.copyOf(groups), inert, List.copyOf(presets));
    }
    private static Map<Target, Object> inert(Object raw, Function<Target, Object> defaults, Predicate<String> secret, String where, Set<Target> seen) throws Invalid {
        if (raw == null) return Map.of();
        if (!(raw instanceof Map<?, ?> map)) throw new Invalid(where + ": inert is not a mapping");
        Map<Target, Object> out = new LinkedHashMap<>();
        for (var e : map.entrySet()) {
            Target target = gameplayTarget(e.getKey(), where);
            Object def = known(target, defaults, secret, where);
            if (e.getValue() == null || !compatible(def, e.getValue())) throw new Invalid(where + ": wrong type for inert " + target);
            if (!seen.add(target)) throw new Invalid(where + ": " + target + " is listed twice");
            out.put(target, e.getValue());
        }
        return java.util.Collections.unmodifiableMap(out);
    }
    /** {@code path} (= config.yml) or {@code file.yml:path}. */
    private static Target gameplayTarget(Object raw, String where) throws Invalid {
        String text = raw == null ? "" : String.valueOf(raw).trim();
        int colon = text.indexOf(':');
        if (colon < 0) text = "config.yml:" + text;
        return target(text, where);
    }

    private static Question question(Map<?, ?> q, Function<Target, Object> defaults, Predicate<String> secret) throws Invalid {
        String id = id(q.get("id"), "question");
        Map<String, String> text = texts(q.get("text"), id);
        Type type;
        try { type = Type.valueOf(String.valueOf(q.get("type")).toUpperCase(Locale.ROOT)); }
        catch (IllegalArgumentException e) { throw new Invalid(id + ": unknown type " + q.get("type")); }
        if (type != Type.CHOICE) {
            Target target = target(q.get("target"), id);
            Object def = known(target, defaults, secret, id);
            boolean number = type == Type.NUMBER;
            if (number ? !(def instanceof Number) : !(def instanceof String)) throw new Invalid(id + ": wrong type for " + target);
            boolean whole = number && !(def instanceof Double || def instanceof Float);
            // 0.88.3: max of a text question is its length in characters
            if (!number && q.get("max") != null && !(q.get("max") instanceof Integer length && length >= 1 && length <= TEXT_LIMIT))
                throw new Invalid(id + ": max of a text question must be a length from 1 to " + TEXT_LIMIT);
            double min = q.get("min") instanceof Number n ? n.doubleValue() : whole ? Integer.MIN_VALUE : -Double.MAX_VALUE;
            double max = q.get("max") instanceof Number n ? n.doubleValue() : whole ? Integer.MAX_VALUE : Double.MAX_VALUE;
            return new Question(id, text, type, null, List.of(), target, whole, min, max);
        }
        if (!(q.get("options") instanceof List<?> raw) || raw.size() < 2) throw new Invalid(id + ": needs at least two options");
        List<Option> options = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (Object entry : raw) {
            if (!(entry instanceof Map<?, ?> o)) throw new Invalid(id + ": an option is not a mapping");
            String optionId = id(o.get("id"), id + " option");
            if (!seen.add(optionId)) throw new Invalid(id + ": duplicate option " + optionId);
            if (!(o.get("set") instanceof Map<?, ?> set) || set.isEmpty()) throw new Invalid(id + "/" + optionId + ": nothing to set");
            Map<Target, Object> values = new LinkedHashMap<>();
            for (var e : set.entrySet()) {
                Target target = target(e.getKey(), id);
                Object def = known(target, defaults, secret, id);
                if (!compatible(def, e.getValue())) throw new Invalid(id + "/" + optionId + ": wrong type for " + target);
                values.put(target, e.getValue());
            }
            options.add(new Option(optionId, texts(o.get("label"), id + "/" + optionId), Map.copyOf(values)));
        }
        String recommended = q.get("recommended") == null ? null : String.valueOf(q.get("recommended"));
        if (recommended != null && !seen.contains(recommended)) throw new Invalid(id + ": recommended option " + recommended + " does not exist");
        return new Question(id, text, type, recommended, List.copyOf(options), null, false, 0, 0);
    }

    private static Object known(Target target, Function<Target, Object> defaults, Predicate<String> secret, String id) throws Invalid {
        if (secret.test(target.path())) throw new Invalid(id + ": secret target " + target);
        Object def = defaults.apply(target);
        if (def == null) throw new Invalid(id + ": unknown target " + target);
        return def;
    }
    private static boolean compatible(Object def, Object value) {
        if (def instanceof Boolean) return value instanceof Boolean;
        if (def instanceof Double || def instanceof Float) return value instanceof Number;
        if (def instanceof Number) return value instanceof Integer || value instanceof Long;
        if (def instanceof String) return value instanceof String;
        if (def instanceof List<?>) return value instanceof List<?>;
        return false;
    }
    private static Target target(Object raw, String id) throws Invalid {
        String text = raw == null ? "" : String.valueOf(raw);
        int colon = text.indexOf(':');
        if (colon < 1 || colon == text.length() - 1) throw new Invalid(id + ": target must be file:path, was " + text);
        return new Target(text.substring(0, colon), text.substring(colon + 1));
    }
    private static String id(Object raw, String what) throws Invalid {
        if (raw == null || !String.valueOf(raw).matches("[a-z0-9_-]{1,40}")) throw new Invalid(what + ": invalid id " + raw);
        return String.valueOf(raw);
    }
    private static Map<String, String> texts(Object raw, String what) throws Invalid {
        if (!(raw instanceof Map<?, ?> map) || map.isEmpty()) throw new Invalid(what + ": text is missing");
        Map<String, String> out = new LinkedHashMap<>();
        for (var e : map.entrySet()) out.put(String.valueOf(e.getKey()).toLowerCase(Locale.ROOT), String.valueOf(e.getValue()));
        return out;
    }

    /** Text for a language: exact, then the base language, then English, then the first entry. */
    public static String text(Map<String, String> texts, String language) {
        String code = language == null ? "en" : language.toLowerCase(Locale.ROOT);
        String found = texts.get(code);
        if (found == null && code.contains("_")) found = texts.get(code.substring(0, code.indexOf('_')));
        if (found == null) found = texts.get("en");
        return found != null ? found : texts.isEmpty() ? "" : texts.values().iterator().next();
    }

    /** The changes of all recommended options; questions without a recommendation change nothing. */
    public Map<Target, Object> recommended() {
        Map<Target, Object> out = new LinkedHashMap<>();
        for (Question q : questions) if (q.recommended() != null) out.putAll(q.option(q.recommended()).set());
        return out;
    }

    /** The changes of the given answers (question id → option id or typed value); invalid or empty answers are skipped. */
    public Map<Target, Object> changes(Map<String, String> answers) {
        Map<Target, Object> out = new LinkedHashMap<>();
        for (Question q : questions) {
            String answer = answers.get(q.id());
            if (answer == null || answer.isBlank()) continue;
            switch (q.type()) {
                case CHOICE -> { Option o = q.option(answer); if (o != null) out.putAll(o.set()); }
                case NUMBER -> { Number n = q.number(answer); if (n != null) out.put(q.target(), n); }
                case TEXT -> { String text = q.typed(answer); if (text != null && !text.isEmpty()) out.put(q.target(), text); }
            }
        }
        return out;
    }
}
