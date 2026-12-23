package Vystorm.vystorm_core.web.internal.sites;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A command template a server admin released for a website (0.90.0): {@code give {player} diamond {amount}}.
 * {@code {player}} and {@code {uuid}} come from Core; every other {@code {name}} is a value the website sends. Values
 * are single plain words, so a value can never add an argument, a selector or a second command. Any thread.
 */
public final class SiteCommandTemplate {
    static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}]*)}");
    static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1,32}");
    /** A placeholder: a name, optionally with a whole-number range ({@code {amount:1-64}}). */
    static final Pattern SLOT = Pattern.compile("([a-z0-9_-]{1,32})(?::(\\d{1,9})-(\\d{1,9}))?");
    /** One word; no leading sign, so a value is never a negative amount or a flag such as {@code -s}. */
    static final Pattern VALUE = Pattern.compile("[A-Za-z0-9_.:][A-Za-z0-9_.:+-]{0,63}");
    static final Pattern ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    static final Pattern PLAYER_NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    static final int MAX_LENGTH = 256;

    private SiteCommandTemplate() { }

    /** The template as stored (leading {@code /} dropped); refuses empty, overlong, multi-line or malformed ones. */
    public static String validate(String template) {
        String t = template == null ? "" : template.strip();
        if (t.startsWith("/")) t = t.substring(1).strip();
        if (t.isEmpty() || t.length() > MAX_LENGTH) throw new IllegalArgumentException("template must be 1-" + MAX_LENGTH + " characters");
        if (t.chars().anyMatch(c -> c < 0x20 || c == 0x7f || c == 0xa7)) throw new IllegalArgumentException("template contains control or colour characters");
        if (t.replaceAll("\\{[^{}]*}", "").matches(".*[{}].*")) throw new IllegalArgumentException("unbalanced { } in template");
        Matcher m = PLACEHOLDER.matcher(t);
        while (m.find()) {
            Matcher slot = SLOT.matcher(m.group(1));
            if (!slot.matches()) throw new IllegalArgumentException("bad placeholder {" + m.group(1) + "}");
            if (slot.group(2) != null && Long.parseLong(slot.group(2)) > Long.parseLong(slot.group(3)))
                throw new IllegalArgumentException("range {" + m.group(1) + "} goes downwards");
        }
        // review fix: the command itself is never chosen by the website
        if (t.split("\\s+", 2)[0].contains("{")) throw new IllegalArgumentException("the first word (the command) cannot be a placeholder");
        return t;
    }

    /** The values the website has to send ({@code player} and {@code uuid} are Core's). */
    public static Set<String> values(String template) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = PLACEHOLDER.matcher(template);
        while (m.find()) {
            String name = slotName(m.group(1));
            if (!name.equals("player") && !name.equals("uuid")) out.add(name);
        }
        return out;
    }

    /** The command line; refuses missing, extra and malformed values. */
    public static String render(String template, String player, UUID uuid, Map<String, String> values) {
        Set<String> needed = values(template);
        // messages never repeat what the website sent (it ends up in the log)
        for (var e : values.entrySet()) {
            if (!needed.contains(e.getKey())) throw new IllegalArgumentException("unknown value");
            if (e.getValue() == null || !VALUE.matcher(e.getValue()).matches()) throw new IllegalArgumentException("bad value");
        }
        for (String name : needed) if (!values.containsKey(name)) throw new IllegalArgumentException("missing value " + name);
        if (!PLAYER_NAME.matcher(player).matches()) throw new IllegalArgumentException("bad player name");
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            Matcher slot = SLOT.matcher(m.group(1));
            if (!slot.matches()) throw new IllegalArgumentException("bad placeholder");
            String name = slot.group(1);
            String value = name.equals("player") ? player : name.equals("uuid") ? uuid.toString() : values.get(name);
            if (slot.group(2) != null) {
                long n;
                try { n = Long.parseLong(value); } catch (NumberFormatException e) { throw new IllegalArgumentException("bad value " + name); }
                if (!value.matches("\\d{1,9}") || n < Long.parseLong(slot.group(2)) || n > Long.parseLong(slot.group(3)))
                    throw new IllegalArgumentException("value " + name + " out of range");
            }
            m.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** {@code key=value} pairs sorted by key, joined with {@code &}: the values part of the signed text. */
    public static String canonical(Map<String, String> values) {
        StringBuilder out = new StringBuilder();
        for (var e : new TreeMap<>(values).entrySet()) {
            if (!out.isEmpty()) out.append('&');
            out.append(e.getKey()).append('=').append(e.getValue());
        }
        return out.toString();
    }

    private static String slotName(String placeholder) {
        int colon = placeholder.indexOf(':');
        return colon < 0 ? placeholder : placeholder.substring(0, colon);
    }

    static boolean validName(String name) { return name != null && NAME.matcher(name).matches(); }

    static boolean validId(String id) { return id != null && ID.matcher(id).matches(); }
}
